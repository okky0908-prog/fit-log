package com.okimoto.fitlog.goal;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_ACHIEVEMENTS;
import static com.okimoto.fitlog.jooq.Tables.GOAL_CHEERS;
import static com.okimoto.fitlog.jooq.Tables.NOTIFICATIONS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.exercise.repository.NewExercise;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.goal.repository.GoalValues;
import com.okimoto.fitlog.goal.service.GoalJudge;
import com.okimoto.fitlog.support.MutableClock;
import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * 目標の作成・取得・編集・削除（A-111〜A-114）を、API から DB まで通して確かめる（docs/api.md「目標」、docs/test-plan.md
 * 4.1・4.4・4.6・5.1・5.6）。
 *
 * <p>期限の「今日」の境界を確かめるため、時計を差し替える（ほかの結合テストとは別の Spring の文脈で動く）。アクセストークンもこの時計で作るので、時計を合わせてから登録する。
 * 達成率（progress など）は 1-2、達成の判定は 2 で足す
 */
@Import({TestcontainersConfiguration.class, GoalIntegrationTest.Clocks.class})
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GoalIntegrationTest {

  /** 日本時間 2026-11-28（土）12:00 */
  private static final Instant SATURDAY = Instant.parse("2026-11-28T03:00:00Z");

  private static final MutableClock CLOCK = new MutableClock(SATURDAY);

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private ExerciseRepository exerciseRepository;
  @Autowired private WorkoutRepository workoutRepository;
  @Autowired private SqlCounter sqlCounter;
  @Autowired private GoalJudge goalJudge;
  @Autowired private GoalRepository goalRepository;

  private TestAccounts accounts;
  private WorkoutFixture workouts;

  @TestConfiguration
  static class Clocks {
    @Bean
    @Primary
    MutableClock testClock() {
      return CLOCK;
    }
  }

  @BeforeEach
  void setUp() {
    CLOCK.set(SATURDAY);
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
    workouts = new WorkoutFixture(dsl, workoutRepository);
  }

  @Nested
  class 作成_A111 {

    @Test
    void 頻度の目標を201で作り_Goalの形で返す_名前は前後の空白を除く() throws Exception {
      Account me = accounts.signup();
      Map<String, Object> body = frequency("week", 4);
      // 名前は前後の空白を除いて保存する
      body.put("name", "　週4日トレーニング ");

      create(me, body)
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.id").isNumber())
          .andExpect(jsonPath("$.goalType").value("frequency"))
          .andExpect(jsonPath("$.name").value("週4日トレーニング"))
          .andExpect(jsonPath("$.period").value("week"))
          .andExpect(jsonPath("$.metric").value(nullValue()))
          .andExpect(jsonPath("$.targetValue").value(4.0))
          .andExpect(jsonPath("$.exercise").value(nullValue()))
          .andExpect(jsonPath("$.bodyPart").value(nullValue()))
          .andExpect(jsonPath("$.startedOn").value("2026-11-28"))
          .andExpect(jsonPath("$.deadline").value(nullValue()))
          .andExpect(jsonPath("$.achievedOn").value(nullValue()))
          .andExpect(jsonPath("$.expired").value(false))
          .andExpect(jsonPath("$.visibility").value("public"))
          .andExpect(jsonPath("$.cheerCount").value(0));
    }

    @Test
    void 重量の目標はポンドで送るとkgで保存し_種目の名前を返す() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");

      create(me, weight(bench, "225.5", "lb", "2026-12-31"))
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.targetValue").value(102.285))
          .andExpect(jsonPath("$.exercise.id").value(bench))
          .andExpect(jsonPath("$.exercise.name").value("ベンチプレス"))
          .andExpect(jsonPath("$.deadline").value("2026-12-31"));
    }

    @Test
    void 入力の誤りは400で_すべての項目のエラーを返す() throws Exception {
      Account me = accounts.signup();
      Map<String, Object> body = frequency("week", 8);
      body.put("name", "");
      body.put("exerciseId", 1);

      create(me, body)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(
              jsonPath(
                  "$.errors[*].field", containsInAnyOrder("name", "exerciseId", "targetValue")));
    }

    @Test
    void 種目は見てよい種目だけ_重量の目標は重量と回数の種目だけ() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long satos = custom(sato, "佐藤プレス");

      create(me, weight(satos, "100", "kg", null))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("exerciseId"))
          .andExpect(jsonPath("$.errors[0].message").value("種目が見つかりません"));
      create(me, weight(exerciseId("腕立て伏せ"), "100", "kg", null))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].message").value("重量 × 回数の種目を選んでください"));
      // 自分専用の種目は使える
      create(me, weight(custom(me, "マイプレス"), "100", "kg", null)).andExpect(status().isCreated());
    }

    /** docs/test-plan.md 4.4。期限は明日以降。日本時間の0時で「今日」が変わる */
    @Test
    void 期限は明日以降_日本時間の0時からはその日が今日になる() throws Exception {
      // 日本時間 2026-11-28 23:59:59
      CLOCK.set(Instant.parse("2026-11-28T14:59:59Z"));
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");

      create(me, weight(bench, "100", "kg", "2026-11-29")).andExpect(status().isCreated());
      create(me, weight(bench, "100", "kg", "2026-11-28"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("deadline"));

      CLOCK.set(Instant.parse("2026-11-28T15:00:00Z"));
      create(me, weight(bench, "100", "kg", "2026-11-29"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("deadline"));
    }

    /** docs/test-plan.md 5.1 の件数の境界：9件までは作れ、10件あると作れない。達成済みの目標は数えない */
    @Test
    void 達成済み以外の目標が10件あれば409() throws Exception {
      Account me = accounts.signup();
      for (int i = 0; i < 9; i++) {
        create(me, frequency("week", 3)).andExpect(status().isCreated());
      }
      long tenth = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));

      create(me, frequency("week", 3))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("GOAL_LIMIT_EXCEEDED"));

      dsl.update(GOALS)
          .set(GOALS.ACHIEVED_ON, LocalDate.parse("2026-11-28"))
          .where(GOALS.ID.eq(tenth))
          .execute();
      create(me, frequency("week", 3)).andExpect(status().isCreated());
    }

    /** docs/test-plan.md 4.6。9件のときに同時に2件作っても、10件を超えない */
    @Test
    void 同時に作っても10件を超えない() throws Exception {
      Account me = accounts.signup();
      for (int i = 0; i < 9; i++) {
        create(me, frequency("week", 3)).andExpect(status().isCreated());
      }
      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        List<Future<Integer>> results =
            List.of(1, 2).stream()
                .map(i ->
                    executor.submit(() -> {
                      start.await();
                      return create(me, frequency("week", 3)).andReturn().getResponse().getStatus();
                    }))
                .toList();
        start.countDown();

        assertThat(List.of(results.get(0).get(), results.get(1).get()))
            .containsExactlyInAnyOrder(201, 409);
      }
      assertThat(dsl.fetchCount(GOALS, GOALS.USER_ID.eq(me.id()))).isEqualTo(10);
    }

    @Test
    void 体重の目標は_体重の記録がなければ400_自分のみにしかできない() throws Exception {
      Account me = accounts.signup();

      create(me, bodyWeight("70.0", "private"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("BODY_RECORD_REQUIRED"));

      mockMvc
          .perform(
              put("/api/body-records/2026-11-28")
                  .header(HttpHeaders.AUTHORIZATION, me.bearer())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"weight\": 75.0, \"weightUnit\": \"kg\"}"))
          .andExpect(status().isCreated());
      create(me, bodyWeight("70.0", "followers"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("visibility"));
      create(me, bodyWeight("70.0", "private"))
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.targetValue").value(70.0));
    }

    @Test
    void ログインしていなければ401() throws Exception {
      mockMvc
          .perform(
              post("/api/goals")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(objectMapper.writeValueAsString(frequency("week", 4))))
          .andExpect(status().isUnauthorized());
    }
  }

  @Nested
  class 取得と編集と削除_A112からA114 {

    @Test
    void 本人の目標を取り_他人の目標は公開でも404() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));

      read(me, id).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
      read(sato, id)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("GOAL_NOT_FOUND"));
      read(me, Long.MAX_VALUE).andExpect(status().isNotFound());
      mockMvc
          .perform(get("/api/goals/abc").header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(status().isBadRequest());
    }

    @Test
    void 編集で値を変え_種類は変えられない_他人の目標は404() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));
      Map<String, Object> changed = frequency("month", 12);
      changed.put("name", "月12日");
      changed.put("visibility", "private");

      update(me, id, changed)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.name").value("月12日"))
          .andExpect(jsonPath("$.period").value("month"))
          .andExpect(jsonPath("$.targetValue").value(12.0))
          .andExpect(jsonPath("$.visibility").value("private"))
          .andExpect(jsonPath("$.startedOn").value("2026-11-28"));

      update(me, id, weight(exerciseId("ベンチプレス"), "100", "kg", null))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("goalType"));
      update(sato, id, changed).andExpect(status().isNotFound());
      read(me, id).andExpect(jsonPath("$.goalType").value("frequency"));
    }

    @Test
    void 期限切れの目標は_期限を変えなければ名前を変えられ_期限を延ばすと期限切れでなくなる() throws Exception {
      // 日本時間 2026-12-01。アクセストークンもこの時計で作るので、時計を合わせてから登録する
      CLOCK.set(Instant.parse("2026-12-01T03:00:00Z"));
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      long id = idOf(create(me, weight(bench, "100", "kg", "2026-12-31")));
      // 期限が過ぎた目標にする（期限は今日より後でないと作れないので、DB で書き換える）
      dsl.update(GOALS)
          .set(GOALS.DEADLINE, LocalDate.parse("2026-11-30"))
          .where(GOALS.ID.eq(id))
          .execute();
      read(me, id).andExpect(jsonPath("$.expired").value(true));

      Map<String, Object> renamed = weight(bench, "100", "kg", "2026-11-30");
      renamed.put("name", "ベンチ 100kg（延長前）");
      update(me, id, renamed)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.expired").value(true));

      update(me, id, weight(bench, "100", "kg", "2026-12-01"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("deadline"));
      update(me, id, weight(bench, "100", "kg", "2026-12-31"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.expired").value(false));
    }

    @Test
    void 削除は204_もう一度なら404_他人の目標は消せない() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));

      remove(sato, id).andExpect(status().isNotFound());
      remove(me, id).andExpect(status().isNoContent());
      remove(me, id)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("GOAL_NOT_FOUND"));
    }

    @Test
    void 目標で使っている自分専用の種目は消せず_目標を消せば消せる() throws Exception {
      Account me = accounts.signup();
      long mine = custom(me, "マイプレス");
      long id = idOf(create(me, weight(mine, "100", "kg", null)));

      deleteExercise(me, mine)
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("EXERCISE_IN_USE"));
      remove(me, id).andExpect(status().isNoContent());
      deleteExercise(me, mine).andExpect(status().isNoContent());
    }
  }

  /** 今日は 2026-11-28（土）：今週は 11/23〜29 */
  @Nested
  class 達成率 {

    @Test
    void 頻度の目標は今週のトレーニング日数と_これまでの達成の数() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));
      workouts.of(me.id()).performedOn(LocalDate.parse("2026-11-23")).save();
      workouts.of(me.id()).performedOn(LocalDate.parse("2026-11-25")).save();
      workouts.of(me.id()).performedOn(LocalDate.parse("2026-11-25")).save();

      read(me, id)
          .andExpect(jsonPath("$.progress.periodStart").value("2026-11-23"))
          .andExpect(jsonPath("$.progress.current").value(2))
          .andExpect(jsonPath("$.progress.rate").value(50))
          .andExpect(jsonPath("$.history.achievedPeriods").value(0))
          .andExpect(jsonPath("$.history.totalPeriods").value(1))
          .andExpect(jsonPath("$.bodyWeight").value(nullValue()));
    }

    @Test
    void 重量の目標は今の自己ベスト() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      workouts
          .of(me.id())
          .performedOn(LocalDate.parse("2026-11-20"))
          .weightReps("ベンチプレス", 95, 3, 1)
          .save();

      create(me, weight(bench, "100", "kg", null))
          .andExpect(jsonPath("$.progress.periodStart").value(nullValue()))
          .andExpect(jsonPath("$.progress.current").value(95.0))
          .andExpect(jsonPath("$.progress.rate").value(95))
          .andExpect(jsonPath("$.history").value(nullValue()));
    }

    @Test
    void 体重の目標は開始時と今の体重から() throws Exception {
      Account me = accounts.signup();
      putBody(me, "2026-11-28", "75.0");
      long id = idOf(create(me, bodyWeight("70.0", "private")));
      putBody(me, "2026-11-28", "75.0");

      read(me, id)
          .andExpect(jsonPath("$.progress.rate").value(0))
          .andExpect(jsonPath("$.bodyWeight.startKg").value(75.0))
          .andExpect(jsonPath("$.bodyWeight.startRecordedOn").value("2026-11-28"))
          .andExpect(jsonPath("$.bodyWeight.currentKg").value(75.0));
    }
  }

  @Nested
  class 一覧_A110 {

    @Test
    void 進行中は期限と期間の終わりが近い順で_期限切れは最後_達成済みは入らない() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      long monthly = idOf(create(me, frequency("month", 12)));
      long noDeadline = idOf(create(me, weight(bench, "100", "kg", null)));
      long weekly = idOf(create(me, frequency("week", 4)));
      long deadline = idOf(create(me, weight(bench, "110", "kg", "2026-12-05")));
      long expired = idOf(create(me, weight(bench, "120", "kg", "2026-12-31")));
      long achieved = idOf(create(me, weight(bench, "130", "kg", null)));
      dsl.update(GOALS)
          .set(GOALS.DEADLINE, LocalDate.parse("2026-11-27"))
          .where(GOALS.ID.eq(expired))
          .execute();
      dsl.update(GOALS)
          .set(GOALS.ACHIEVED_ON, LocalDate.parse("2026-11-27"))
          .where(GOALS.ID.eq(achieved))
          .execute();
      Account sato = accounts.signup();
      create(sato, frequency("week", 4));

      list(me, "")
          .andExpect(status().isOk())
          .andExpect(
              jsonPath(
                  "$[*].id",
                  contains(
                      (int) weekly,
                      (int) monthly,
                      (int) deadline,
                      (int) noDeadline,
                      (int) expired)))
          .andExpect(jsonPath("$[4].expired").value(true))
          .andExpect(jsonPath("$[0].progress.rate").value(0));
      list(me, "status=active").andExpect(jsonPath("$", hasSize(5)));
    }

    @Test
    void 達成済みは達成日のある目標と_1回以上達成したくり返しの目標を_最後に達成した日の新しい順に() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      long weightGoal = idOf(create(me, weight(bench, "100", "kg", null)));
      long weekly = idOf(create(me, frequency("week", 4)));
      idOf(create(me, frequency("month", 12)));
      dsl.update(GOALS)
          .set(GOALS.ACHIEVED_ON, LocalDate.parse("2026-11-20"))
          .where(GOALS.ID.eq(weightGoal))
          .execute();
      dsl.insertInto(GOAL_ACHIEVEMENTS)
          .set(GOAL_ACHIEVEMENTS.GOAL_ID, weekly)
          .set(GOAL_ACHIEVEMENTS.PERIOD_START, LocalDate.parse("2026-11-16"))
          .set(GOAL_ACHIEVEMENTS.ACHIEVED_ON, LocalDate.parse("2026-11-22"))
          .set(GOAL_ACHIEVEMENTS.CREATED_AT, java.time.OffsetDateTime.now(CLOCK))
          .execute();

      list(me, "status=achieved")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[*].id", contains((int) weekly, (int) weightGoal)))
          .andExpect(jsonPath("$[0].history.achievedPeriods").value(1))
          .andExpect(jsonPath("$[1].progress.rate").value(100));
    }

    @Test
    void 状態の値が正しくなければ400_ログインしていなければ401() throws Exception {
      Account me = accounts.signup();
      list(me, "status=done")
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
      mockMvc.perform(get("/api/goals")).andExpect(status().isUnauthorized());
    }

    /** 1件のときと上限の10件のときで、SQL の数が同じ（docs/test-plan.md 4.7） */
    @Test
    void 目標の数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      putBody(me, "2026-11-20", "75.0");
      long bench = exerciseId("ベンチプレス");
      create(me, frequency("week", 4));
      int one = sqlCounter.count(() -> list(me, "").andExpect(jsonPath("$", hasSize(1))));

      for (int i = 0; i < 3; i++) {
        create(me, frequency("month", 12));
        create(me, weight(bench, "100", "kg", null));
      }
      create(me, bodyWeight("70.0", "private"));
      Map<String, Object> volume = base("volume", "週間ランニング");
      volume.put("period", "week");
      volume.put("metric", "distance");
      volume.put("targetValue", 20);
      volume.put("distanceUnit", "km");
      volume.put("visibility", "private");
      create(me, volume);
      create(me, frequency("week", 3));

      assertThat(one).isPositive();
      assertThat(sqlCounter.count(() -> list(me, "").andExpect(jsonPath("$", hasSize(10)))))
          .isEqualTo(one);
    }
  }

  /**
   * 達成の判定（F-104、docs/test-plan.md 5.6）。細かい場合分けは判定の部品（GoalJudge）を直接呼んで確かめ、保存の確定後に動くことは、API を呼んで
   * Awaitility で待って確かめる。今日は 2026-11-28（土）
   */
  @Nested
  class 達成の判定 {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

    @Test
    void 重量の目標は_ちょうど100パーセントで達成日と通知_届かなければ進行中_もう一度でも通知は1件() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));
      lift(me, 99.75);
      goalJudge.judge(me.id(), Set.of(TODAY));
      assertThat(achievedOn(id)).isNull();

      lift(me, 100);
      goalJudge.judge(me.id(), Set.of(TODAY));
      goalJudge.judge(me.id(), Set.of(TODAY));

      assertThat(achievedOn(id)).isEqualTo(TODAY);
      assertThat(achievedNotifications(me, id)).isEqualTo(1);
    }

    /** docs/test-plan.md 4.4。達成日は日本時間の今日（UTC ではまだ前の日の 0:30 でも、日本時間の日付にする） */
    @Test
    void 達成日は日本時間の今日() throws Exception {
      // 日本時間 2026-11-29（日）0:30（UTC では 11/28 15:30）。ログインの期限も時計で決まるので、時計を動かしてから登録する
      CLOCK.set(Instant.parse("2026-11-28T15:30:00Z"));
      Account me = accounts.signup();
      long id = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));
      LocalDate sunday = LocalDate.parse("2026-11-29");
      workouts.of(me.id()).performedOn(sunday).weightReps("ベンチプレス", 100, 1, 1).save();

      goalJudge.judge(me.id(), Set.of(sunday));

      assertThat(achievedOn(id)).isEqualTo(sunday);
    }

    @Test
    void 期限切れの目標は届いても達成にしない_期限の当日は達成にする() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      long expired = idOf(create(me, weight(bench, "100", "kg", "2026-12-31")));
      long dueToday = idOf(create(me, weight(bench, "100", "kg", "2026-12-31")));
      dsl.update(GOALS)
          .set(GOALS.DEADLINE, TODAY.minusDays(1))
          .where(GOALS.ID.eq(expired))
          .execute();
      dsl.update(GOALS).set(GOALS.DEADLINE, TODAY).where(GOALS.ID.eq(dueToday)).execute();
      lift(me, 110);

      goalJudge.judge(me.id(), Set.of(TODAY));

      assertThat(achievedOn(expired)).isNull();
      assertThat(achievedNotifications(me, expired)).isZero();
      assertThat(achievedOn(dueToday)).isEqualTo(TODAY);
    }

    @Test
    void 体重を維持する目標は_作ったあとの判定で達成済み() throws Exception {
      Account me = accounts.signup();
      putBody(me, "2026-11-28", "70.0");
      long id = idOf(create(me, bodyWeight("70.0", "private")));

      goalJudge.judge(me.id(), Set.of(TODAY));

      assertThat(achievedOn(id)).isEqualTo(TODAY);
    }

    @Test
    void くり返しの目標は_その週が100パーセントで達成の行と通知_同じ週はもう作らない() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, frequency("week", 2)));
      train(me, "2026-11-23");
      goalJudge.judge(me.id(), Set.of(LocalDate.parse("2026-11-23")));
      assertThat(achievementRows(id)).isZero();

      train(me, "2026-11-25");
      goalJudge.judge(me.id(), Set.of(LocalDate.parse("2026-11-25")));
      train(me, "2026-11-26");
      goalJudge.judge(me.id(), Set.of(LocalDate.parse("2026-11-26")));

      var achievement = dsl.fetchSingle(GOAL_ACHIEVEMENTS, GOAL_ACHIEVEMENTS.GOAL_ID.eq(id));
      assertThat(achievement.getPeriodStart()).isEqualTo(LocalDate.parse("2026-11-23"));
      assertThat(achievement.getAchievedOn()).isEqualTo(TODAY);
      var notification =
          dsl.fetchSingle(
              NOTIFICATIONS,
              NOTIFICATIONS.GOAL_ID.eq(id).and(NOTIFICATIONS.TYPE.eq("goal_achieved")));
      assertThat(notification.getRecipientId()).isEqualTo(me.id());
      assertThat(notification.getActorId()).isNull();
      assertThat(notification.getGoalAchievementId()).isEqualTo(achievement.getId());
    }

    @Test
    void あとから過去の週の記録を足して100パーセントなら_その週の達成になる_作る前の週はならない() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, frequency("week", 1)));
      // 作った日（11/28）を 11/18 にする（11/16 の週から判定の対象）
      dsl.update(GOALS)
          .set(GOALS.STARTED_ON, LocalDate.parse("2026-11-18"))
          .where(GOALS.ID.eq(id))
          .execute();
      train(me, "2026-11-17");
      train(me, "2026-11-10");

      goalJudge.judge(
          me.id(), Set.of(LocalDate.parse("2026-11-17"), LocalDate.parse("2026-11-10")));

      assertThat(dsl.fetch(GOAL_ACHIEVEMENTS, GOAL_ACHIEVEMENTS.GOAL_ID.eq(id)))
          .extracting(r -> r.getPeriodStart())
          .containsExactly(LocalDate.parse("2026-11-16"));
    }

    /** docs/test-plan.md 4.6。同時に2回判定しても、達成の行と通知は1件 */
    @Test
    void 同時に判定しても行も通知も1件() throws Exception {
      Account me = accounts.signup();
      // 目標は API を通さずに作る。API で作ると、作成の確定後に別のスレッドで判定が動き、下の2つの判定と
      // 重なって、どちらが達成にしたかが毎回変わる（CI でたまに落ちた。#293）
      OffsetDateTime now = OffsetDateTime.now(CLOCK);
      long weekly =
          goalRepository.insert(
              me.id(),
              "frequency",
              new GoalValues(
                  "週1日トレーニング", "week", null, BigDecimal.ONE, null, null, null, "private"),
              TODAY,
              now);
      long weightGoal =
          goalRepository.insert(
              me.id(),
              "weight",
              new GoalValues(
                  "ベンチプレス 100kg",
                  null,
                  null,
                  new BigDecimal("100"),
                  exerciseId("ベンチプレス"),
                  null,
                  null,
                  "private"),
              TODAY,
              now);
      train(me, "2026-11-24");
      lift(me, 100);

      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        List<Future<?>> results =
            List.of(1, 2).stream()
                .map(i ->
                    executor.submit(() -> {
                      start.await();
                      goalJudge.judge(me.id(), Set.of(LocalDate.parse("2026-11-24")));
                      return null;
                    }))
                .<Future<?>>map(f -> f)
                .toList();
        start.countDown();
        for (Future<?> result : results) {
          result.get();
        }
      }

      assertThat(achievementRows(weekly)).isEqualTo(1);
      assertThat(achievedNotifications(me, weekly)).isEqualTo(1);
      assertThat(achievedNotifications(me, weightGoal)).isEqualTo(1);
    }

    @Test
    void 記録の保存の確定後に判定する() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));

      saveWorkout(me, null, 100).andExpect(status().isCreated());

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(achievedNotifications(me, id)).isEqualTo(1));
      assertThat(achievedOn(id)).isEqualTo(TODAY);
    }

    @Test
    void 記録の編集の確定後にも判定する() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));
      long workoutId = idOf(saveWorkout(me, null, 95).andExpect(status().isCreated()));

      saveWorkout(me, workoutId, 100).andExpect(status().isOk());

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(achievedOn(id)).isEqualTo(TODAY));
    }

    @Test
    void 体重の記録の保存の確定後に判定する() throws Exception {
      Account me = accounts.signup();
      putBody(me, "2026-11-20", "75.0");
      long id = idOf(create(me, bodyWeight("72.0", "private")));

      putBody(me, "2026-11-28", "72.0");

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(achievedOn(id)).isEqualTo(TODAY));
    }

    @Test
    void 目標の作成と編集の確定後に判定する_期限を延ばすと届いていた目標が達成になる() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      lift(me, 100);
      long created = idOf(create(me, weight(bench, "100", "kg", null)));
      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(achievedOn(created)).isEqualTo(TODAY));

      long expired = idOf(create(me, weight(bench, "90", "kg", "2026-12-31")));
      await().atMost(Duration.ofSeconds(5)).until(() -> achievedOn(expired) != null);
      dsl.update(GOALS)
          .setNull(GOALS.ACHIEVED_ON)
          .set(GOALS.DEADLINE, TODAY.minusDays(1))
          .where(GOALS.ID.eq(expired))
          .execute();
      update(me, expired, weight(bench, "90", "kg", "2026-12-31")).andExpect(status().isOk());

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(achievedOn(expired)).isEqualTo(TODAY));
    }
  }

  @Nested
  class 達成の履歴_A115 {

    @Test
    void くり返しの目標の達成した期間を新しい順に_期間の数と返す() throws Exception {
      Account me = accounts.signup();
      long id = idOf(create(me, frequency("week", 1)));
      dsl.update(GOALS)
          .set(GOALS.STARTED_ON, LocalDate.parse("2026-11-10"))
          .where(GOALS.ID.eq(id))
          .execute();
      for (String week : new String[] {"2026-11-09", "2026-11-23"}) {
        dsl.insertInto(GOAL_ACHIEVEMENTS)
            .set(GOAL_ACHIEVEMENTS.GOAL_ID, id)
            .set(GOAL_ACHIEVEMENTS.PERIOD_START, LocalDate.parse(week))
            .set(GOAL_ACHIEVEMENTS.ACHIEVED_ON, LocalDate.parse(week).plusDays(2))
            .set(GOAL_ACHIEVEMENTS.CREATED_AT, java.time.OffsetDateTime.now(CLOCK))
            .execute();
      }

      achievements(me, id)
          .andExpect(status().isOk())
          .andExpect(
              jsonPath("$.achievements[*].periodStart", contains("2026-11-23", "2026-11-09")))
          .andExpect(jsonPath("$.achievements[0].achievedOn").value("2026-11-25"))
          .andExpect(jsonPath("$.totalPeriods").value(3));
    }

    @Test
    void くり返しでない目標は400_他人の目標は404() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long weightGoal = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));
      long weekly = idOf(create(me, frequency("week", 1)));

      achievements(me, weightGoal)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
      achievements(sato, weekly)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("GOAL_NOT_FOUND"));
    }
  }

  /** API で記録を作る（workoutId が null）か編集する：今日、ベンチプレス kg × 1回 */
  private ResultActions saveWorkout(Account account, Long workoutId, int kg) throws Exception {
    Map<String, Object> data = new java.util.HashMap<>();
    data.put("performedOn", "2026-11-28");
    data.put("visibility", "private");
    data.put("weightUnit", "kg");
    data.put("distanceUnit", "km");
    data.put(
        "exercises",
        List.of(
            Map.of(
                "exerciseId", exerciseId("ベンチプレス"),
                "sets", List.of(Map.of("weight", kg, "reps", 1)))));
    if (workoutId != null) {
      data.put("keepImageIds", List.of());
    }
    var part =
        new org.springframework.mock.web.MockMultipartFile(
            "data",
            "data.json",
            MediaType.APPLICATION_JSON_VALUE,
            objectMapper.writeValueAsBytes(data));
    var request =
        workoutId == null
            ? org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                "/api/workouts")
            : org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                org.springframework.http.HttpMethod.PUT, "/api/workouts/" + workoutId);
    return mockMvc.perform(request.file(part).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private void lift(Account account, double kg) {
    workouts
        .of(account.id())
        .performedOn(LocalDate.parse("2026-11-28"))
        .weightReps("ベンチプレス", kg, 1, 1)
        .save();
  }

  private void train(Account account, String date) {
    workouts.of(account.id()).performedOn(LocalDate.parse(date)).save();
  }

  private LocalDate achievedOn(long goalId) {
    return dsl.fetchSingle(GOALS, GOALS.ID.eq(goalId)).getAchievedOn();
  }

  private int achievedNotifications(Account account, long goalId) {
    return dsl.fetchCount(
        NOTIFICATIONS,
        NOTIFICATIONS
            .RECIPIENT_ID
            .eq(account.id())
            .and(NOTIFICATIONS.GOAL_ID.eq(goalId))
            .and(NOTIFICATIONS.TYPE.eq("goal_achieved")));
  }

  private int achievementRows(long goalId) {
    return dsl.fetchCount(GOAL_ACHIEVEMENTS, GOAL_ACHIEVEMENTS.GOAL_ID.eq(goalId));
  }

  private ResultActions achievements(Account account, long id) throws Exception {
    return mockMvc.perform(
        get("/api/goals/" + id + "/achievements")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  /** 公開した目標（A-84）。見え方は投稿と同じ規則（docs/test-plan.md 4.1）。もとの値を出さない（4.2） */
  @Nested
  class 公開した目標_A84 {

    @Test
    void 見てよい目標を_進行中を新しい順に_達成済みをそのあとに_達成率と応援の数つきで返す() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      putBody(me, "2026-11-20", "75.0");
      long weekly = idOf(create(me, frequency("week", 4)));
      Map<String, Object> publicWeight = weight(exerciseId("ベンチプレス"), "100", "kg", null);
      publicWeight.put("visibility", "public");
      long achieved = idOf(create(me, publicWeight));
      dsl.update(GOALS)
          .set(GOALS.ACHIEVED_ON, LocalDate.parse("2026-11-27"))
          .where(GOALS.ID.eq(achieved))
          .execute();
      Map<String, Object> privateGoal = frequency("month", 12);
      privateGoal.put("visibility", "private");
      create(me, privateGoal);
      Map<String, Object> followersGoal = frequency("week", 3);
      followersGoal.put("visibility", "followers");
      create(me, followersGoal);
      create(me, bodyWeight("70.0", "private"));
      long monthly = idOf(create(me, frequency("month", 10)));
      train(me, "2026-11-24");
      cheer(sato, weekly).andExpect(status().isOk());

      publicGoals(sato, me.username())
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[*].id", contains((int) monthly, (int) weekly, (int) achieved)))
          .andExpect(jsonPath("$[1].goalType").value("frequency"))
          .andExpect(jsonPath("$[1].name").value("週4日トレーニング"))
          .andExpect(jsonPath("$[1].period").value("week"))
          .andExpect(jsonPath("$[1].targetValue").value(4.0))
          .andExpect(jsonPath("$[1].rate").value(25))
          .andExpect(jsonPath("$[1].cheerCount").value(1))
          .andExpect(jsonPath("$[1].cheeredByMe").value(true))
          .andExpect(jsonPath("$[2].achievedOn").value("2026-11-27"))
          .andExpect(jsonPath("$[2].rate").value(100))
          // もとになった記録の値は出さない
          .andExpect(jsonPath("$[1].progress").doesNotExist())
          .andExpect(jsonPath("$[1].history").doesNotExist())
          .andExpect(jsonPath("$[1].bodyWeight").doesNotExist());
      // 本人は自分のみ・フォロワー限定・体重の目標も見られる
      publicGoals(me, me.username()).andExpect(jsonPath("$", hasSize(6)));
    }

    @Test
    void 鍵アカウントの公開の目標は_承認済みのフォロワーだけが見られ_リクエスト中は見られない() throws Exception {
      Account owner = accounts.signup();
      Account follower = accounts.signup();
      Account requester = accounts.signup();
      create(owner, frequency("week", 4));
      dsl.update(USERS).set(USERS.IS_PRIVATE, true).where(USERS.ID.eq(owner.id())).execute();
      follow(follower, owner, "accepted");
      follow(requester, owner, "pending");

      publicGoals(follower, owner.username()).andExpect(jsonPath("$", hasSize(1)));
      publicGoals(requester, owner.username()).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void ないユーザーは404_ログインしていなければ401() throws Exception {
      Account me = accounts.signup();
      publicGoals(me, "no_such_user")
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
      mockMvc
          .perform(get("/api/users/" + me.username() + "/goals"))
          .andExpect(status().isUnauthorized());
    }

    /** 1件のときと上限の10件のときで、SQL の数が同じ（docs/test-plan.md 4.7） */
    @Test
    void 目標の数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      create(me, frequency("week", 4));
      int one =
          sqlCounter.count(
              () -> publicGoals(sato, me.username()).andExpect(jsonPath("$", hasSize(1))));

      for (int i = 0; i < 9; i++) {
        create(me, i % 2 == 0 ? frequency("month", 12) : publicWeight(exerciseId("ベンチプレス")));
      }

      assertThat(one).isPositive();
      assertThat(
              sqlCounter.count(
                  () -> publicGoals(sato, me.username()).andExpect(jsonPath("$", hasSize(10)))))
          .isEqualTo(one);
    }
  }

  /** 応援（A-116・A-117） */
  @Nested
  class 応援_A116_A117 {

    @Test
    void 応援すると数が増え持ち主に通知_何回でも1件_取り消すと数が減り通知も消える() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));

      cheer(sato, id)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.cheerCount").value(1))
          .andExpect(jsonPath("$.cheeredByMe").value(true));
      cheer(sato, id).andExpect(jsonPath("$.cheerCount").value(1));
      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(cheerNotifications(me, sato, id)).isEqualTo(1));
      read(me, id).andExpect(jsonPath("$.cheerCount").value(1));

      uncheer(sato, id)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.cheerCount").value(0))
          .andExpect(jsonPath("$.cheeredByMe").value(false));
      uncheer(sato, id).andExpect(status().isOk()).andExpect(jsonPath("$.cheerCount").value(0));
      assertThat(cheerNotifications(me, sato, id)).isZero();
    }

    @Test
    void 自分の目標は400_見てはいけない目標とない目標は404_ログインしていなければ401() throws Exception {
      Account owner = accounts.signup();
      Account requester = accounts.signup();
      long id = idOf(create(owner, frequency("week", 4)));
      dsl.update(USERS).set(USERS.IS_PRIVATE, true).where(USERS.ID.eq(owner.id())).execute();
      follow(requester, owner, "pending");

      cheer(owner, id)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("CANNOT_CHEER_OWN_GOAL"));
      uncheer(owner, id).andExpect(status().isBadRequest());
      cheer(requester, id)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("GOAL_NOT_FOUND"));
      uncheer(requester, id).andExpect(status().isNotFound());
      cheer(requester, Long.MAX_VALUE).andExpect(status().isNotFound());
      mockMvc.perform(post("/api/goals/" + id + "/cheers")).andExpect(status().isUnauthorized());
    }

    @Test
    void 公開範囲を狭めても付いた応援は消えない() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));
      cheer(sato, id);
      Map<String, Object> narrowed = frequency("week", 4);
      narrowed.put("visibility", "private");

      update(me, id, narrowed).andExpect(jsonPath("$.cheerCount").value(1));
      cheer(sato, id).andExpect(status().isNotFound());
    }

    /** docs/test-plan.md 4.6。同時に2回応援しても、行も通知も1件 */
    @Test
    void 同時に2回応援しても行も通知も1件() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long id = idOf(create(me, frequency("week", 4)));
      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        List<Future<Integer>> results =
            List.of(1, 2).stream()
                .map(i ->
                    executor.submit(() -> {
                      start.await();
                      return cheer(sato, id).andReturn().getResponse().getStatus();
                    }))
                .toList();
        start.countDown();
        assertThat(List.of(results.get(0).get(), results.get(1).get())).containsOnly(200);
      }

      assertThat(dsl.fetchCount(GOAL_CHEERS, GOAL_CHEERS.GOAL_ID.eq(id))).isEqualTo(1);
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(() -> assertThat(cheerNotifications(me, sato, id)).isEqualTo(1));
    }
  }

  /** 通知一覧（A-120）の目標。名前と、達成済みか（画面は押したときに S-23 のどちらのタブを開くかに使う） */
  @Nested
  class 通知一覧の目標_A120 {

    @Test
    void 応援と達成の通知に_目標の名前と達成済みかを付ける() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      long recurring = idOf(create(me, frequency("week", 4)));
      long bench = idOf(create(me, weight(exerciseId("ベンチプレス"), "100", "kg", null)));
      cheer(sato, recurring);
      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(cheerNotifications(me, sato, recurring)).isEqualTo(1));
      lift(me, 100);
      goalJudge.judge(me.id(), Set.of(LocalDate.parse("2026-11-28")));

      mockMvc
          .perform(get("/api/notifications").header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(jsonPath("$.items[0].type").value("goal_achieved"))
          .andExpect(jsonPath("$.items[0].actor").isEmpty())
          .andExpect(jsonPath("$.items[0].goal.id").value(bench))
          .andExpect(jsonPath("$.items[0].goal.name").value("ベンチ 100kg"))
          .andExpect(jsonPath("$.items[0].goal.achieved").value(true))
          .andExpect(jsonPath("$.items[1].type").value("goal_cheer"))
          .andExpect(jsonPath("$.items[1].actor.username").value(sato.username()))
          .andExpect(jsonPath("$.items[1].goal.id").value(recurring))
          .andExpect(jsonPath("$.items[1].goal.name").value("週4日トレーニング"))
          .andExpect(jsonPath("$.items[1].goal.achieved").value(false))
          .andExpect(jsonPath("$.items[1].workout").isEmpty());
    }
  }

  private ResultActions publicGoals(Account account, String username) throws Exception {
    return mockMvc.perform(
        get("/api/users/" + username + "/goals")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions cheer(Account account, long goalId) throws Exception {
    return mockMvc.perform(
        post("/api/goals/" + goalId + "/cheers")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions uncheer(Account account, long goalId) throws Exception {
    return mockMvc.perform(
        delete("/api/goals/" + goalId + "/cheers")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private int cheerNotifications(Account owner, Account actor, long goalId) {
    return dsl.fetchCount(
        NOTIFICATIONS,
        NOTIFICATIONS
            .RECIPIENT_ID
            .eq(owner.id())
            .and(NOTIFICATIONS.ACTOR_ID.eq(actor.id()))
            .and(NOTIFICATIONS.GOAL_ID.eq(goalId))
            .and(NOTIFICATIONS.TYPE.eq("goal_cheer")));
  }

  private void follow(Account follower, Account followee, String status) {
    dsl.insertInto(FOLLOWS)
        .set(FOLLOWS.FOLLOWER_ID, follower.id())
        .set(FOLLOWS.FOLLOWEE_ID, followee.id())
        .set(FOLLOWS.STATUS, status)
        .set(FOLLOWS.CREATED_AT, java.time.OffsetDateTime.now(CLOCK))
        .set(
            FOLLOWS.ACCEPTED_AT,
            "accepted".equals(status) ? java.time.OffsetDateTime.now(CLOCK) : null)
        .execute();
  }

  private static Map<String, Object> frequency(String period, int days) {
    Map<String, Object> body = base("frequency", "週" + days + "日トレーニング");
    body.put("period", period);
    body.put("targetValue", days);
    body.put("visibility", "public");
    return body;
  }

  private static Map<String, Object> weight(
      long exerciseId, String target, String unit, String deadline) {
    Map<String, Object> body = base("weight", "ベンチ 100kg");
    body.put("exerciseId", exerciseId);
    body.put("targetValue", new BigDecimal(target));
    body.put("weightUnit", unit);
    body.put("deadline", deadline);
    body.put("visibility", "followers");
    return body;
  }

  /** 公開の重量の目標（100kg） */
  private static Map<String, Object> publicWeight(long exerciseId) {
    Map<String, Object> body = weight(exerciseId, "100", "kg", null);
    body.put("visibility", "public");
    return body;
  }

  private static Map<String, Object> bodyWeight(String target, String visibility) {
    Map<String, Object> body = base("body_weight", "体重 70kg");
    body.put("targetValue", new BigDecimal(target));
    body.put("weightUnit", "kg");
    body.put("visibility", visibility);
    return body;
  }

  private static Map<String, Object> base(String goalType, String name) {
    Map<String, Object> body = new java.util.HashMap<>();
    body.put("goalType", goalType);
    body.put("name", name);
    return body;
  }

  private ResultActions create(Account account, Map<String, Object> body) throws Exception {
    return mockMvc.perform(
        post("/api/goals")
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions list(Account account, String query) throws Exception {
    return mockMvc.perform(
        get("/api/goals?" + query).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private void putBody(Account account, String date, String weight) throws Exception {
    mockMvc
        .perform(
            put("/api/body-records/" + date)
                .header(HttpHeaders.AUTHORIZATION, account.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"weight\": " + weight + ", \"weightUnit\": \"kg\"}"))
        .andExpect(status().is2xxSuccessful());
  }

  private ResultActions read(Account account, long id) throws Exception {
    return mockMvc.perform(
        get("/api/goals/" + id).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions update(Account account, long id, Map<String, Object> body)
      throws Exception {
    return mockMvc.perform(
        put("/api/goals/" + id)
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions remove(Account account, long id) throws Exception {
    return mockMvc.perform(
        delete("/api/goals/" + id).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions deleteExercise(Account account, long id) throws Exception {
    return mockMvc.perform(
        delete("/api/exercises/" + id).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private long idOf(ResultActions result) throws Exception {
    return objectMapper
        .readTree(result.andReturn().getResponse().getContentAsString())
        .get("id")
        .asLong();
  }

  private long exerciseId(String name) {
    return dsl.select(EXERCISES.ID)
        .from(EXERCISES)
        .where(EXERCISES.NAME.eq(name))
        .and(EXERCISES.OWNER_ID.isNull())
        .fetchSingle()
        .value1();
  }

  private long custom(Account account, String name) {
    return exerciseRepository
        .insertCustom(
            new NewExercise(
                account.id(),
                name,
                name,
                "chest",
                "weight_reps",
                new BigDecimal("6.0"),
                OffsetDateTime.now(CLOCK)))
        .getId();
  }
}
