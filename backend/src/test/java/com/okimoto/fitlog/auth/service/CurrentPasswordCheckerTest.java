package com.okimoto.fitlog.auth.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.okimoto.fitlog.auth.config.PasswordHashingProperties;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** 今のパスワードの確認（A-10・A-11・A-12）。間違いのときの応答（400 INCORRECT_PASSWORD）は結合テストで確かめる */
class CurrentPasswordCheckerTest {

  private static final String PASSWORD_72_BYTES = "a".repeat(72);

  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
  private final CurrentPasswordChecker checker =
      new CurrentPasswordChecker(
          encoder,
          new PasswordHashingGate(new PasswordHashingProperties(1, Duration.ofSeconds(1))));

  @Test
  void 今のパスワードと同じなら何もしない() {
    assertThatCode(() -> checker.check(user(PASSWORD_72_BYTES), PASSWORD_72_BYTES))
        .doesNotThrowAnyException();
  }

  @Test
  void 違えばINCORRECT_PASSWORD() {
    assertThatThrownBy(() -> checker.check(user(PASSWORD_72_BYTES), "b".repeat(72)))
        .isInstanceOf(ApiException.class)
        .hasMessage("INCORRECT_PASSWORD");
  }

  /** BCrypt は72バイトより後ろを無視して照合する。72バイトのパスワードの後ろに文字を足したものを、同じとしてはいけない */
  @Test
  void 七十二バイトを超えるパスワードは_先頭が同じでも違うとする() {
    assertThatThrownBy(() -> checker.check(user(PASSWORD_72_BYTES), PASSWORD_72_BYTES + "b"))
        .isInstanceOf(ApiException.class)
        .hasMessage("INCORRECT_PASSWORD");
  }

  private UsersRecord user(String password) {
    UsersRecord user = new UsersRecord();
    user.setPasswordHash(encoder.encode(password));
    return user;
  }
}
