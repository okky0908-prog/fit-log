package com.okimoto.fitlog.search.repository;

import static com.okimoto.fitlog.jooq.Tables.HASHTAGS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUTS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_HASHTAGS;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.select;

import java.time.OffsetDateTime;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.springframework.stereotype.Repository;

/** ハッシュタグ（hashtags・workout_hashtags）の読み書き（docs/database.md） */
@Repository
public class HashtagRepository {

  private final DSLContext dsl;

  public HashtagRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * 記録のハッシュタグを入れ直す（作成・編集のとき）。ハッシュタグの行は、なければ作る（同時に同じ名前が来ても重ならない）。
   *
   * @param names 正規化した名前（重ねず、10個まで。{@code HashtagRules.extract} の結果）
   */
  public void replace(long workoutId, List<String> names, OffsetDateTime now) {
    dsl.deleteFrom(WORKOUT_HASHTAGS).where(WORKOUT_HASHTAGS.WORKOUT_ID.eq(workoutId)).execute();
    if (names.isEmpty()) {
      return;
    }
    var insert = dsl.insertInto(HASHTAGS, HASHTAGS.NAME, HASHTAGS.CREATED_AT);
    for (String name : names) {
      insert = insert.values(name, now);
    }
    insert.onConflictDoNothing().execute();
    dsl.insertInto(WORKOUT_HASHTAGS, WORKOUT_HASHTAGS.WORKOUT_ID, WORKOUT_HASHTAGS.HASHTAG_ID)
        .select(
            select(org.jooq.impl.DSL.inline(workoutId), HASHTAGS.ID)
                .from(HASHTAGS)
                .where(HASHTAGS.NAME.in(names)))
        .execute();
  }

  /**
   * 自分がよく使うハッシュタグ（A-55）。自分の直近 recent 件の記録（投稿日時の新しい順）で使ったものを、使った回数の多い順（同じなら最近使った順）に limit 個まで。
   *
   * @return 正規化した名前
   */
  public List<String> mostUsed(long userId, int recent, int limit) {
    Table<?> latest =
        select(WORKOUTS.ID, WORKOUTS.CREATED_AT)
            .from(WORKOUTS)
            .where(WORKOUTS.USER_ID.eq(userId))
            .orderBy(WORKOUTS.CREATED_AT.desc(), WORKOUTS.ID.desc())
            .limit(recent)
            .asTable("latest");
    Field<Long> latestId = latest.field(WORKOUTS.ID);
    Field<OffsetDateTime> latestAt = latest.field(WORKOUTS.CREATED_AT);
    Field<Integer> uses = count();
    Field<OffsetDateTime> lastUsed = max(latestAt);
    return dsl.select(HASHTAGS.NAME)
        .from(latest)
        .join(WORKOUT_HASHTAGS)
        .on(WORKOUT_HASHTAGS.WORKOUT_ID.eq(latestId))
        .join(HASHTAGS)
        .on(HASHTAGS.ID.eq(WORKOUT_HASHTAGS.HASHTAG_ID))
        .groupBy(HASHTAGS.ID, HASHTAGS.NAME)
        .orderBy(uses.desc(), lastUsed.desc(), HASHTAGS.ID.desc())
        .limit(limit)
        .fetch(HASHTAGS.NAME);
  }
}
