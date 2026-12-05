package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.BODY_RECORDS;
import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_ACHIEVEMENTS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_CHEERS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUTS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_SETS;
import static org.jooq.impl.DSL.countDistinct;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectCount;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.when;

import com.okimoto.fitlog.goal.calc.GoalMeasures;
import com.okimoto.fitlog.goal.calc.GoalProgressRules;
import com.okimoto.fitlog.jooq.tables.Goals;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record11;
import org.jooq.Record14;
import org.jooq.Records;
import org.jooq.SelectOnConditionStep;
import org.jooq.SortField;
import org.jooq.impl.SQLDataType;
import org.springframework.stereotype.Repository;

/**
 * 目標（docs/database.md「goals」、F-100〜F-106）。本人の目標と、他人の公開した目標（{@link #findPublic}）を扱う。応援は {@link
 * GoalCheerRepository}
 */
@Repository
public class GoalRepository {

  /** 応援の数 */
  private static final Field<Integer> CHEER_COUNT =
      field(selectCount().from(GOAL_CHEERS).where(GOAL_CHEERS.GOAL_ID.eq(GOALS.ID)))
          .as("cheer_count");

  /** 達成率のもとになる値を求める目標（相関サブクエリの外側） */
  private static final Goals G = GOALS.as("g");

