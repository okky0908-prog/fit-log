package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.GOAL_CHEERS;

import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** 目標への応援（goal_cheers）の読み書き（F-107） */
@Repository
public class GoalCheerRepository {

  private final DSLContext dsl;

  public GoalCheerRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * 応援する。すでに応援していれば何もしない（同時に2回来ても1件。一意制約と ON CONFLICT DO NOTHING）。
   *
   * @return 新しく応援したか
   */
  public boolean insertIfAbsent(long goalId, long userId, OffsetDateTime now) {
    return dsl.insertInto(GOAL_CHEERS)
            .set(GOAL_CHEERS.GOAL_ID, goalId)
            .set(GOAL_CHEERS.USER_ID, userId)
            .set(GOAL_CHEERS.CREATED_AT, now)
            .onConflictDoNothing()
            .execute()
        == 1;
  }

  /**
   * 応援を取り消す。
   *
   * @return 応援していたものを消したか
   */
  public boolean delete(long goalId, long userId) {
    return dsl.deleteFrom(GOAL_CHEERS)
            .where(GOAL_CHEERS.GOAL_ID.eq(goalId))
            .and(GOAL_CHEERS.USER_ID.eq(userId))
            .execute()
        == 1;
  }

  /** まだ応援しているか。通知を作る直前に確かめ、行をロック（FOR SHARE）して、通知を作り終えるまで取り消しを待たせる */
  public boolean lockExists(long goalId, long userId) {
    return dsl.selectOne()
        .from(GOAL_CHEERS)
        .where(GOAL_CHEERS.GOAL_ID.eq(goalId))
        .and(GOAL_CHEERS.USER_ID.eq(userId))
        .forShare()
        .fetchOptional()
        .isPresent();
  }

  /** その目標の応援の数 */
  public int count(long goalId) {
    return dsl.fetchCount(GOAL_CHEERS, GOAL_CHEERS.GOAL_ID.eq(goalId));
  }
}
