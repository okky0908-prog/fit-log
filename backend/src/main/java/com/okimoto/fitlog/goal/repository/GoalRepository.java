package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_CHEERS;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.selectCount;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.springframework.stereotype.Repository;

/** 目標（docs/database.md「goals」、F-100〜F-102）。本人の目標だけを扱う（公開した目標・応援は段階 3 の 4-1 で足す） */
@Repository
public class GoalRepository {

  /** 応援の数 */
  private static final Field<Integer> CHEER_COUNT =
      field(selectCount().from(GOAL_CHEERS).where(GOAL_CHEERS.GOAL_ID.eq(GOALS.ID)))
          .as("cheer_count");

  private final DSLContext dsl;

  public GoalRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * 目標を作り、ID を返す。
   *
   * @param startedOn 目標を作った日（日本時間）
   */
  public long insert(
      long userId, String goalType, GoalValues values, LocalDate startedOn, OffsetDateTime now) {
    return dsl.insertInto(GOALS)
        .set(GOALS.USER_ID, userId)
        .set(GOALS.GOAL_TYPE, goalType)
        .set(GOALS.NAME, values.name())
        .set(GOALS.PERIOD, values.period())
        .set(GOALS.METRIC, values.metric())
        .set(GOALS.TARGET_VALUE, values.targetValue())
        .set(GOALS.EXERCISE_ID, values.exerciseId())
        .set(GOALS.BODY_PART, values.bodyPart())
        .set(GOALS.STARTED_ON, startedOn)
        .set(GOALS.DEADLINE, values.deadline())
        .set(GOALS.VISIBILITY, values.visibility())
        .set(GOALS.CREATED_AT, now)
        .set(GOALS.UPDATED_AT, now)
        .returning(GOALS.ID)
        .fetchSingle()
        .getId();
  }

  /** 本人の目標1件（種目の名前と応援の数つき）。他人の目標・ない目標は空 */
  public Optional<GoalRow> findOwn(long id, long userId) {
    return dsl.select(
            GOALS.ID,
            GOALS.GOAL_TYPE,
            GOALS.NAME,
            GOALS.PERIOD,
            GOALS.METRIC,
            GOALS.TARGET_VALUE,
            GOALS.EXERCISE_ID,
            EXERCISES.NAME,
            GOALS.BODY_PART,
            GOALS.STARTED_ON,
            GOALS.DEADLINE,
            GOALS.ACHIEVED_ON,
            GOALS.VISIBILITY,
            CHEER_COUNT)
        .from(GOALS)
        .leftJoin(EXERCISES)
        .on(EXERCISES.ID.eq(GOALS.EXERCISE_ID))
        .where(GOALS.ID.eq(id))
        .and(GOALS.USER_ID.eq(userId))
        .fetchOptional(r ->
            new GoalRow(
                r.value1(),
                r.value2(),
                r.value3(),
                r.value4(),
                r.value5(),
                r.value6(),
                r.value7(),
                r.value8(),
                r.value9(),
                r.value10(),
                r.value11(),
                r.value12(),
                r.value13(),
                r.value14()));
  }

  /** 本人の目標の値を変える（種類・作った日・達成日は変えない）。変えたら true、他人の目標・ない目標なら false */
  public boolean update(long id, long userId, GoalValues values, OffsetDateTime now) {
    return dsl.update(GOALS)
            .set(GOALS.NAME, values.name())
            .set(GOALS.PERIOD, values.period())
            .set(GOALS.METRIC, values.metric())
            .set(GOALS.TARGET_VALUE, values.targetValue())
            .set(GOALS.EXERCISE_ID, values.exerciseId())
            .set(GOALS.BODY_PART, values.bodyPart())
            .set(GOALS.DEADLINE, values.deadline())
            .set(GOALS.VISIBILITY, values.visibility())
            .set(GOALS.UPDATED_AT, now)
            .where(GOALS.ID.eq(id))
            .and(GOALS.USER_ID.eq(userId))
            .execute()
        > 0;
  }

  /** 本人の目標を消す（応援・達成の記録・通知は CASCADE で消える）。消したら true */
  public boolean delete(long id, long userId) {
    return dsl.deleteFrom(GOALS).where(GOALS.ID.eq(id)).and(GOALS.USER_ID.eq(userId)).execute() > 0;
  }

  /** 達成済み以外の目標の数（10件の上限。数える前に users の行をロックしておく）。くり返しの目標は達成済みにならないので、ずっと数に入る */
  public int countActive(long userId) {
    return dsl.fetchCount(GOALS, GOALS.USER_ID.eq(userId).and(GOALS.ACHIEVED_ON.isNull()));
  }
}
