package com.okimoto.fitlog.goal;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.exercise.repository.NewExercise;
import com.okimoto.fitlog.support.MutableClock;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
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

  private TestAccounts accounts;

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
