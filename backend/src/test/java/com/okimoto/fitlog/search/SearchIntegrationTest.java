package com.okimoto.fitlog.search;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * 投稿の検索（A-54）と、自分がよく使うハッシュタグ（A-55）。ハッシュタグは記録の作成・編集（A-20・A-22）で取り出して保存する
 * （docs/api.md、docs/features.md「投稿の検索」、docs/test-plan.md 4.1・4.7・5.1）。
 *
 * <p>テスト用の記録（WorkoutFixture）も、保存のときに同じ決まりでハッシュタグを入れる。記録の作成・編集で取り出すことは、API を通して確かめる
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SearchIntegrationTest {

  /** 他のテストの記録と混ざらないよう、テストごとに違う語を使う */
  private static int seq = 0;

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private WorkoutRepository workoutRepository;
  @Autowired private SqlCounter sqlCounter;

  private TestAccounts accounts;
  private WorkoutFixture workouts;

  /** このテストだけの語（ほかのテストの記録に当たらないように） */
  private String word;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
    workouts = new WorkoutFixture(dsl, workoutRepository);
    word = "検索語" + (++seq) + "x" + System.nanoTime();
  }

  @Nested
  class ハッシュタグの保存 {

    @Test
    void 記録を作るとハッシュタグを保存し_編集すると入れ直す() throws Exception {
      Account me = accounts.signup();
      long id =
          json(create(me, "今日は #" + word + "a と #" + word + "B").andExpect(status().isCreated()))
              .get("id")
              .asLong();

      search(me, "tag=" + word + "a")
          .andExpect(jsonPath("$.items[*].id").value(contains((int) id)));
      // 英字は小文字にそろえて探す
      search(me, "tag=" + word + "b").andExpect(jsonPath("$.items", hasSize(1)));

      update(me, id, "#" + word + "c だけにした").andExpect(status().isOk());

      search(me, "tag=" + word + "a").andExpect(jsonPath("$.items", hasSize(0)));
      search(me, "tag=" + word + "c")
          .andExpect(jsonPath("$.items[*].id").value(contains((int) id)));
    }
  }

  @Nested
  class 投稿の検索_A54 {

    @Test
    void キーワードはひとことの部分一致で_英字の大文字小文字を区別しない() throws Exception {
      Account me = accounts.signup();
      long hit = save(me, "朝の" + word + "Leg Day でした", 1);
      save(me, "関係ない記録", 2);

      search(me, "q=" + word + "leg")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.items[*].id").value(contains((int) hit)))
          .andExpect(jsonPath("$.items[0].author.username").value(me.username()))
          .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void キーワードの記号は普通の文字として探す() throws Exception {
      Account me = accounts.signup();
      long percent = save(me, word + "100%達成", 1);
      long underscore = save(me, word + "a_b", 2);
      save(me, word + "100点達成", 3);
      save(me, word + "axb", 4);

      search(me, "q=" + word + "100%25")
          .andExpect(jsonPath("$.items[*].id").value(contains((int) percent)));
      search(me, "q=" + word + "a_b")
          .andExpect(jsonPath("$.items[*].id").value(contains((int) underscore)));
    }

    @Test
    void ハッシュタグは全角や大文字で指定しても同じものを探す() throws Exception {
      Account me = accounts.signup();
      String tag = "tag" + seq + "x" + System.nanoTime();
      long hit = save(me, "#" + tag, 1);
      // 本文にその語があっても、ハッシュタグでなければ当たらない
      save(me, "ただの " + tag, 2);

      String fullWidth = toFullWidth(tag.toUpperCase());
      search(me, "tag=" + fullWidth)
          .andExpect(jsonPath("$.items[*].id").value(contains((int) hit)));
    }

    @Test
    void 種目で絞り込み_条件はすべて満たすものだけ_投稿日時の新しい順() throws Exception {
      Account me = accounts.signup();
      long bench = exerciseId("ベンチプレス");
      long older =
          workouts
              .of(me.id())
              .body(word + " #" + word)
              .weightReps("ベンチプレス", 60, 10, 1)
              .createdAt(at(1))
              .save();
      long newer =
          workouts
              .of(me.id())
              .body(word + " #" + word)
              .weightReps("ベンチプレス", 60, 10, 1)
              .createdAt(at(2))
              .save();
      // 種目が違う
      workouts.of(me.id()).body(word + " #" + word).reps("腕立て伏せ", 20, 1).createdAt(at(3)).save();
      // ハッシュタグがない
      workouts.of(me.id()).body(word).weightReps("ベンチプレス", 60, 10, 1).createdAt(at(4)).save();

      search(me, "exerciseId=" + bench + "&q=" + word + "&tag=" + word)
          .andExpect(jsonPath("$.items[*].id").value(contains((int) newer, (int) older)));
    }

    @Test
    void 一度に20件ずつ返し_続きはカーソルで取る() throws Exception {
      Account me = accounts.signup();
      List<Long> ids = new ArrayList<>();
      for (int i = 1; i <= 21; i++) {
        ids.add(save(me, word, i));
      }

      String cursor =
          json(search(me, "q=" + word)
                  .andExpect(jsonPath("$.items", hasSize(20)))
                  .andExpect(jsonPath("$.items[0].id").value(ids.getLast().intValue()))
                  .andExpect(jsonPath("$.hasNext").value(true)))
              .get("nextCursor")
              .asString();
      search(me, "q=" + word + "&cursor=" + cursor)
          .andExpect(jsonPath("$.items[*].id").value(contains(ids.getFirst().intValue())));
      search(me, "q=" + word + "&cursor=broken").andExpect(status().isBadRequest());
    }

    /** docs/test-plan.md 4.1。見てはいけない記録は、検索の結果にも出ない */
    @Test
    void 見てはいけない記録は出ない_自分の自分のみの記録は出る() throws Exception {
      Account me = accounts.signup();
      Account locked = accounts.signup();
      Account other = accounts.signup();
      accounts.makePrivate(locked);
      // 鍵アカウントにリクエスト中（承認されていない）
      dsl.insertInto(FOLLOWS)
          .set(FOLLOWS.FOLLOWER_ID, me.id())
          .set(FOLLOWS.FOLLOWEE_ID, locked.id())
          .set(FOLLOWS.STATUS, "pending")
          .set(FOLLOWS.CREATED_AT, OffsetDateTime.now())
          .execute();
      workouts.of(locked.id()).body(word).createdAt(at(1)).save();
      workouts.of(other.id()).body(word).visibility("followers").createdAt(at(2)).save();
      workouts.of(other.id()).body(word).visibility("private").createdAt(at(3)).save();
      long visible = workouts.of(other.id()).body(word).createdAt(at(4)).save();
      long mine = workouts.of(me.id()).body(word).visibility("private").createdAt(at(5)).save();

      search(me, "q=" + word)
          .andExpect(jsonPath("$.items[*].id").value(contains((int) mine, (int) visible)));
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"", "q=", "q=%20%20", "tag=", "q=&tag="})
    void 条件が1つもなければ400(String query) throws Exception {
      Account me = accounts.signup();

      search(me, query)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[0].field").value("q"));
    }

    @Test
    void キーワードは50文字まで_51文字は400() throws Exception {
      Account me = accounts.signup();

      search(me, "q=" + "あ".repeat(50)).andExpect(status().isOk());
      search(me, "q=" + "あ".repeat(51))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("q"))
          .andExpect(jsonPath("$.errors[0].message").value("キーワードは1〜50文字で入力してください"));
    }

    /** docs/test-plan.md 4.7。結果の数によらず SQL の数が同じ */
    @Test
    void 結果の数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      save(me, word, 1);
      int one =
          sqlCounter.count(
              () -> search(me, "q=" + word).andExpect(jsonPath("$.items", hasSize(1))));
      for (int i = 2; i <= 5; i++) {
        save(me, word, i);
      }

      assertThat(one).isPositive();
      assertThat(
              sqlCounter.count(
                  () -> search(me, "q=" + word).andExpect(jsonPath("$.items", hasSize(5)))))
          .isEqualTo(one);
    }
  }

  @Nested
  class よく使うハッシュタグ_A55 {

    @Test
    void 直近50件の記録のハッシュタグを_多い順_同じなら最近使った順に10個まで() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      // 51件目より古い記録のハッシュタグは数えない（数えると、4回使った「古い」が一番多くなる）
      for (int i = -2; i <= 1; i++) {
        save(me, "#古い", i);
      }
      // 2〜50件目：a を3回、b を2回、c〜l を1回ずつ（c が一番古く、l が一番新しい）
      int minute = 2;
      for (String tag : List.of("a", "a", "a", "b", "b")) {
        save(me, "#" + tag, minute++);
      }
      for (char c = 'c'; c <= 'l'; c++) {
        save(me, "#" + c, minute++);
      }
      while (minute <= 51) {
        save(me, "ハッシュタグなし", minute++);
      }
      // ほかの人のハッシュタグは数えない
      save(other, "#a #他人", 60);

      mockMvc
          .perform(get("/api/hashtags/mine").header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(status().isOk())
          .andExpect(
              jsonPath("$[*]").value(contains("a", "b", "l", "k", "j", "i", "h", "g", "f", "e")));
    }

    /** docs/test-plan.md 4.7。1個と上限の10個で比べる */
    @Test
    void 件数によらずSQLの数が同じ_1個と10個() throws Exception {
      Account me = accounts.signup();
      save(me, "#a", 0);
      int one = sqlCounter.count(() -> mine(me).andExpect(jsonPath("$", hasSize(1))));
      for (char c = 'b'; c <= 'j'; c++) {
        save(me, "#" + c, c - 'a');
      }

      assertThat(one).isPositive();
      assertThat(sqlCounter.count(() -> mine(me).andExpect(jsonPath("$", hasSize(10)))))
          .isEqualTo(one);
    }

    private org.springframework.test.web.servlet.ResultActions mine(Account account)
        throws Exception {
      return mockMvc.perform(
          get("/api/hashtags/mine").header(HttpHeaders.AUTHORIZATION, account.bearer()));
    }

    @Test
    void ハッシュタグを使っていなければ空() throws Exception {
      Account me = accounts.signup();
      save(me, "なし", 1);

      mockMvc
          .perform(get("/api/hashtags/mine").header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(jsonPath("$", hasSize(0)));
    }
  }

  @Test
  void ログインしていなければ401() throws Exception {
    mockMvc.perform(get("/api/workouts/search?q=a")).andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/hashtags/mine")).andExpect(status().isUnauthorized());
  }

  // ===== 補助 =====

  /** 本文つきの記録を、決まった日時（基準から minute 分後）に保存する */
  private long save(Account account, String body, int minute) {
    return workouts.of(account.id()).body(body).createdAt(at(minute)).save();
  }

  private static OffsetDateTime at(int minute) {
    return OffsetDateTime.parse("2026-11-20T19:00:00+09:00").plusMinutes(minute);
  }

  private long exerciseId(String name) {
    return dsl.select(EXERCISES.ID)
        .from(EXERCISES)
        .where(EXERCISES.NAME.eq(name))
        .and(EXERCISES.OWNER_ID.isNull())
        .fetchSingle()
        .value1();
  }

  private static String toFullWidth(String text) {
    StringBuilder builder = new StringBuilder();
    text.chars().forEach(c -> builder.append((char) (c >= '!' && c <= '~' ? c + 0xFEE0 : c)));
    return builder.toString();
  }

  /**
   * @param query クエリの文字（{@code q=a&tag=b}。値は URL エンコードしたもの）。MockMvc に URL の文字として渡すと %
   *     がもう一度エンコードされるので、 デコードしてパラメータとして渡す
   */
  private ResultActions search(Account account, String query) throws Exception {
    var request = get("/api/workouts/search").header(HttpHeaders.AUTHORIZATION, account.bearer());
    for (String pair : query.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      String[] kv = pair.split("=", 2);
      request.param(
          kv[0],
          java.net.URLDecoder.decode(
              kv.length > 1 ? kv[1] : "", java.nio.charset.StandardCharsets.UTF_8));
    }
    return mockMvc.perform(request);
  }

  private ResultActions create(Account account, String body) throws Exception {
    return mockMvc.perform(
        multipart("/api/workouts")
            .file(data(body, false))
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions update(Account account, long id, String body) throws Exception {
    return mockMvc.perform(
        multipart(HttpMethod.PUT, "/api/workouts/" + id)
            .file(data(body, true))
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  /**
   * @param edit 編集（A-22）なら true。残す画像（keepImageIds）を空で送る
   */
  private MockMultipartFile data(String body, boolean edit) throws Exception {
    Map<String, Object> data = new java.util.HashMap<>();
    data.put("performedOn", "2026-11-20");
    data.put("body", body);
    data.put("visibility", "public");
    data.put("weightUnit", "kg");
    data.put("distanceUnit", "km");
    data.put("exercises", List.of(Map.of("exerciseId", 8, "sets", List.of(Map.of("reps", 20)))));
    if (edit) {
      data.put("keepImageIds", List.of());
    }
    return new MockMultipartFile(
        "data", "", MediaType.APPLICATION_JSON_VALUE, objectMapper.writeValueAsBytes(data));
  }

  private tools.jackson.databind.JsonNode json(ResultActions result) throws Exception {
    return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
  }
}
