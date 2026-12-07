package com.okimoto.fitlog.auth.service;

import com.okimoto.fitlog.auth.config.EmailVerificationProperties;
import com.okimoto.fitlog.auth.repository.EmailVerificationTokenRepository;
import com.okimoto.fitlog.common.controller.ApiError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.EmailVerificationTokensRecord;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.mail.repository.MailType;
import com.okimoto.fitlog.mail.service.MailGateway;
import com.okimoto.fitlog.mail.service.MailSendLimiter;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * メールアドレスの確認（A-01 の確認メールの送信・A-06・A-07。docs/api.md）。
 *
 * <ul>
 *   <li>確認用のリンクのトークンは1人に1つ。新しいリンクを送ると、前のリンクは使えなくなる
 *   <li>リンクは24時間（発行からちょうど24時間で使えなくなる）・1回だけ使える
 *   <li>同じアドレスに1時間で5通まで（{@link MailSendLimiter}）
 * </ul>
 *
 * <p>メールアドレスの変更（A-10）の確認も、同じトークンの行で表す。行のアドレスが今のアドレスと違えば「変更の確認待ち」で、リンクを開くとアドレスが変わる
 */
@Service
public class EmailVerificationService {

  static final String SUBJECT = "【FIT LOG】メールアドレスの確認";
  static final String CHANGE_SUBJECT = "【FIT LOG】メールアドレスの変更の確認";

  private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

  private final EmailVerificationTokenRepository tokenRepository;
  private final UserRepository userRepository;
  private final MailSendLimiter mailSendLimiter;
  private final MailGateway mailGateway;
  private final EmailVerificationProperties properties;
  private final TransactionOperations transactionOperations;
  private final Clock clock;

  public EmailVerificationService(
      EmailVerificationTokenRepository tokenRepository,
      UserRepository userRepository,
      MailSendLimiter mailSendLimiter,
      MailGateway mailGateway,
      EmailVerificationProperties properties,
      TransactionOperations transactionOperations,
      Clock clock) {
    this.tokenRepository = tokenRepository;
    this.userRepository = userRepository;
    this.mailSendLimiter = mailSendLimiter;
    this.mailGateway = mailGateway;
    this.properties = properties;
    this.transactionOperations = transactionOperations;
    this.clock = clock;
  }

  /**
   * 確認用のリンクを発行して、メールで送る（新規登録のあと・A-07）。
   *
   * <p>上限の確認・送信の記録・トークンの保存は1つのトランザクションで確定し、メールはその後に送る（SMTP の応答を待つ間、DB の接続とアドレスのロックを持たないため）
   *
   * @throws ApiException 上限を超えた（429 TOO_MANY_EMAILS。前のリンクは使えるまま）・メールを送れなかった（503
   *     SERVICE_UNAVAILABLE）
   */
  public void send(long userId, String email) {
    send(userId, email, false);
  }

  /**
   * メールアドレスの変更の確認用のリンクを、新しいアドレスに送る（A-10）。前のリンク（確認・変更のどちらでも）は使えなくなる。送信の上限は新しいアドレスで数える
   *
   * @throws ApiException 上限を超えた（429 TOO_MANY_EMAILS）・メールを送れなかった（503 SERVICE_UNAVAILABLE）
   */
  public void sendEmailChange(long userId, String newEmail) {
    send(userId, newEmail, true);
  }

  private void send(long userId, String email, boolean change) {
    String token = OpaqueTokens.generate();
    OffsetDateTime now = OffsetDateTime.now(clock);
    transactionOperations.executeWithoutResult(status -> {
      if (!mailSendLimiter.tryRecord(email, MailType.VERIFY_EMAIL)) {
        throw new ApiException(ErrorCode.TOO_MANY_EMAILS);
      }
      tokenRepository.upsert(
          userId, email, OpaqueTokens.hash(token), now.plus(properties.expiration()), now);
    });
    try {
      mailGateway.send(
          email, change ? CHANGE_SUBJECT : SUBJECT, change ? changeBody(token) : body(token));
    } catch (MailException e) {
      // メールの失敗のアラーム（docs/observability.md の A13）は、event.action で数える
      log.atWarn()
          .addKeyValue("event.action", "mail_failed")
          .addKeyValue("mail.type", MailType.VERIFY_EMAIL.value())
          .setCause(e)
          .log("確認メールを送れませんでした（ユーザー ID {}）", userId);
      throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
    }
  }

