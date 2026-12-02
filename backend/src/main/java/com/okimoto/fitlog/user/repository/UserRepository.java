package com.okimoto.fitlog.user.repository;

import static com.okimoto.fitlog.jooq.Tables.USERS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUTS;
import static org.jooq.impl.DSL.lower;

import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** ユーザー（users）の読み書き */
@Repository
public class UserRepository {

  private final DSLContext dsl;

  public UserRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /** ユーザー名が使われているか（大文字・小文字は区別しない。一意制約の LOWER(username) と同じ判定） */
  public boolean existsByUsernameIgnoreCase(String username) {
    return dsl.fetchExists(USERS, lower(USERS.USERNAME).eq(username.toLowerCase(Locale.ROOT)));
  }

  /** メールアドレスが使われているか（小文字にそろえたものを渡す） */
  public boolean existsByEmail(String email) {
    return dsl.fetchExists(USERS, USERS.EMAIL.eq(email));
  }

  /** ユーザーを保存し、保存した行（ID と既定値を含む）を返す */
  public UsersRecord insert(NewUser user) {
    return dsl.insertInto(USERS)
        .set(USERS.USERNAME, user.username())
        .set(USERS.DISPLAY_NAME, user.displayName())
        .set(USERS.EMAIL, user.email())
        .set(USERS.PASSWORD_HASH, user.passwordHash())
        .set(USERS.CREATED_AT, user.createdAt())
        .set(USERS.UPDATED_AT, user.createdAt())
        .returning()
        .fetchSingle();
  }

  /** ユーザー名で探す。大文字・小文字を区別しない（uq_users_username_lower の索引を使う） */
  public Optional<UsersRecord> findByUsernameIgnoreCase(String username) {
    return dsl.selectFrom(USERS)
        .where(lower(USERS.USERNAME).eq(username.toLowerCase(Locale.ROOT)))
        .fetchOptional();
  }

  public Optional<UsersRecord> findByEmail(String email) {
    return dsl.selectFrom(USERS).where(USERS.EMAIL.eq(email)).fetchOptional();
  }

  public Optional<UsersRecord> findById(long id) {
    return dsl.selectFrom(USERS).where(USERS.ID.eq(id)).fetchOptional();
  }

  /**
   * ユーザーの行をロックする（トランザクションの終わりで外れる）。「1人100件まで」のような上限を数える前に呼び、同時のリクエストで上限を超えるのを防ぐ（docs/database.md
   * 「件数の上限の守り方」）。
   *
   * @return ユーザーがいたか
   */
  public boolean lockById(long id) {
    return dsl.select(USERS.ID)
        .from(USERS)
        .where(USERS.ID.eq(id))
        .forUpdate()
        .fetchOptional()
        .isPresent();
  }

  /**
   * 鍵アカウントかを、ユーザーの行をロック（FOR SHARE）して読む。フォローを作る前に呼び、鍵アカウントの切り替え（行を FOR UPDATE でロックする）が 終わるのを待つ。
   *
   * @return 鍵アカウントか。ユーザーがいなければ空
   */
  public Optional<Boolean> lockPrivacy(long id) {
    return dsl.select(USERS.IS_PRIVATE)
        .from(USERS)
        .where(USERS.ID.eq(id))
        .forShare()
        .fetchOptional(USERS.IS_PRIVATE);
  }

  /** 鍵アカウントかを変える */
  public void updatePrivacy(long id, boolean isPrivate) {
    dsl.update(USERS).set(USERS.IS_PRIVATE, isPrivate).where(USERS.ID.eq(id)).execute();
  }

  /** 重さの単位（kg・lb）を変える */
  public void updateWeightUnit(long id, String weightUnit) {
    dsl.update(USERS).set(USERS.WEIGHT_UNIT, weightUnit).where(USERS.ID.eq(id)).execute();
  }

  /** 距離の単位（km・mi）を変える */
  public void updateDistanceUnit(long id, String distanceUnit) {
    dsl.update(USERS).set(USERS.DISTANCE_UNIT, distanceUnit).where(USERS.ID.eq(id)).execute();
  }

  /**
   * プロフィール（表示名・自己紹介・アイコン）を変える。
   *
   * @param iconKey 新しいアイコンの S3 のキー。null なら今のアイコンのまま
   */
  public void updateProfile(
      long id, String displayName, String bio, String iconKey, OffsetDateTime now) {
    var update =
        dsl.update(USERS)
            .set(USERS.DISPLAY_NAME, displayName)
            .set(USERS.BIO, bio)
            .set(USERS.UPDATED_AT, now);
    if (iconKey != null) {
      update = update.set(USERS.ICON_KEY, iconKey);
    }
    update.where(USERS.ID.eq(id)).execute();
  }

  /** パスワード（bcrypt のハッシュ）を変える */
  public void updatePasswordHash(long id, String passwordHash, OffsetDateTime now) {
    dsl.update(USERS)
        .set(USERS.PASSWORD_HASH, passwordHash)
        .set(USERS.UPDATED_AT, now)
        .where(USERS.ID.eq(id))
        .execute();
  }

  /**
   * メールアドレスを変えて、確認済みにする（メールアドレスの変更の確認。新しいアドレスのリンクを開いたので、確認も済んでいる）。
   *
   * @throws org.springframework.dao.DuplicateKeyException ほかの人がそのアドレスを使っている（users.email の一意制約）
   */
  public void changeEmail(long id, String email, OffsetDateTime now) {
    dsl.update(USERS)
        .set(USERS.EMAIL, email)
        .set(USERS.EMAIL_VERIFIED_AT, now)
        .set(USERS.UPDATED_AT, now)
        .where(USERS.ID.eq(id))
        .execute();
  }

  /**
   * ユーザーの行を消す（退会）。関係する行は、外部キーの ON DELETE CASCADE ですべて消える（ほかの人の返信の返信先だけは SET NULL）。
   *
   * <p>先に記録を消す。記録の種目は自分専用の種目を NO ACTION（使われている種目は消せない）で参照していて、ユーザーの行から連鎖で消すと、記録の種目（ユーザー → 記録 →
   * 記録の種目の2段）より先に種目が消えて、外部キーの確認で止まるため。目標（ユーザーの直下）は種目より先に消えるので、連鎖のままでよい（自分専用の種目を使う目標を作った結合テストで確かめている）
   */
  public void delete(long id) {
    dsl.deleteFrom(WORKOUTS).where(WORKOUTS.USER_ID.eq(id)).execute();
    dsl.deleteFrom(USERS).where(USERS.ID.eq(id)).execute();
  }

  /** メールアドレスを確認済みにする。すでに確認済みなら、最初に確認した日時のままにする */
  public void markEmailVerified(long id, OffsetDateTime now) {
    dsl.update(USERS)
        .set(USERS.EMAIL_VERIFIED_AT, now)
        .where(USERS.ID.eq(id))
        .and(USERS.EMAIL_VERIFIED_AT.isNull())
        .execute();
  }
}
