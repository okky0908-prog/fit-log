package com.okimoto.fitlog.auth.service;

import com.okimoto.fitlog.auth.config.PasswordResetProperties;
import com.okimoto.fitlog.auth.repository.PasswordResetTokenRepository;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.logging.service.AuditLog;
import com.okimoto.fitlog.mail.repository.MailType;
import com.okimoto.fitlog.mail.service.MailGateway;
import com.okimoto.fitlog.mail.service.MailSendLimiter;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * パスワードのリセット（A-08・A-09。docs/api.md）。
 *
 * <ul>
 *   <li>再設定用のリンクは30分（発行からちょうど30分で使えなくなる）・1回だけ使える。再設定が済んだら、ほかのまだ使っていないリンクも使えなくなる
 *   <li>メールは、確認メールと合わせて同じアドレスに1時間で5通まで（{@link MailSendLimiter}）。超えたら送らない（応答は変えない）
 *   <li>再設定したら、すべてのリフレッシュトークンを無効にする（ほかの端末をログアウトさせる）。ログイン状態にはしない
 * </ul>
 */
@Service
public class PasswordResetService {

  static final String SUBJECT = "【FIT LOG】パスワードの再設定";

  private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

  private final PasswordResetTokenRepository tokenRepository;
  private final UserRepository userRepository;
  private final RefreshTokenService refreshTokenService;
  private final MailSendLimiter mailSendLimiter;
  private final MailGateway mailGateway;
  private final PasswordEncoder passwordEncoder;
  private final PasswordHashingGate passwordHashingGate;
  private final PasswordResetProperties properties;
  private final TransactionOperations transactionOperations;
  private final Clock clock;

  public PasswordResetService(
      PasswordResetTokenRepository tokenRepository,
      UserRepository userRepository,
      RefreshTokenService refreshTokenService,
      MailSendLimiter mailSendLimiter,
      MailGateway mailGateway,
      PasswordEncoder passwordEncoder,
      PasswordHashingGate passwordHashingGate,
      PasswordResetProperties properties,
      TransactionOperations transactionOperations,
      Clock clock) {
    this.tokenRepository = tokenRepository;
    this.userRepository = userRepository;
    this.refreshTokenService = refreshTokenService;
    this.mailSendLimiter = mailSendLimiter;
    this.mailGateway = mailGateway;
    this.passwordEncoder = passwordEncoder;
    this.passwordHashingGate = passwordHashingGate;
    this.properties = properties;
    this.transactionOperations = transactionOperations;
    this.clock = clock;
  }

  /**
   * 再設定用のリンクを発行して、メールで送る（A-08 の申請を受けて、別のスレッドで呼ぶ）。
   *
   * <p>登録されていない・上限を超えた・メールを送れなかった、のどれでも例外を投げない（申請の応答を変えないため）。上限の確認・送信の記録・トークンの保存は1つのトランザクションで確定し、メールはその後に送る
   *
   * @param email 前後の空白を除き、小文字にそろえたアドレス
   */
  public void sendLink(String email) {
    Optional<UsersRecord> user = userRepository.findByEmail(email);
    if (user.isEmpty()) {
      return;
    }
    String token = OpaqueTokens.generate();
    OffsetDateTime now = OffsetDateTime.now(clock);
    boolean recorded =
        Boolean.TRUE.equals(
            transactionOperations.execute(status -> {
              if (!mailSendLimiter.tryRecord(email, MailType.PASSWORD_RESET)) {
                return false;
              }
              tokenRepository.insert(
                  user.get().getId(),
                  OpaqueTokens.hash(token),
                  now.plus(properties.expiration()),
                  now);
              return true;
            }));
    if (!recorded) {
      log.info("送信の上限を超えたので、再設定のメールを送りません（ユーザー ID {}）", user.get().getId());
      return;
    }
    try {
      mailGateway.send(email, SUBJECT, body(token));
    } catch (MailException e) {
      // メールの失敗のアラーム（docs/observability.md の A13）は、event.action で数える
      log.atWarn()
          .addKeyValue("event.action", "mail_failed")
          .addKeyValue("mail.type", MailType.PASSWORD_RESET.value())
          .setCause(e)
          .log("再設定のメールを送れませんでした（ユーザー ID {}）", user.get().getId());
    }
  }

  /**
   * A-09 パスワードの再設定。トークンを使用済みにしてからパスワードを変えるので、同じリンクが同時に2回使われても、変わるのは1回だけ。
   *
   * @param newPassword 入力の決まり（8〜72文字・72バイトまで）を確かめたあとのパスワード
   * @throws ApiException 期限切れ（期限ちょうどを含む）・使用済み・不正（400 INVALID_TOKEN）
   */
  public void reset(String token, String newPassword) {
    if (token == null || token.isBlank()) {
      throw new ApiException(ErrorCode.INVALID_TOKEN);
    }
    // ハッシュの計算は時間がかかるので、DB の接続を持つ前に済ませる
    String passwordHash = passwordHashingGate.run(() -> passwordEncoder.encode(newPassword));
    OffsetDateTime now = OffsetDateTime.now(clock);
    transactionOperations.executeWithoutResult(status -> {
      long userId =
          tokenRepository
              .use(OpaqueTokens.hash(token), now)
              .orElseThrow(() -> new ApiException(ErrorCode.INVALID_TOKEN));
      userRepository.updatePasswordHash(userId, passwordHash, now);
      tokenRepository.useAll(userId, now);
      refreshTokenService.revokeAll(userId);
      AuditLog.passwordReset(userId);
    });
  }

  /**
   * 期限切れ（期限ちょうどを含む）の再設定用のトークンを消す（毎日の掃除）
   *
   * @return 消した件数
   */
  public int deleteExpired() {
    return tokenRepository.deleteExpired(OffsetDateTime.now(clock));
  }

  private String body(String token) {
    return """
    FIT LOG のパスワードの再設定を受け付けました。

    次のリンクを開いて、新しいパスワードを決めてください。
    %s?token=%s

    このリンクの有効期限は%d分で、1回だけ使えます。期限が切れたときは、ログイン画面の「パスワードを忘れた方」から申請し直してください。
    お心当たりがない場合は、このメールを破棄してください（パスワードは変わりません）。
    """
        .formatted(properties.linkUrl(), token, properties.expiration().toMinutes());
  }
}
