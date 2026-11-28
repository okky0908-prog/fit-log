package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_ACHIEVEMENTS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_CHEERS;
import static com.okimoto.fitlog.jooq.Tables.NOTIFICATIONS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.okimoto.fitlog.body.repository.BodyRecordRepository;
import com.okimoto.fitlog.body.repository.NewBodyRecord;
import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.exercise.repository.NewExercise;
import com.okimoto.fitlog.goal.calc.GoalMeasures;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.user.repository.NewUser;
import com.okimoto.fitlog.user.repository.UserRepository;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jooq.test.autoconfigure.JooqTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

/** 目標の SQL（docs/database.md「goals」）。テストごとに新しいユーザーを作り、ロールバックする */
@JooqTest
@Import({
  TestcontainersConfiguration.class,
  GoalRepository.class,
  ExerciseRepository.class,
  WorkoutRepository.class,
  BodyRecordRepository.class,
  UserRepository.class
})
@ActiveProfiles("test")
class GoalRepositoryTest {

  private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-28T10:00:00+09:00");
  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  @Autowired private GoalRepository repository;
  @Autowired private ExerciseRepository exerciseRepository;
  @Autowired private BodyRecordRepository bodyRecordRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private DSLContext dsl;
  @Autowired private WorkoutRepository workoutRepository;

  private WorkoutFixture workouts;

  private long me;
  private long sato;
  private long bench;

  @BeforeEach
  void setUp() {
    me = user("goal_me");
    sato = user("goal_sato");
    workouts = new WorkoutFixture(dsl, workoutRepository);
    bench =
        dsl.select(EXERCISES.ID)
            .from(EXERCISES)
            .where(EXERCISES.NAME.eq("ベンチプレス"))
            .and(EXERCISES.OWNER_ID.isNull())
            .fetchSingle()
            .value1();
  }

  @Nested
  class 作成と取得 {

    @Test
    void 作った目標を_種目の名前と応援の数つきで本人だけが取れる() {
      long id = repository.insert(me, "weight", weightGoal("ベンチ 100kg", "100.000"), TODAY, NOW);

      GoalRow row = repository.findOwn(id, me).orElseThrow();
      assertThat(row.goalType()).isEqualTo("weight");
      assertThat(row.name()).isEqualTo("ベンチ 100kg");
      assertThat(row.targetValue()).isEqualTo(new BigDecimal("100.000"));
      assertThat(row.exerciseId()).isEqualTo(bench);
      assertThat(row.exerciseName()).isEqualTo("ベンチプレス");
      assertThat(row.startedOn()).isEqualTo(TODAY);
      assertThat(row.deadline()).isEqualTo(TODAY.plusDays(30));
      assertThat(row.achievedOn()).isNull();
      assertThat(row.visibility()).isEqualTo("public");
      assertThat(row.cheerCount()).isZero();
      assertThat(repository.findOwn(id, sato)).isEmpty();
      assertThat(repository.findOwn(Long.MAX_VALUE, me)).isEmpty();
    }

    @Test
    void 応援の数を数える() {
      long id = repository.insert(me, "weight", weightGoal("ベンチ", "100"), TODAY, NOW);
      long suzuki = user("goal_suzuki");
      for (long user : new long[] {sato, suzuki}) {
        dsl.insertInto(GOAL_CHEERS)
            .set(GOAL_CHEERS.GOAL_ID, id)
            .set(GOAL_CHEERS.USER_ID, user)
            .set(GOAL_CHEERS.CREATED_AT, NOW)
            .execute();
      }

      assertThat(repository.findOwn(id, me).orElseThrow().cheerCount()).isEqualTo(2);
    }

    @Test
    void 体重の目標はDBでも公開にできない() {
      GoalValues publicBody =
          new GoalValues("体重", null, null, new BigDecimal("70"), null, null, null, "public");
      assertThatThrownBy(() -> repository.insert(me, "body_weight", publicBody, TODAY, NOW))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 種類に合わない列の値はDBでも入れられない() {
      GoalValues frequencyWithExercise =
          new GoalValues("週4日", "week", null, new BigDecimal("4"), bench, null, null, "private");
      assertThatThrownBy(
              () -> repository.insert(me, "frequency", frequencyWithExercise, TODAY, NOW))
          .isInstanceOf(DataIntegrityViolationException.class);
    }
  }

