package com.okimoto.fitlog.stats.repository;

import static com.okimoto.fitlog.jooq.Tables.BODY_RECORDS;
import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.RUNNING_METS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUTS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_SETS;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.lateral;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.trueCondition;
import static org.jooq.impl.DSL.when;

import com.okimoto.fitlog.stats.calc.CalorieRules.WorkoutEnergy;
import com.okimoto.fitlog.stats.calc.StatsRules.Period;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record7;
import org.jooq.SelectHavingStep;
import org.jooq.impl.SQLDataType;
import org.springframework.stereotype.Repository;

/**
 * 消費カロリーの計算のもとになる値を、記録ごとに1回の SQL でまとめる（docs/database.md「消費カロリー」）。kcal にする計算は {@link
 * com.okimoto.fitlog.stats.calc.CalorieRules}。
 *
 * <ul>
 *   <li>体重：実施日以前で一番近い日の記録（LATERAL で記録ごとに1件）
 *   <li>有酸素：時間・距離のセットごとの METs × 秒の合計。ランニングの種目で距離があれば、速さ（km/時）で running_mets を引く
 *   <li>筋トレ：重量 × 回数・回数のみのセットごとの種目の METs の合計とセット数（セット数で重みづけた平均にする）
 * </ul>
 */
@Repository
public class CalorieRepository {

  private static final String TIME_DISTANCE = "time_distance";

  private final DSLContext dsl;

  public CalorieRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /** 自分の記録1件の値。他人の記録・ない記録は空 */
  public Optional<WorkoutEnergy> find(long me, long workoutId) {
    return query(WORKOUTS.USER_ID.eq(me).and(WORKOUTS.ID.eq(workoutId)))
        .fetchOptional(r -> energy(r));
  }

  /** 期間の自分の記録の値（記録ごとに1件。記録の数によらず SQL は1回） */
  public List<WorkoutEnergy> findAll(long me, Period period) {
    return query(
            WORKOUTS.USER_ID.eq(me).and(WORKOUTS.PERFORMED_ON.between(period.from(), period.to())))
        .fetch(r -> energy(r));
  }

  private SelectHavingStep<
          Record7<Integer, BigDecimal, LocalDate, BigDecimal, Integer, BigDecimal, Integer>>
      query(Condition condition) {
    var weight =
        lateral(
                select(BODY_RECORDS.WEIGHT_KG, BODY_RECORDS.RECORDED_ON)
                    .from(BODY_RECORDS)
                    .where(BODY_RECORDS.USER_ID.eq(WORKOUTS.USER_ID))
                    .and(BODY_RECORDS.RECORDED_ON.le(WORKOUTS.PERFORMED_ON))
                    .orderBy(BODY_RECORDS.RECORDED_ON.desc())
                    .limit(1))
            .as("weight");
    Field<BigDecimal> weightKg = weight.field(BODY_RECORDS.WEIGHT_KG);
    Field<LocalDate> recordedOn = weight.field(BODY_RECORDS.RECORDED_ON);

    Condition aerobic = EXERCISES.RECORD_TYPE.eq(TIME_DISTANCE);
    // 速さ（km/時）＝ 距離 ÷ （秒 ÷ 3600）。秒は 1 以上なので 0 で割らない
    Field<BigDecimal> speed =
        WORKOUT_SETS.DISTANCE_KM.div(
            WORKOUT_SETS.DURATION_SEC.cast(SQLDataType.NUMERIC).div(inline(new BigDecimal(3600))));
    Field<BigDecimal> runningMets =
        field(
            select(RUNNING_METS.METS)
                .from(RUNNING_METS)
                .where(RUNNING_METS.MIN_SPEED_KMH.le(speed))
                .orderBy(RUNNING_METS.MIN_SPEED_KMH.desc())
                .limit(1));
    Field<BigDecimal> aerobicMets =
        when(EXERCISES.IS_RUNNING.isTrue().and(WORKOUT_SETS.DISTANCE_KM.isNotNull()), runningMets)
            .otherwise(EXERCISES.METS);
    Field<BigDecimal> aerobicMetsSeconds =
        coalesce(
            sum(when(aerobic, aerobicMets.mul(WORKOUT_SETS.DURATION_SEC))),
            inline(BigDecimal.ZERO));
    Field<Integer> aerobicSeconds =
        coalesce(sum(when(aerobic, WORKOUT_SETS.DURATION_SEC)), inline(BigDecimal.ZERO))
            .cast(SQLDataType.INTEGER);
    Field<BigDecimal> strengthMetsSum =
        coalesce(sum(when(aerobic.not(), EXERCISES.METS)), inline(BigDecimal.ZERO));
    Field<Integer> strengthSetCount = count(when(aerobic.not(), inline(1)));

    Field<Integer> durationMin = WORKOUTS.DURATION_MIN.cast(SQLDataType.INTEGER);
    return dsl.select(
            durationMin,
            weightKg,
            recordedOn,
            aerobicMetsSeconds,
            aerobicSeconds,
            strengthMetsSum,
            strengthSetCount)
        .from(WORKOUTS)
        .join(WORKOUT_EXERCISES)
        .on(WORKOUT_EXERCISES.WORKOUT_ID.eq(WORKOUTS.ID))
        .join(EXERCISES)
        .on(EXERCISES.ID.eq(WORKOUT_EXERCISES.EXERCISE_ID))
        .join(WORKOUT_SETS)
        .on(WORKOUT_SETS.WORKOUT_EXERCISE_ID.eq(WORKOUT_EXERCISES.ID))
        .leftJoin(weight)
        .on(trueCondition())
        .where(condition)
        .groupBy(WORKOUTS.ID, WORKOUTS.DURATION_MIN, weightKg, recordedOn);
  }

  private static WorkoutEnergy energy(
      Record7<Integer, BigDecimal, LocalDate, BigDecimal, Integer, BigDecimal, Integer> r) {
    return new WorkoutEnergy(
        r.value1(), r.value2(), r.value3(), r.value4(), r.value5(), r.value6(), r.value7());
  }
}
