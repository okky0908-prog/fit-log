package com.okimoto.fitlog.account.service;

import com.okimoto.fitlog.auth.service.AuthService;
import com.okimoto.fitlog.auth.service.CurrentPasswordChecker;
import com.okimoto.fitlog.auth.service.EmailVerificationService;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * メールアドレスの変更の申請（A-10。docs/api.md）。新しいアドレスに確認用のリンクを送る。リンクを開く（A-06）まで、今のアドレスのまま。
 *
 * <p>確かめる順：新しいアドレスの形 → 今のパスワード → 今のアドレスと同じでないか → ほかの人が使っていないか → 送信の上限（新しいアドレスで数える）
 */
@Service
public class EmailChangeService {

  static final String EMAIL_FORMAT = "メールアドレスの形式が正しくありません";
  static final String SAME_EMAIL = "今のメールアドレスと同じです";

  /** 新規登録（SignupRequest）と同じ形の決まり */
  private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

  private static final int EMAIL_MAX_LENGTH = 254;

  private final UserRepository userRepository;
  private final CurrentPasswordChecker currentPasswordChecker;
  private final EmailVerificationService emailVerificationService;

  public EmailChangeService(
      UserRepository userRepository,
      CurrentPasswordChecker currentPasswordChecker,
      EmailVerificationService emailVerificationService) {
    this.userRepository = userRepository;
    this.currentPasswordChecker = currentPasswordChecker;
    this.emailVerificationService = emailVerificationService;
  }

  /**
   * @param newEmail 入力された新しいアドレス。前後の空白を除き、小文字にそろえてから確かめる
   * @throws ApiException 形が違う・今と同じ（400 VALIDATION_FAILED）、パスワードが違う（400
   *     INCORRECT_PASSWORD）、使われている（409 ALREADY_REGISTERED）、送信の上限を超えた（429 TOO_MANY_EMAILS）
   */
  public void request(long me, String newEmail, String password) {
    String email = newEmail == null ? "" : AuthService.normalizeEmail(newEmail);
    if (!EMAIL.matcher(email).matches() || email.length() > EMAIL_MAX_LENGTH) {
      throw invalid(EMAIL_FORMAT);
    }
    UsersRecord user =
        userRepository.findById(me).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    currentPasswordChecker.check(user, password);
    if (email.equals(user.getEmail())) {
      throw invalid(SAME_EMAIL);
    }
    if (userRepository.existsByEmail(email)) {
      throw new ApiException(
          ErrorCode.ALREADY_REGISTERED,
          List.of(new FieldError("newEmail", AuthService.EMAIL_TAKEN)));
    }
    emailVerificationService.sendEmailChange(me, email);
  }

  private static ApiException invalid(String message) {
    return new ApiException(
        ErrorCode.VALIDATION_FAILED, List.of(new FieldError("newEmail", message)));
  }
}