  @Nested
  class 編集 {

    @Test
    void 種類と作った日は変えずに_ほかの値と更新日時を変える() {
      long id = repository.insert(me, "weight", weightGoal("ベンチ", "100"), TODAY, NOW);
      GoalValues changed =
          new GoalValues(
              "ベンチ 110kg", null, null, new BigDecimal("110"), bench, null, null, "private");

      assertThat(repository.update(id, me, changed, NOW.plusHours(1))).isTrue();

      GoalRow row = repository.findOwn(id, me).orElseThrow();
      assertThat(row.name()).isEqualTo("ベンチ 110kg");
      assertThat(row.targetValue()).isEqualByComparingTo("110");
      assertThat(row.deadline()).isNull();
      assertThat(row.visibility()).isEqualTo("private");
      assertThat(row.startedOn()).isEqualTo(TODAY);
      var record = dsl.fetchSingle(GOALS, GOALS.ID.eq(id));
      assertThat(record.getUpdatedAt()).isAtSameInstantAs(NOW.plusHours(1));
      assertThat(record.getCreatedAt()).isAtSameInstantAs(NOW);
    }

    @Test
    void 他人の目標は変えない() {
      long id = repository.insert(me, "weight", weightGoal("ベンチ", "100"), TODAY, NOW);

      assertThat(repository.update(id, sato, weightGoal("乗っ取り", "1"), NOW)).isFalse();
      assertThat(repository.findOwn(id, me).orElseThrow().name()).isEqualTo("ベンチ");
    }
  }

  @Nested
  class 削除と数 {

    @Test
    void 本人の目標だけを消し_応援と達成の記録と通知も消える() {
      long id =
          repository.insert(
              me,
              "frequency",
              new GoalValues("週4日", "week", null, new BigDecimal("4"), null, null, null, "public"),
              TODAY,
              NOW);
      dsl.insertInto(GOAL_CHEERS)
          .set(GOAL_CHEERS.GOAL_ID, id)
          .set(GOAL_CHEERS.USER_ID, sato)
          .set(GOAL_CHEERS.CREATED_AT, NOW)
          .execute();
      long achievement =
          dsl.insertInto(GOAL_ACHIEVEMENTS)
              .set(GOAL_ACHIEVEMENTS.GOAL_ID, id)
              .set(GOAL_ACHIEVEMENTS.PERIOD_START, LocalDate.parse("2026-11-23"))
              .set(GOAL_ACHIEVEMENTS.ACHIEVED_ON, TODAY)
              .set(GOAL_ACHIEVEMENTS.CREATED_AT, NOW)
              .returning(GOAL_ACHIEVEMENTS.ID)
              .fetchSingle()
              .getId();
      dsl.insertInto(NOTIFICATIONS)
          .set(NOTIFICATIONS.RECIPIENT_ID, me)
          .set(NOTIFICATIONS.TYPE, "goal_achieved")
          .set(NOTIFICATIONS.GOAL_ID, id)
          .set(NOTIFICATIONS.GOAL_ACHIEVEMENT_ID, achievement)
          .set(NOTIFICATIONS.CREATED_AT, NOW)
          .execute();

      assertThat(repository.delete(id, sato)).isFalse();
      assertThat(repository.delete(id, me)).isTrue();

      assertThat(dsl.fetchCount(GOAL_CHEERS, GOAL_CHEERS.GOAL_ID.eq(id))).isZero();
      assertThat(dsl.fetchCount(GOAL_ACHIEVEMENTS, GOAL_ACHIEVEMENTS.GOAL_ID.eq(id))).isZero();
      assertThat(dsl.fetchCount(NOTIFICATIONS, NOTIFICATIONS.GOAL_ID.eq(id))).isZero();
    }