  /** 公開した目標の一覧に付ける、達成済みの目標の数の上限 */
  private static final int MAX_PUBLIC_ACHIEVED = 10;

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
    return selectRows()
        .where(GOALS.ID.eq(id))
        .and(GOALS.USER_ID.eq(userId))
        .fetchOptional(GoalRepository::toRow);
  }

  private SelectOnConditionStep<
          Record14<
              Long,
              String,
              String,
              String,
              String,
              BigDecimal,
              Long,
              String,
              String,
              LocalDate,
              LocalDate,
              LocalDate,
              String,
              Integer>>
      selectRows() {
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
        .on(EXERCISES.ID.eq(GOALS.EXERCISE_ID));
  }

  private static GoalRow toRow(
      Record14<
              Long,
              String,
              String,
              String,
              String,
              BigDecimal,
              Long,
              String,
              String,
              LocalDate,
              LocalDate,
              LocalDate,
              String,
              Integer>
          r) {
    return new GoalRow(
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
        r.value14());
  }

  /** 本人の目標をすべて（作った順）。一覧（A-110）で使う。進行中・達成済みへの振り分けと並びは呼ぶ側で行う */
  public List<GoalRow> findAllOwn(long userId) {
    return selectRows()
        .where(GOALS.USER_ID.eq(userId))
        .orderBy(GOALS.ID)
        .fetch(GoalRepository::toRow);
  }

  /**
   * 達成率のもとになる値（目標の作った順）。目標の数によらず1回の SQL で求める（目標ごとの相関サブクエリ。種類で使わない値は求めない）。
   *
   * @param goalId この目標だけ。null なら本人のすべての目標
   * @param today 今日（日本時間）。くり返しの目標の今の週（月）を決める
   */
  public List<GoalMeasures> measures(long userId, Long goalId, LocalDate today) {
    Field<LocalDate> periodFrom =
        when(G.PERIOD.eq("week"), inline(GoalProgressRules.periodStart("week", today)))
            .otherwise(inline(GoalProgressRules.periodStart("month", today)));
    Field<LocalDate> periodTo =
        when(G.PERIOD.eq("week"), inline(GoalProgressRules.periodEnd("week", today)))
            .otherwise(inline(GoalProgressRules.periodEnd("month", today)));
    Condition inPeriod =
        WORKOUTS.USER_ID.eq(G.USER_ID).and(WORKOUTS.PERFORMED_ON.between(periodFrom, periodTo));
    // 量の目標の絞り込み（種目か部位。なければ絞らない）
    Condition target =
        G.EXERCISE_ID
            .isNull()
            .or(WORKOUT_EXERCISES.EXERCISE_ID.eq(G.EXERCISE_ID))
            .and(G.BODY_PART.isNull().or(EXERCISES.BODY_PART.eq(G.BODY_PART)));

    Field<Integer> trainingDays =
        when(
            G.GOAL_TYPE.eq("frequency"),
            field(select(countDistinct(WORKOUTS.PERFORMED_ON)).from(WORKOUTS).where(inPeriod)));
    Field<BigDecimal> volumeKg =
        when(
            G.GOAL_TYPE.eq("volume").and(G.METRIC.eq("volume")),
            field(
                select(sum(WORKOUT_SETS.WEIGHT_KG.mul(WORKOUT_SETS.REPS)))
                    .from(sets())
                    .where(inPeriod)
                    .and(target)));
    Field<Integer> durationSec =
        when(
            G.GOAL_TYPE.eq("volume").and(G.METRIC.eq("duration")),
            field(
                select(sum(WORKOUT_SETS.DURATION_SEC).cast(SQLDataType.INTEGER))
                    .from(sets())
                    .where(inPeriod)
                    .and(target)));
    Field<BigDecimal> distanceKm =
        when(
            G.GOAL_TYPE.eq("volume").and(G.METRIC.eq("distance")),
            field(select(sum(WORKOUT_SETS.DISTANCE_KM)).from(sets()).where(inPeriod).and(target)));
    // 重量：全期間の自己ベスト（1回以上のセットの最大重量）
    Field<BigDecimal> personalBest =
        when(
            G.GOAL_TYPE.eq("weight"),
            field(
                select(max(WORKOUT_SETS.WEIGHT_KG))
                    .from(sets())
                    .where(WORKOUTS.USER_ID.eq(G.USER_ID))
                    .and(WORKOUT_EXERCISES.EXERCISE_ID.eq(G.EXERCISE_ID))
                    .and(WORKOUT_SETS.REPS.ge(1))));
    // 体重：開始時は、作った日以前で一番近い記録（なければ作った日より後で一番近い記録）。今は一番新しい記録
    SortField<?>[] nearestStart = {
      BODY_RECORDS.RECORDED_ON.gt(G.STARTED_ON).asc(),
      field("abs({0} - {1})", Integer.class, BODY_RECORDS.RECORDED_ON, G.STARTED_ON).asc()
    };
    Condition isBody = G.GOAL_TYPE.eq("body_weight");
    Field<BigDecimal> startWeight =
        when(
            isBody,
            field(
                select(BODY_RECORDS.WEIGHT_KG)
                    .from(BODY_RECORDS)
                    .where(BODY_RECORDS.USER_ID.eq(G.USER_ID))
                    .orderBy(nearestStart)
                    .limit(1)));
    Field<LocalDate> startRecordedOn =
        when(
            isBody,
            field(
                select(BODY_RECORDS.RECORDED_ON)
                    .from(BODY_RECORDS)
                    .where(BODY_RECORDS.USER_ID.eq(G.USER_ID))
                    .orderBy(nearestStart)
                    .limit(1)));
    Field<BigDecimal> currentWeight =
        when(
            isBody,
            field(
                select(BODY_RECORDS.WEIGHT_KG)
                    .from(BODY_RECORDS)
                    .where(BODY_RECORDS.USER_ID.eq(G.USER_ID))
                    .orderBy(BODY_RECORDS.RECORDED_ON.desc())
                    .limit(1)));
    Field<Integer> achievedPeriods =
        field(selectCount().from(GOAL_ACHIEVEMENTS).where(GOAL_ACHIEVEMENTS.GOAL_ID.eq(G.ID)));
    Field<LocalDate> lastAchievedOn =
        field(
            select(max(GOAL_ACHIEVEMENTS.ACHIEVED_ON))
                .from(GOAL_ACHIEVEMENTS)
                .where(GOAL_ACHIEVEMENTS.GOAL_ID.eq(G.ID)));

    return dsl.select(
            G.ID,
            trainingDays,
            volumeKg,
            durationSec,
            distanceKm,
            personalBest,
            startWeight,
            startRecordedOn,
            currentWeight,
            achievedPeriods,
            lastAchievedOn)
        .from(G)
        .where(G.USER_ID.eq(userId))
        .and(goalId == null ? noCondition() : G.ID.eq(goalId))
        .orderBy(G.ID)
        .fetch(Records.mapping(GoalMeasures::new));
  }

  /** 記録・種目・セットをつないだもの（量・重量の合計に使う） */
  private static org.jooq.Table<?> sets() {
    return WORKOUTS
        .join(WORKOUT_EXERCISES)
        .on(WORKOUT_EXERCISES.WORKOUT_ID.eq(WORKOUTS.ID))
        .join(EXERCISES)
        .on(EXERCISES.ID.eq(WORKOUT_EXERCISES.EXERCISE_ID))
        .join(WORKOUT_SETS)
        .on(WORKOUT_SETS.WORKOUT_EXERCISE_ID.eq(WORKOUT_EXERCISES.ID));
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

  /**
   * 重量・体重の目標の達成日を入れる。未達成で、期限切れでない（期限なし・期限が今日以降）目標だけ。入れたら true（このときだけ通知を作る。同時に判定しても1回だけ）
   *
   * @param today 今日（日本時間）。達成日になる
   */
  public boolean markAchieved(long goalId, LocalDate today) {
    return dsl.update(GOALS)
            .set(GOALS.ACHIEVED_ON, today)
            .where(GOALS.ID.eq(goalId))
            .and(GOALS.GOAL_TYPE.in("weight", "body_weight"))
            .and(GOALS.ACHIEVED_ON.isNull())
            .and(GOALS.DEADLINE.isNull().or(GOALS.DEADLINE.ge(today)))
            .execute()
        == 1;
  }

  /**
   * くり返しの目標の、その期間の達成の行を作る。すでにあれば作らない（ON CONFLICT DO NOTHING）。作れたら行の ID（このときだけ通知を作る）
   *
   * @param periodStart 期間の初日
   * @param achievedOn 達成した日（判定した日。日本時間）
   */
  public Optional<Long> insertAchievement(
      long goalId, LocalDate periodStart, LocalDate achievedOn, OffsetDateTime now) {
    return dsl.insertInto(GOAL_ACHIEVEMENTS)
        .set(GOAL_ACHIEVEMENTS.GOAL_ID, goalId)
        .set(GOAL_ACHIEVEMENTS.PERIOD_START, periodStart)
        .set(GOAL_ACHIEVEMENTS.ACHIEVED_ON, achievedOn)
        .set(GOAL_ACHIEVEMENTS.CREATED_AT, now)
        .onConflictDoNothing()
        .returning(GOAL_ACHIEVEMENTS.ID)
        .fetchOptional()
        .map(record -> record.getId());
  }

  /** くり返しの目標の達成の履歴（期間の新しい順。A-115） */
  public List<GoalAchievement> achievements(long goalId) {
    return dsl.select(GOAL_ACHIEVEMENTS.PERIOD_START, GOAL_ACHIEVEMENTS.ACHIEVED_ON)
        .from(GOAL_ACHIEVEMENTS)
        .where(GOAL_ACHIEVEMENTS.GOAL_ID.eq(goalId))
        .orderBy(GOAL_ACHIEVEMENTS.PERIOD_START.desc())
        .fetch(Records.mapping(GoalAchievement::new));
  }

  /** 見てよい目標の持ち主。目標の行をロック（FOR SHARE）して、応援を入れ終えるまで削除を待たせる。見てはいけない目標・ない目標は空 */
  public Optional<Long> lockVisibleOwner(long goalId, long me) {
    return dsl.select(GOALS.USER_ID)
        .from(GOALS)
        .join(USERS)
        .on(USERS.ID.eq(GOALS.USER_ID))
        .where(GOALS.ID.eq(goalId))
        .and(GoalVisibility.visibleTo(me))
        .forShare()
        .of(GOALS)
        .fetchOptional(GOALS.USER_ID);
  }

  /**
   * そのユーザーの、見てよい目標（A-84）。達成済み以外を作った日の新しい順に、そのあと達成済みを達成日の新しい順に最大10件
   *
   * @param me 見ている人（応援したかと、見てよいかを決める）
   */
  public List<PublicGoalRow> findPublic(long ownerId, long me) {
    List<PublicGoalRow> goals =
        new ArrayList<>(
            selectPublic(me)
                .where(GOALS.USER_ID.eq(ownerId))
                .and(GoalVisibility.visibleTo(me))
                .and(GOALS.ACHIEVED_ON.isNull())
                .orderBy(GOALS.CREATED_AT.desc(), GOALS.ID.desc())
                .fetch(Records.mapping(PublicGoalRow::new)));
    goals.addAll(
        selectPublic(me)
            .where(GOALS.USER_ID.eq(ownerId))
            .and(GoalVisibility.visibleTo(me))
            .and(GOALS.ACHIEVED_ON.isNotNull())
            .orderBy(GOALS.ACHIEVED_ON.desc(), GOALS.ID.desc())
            .limit(MAX_PUBLIC_ACHIEVED)
            .fetch(Records.mapping(PublicGoalRow::new)));
    return goals;
  }

  private SelectOnConditionStep<
          Record11<
              Long,
              String,
              String,
              String,
              String,
              BigDecimal,
              LocalDate,
              LocalDate,
              LocalDate,
              Integer,
              Boolean>>
      selectPublic(long me) {
    return dsl.select(
            GOALS.ID,
            GOALS.GOAL_TYPE,
            GOALS.NAME,
            GOALS.PERIOD,
            GOALS.METRIC,
            GOALS.TARGET_VALUE,
            GOALS.STARTED_ON,
            GOALS.DEADLINE,
            GOALS.ACHIEVED_ON,
            CHEER_COUNT,
            field(
                exists(
                    selectOne()
                        .from(GOAL_CHEERS)
                        .where(GOAL_CHEERS.GOAL_ID.eq(GOALS.ID))
                        .and(GOAL_CHEERS.USER_ID.eq(me)))))
        .from(GOALS)
        .join(USERS)
        .on(USERS.ID.eq(GOALS.USER_ID));
  }

  /** 本人の目標を消す（応援・達成の記録・通知は CASCADE で消える）。消したら true */
  public boolean delete(long id, long userId) {
    return dsl.deleteFrom(GOALS).where(GOALS.ID.eq(id)).and(GOALS.USER_ID.eq(userId)).execute() > 0;
  }

  /**
   * 毎週の頻度の目標のうち、最初に作ったもの（ホームの「今週のひとこと」。A-97）。
   *
   * @return 目標・名前・目標の日数。なければ空
   */
  public Optional<WeeklyFrequencyGoal> findFirstWeeklyFrequency(long userId) {
    return dsl.select(GOALS.ID, GOALS.NAME, GOALS.TARGET_VALUE)
        .from(GOALS)
        .where(GOALS.USER_ID.eq(userId))
        .and(GOALS.GOAL_TYPE.eq("frequency"))
        .and(GOALS.PERIOD.eq("week"))
        .orderBy(GOALS.CREATED_AT, GOALS.ID)
        .limit(1)
        .fetchOptional(Records.mapping(WeeklyFrequencyGoal::new));
  }

  /** 毎週の頻度の目標（A-97）。targetValue は日数 */
  public record WeeklyFrequencyGoal(long id, String name, BigDecimal targetValue) {}

  /** 達成済み以外の目標の数（10件の上限。数える前に users の行をロックしておく）。くり返しの目標は達成済みにならないので、ずっと数に入る */
  public int countActive(long userId) {
    return dsl.fetchCount(GOALS, GOALS.USER_ID.eq(userId).and(GOALS.ACHIEVED_ON.isNull()));
  }
}
