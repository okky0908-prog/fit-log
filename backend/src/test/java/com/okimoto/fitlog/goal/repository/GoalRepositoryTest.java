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
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.user.repository.NewUser;
import com.okimoto.fitlog.user.repository.UserRepository;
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

  private long me;
  private long sato;
  private long bench;

  @BeforeEach
  void setUp() {
    me = user("goal_me");
    sato = user("goal_sato");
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