    @Test
    void 達成済み以外の目標を数える_他人の目標は数えない() {
      repository.insert(me, "weight", weightGoal("A", "100"), TODAY, NOW);
      long achieved = repository.insert(me, "weight", weightGoal("B", "100"), TODAY, NOW);
      dsl.update(GOALS).set(GOALS.ACHIEVED_ON, TODAY).where(GOALS.ID.eq(achieved)).execute();
      repository.insert(sato, "weight", weightGoal("C", "100"), TODAY, NOW);

      assertThat(repository.countActive(me)).isEqualTo(1);
    }

    @Test
    void 目標で使っている種目か() {
      // 用意された種目は、ほかのテストが残した目標でも使われるので、ここで作る自分専用の種目で確かめる
      long mine =
          exerciseRepository
              .insertCustom(
                  new NewExercise(
                      sato, "佐藤プレス", "佐藤プレス", "chest", "weight_reps", new BigDecimal("6.0"), NOW))
              .getId();
      assertThat(exerciseRepository.usedInGoals(mine)).isFalse();
      repository.insert(
          sato,
          "weight",
          new GoalValues("佐藤プレス", null, null, new BigDecimal("100"), mine, null, null, "public"),
          TODAY,
          NOW);
      assertThat(exerciseRepository.usedInGoals(mine)).isTrue();
    }

    @Test
    void 体重の記録があるか_他人の記録は見ない() {
      bodyRecordRepository.upsert(
          new NewBodyRecord(sato, TODAY, new BigDecimal("60.000"), null), NOW);
      assertThat(bodyRecordRepository.exists(me)).isFalse();
      bodyRecordRepository.upsert(
          new NewBodyRecord(me, TODAY, new BigDecimal("73.000"), null), NOW);
      assertThat(bodyRecordRepository.exists(me)).isTrue();
    }
  }

  /** 達成率のもとになる値。今日は 2026-11-28（土）：今週は 11/23〜29、今月は 11/1〜30 */
  @Nested
  class 達成率のもとになる値 {

    @Test
    void 頻度は今の週と月の_トレーニングした日の数() {
      long weekly = frequency("week");
      long monthly = frequency("month");
      // 同じ日の2件は1日。先週・他人の記録は数えない
      workouts.of(me).performedOn(day("2026-11-23")).save();
      workouts.of(me).performedOn(day("2026-11-23")).save();
      workouts.of(me).performedOn(day("2026-11-29")).save();
      workouts.of(me).performedOn(day("2026-11-22")).save();
      workouts.of(me).performedOn(day("2026-11-01")).save();
      workouts.of(me).performedOn(day("2026-10-31")).save();
      workouts.of(sato).performedOn(day("2026-11-24")).save();

      assertThat(measure(weekly).trainingDays()).isEqualTo(2);
      assertThat(measure(monthly).trainingDays()).isEqualTo(4);
    }

    @Test
    void 量は今の期間の合計を_種目や部位で絞って求める() {
      long all = volume("volume", null, null);
      long benchOnly = volume("volume", bench, null);
      long legs = volume("volume", null, "legs");
      long duration = volume("duration", null, null);
      long distance = volume("distance", null, null);
      workouts
          .of(me)
          .performedOn(day("2026-11-24"))
          .weightReps("ベンチプレス", 60, 10, 2)
          .weightReps("スクワット", 100, 5, 1)
          .timeDistance("ランニング", 1800, 5.0)
          .timeDistance("ランニング", 600, null)
          .save();
      // 先週と他人の記録は入らない
      workouts.of(me).performedOn(day("2026-11-22")).weightReps("ベンチプレス", 60, 10, 1).save();
      workouts.of(sato).performedOn(day("2026-11-24")).weightReps("ベンチプレス", 60, 10, 1).save();

      assertThat(measure(all).volumeKg()).isEqualByComparingTo("1700");
      assertThat(measure(benchOnly).volumeKg()).isEqualByComparingTo("1200");
      assertThat(measure(legs).volumeKg()).isEqualByComparingTo("500");
      assertThat(measure(duration).durationSec()).isEqualTo(2400);
      assertThat(measure(distance).distanceKm()).isEqualByComparingTo("5");
    }

