package com.okimoto.fitlog.workout.repository;

import static com.okimoto.fitlog.jooq.Tables.WORKOUT_EXERCISES;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.select;

import com.okimoto.fitlog.jooq.tables.WorkoutExercises;
import com.okimoto.fitlog.workout.calc.PersonalBest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.Table;
import org.springframework.stereotype.Repository;

/**
 * 自己ベスト更新の印（F-85、docs/database.md「自己ベストと『自己ベスト更新』の印」）。
 *
 * <p>表示する記録（1ページ分）について、1回の SQL で求める。公開範囲に関係なく、その人のすべての記録と比べる（印から非公開の記録の値は分からない）。 呼ぶ側は、見てよい記録の ID
 * だけを渡す。
 *
 * <p>記録の種目の行が持つ写し（記録の持ち主・実施日・投稿日時）と、その種目の最大重量（回数が1回以上のセット。{@link WorkoutRepository}
 * が保存のときに入れる）で求める。索引 ix_workout_exercises_personal_best (user_id, exercise_id, performed_on,
 * created_at, workout_id) INCLUDE (max_weight_kg) だけを読めば、前の記録までの最大重量が分かる（記録・セットの表をたどらない。#242）
 */
@Repository
public class PersonalBestRepository {

  /** 表示する記録の種目 */
  private static final WorkoutExercises WE = WORKOUT_EXERCISES.as("we");

  /** 比べる前の記録の種目 */
  private static final WorkoutExercises PWE = WORKOUT_EXERCISES.as("pwe");

  private final DSLContext dsl;

  public PersonalBestRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * 記録のうち、自己ベストを更新した種目。種目ごとの最大重量（回数が1回以上のセット）が、それより前（実施日・投稿日時・ID の順）の、同じ人の同じ種目の最大重量を超えたもの。
   * その種目を初めて記録したもの（前の記録がない）は入らない。同じ記録に同じ種目が2回あれば、まとめて1件にする。
   *
   * @param workoutIds 表示する記録
   */
  public List<PersonalBest> findUpdated(Collection<Long> workoutIds) {
    if (workoutIds.isEmpty()) {
      return List.of();
    }
    // 表示する記録の、種目ごとの最大重量（同じ記録に同じ種目が2回あれば、まとめて1件にする）
    Field<BigDecimal> maxWeight = max(WE.MAX_WEIGHT_KG).as("max_weight");
    Table<?> current =
        select(WE.WORKOUT_ID, WE.USER_ID, WE.PERFORMED_ON, WE.CREATED_AT, WE.EXERCISE_ID, maxWeight)
            .from(WE)
            .where(WE.WORKOUT_ID.in(workoutIds))
            .and(WE.MAX_WEIGHT_KG.isNotNull())
            .groupBy(WE.WORKOUT_ID, WE.USER_ID, WE.PERFORMED_ON, WE.CREATED_AT, WE.EXERCISE_ID)
            .asTable("t");
    Field<Long> workoutId = current.field(WE.WORKOUT_ID);
    Field<Long> userId = current.field(WE.USER_ID);
    Field<LocalDate> performedOn = current.field(WE.PERFORMED_ON);
    Field<OffsetDateTime> createdAt = current.field(WE.CREATED_AT);
    Field<Long> exerciseId = current.field(WE.EXERCISE_ID);
    Field<BigDecimal> currentMax = current.field(maxWeight);

    // 前の記録（実施日・投稿日時・ID の順）までの自己ベスト。前の記録がなければ NULL になり、下の比較で外れる
    Field<BigDecimal> previousBest =
        field(
            select(max(PWE.MAX_WEIGHT_KG))
                .from(PWE)
                .where(PWE.USER_ID.eq(userId))
                .and(PWE.EXERCISE_ID.eq(exerciseId))
                .and(PWE.MAX_WEIGHT_KG.isNotNull())
                .and(
                    row(PWE.PERFORMED_ON, PWE.CREATED_AT, PWE.WORKOUT_ID)
                        .lt(performedOn, createdAt, workoutId)));

    return dsl.select(workoutId, exerciseId, currentMax)
        .from(current)
        .where(currentMax.gt(previousBest))
        .fetch(Records.mapping(PersonalBest::new));
  }
}
