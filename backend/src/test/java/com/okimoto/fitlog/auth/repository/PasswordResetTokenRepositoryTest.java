package com.okimoto.fitlog.auth.repository;

import static com.okimoto.fitlog.jooq.Tables.PASSWORD_RESET_TOKENS;
import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.user.repository.NewUser;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jooq.test.autoconfigure.JooqTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * パスワードの再設定用のトークンの読み書き。本物の DB
 * で確かめる（テストごとにロールバックする）。期限・1回だけ・同時に使うことは、結合テスト（PasswordResetIntegrationTest）で確かめる
 */
@JooqTest
@Import({
  TestcontainersConfiguration.class,
  PasswordResetTokenRepository.class,
  UserRepository.class
})
@ActiveProfiles("test")
class PasswordResetTokenRepositoryTest {

  private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-02T12:00:00+09:00");

  @Autowired private PasswordResetTokenRepository repository;
  @Autowired private UserRepository userRepository;
  @Autowired private DSLContext dsl;

  private long userId;
  private long otherUserId;

  @BeforeEach
  void setUp() {
    userId = userRepository.insert(newUser("yamada")).getId();
    otherUserId = userRepository.insert(newUser("sato")).getId();
  }

  @Test
  void 再設定が済んだら_そのユーザーのまだ使っていないトークンだけを使用済みにする() {
    repository.insert(userId, hash('a'), NOW.plusMinutes(30), NOW);
    repository.insert(userId, hash('b'), NOW.plusMinutes(30), NOW);
    repository.insert(otherUserId, hash('c'), NOW.plusMinutes(30), NOW);
    repository.use(hash('a'), NOW);

    repository.useAll(userId, NOW.plusMinutes(1));

    assertThat(repository.use(hash('b'), NOW.plusMinutes(2))).isEmpty();
    assertThat(repository.use(hash('c'), NOW.plusMinutes(2))).contains(otherUserId);
    // 先に使ったトークンの使った日時は変えない
    assertThat(usedAt(hash('a'))).isEqualTo(NOW);
  }

  @Test
  void 期限ちょうどを含む期限切れの行だけを消す() {
    // 表全体が対象なので、ほかの結合テスト（時計を過去に固定したもの）が残した行を先に消す（このテストの終わりにロールバックされる）
    dsl.deleteFrom(PASSWORD_RESET_TOKENS).execute();
    repository.insert(userId, hash('a'), NOW, NOW.minusMinutes(30));
    repository.insert(otherUserId, hash('b'), NOW.plusSeconds(1), NOW);

    assertThat(repository.deleteExpired(NOW)).isEqualTo(1);

    assertThat(repository.use(hash('a'), NOW.minusSeconds(1))).isEmpty();
    assertThat(repository.use(hash('b'), NOW)).contains(otherUserId);
  }

  private OffsetDateTime usedAt(String tokenHash) {
    return dsl.select(PASSWORD_RESET_TOKENS.USED_AT)
        .from(PASSWORD_RESET_TOKENS)
        .where(PASSWORD_RESET_TOKENS.TOKEN_HASH.eq(tokenHash))
        .fetchSingle(PASSWORD_RESET_TOKENS.USED_AT);
  }

  private static String hash(char c) {
    return String.valueOf(c).repeat(64);
  }

  private static NewUser newUser(String username) {
    return new NewUser(username, username, username + "@example.com", "hash", NOW);
  }
}