    @Test
    void 量で記録がなければnull() {
      GoalMeasures m = measure(volume("distance", null, null));
      assertThat(m.distanceKm()).isNull();
      assertThat(m.volumeKg()).isNull();
    }

    @Test
    void 重量は全期間の自己ベスト_1回以上のセットだけ() {
      long id = repository.insert(me, "weight", weightGoal("ベンチ", "100"), TODAY, NOW);
      workouts.of(me).performedOn(day("2025-01-10")).weightReps("ベンチプレス", 90, 3, 1).save();
      workouts.of(me).performedOn(day("2026-11-24")).weightReps("ベンチプレス", 120, 0, 1).save();
      workouts.of(me).performedOn(day("2026-11-24")).weightReps("スクワット", 150, 1, 1).save();
      workouts.of(sato).performedOn(day("2026-11-24")).weightReps("ベンチプレス", 130, 1, 1).save();

      assertThat(measure(id).personalBestKg()).isEqualByComparingTo("90");
    }

    @Test
    void 体重は_作った日以前で一番近い記録が開始時_一番新しい記録が今() {
      long id = bodyGoal();
      body(me, "2026-11-20", "76.000");
      body(me, "2026-11-28", "75.000");
      body(me, "2026-11-29", "74.500");
      body(me, "2026-12-01", "74.000");
      body(sato, "2026-12-02", "60.000");

      GoalMeasures m = measure(id);
      assertThat(m.startWeightKg()).isEqualByComparingTo("75");
      assertThat(m.startRecordedOn()).isEqualTo(day("2026-11-28"));
      assertThat(m.currentWeightKg()).isEqualByComparingTo("74");
    }

    @Test
    void 体重は_作った日以前の記録がなければ後で一番近い記録が開始時() {
      long id = bodyGoal();
      body(me, "2026-12-05", "73.000");
      body(me, "2026-11-30", "74.000");

      GoalMeasures m = measure(id);
      assertThat(m.startWeightKg()).isEqualByComparingTo("74");
      assertThat(m.startRecordedOn()).isEqualTo(day("2026-11-30"));
      assertThat(m.currentWeightKg()).isEqualByComparingTo("73");
    }

    @Test
    void くり返しの目標の達成の数と_最後に達成した日() {
      long id = frequency("week");
      achieve(id, "2026-11-09", "2026-11-12");
      achieve(id, "2026-11-16", "2026-11-20");

      GoalMeasures m = measure(id);
      assertThat(m.achievedPeriods()).isEqualTo(2);
      assertThat(m.lastAchievedOn()).isEqualTo(day("2026-11-20"));
      assertThat(measure(frequency("month")).achievedPeriods()).isZero();
    }

    @Test
    void すべての目標の値を_1回で求める_他人の目標は入らない() {
      long a = frequency("week");
      long b = repository.insert(me, "weight", weightGoal("ベンチ", "100"), TODAY, NOW);
      repository.insert(sato, "weight", weightGoal("佐藤", "100"), TODAY, NOW);

      assertThat(repository.measures(me, null, TODAY))
          .extracting(GoalMeasures::goalId)
          .containsExactly(a, b);
      assertThat(repository.findAllOwn(me)).extracting(GoalRow::id).containsExactly(a, b);
    }
  }

  @Nested
  class 達成の保存 {

