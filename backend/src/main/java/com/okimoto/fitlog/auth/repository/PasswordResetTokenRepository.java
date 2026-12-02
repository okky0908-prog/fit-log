package com.okimoto.fitlog.auth.repository;

import static com.okimoto.fitlog.jooq.Tables.PASSWORD_RESET_TOKENS;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** パスワードの再設定用のトークン（password_reset_tokens）の読み書き。日時はすべて引数で受け取る */
@Repository
public class PasswordResetTokenRepository {

  private final DSLContext dsl;

  public PasswordResetTokenRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /** トークンを保存する。申請のたびに行を足す（前のトークンも、期限内でまだ使っていなければ使える） */
  public void insert(long userId, String tokenHash, OffsetDateTime expiresAt, OffsetDateTime now) {
    dsl.insertInto(PASSWORD_RESET_TOKENS)
        .set(PASSWORD_RESET_TOKENS.USER_ID, userId)
        .set(PASSWORD_RESET_TOKENS.TOKEN_HASH, tokenHash)
        .set(PASSWORD_RESET_TOKENS.EXPIRES_AT, expiresAt)
        .set(PASSWORD_RESET_TOKENS.CREATED_AT, now)
        .execute();
  }

  /**
   * まだ使っていない期限内（期限ちょうどは含まない）のトークンを使用済みにして、持ち主を返す。
   *
   * <p>確かめるのと使用済みにするのを1つの SQL で行うので、同じリンクが同時に2回使われても、使えるのは一方だけ
   *
   * @return トークンの持ち主のユーザー ID。使えるトークンでなければ空
   */
  public Optional<Long> use(String tokenHash, OffsetDateTime now) {
    return dsl.update(PASSWORD_RESET_TOKENS)
        .set(PASSWORD_RESET_TOKENS.USED_AT, now)
        .where(PASSWORD_RESET_TOKENS.TOKEN_HASH.eq(tokenHash))
        .and(PASSWORD_RESET_TOKENS.USED_AT.isNull())
        .and(PASSWORD_RESET_TOKENS.EXPIRES_AT.gt(now))
        .returning(PASSWORD_RESET_TOKENS.USER_ID)
        .fetchOptional(PASSWORD_RESET_TOKENS.USER_ID);
  }

  /** そのユーザーのまだ使っていないトークンを、すべて使用済みにする（再設定が済んだあと） */
  public void useAll(long userId, OffsetDateTime now) {
    dsl.update(PASSWORD_RESET_TOKENS)
        .set(PASSWORD_RESET_TOKENS.USED_AT, now)
        .where(PASSWORD_RESET_TOKENS.USER_ID.eq(userId))
        .and(PASSWORD_RESET_TOKENS.USED_AT.isNull())
        .execute();
  }

  /**
   * 期限切れ（期限ちょうどを含む）の行を消す（毎日の掃除）。使用済みの行も、期限が切れたら消す
   *
   * @return 消した件数
   */
  public int deleteExpired(OffsetDateTime now) {
    return dsl.deleteFrom(PASSWORD_RESET_TOKENS)
        .where(PASSWORD_RESET_TOKENS.EXPIRES_AT.le(now))
        .execute();
  }
}