  /**
   * A-07 確認メールの再送。送り先はトークンの行の状態で決める（docs/api.md A-07）：
   *
   * <ol>
   *   <li>メールアドレスの変更の確認待ち（行のアドレスが今のアドレスと違う）なら、確認済みかどうかに関係なく、新しいアドレスに変更の確認用のリンクを送り直す
   *   <li>確認済みなら 409（ALREADY_VERIFIED）
   *   <li>未確認なら、今のアドレスに確認用のリンクを送る
   * </ol>
   */
  public void resend(long userId) {
    UsersRecord user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    Optional<String> pendingEmail =
        tokenRepository
            .findByUserId(userId)
            .map(EmailVerificationTokensRecord::getEmail)
            .filter(email -> !email.equals(user.getEmail()));
    if (pendingEmail.isPresent()) {
      sendEmailChange(userId, pendingEmail.get());
      return;
    }
    if (user.getEmailVerifiedAt() != null) {
      throw new ApiException(ErrorCode.ALREADY_VERIFIED);
    }
    send(user.getId(), user.getEmail());
  }

  /**
   * A-06 の結果。
   *
   * @param changed メールアドレスの変更の確認だったか（false ならメールアドレスの確認）
   * @param email 確認したメールアドレス（変更のときは新しいアドレス）
   */
  public record Verified(boolean changed, String email) {}

  /**
   * A-06 メールアドレスの確認。トークンは取り出すと消えるので、1回だけ使える。トークンのアドレスが今のアドレスと違えば、メールアドレスの変更の確認で、アドレスを変えて確認済みにする
   *
   * @throws ApiException 期限切れ（期限ちょうどを含む）・使用済み・不正（400 INVALID_TOKEN）・変更の申請のあとにほかの人が新しいアドレスを登録した（409
   *     ALREADY_REGISTERED。トークンを取り出したのも取り消すので、今のアドレスのまま）
   */
  public Verified verify(String token) {
    if (token == null || token.isBlank()) {
      throw new ApiException(ErrorCode.INVALID_TOKEN);
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    return transactionOperations.execute(status -> {
      EmailVerificationTokensRecord found =
          tokenRepository
              .takeByTokenHash(OpaqueTokens.hash(token))
              .filter(t -> t.getExpiresAt().isAfter(now))
              .orElseThrow(() -> new ApiException(ErrorCode.INVALID_TOKEN));
      String currentEmail =
          userRepository
              .findById(found.getUserId())
              .map(UsersRecord::getEmail)
              .orElseThrow(() -> new ApiException(ErrorCode.INVALID_TOKEN));
      if (currentEmail.equals(found.getEmail())) {
        userRepository.markEmailVerified(found.getUserId(), now);
        return new Verified(false, found.getEmail());
      }
      try {
        userRepository.changeEmail(found.getUserId(), found.getEmail(), now);
      } catch (DuplicateKeyException e) {
        throw new ApiException(
            ErrorCode.ALREADY_REGISTERED,
            List.of(new ApiError.FieldError("email", AuthService.EMAIL_TAKEN)));
      }
      return new Verified(true, found.getEmail());
    });
  }

  /**
   * 期限切れ（期限ちょうどを含む）の確認用のトークンを消す（毎日の掃除）
   *
   * @return 消した件数
   */
  public int deleteExpired() {
    return tokenRepository.deleteExpired(OffsetDateTime.now(clock));
  }

  private String changeBody(String token) {
    return """
    FIT LOG のメールアドレスの変更を受け付けました。

    次のリンクを開くと、メールアドレスがこのアドレスに変わります（開くまでは、今のアドレスのままです）。
    %s?token=%s

    このリンクの有効期限は%d時間です。期限が切れたときは、FIT LOG の設定からもう一度変更を申請してください。
    お心当たりがない場合は、このメールを破棄してください。
    """
        .formatted(properties.linkUrl(), token, properties.expiration().toHours());
  }

  private String body(String token) {
    return """
    FIT LOG にご登録いただき、ありがとうございます。

    次のリンクを開いて、メールアドレスの確認を済ませてください。
    %s?token=%s

    このリンクの有効期限は%d時間です。期限が切れたときは、FIT LOG にログインして「確認メールを再送」から送り直してください。
    お心当たりがない場合は、このメールを破棄してください。
    """
        .formatted(properties.linkUrl(), token, properties.expiration().toHours());
  }
}
