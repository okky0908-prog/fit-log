package com.okimoto.fitlog.template;

import static com.okimoto.fitlog.jooq.Tables.WORKOUT_TEMPLATES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.util.HashMap;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * テンプレート（A-40〜A-44。docs/api.md、docs/database.md「workout_templates」、docs/test-plan.md
 * 4.1・4.6・4.7・5.1）。 種目・セット・単位の決まりは記録（A-20）と同じ
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TemplateIntegrationTest {

  /** 用意された種目（db/migration の初期データ） */
  private static final long BENCH_PRESS = 1;

  private static final long PUSH_UP = 8;
  private static final long SQUAT = 16;
  private static final long RUNNING = 48;

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private SqlCounter sqlCounter;

  private TestAccounts accounts;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
  }

  @Nested
  class 作成と取得_A41_A42 {

    @Test
    void 作ると201で種目とセットを返し_重さはkgに距離はkmにして保存する() throws Exception {
      Account me = accounts.signup();
      Map<String, Object> body =
          template(
              "　脚の日 ",
              exercise(SQUAT, Map.of("weight", 220.5, "reps", 5), Map.of("weight", 225, "reps", 3)),
              exercise(RUNNING, Map.of("durationSec", 1800, "distance", 3.1)));
      body.put("weightUnit", "lb");
      body.put("distanceUnit", "mi");

      long id =
          json(create(me, body)
                  .andExpect(status().isCreated())
                  .andExpect(jsonPath("$.name").value("脚の日"))
                  .andExpect(jsonPath("$.exercises[0].exerciseId").value(SQUAT))
                  .andExpect(jsonPath("$.exercises[0].name").value("スクワット"))
                  .andExpect(jsonPath("$.exercises[0].recordType").value("weight_reps"))
                  .andExpect(jsonPath("$.exercises[0].sets[0].weightKg").value(100.017))
                  .andExpect(jsonPath("$.exercises[0].sets[0].reps").value(5))
                  .andExpect(jsonPath("$.exercises[0].sets[1].reps").value(3))
                  .andExpect(jsonPath("$.exercises[1].isRunning").value(true))
                  .andExpect(jsonPath("$.exercises[1].sets[0].durationSec").value(1800))
                  .andExpect(jsonPath("$.exercises[1].sets[0].distanceKm").value(4.989)))
              .get("id")
              .asLong();

      read(me, id)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.id").value(id))
          .andExpect(jsonPath("$.exercises", hasSize(2)))
          .andExpect(jsonPath("$.exercises[0].sets[0].weightKg").value(100.017));
    }

    @Test
    void 名前は1から30文字() throws Exception {
      Account me = accounts.signup();

      create(me, template("あ".repeat(30), exercise(PUSH_UP, Map.of("reps", 20))))
          .andExpect(status().isCreated());
      for (String name : new String[] {"", "　 ", "あ".repeat(31)}) {
        create(me, template(name, exercise(PUSH_UP, Map.of("reps", 20))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.errors[0].field").value("name"))
            .andExpect(jsonPath("$.errors[0].message").value("テンプレートの名前は1〜30文字で入力してください"));
      }
    }

    @Test
    void 種目とセットと単位の決まりは記録と同じ() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      long othersExercise = customExercise(other, "他人の種目");
      Map<String, Object> body =
          template(
              "決まり",
              exercise(99_999L, Map.of("reps", 10)),
              exercise(othersExercise, Map.of("reps", 10)),
              exercise(BENCH_PRESS, Map.of("weight", 60.1, "reps", 10)));
      body.put("weightUnit", "g");

      create(me, body)
          .andExpect(status().isBadRequest())
          .andExpect(
              jsonPath("$.errors[*].field")
                  .value(
                      containsInAnyOrder(
                          "weightUnit", "exercises[0].exerciseId", "exercises[1].exerciseId")));

      create(me, template("決まり", exercise(BENCH_PRESS, Map.of("weight", 60.1, "reps", 10))))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].weight"));
      create(me, template("種目なし"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("exercises"));
    }

    @Test
    void 他人のテンプレートとないテンプレートは404() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      long othersTemplate =
          idOf(create(other, template("他人の", exercise(PUSH_UP, Map.of("reps", 20)))));
      Map<String, Object> body = template("変える", exercise(PUSH_UP, Map.of("reps", 10)));

      for (long id : new long[] {othersTemplate, Long.MAX_VALUE}) {
        read(me, id)
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("TEMPLATE_NOT_FOUND"));
        update(me, id, body).andExpect(status().isNotFound());
        remove(me, id).andExpect(status().isNotFound());
      }
      // 入力が正しくなくても、他人のテンプレートなら先に 404（入力を直しても変えられないので）
      update(me, othersTemplate, template(""))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("TEMPLATE_NOT_FOUND"));
      read(other, othersTemplate).andExpect(jsonPath("$.name").value("他人の"));
    }
  }

  @Nested
  class 一覧_A40 {

    @Test
    void 更新日時の新しい順に_名前と種目の名前と種目の数を返す() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      long legs =
          idOf(
              create(
                  me,
                  template(
                      "脚の日",
                      exercise(SQUAT, Map.of("weight", 100, "reps", 5)),
                      exercise(RUNNING, Map.of("durationSec", 600)))));
      idOf(create(me, template("胸の日", exercise(BENCH_PRESS, Map.of("weight", 60, "reps", 10)))));
      create(other, template("他人の", exercise(PUSH_UP, Map.of("reps", 20))));
      // 変えると一番上に来る
      update(me, legs, template("脚の日（改）", exercise(SQUAT, Map.of("weight", 105, "reps", 5))))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.name").value("脚の日（改）"))
          .andExpect(jsonPath("$.exercises", hasSize(1)));

      list(me)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[*].name").value(contains("脚の日（改）", "胸の日")))
          .andExpect(jsonPath("$[0].id").value(legs))
          .andExpect(jsonPath("$[0].exerciseNames").value(contains("スクワット")))
          .andExpect(jsonPath("$[0].exerciseCount").value(1))
          .andExpect(jsonPath("$[1].exerciseNames").value(contains("ベンチプレス")));
    }

    @Test
    void 自分専用の種目を消すとテンプレートから外れ_種目がなくなったテンプレートも残る() throws Exception {
      Account me = accounts.signup();
      long mine = customExercise(me, "マイプレス");
      long id =
          idOf(create(me, template("自分の種目", exercise(mine, Map.of("weight", 50, "reps", 10)))));

      mockMvc
          .perform(delete("/api/exercises/" + mine).header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(status().isNoContent());

      list(me)
          .andExpect(jsonPath("$[0].id").value(id))
          .andExpect(jsonPath("$[0].exerciseCount").value(0))
          .andExpect(jsonPath("$[0].exerciseNames", hasSize(0)));
      read(me, id).andExpect(jsonPath("$.exercises", hasSize(0)));
    }

    /** docs/test-plan.md 4.7。上限の20件でも、SQL の数は1件のときと同じ */
    @Test
    void テンプレートの数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      create(me, template("1件目", exercise(PUSH_UP, Map.of("reps", 20))));
      int one = sqlCounter.count(() -> list(me).andExpect(jsonPath("$", hasSize(1))));
      for (int i = 2; i <= 20; i++) {
        create(
            me,
            template(
                i + "件目",
                exercise(PUSH_UP, Map.of("reps", 20)),
                exercise(SQUAT, Map.of("weight", 60, "reps", 10))));
      }

      assertThat(one).isPositive();
      assertThat(sqlCounter.count(() -> list(me).andExpect(jsonPath("$", hasSize(20)))))
          .isEqualTo(one);
    }
  }

  @Nested
  class 件数の上限 {

    @Test
    void 二十件目までは作れ_二十件あると409() throws Exception {
      Account me = accounts.signup();
      for (int i = 1; i <= 19; i++) {
        create(me, template("t" + i, exercise(PUSH_UP, Map.of("reps", 20))));
      }

      create(me, template("t20", exercise(PUSH_UP, Map.of("reps", 20))))
          .andExpect(status().isCreated());
      create(me, template("t21", exercise(PUSH_UP, Map.of("reps", 20))))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("TEMPLATE_LIMIT_EXCEEDED"));
    }

    /** docs/test-plan.md 4.6。19件あるところに同時に2件作っても、1件だけ作れて合計20件 */
    @Test
    void 十九件あるところに同時に2件作っても_1件だけ作れて合計20件() throws Exception {
      Account me = accounts.signup();
      for (int i = 1; i <= 19; i++) {
        create(me, template("t" + i, exercise(PUSH_UP, Map.of("reps", 20))));
      }
      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        List<Future<Integer>> results =
            List.of(1, 2).stream()
                .map(i ->
                    executor.submit(() -> {
                      start.await();
                      return create(me, template("同時" + i, exercise(PUSH_UP, Map.of("reps", 20))))
                          .andReturn()
                          .getResponse()
                          .getStatus();
                    }))
                .toList();
        start.countDown();
        assertThat(List.of(results.get(0).get(), results.get(1).get()))
            .containsExactlyInAnyOrder(201, 409);
      }
      assertThat(dsl.fetchCount(WORKOUT_TEMPLATES, WORKOUT_TEMPLATES.USER_ID.eq(me.id())))
          .isEqualTo(20);
    }

    @Test
    void 消すと204で_また作れる() throws Exception {
      Account me = accounts.signup();
      long first = 0;
      for (int i = 1; i <= 20; i++) {
        long id = idOf(create(me, template("t" + i, exercise(PUSH_UP, Map.of("reps", 20)))));
        if (i == 1) {
          first = id;
        }
      }

      remove(me, first).andExpect(status().isNoContent());
      read(me, first).andExpect(status().isNotFound());
      create(me, template("t21", exercise(PUSH_UP, Map.of("reps", 20))))
          .andExpect(status().isCreated());
    }
  }

  @Test
  void ログインしていなければ_どれも401() throws Exception {
    mockMvc.perform(get("/api/templates")).andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/templates/1")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(post("/api/templates").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(put("/api/templates/1").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized());
    mockMvc.perform(delete("/api/templates/1")).andExpect(status().isUnauthorized());
  }

  // ===== 補助 =====

  @SafeVarargs
  private static Map<String, Object> template(String name, Map<String, Object>... exercises) {
    Map<String, Object> body = new HashMap<>();
    body.put("name", name);
    body.put("weightUnit", "kg");
    body.put("distanceUnit", "km");
    body.put("exercises", List.of(exercises));
    return body;
  }

  @SafeVarargs
  private static Map<String, Object> exercise(long exerciseId, Map<String, Object>... sets) {
    return Map.of("exerciseId", exerciseId, "sets", List.of(sets));
  }

  private long customExercise(Account account, String name) throws Exception {
    return json(mockMvc
            .perform(
                post("/api/exercises")
                    .header(HttpHeaders.AUTHORIZATION, account.bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        objectMapper.writeValueAsString(
                            Map.of(
                                "name", name, "bodyPart", "chest", "recordType", "weight_reps"))))
            .andExpect(status().isCreated()))
        .get("id")
        .asLong();
  }

  private ResultActions create(Account account, Map<String, Object> body) throws Exception {
    return mockMvc.perform(
        post("/api/templates")
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions update(Account account, long id, Map<String, Object> body)
      throws Exception {
    return mockMvc.perform(
        put("/api/templates/" + id)
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions read(Account account, long id) throws Exception {
    return mockMvc.perform(
        get("/api/templates/" + id).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions remove(Account account, long id) throws Exception {
    return mockMvc.perform(
        delete("/api/templates/" + id).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions list(Account account) throws Exception {
    return mockMvc.perform(
        get("/api/templates").header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private long idOf(ResultActions result) throws Exception {
    return json(result.andExpect(status().isCreated())).get("id").asLong();
  }

  private tools.jackson.databind.JsonNode json(ResultActions result) throws Exception {
    return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
  }
}