    @Test
    void 達成日は_未達成で期限切れでない重量と体重の目標にだけ1回入る() {
      long noDeadline = repository.insert(me, "weight", weightGoal("A", "100"), TODAY, NOW);
      long dueToday =
          repository.insert(
              me,
              "weight",
              new GoalValues("B", null, null, new BigDecimal("100"), bench, null, TODAY, "public"),
              TODAY,
              NOW);
      long expired =
          repository.insert(
              me,
              "weight",
              new GoalValues(
                  "C",
                  null,
                  null,
                  new BigDecimal("100"),
                  bench,
                  null,
                  TODAY.minusDays(1),
                  "public"),
              TODAY,
              NOW);
      long recurring = frequency("week");

      assertThat(repository.markAchieved(noDeadline, TODAY)).isTrue();
      assertThat(repository.markAchieved(noDeadline, TODAY.plusDays(1))).isFalse();
      assertThat(repository.markAchieved(dueToday, TODAY)).isTrue();
      assertThat(repository.markAchieved(expired, TODAY)).isFalse();
      assertThat(repository.markAchieved(recurring, TODAY)).isFalse();
      assertThat(repository.findOwn(noDeadline, me).orElseThrow().achievedOn()).isEqualTo(TODAY);
      assertThat(repository.findOwn(expired, me).orElseThrow().achievedOn()).isNull();
    }

    @Test
    void 期間の達成の行は1回だけ作れ_作れたときだけIDを返す() {
      long id = frequency("week");

      assertThat(repository.insertAchievement(id, day("2026-11-23"), TODAY, NOW)).isPresent();
      assertThat(repository.insertAchievement(id, day("2026-11-23"), TODAY.plusDays(1), NOW))
          .isEmpty();
      assertThat(repository.insertAchievement(id, day("2026-11-16"), TODAY, NOW)).isPresent();
    }

    @Test
    void 達成の履歴は期間の新しい順() {
      long id = frequency("week");
      achieve(id, "2026-11-09", "2026-11-12");
      achieve(id, "2026-11-23", "2026-11-28");
      achieve(id, "2026-11-16", "2026-11-28");

      assertThat(repository.achievements(id))
          .containsExactly(
              new GoalAchievement(day("2026-11-23"), day("2026-11-28")),
              new GoalAchievement(day("2026-11-16"), day("2026-11-28")),
              new GoalAchievement(day("2026-11-09"), day("2026-11-12")));
    }
  }

  private GoalMeasures measure(long id) {
    return repository.measures(me, id, TODAY).getFirst();
  }

  private long frequency(String period) {
    return repository.insert(
        me,
        "frequency",
        new GoalValues("頻度", period, null, new BigDecimal("4"), null, null, null, "private"),
        TODAY,
        NOW);
  }

  private long volume(String metric, Long exerciseId, String bodyPart) {
    return repository.insert(
        me,
        "volume",
        new GoalValues(
            "量", "week", metric, new BigDecimal("100"), exerciseId, bodyPart, null, "private"),
        TODAY,
        NOW);
  }

  private long bodyGoal() {
    return repository.insert(
        me,
        "body_weight",
        new GoalValues("体重", null, null, new BigDecimal("70"), null, null, null, "private"),
        TODAY,
        NOW);
  }

  private void body(long userId, String date, String kg) {
    bodyRecordRepository.upsert(
        new NewBodyRecord(userId, day(date), new BigDecimal(kg), null), NOW);
  }

  private void achieve(long goalId, String periodStart, String achievedOn) {
    dsl.insertInto(GOAL_ACHIEVEMENTS)
        .set(GOAL_ACHIEVEMENTS.GOAL_ID, goalId)
        .set(GOAL_ACHIEVEMENTS.PERIOD_START, day(periodStart))
        .set(GOAL_ACHIEVEMENTS.ACHIEVED_ON, day(achievedOn))
        .set(GOAL_ACHIEVEMENTS.CREATED_AT, NOW)
        .execute();
  }

  private static LocalDate day(String value) {
    return LocalDate.parse(value);
  }

  private GoalValues weightGoal(String name, String target) {
    return new GoalValues(
        name, null, null, new BigDecimal(target), bench, null, TODAY.plusDays(30), "public");
  }

  private long user(String username) {
    return userRepository
        .insert(
            new NewUser(
                username,
                "表示名",
                username + "@example.com",
                "hash",
                OffsetDateTime.parse("2026-01-01T00:00:00+09:00")))
        .getId();
  }
}
