package com.okimoto.fitlog.auth.service;

import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 今のパスワードの確認（メールアドレスの変更 A-10・パスワードの変更 A-11・退会 A-12）。
 *
 * <p>照合は、ログインと同じく同時に動かせる数を絞る（{@link PasswordHashingGate}）。72バイトを超えるパスワードは登録できないので、照合せずに違うとする
 */
@Component
public class CurrentPasswordChecker {

  private final PasswordEncoder passwordEncoder;
  private final PasswordHashingGate passwordHashingGate;

  public CurrentPasswordChecker(
      PasswordEncoder passwordEncoder, PasswordHashingGate passwordHashingGate) {
    this.passwordEncoder = passwordEncoder;
    this.passwordHashingGate = passwordHashingGate;
  }

  /**
   * @throws ApiException 今のパスワードと違う（400 INCORRECT_PASSWORD）
   */
  public void check(UsersRecord user, String password) {
    boolean matches =
        AuthService.fitsBcrypt(password)
            && passwordHashingGate.run(
                () -> passwordEncoder.matches(password, user.getPasswordHash()));
    if (!matches) {
      throw new ApiException(ErrorCode.INCORRECT_PASSWORD);
    }
  }
}
