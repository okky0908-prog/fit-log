package com.okimoto.fitlog.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.okimoto.fitlog.auth.config.PasswordHashingProperties;
import com.okimoto.fitlog.auth.config.PasswordResetProperties;
import com.okimoto.fitlog.auth.repository.PasswordResetTokenRepository;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.mail.repository.MailType;
import com.okimoto.fitlog.mail.service.MailGateway;
import com.okimoto.fitlog.mail.service.MailSendLimiter;
import com.okimoto.fitlog.support.LogCapture;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

/**
 * パスワードのリセット（A-08・A-09）のうち、結合テスト（PasswordResetIntegrationTest）で作りにくい場合：メールのサーバーが止まっている（docs/test-plan.md
 * 4.8）、トークンが null
 */
class PasswordResetServiceTest {

  @RegisterExtension final LogCapture logs = new LogCapture();

  private static final Instant NOW = Instant.parse("2026-12-02T03:00:00Z");
  private static final OffsetDateTime NOW_ODT = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
  private static final String EMAIL = "yamada@example.com";

  private final PasswordResetTokenRepository tokenRepository =
      mock(PasswordResetTokenRepository.class);
  private final UserRepository userRepository = mock(UserRepository.class);
  private final RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
  private final MailSendLimiter mailSendLimiter = mock(MailSendLimiter.class);
  private final MailGateway mailGateway = mock(MailGateway.class);
  private final PasswordResetService service =
      new PasswordResetService(
          tokenRepository,
          userRepository,
          refreshTokenService,
          mailSendLimiter,
          mailGateway,
          new BCryptPasswordEncoder(4),
          new PasswordHashingGate(new PasswordHashingProperties(1, Duration.ofSeconds(1))),
          new PasswordResetProperties(
              Duration.ofMinutes(30), "http://localhost:5173/password-reset/confirm"),
          TransactionOperations.withoutTransaction(),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void メールのサーバーが止まっていても_例外を投げない() {
    givenUser();
    given(mailSendLimiter.tryRecord(EMAIL, MailType.PASSWORD_RESET)).willReturn(true);
    willThrow(new MailSendException("つながらない"))
        .given(mailGateway)
        .send(eq(EMAIL), anyString(), anyString());

    assertThatCode(() -> service.sendLink(EMAIL)).doesNotThrowAnyException();
    verify(tokenRepository).insert(eq(7L), anyString(), eq(NOW_ODT.plusMinutes(30)), eq(NOW_ODT));
  }

  /** メールの失敗のアラーム（docs/observability.md の A13）は、event.action = mail_failed の件数で数える */
  @Test
  void メールを送れなかったら_mail_failedとして警告を残し_メールアドレスは出さない() {
    givenUser();
    given(mailSendLimiter.tryRecord(EMAIL, MailType.PASSWORD_RESET)).willReturn(true);
    willThrow(new MailSendException("つながらない"))
        .given(mailGateway)
        .send(eq(EMAIL), anyString(), anyString());

    service.sendLink(EMAIL);

    List<ILoggingEvent> failed =
        logs.matching(e -> "mail_failed".equals(LogCapture.keyValues(e).get("event.action")));
    assertThat(failed).hasSize(1);
    assertThat(failed.getFirst().getLevel()).isEqualTo(Level.WARN);
    assertThat(LogCapture.keyValues(failed.getFirst()))
        .containsEntry("mail.type", "password_reset");
    assertThat(logs.allText()).doesNotContain(EMAIL);
  }

  @Test
  void 上限を超えたら_トークンを保存せず_送らない() {
    givenUser();
    given(mailSendLimiter.tryRecord(EMAIL, MailType.PASSWORD_RESET)).willReturn(false);

    service.sendLink(EMAIL);

    verify(tokenRepository, never())
        .insert(anyLong(), anyString(), eq(NOW_ODT.plusMinutes(30)), eq(NOW_ODT));
    verifyNoInteractions(mailGateway);
  }

  @Test
  void 登録されていなければ_数えず_送らない() {
    given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty());

    service.sendLink(EMAIL);

    verifyNoInteractions(mailSendLimiter, tokenRepository, mailGateway);
  }

  @Test
  void トークンがnullや空白なら_パスワードを計算する前にINVALID_TOKEN() {
    for (String token : new String[] {null, "", "  "}) {
      assertThatThrownBy(() -> service.reset(token, "new-password-456"))
          .isInstanceOf(ApiException.class)
          .hasMessage(ErrorCode.INVALID_TOKEN.name());
    }
    verifyNoInteractions(tokenRepository, userRepository, refreshTokenService);
  }

  private void givenUser() {
    UsersRecord user = new UsersRecord();
    user.setId(7L);
    user.setEmail(EMAIL);
    given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
  }
}
