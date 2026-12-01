package com.okimoto.fitlog.user;

import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * ユーザー検索（A-83。docs/api.md、前回の SNS アプリの A-70 と同じ決まり。docs/test-plan.md 5.1 のユーザー検索のキーワード・4.7）。
 *
 * <p>ほかのテストのユーザーと混ざらないよう、テストごとに違う語でユーザー名・表示名を作る
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserSearchIntegrationTest {

  private static int seq = 0;

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private SqlCounter sqlCounter;

  private TestAccounts accounts;

  /** このテストだけの語（英小文字。ユーザー名に使える） */
  private String word;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
    word = "us" + Long.toString(System.nanoTime() % 1_000_000_000L, 36) + (++seq);
  }

  @Test
  void ユーザー名の完全一致_前方一致_それ以外の順で_同じ順位はユーザー名の順() throws Exception {
    Account me = accounts.signup();
    Account exact = user(word, "完全一致");
    Account prefixB = user(word + "_b", "前方一致");
    Account prefixA = user(word + "_a", "前方一致");
    Account middle = user("x_" + word, "途中");
    Account byName = user("zz" + seq + "n" + System.nanoTime() % 100000, word + "さん");
    user("zz" + seq + "o" + System.nanoTime() % 100000, "関係ない人");

    search(me, word)
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.items[*].username")
                .value(
                    contains(
                        exact.username(),
                        prefixA.username(),
                        prefixB.username(),
                        middle.username(),
                        byName.username())))
        .andExpect(jsonPath("$.hasNext").value(false));
  }

  @Test
  void 大文字小文字を区別せず_前後の空白と先頭のアットを除く() throws Exception {
    Account me = accounts.signup();
    Account target = user(word, "表示名");

    for (String q : List.of(word.toUpperCase(), "  @" + word + "  ", "@" + word)) {
      search(me, q).andExpect(jsonPath("$.items[*].username").value(contains(target.username())));
    }
  }

  @Test
  void 表示名の日本語も部分一致で探し_記号は普通の文字として探す() throws Exception {
    Account me = accounts.signup();
    Account percent = user(word + "p", word + "100%の人");
    user(word + "q", word + "100点の人");
    Account underscore = user(word + "_r", "アンダーバー");
    user(word + "xs", "ほか");

    search(me, word + "100%")
        .andExpect(jsonPath("$.items[*].username").value(contains(percent.username())));
    search(me, word + "_")
        .andExpect(jsonPath("$.items[*].username").value(contains(underscore.username())));
  }

  @Test
  void 行はフォロー一覧と同じ形で_自分から見た状態と自分かを付ける() throws Exception {
    Account me = user(word + "me", "自分");
    Account following = user(word + "f", "フォロー中");
    Account requested = user(word + "r", "リクエスト中");
    accounts.makePrivate(requested);
    follow(me, following, "accepted");
    follow(me, requested, "pending");

    search(me, word)
        .andExpect(jsonPath("$.items[0].username").value(following.username()))
        .andExpect(jsonPath("$.items[0].followStatus").value("following"))
        .andExpect(jsonPath("$.items[0].me").value(false))
        .andExpect(jsonPath("$.items[0].displayName").value("フォロー中"))
        .andExpect(jsonPath("$.items[1].me").value(true))
        .andExpect(jsonPath("$.items[0].isPrivate").value(false))
        .andExpect(jsonPath("$.items[2].followStatus").value("requested"))
        // 鍵アカウントか（画面は鍵のマークと「フォローをリクエスト」に使う）
        .andExpect(jsonPath("$.items[2].isPrivate").value(true));
  }

  @Test
  void キーワードありは20件ずつ_続きはカーソルで取る() throws Exception {
    Account me = accounts.signup();
    List<String> usernames = new ArrayList<>();
    for (int i = 10; i <= 30; i++) {
      usernames.add(user(word + "_" + i, "たくさん").username());
    }

    String cursor =
        objectMapper
            .readTree(
                search(me, word)
                    .andExpect(jsonPath("$.items", hasSize(20)))
                    .andExpect(jsonPath("$.items[0].username").value(usernames.getFirst()))
                    .andExpect(jsonPath("$.hasNext").value(true))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("nextCursor")
            .asString();
    searchPage(me, word, cursor)
        .andExpect(jsonPath("$.items[*].username").value(contains(usernames.getLast())))
        .andExpect(jsonPath("$.hasNext").value(false));
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"", "  ", "@", " @ "})
  void キーワードが空なら_最近参加したユーザーを新しい順に返す(String q) throws Exception {
    Account me = accounts.signup();
    Account older = user(word + "o", "前に登録");
    Account newer = user(word + "n", "あとで登録");
    registeredAt(older, 1);
    registeredAt(newer, 2);

    search(me, q)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].username").value(newer.username()))
        .andExpect(jsonPath("$.items[1].username").value(older.username()));
  }

  @Test
  void 最近参加したユーザーも_続きはカーソルで取る() throws Exception {
    Account me = accounts.signup();
    List<Account> users = new ArrayList<>();
    for (int i = 1; i <= 21; i++) {
      Account user = user(word + "_" + i, "新しい人");
      registeredAt(user, i);
      users.add(user);
    }

    String cursor =
        objectMapper
            .readTree(
                search(me, "")
                    .andExpect(jsonPath("$.items", hasSize(20)))
                    .andExpect(jsonPath("$.items[0].username").value(users.getLast().username()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("nextCursor")
            .asString();
    searchPage(me, "", cursor)
        .andExpect(jsonPath("$.items[0].username").value(users.getFirst().username()));
  }

  @Test
  void キーワードは50文字まで_アットを除いて数える_51文字は400() throws Exception {
    Account me = accounts.signup();

    search(me, "あ".repeat(50)).andExpect(status().isOk());
    search(me, "@" + "あ".repeat(50)).andExpect(status().isOk());
    search(me, "あ".repeat(51))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("q"))
        .andExpect(jsonPath("$.errors[0].message").value("キーワードは50文字以内で入力してください"));
  }

  @Test
  void カーソルの形が違えば400_キーワードありとなしのカーソルは取り違えない() throws Exception {
    Account me = accounts.signup();
    for (int i = 0; i < 21; i++) {
      user(word + "_" + (10 + i), "人");
    }
    String keywordCursor =
        objectMapper
            .readTree(search(me, word).andReturn().getResponse().getContentAsString())
            .get("nextCursor")
            .asString();

    searchPage(me, word, "broken").andExpect(status().isBadRequest());
    searchPage(me, "", keywordCursor)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("cursor"));
  }

  /** docs/test-plan.md 4.7。結果の数によらず SQL の数が同じ */
  @Test
  void 結果の数によらずSQLの数が同じ() throws Exception {
    Account me = accounts.signup();
    user(word + "_1", "人");
    int one = sqlCounter.count(() -> search(me, word).andExpect(jsonPath("$.items", hasSize(1))));
    for (int i = 2; i <= 5; i++) {
      user(word + "_" + i, "人");
    }

    assertThat(one).isPositive();
    assertThat(sqlCounter.count(() -> search(me, word).andExpect(jsonPath("$.items", hasSize(5)))))
        .isEqualTo(one);
  }

  @Test
  void ログインしていなければ401() throws Exception {
    mockMvc.perform(get("/api/users/search?q=a")).andExpect(status().isUnauthorized());
  }

  // ===== 補助 =====

  /** ユーザー名と表示名を決めてユーザーを作る（登録してから DB で書き換える） */
  private Account user(String username, String displayName) throws Exception {
    Account account = accounts.signup();
    dsl.update(USERS)
        .set(USERS.USERNAME, username)
        .set(USERS.DISPLAY_NAME, displayName)
        .where(USERS.ID.eq(account.id()))
        .execute();
    return new Account(account.id(), username, account.token());
  }

  /**
   * 登録日時を、ほかのテスト（時計を進めて作ったユーザーを含む）より新しくする。あとから動いたテストほど先の日時にする（seq の年だけ先）
   *
   * @param second テストの中での順（大きいほど新しい）
   */
  private void registeredAt(Account account, int second) {
    dsl.update(USERS)
        .set(
            USERS.CREATED_AT,
            OffsetDateTime.parse("2100-01-01T00:00:00Z").plusYears(seq).plusSeconds(second))
        .where(USERS.ID.eq(account.id()))
        .execute();
  }

  private void follow(Account follower, Account followee, String status) {
    dsl.insertInto(FOLLOWS)
        .set(FOLLOWS.FOLLOWER_ID, follower.id())
        .set(FOLLOWS.FOLLOWEE_ID, followee.id())
        .set(FOLLOWS.STATUS, status)
        .set(FOLLOWS.CREATED_AT, OffsetDateTime.now())
        .set(FOLLOWS.ACCEPTED_AT, "accepted".equals(status) ? OffsetDateTime.now() : null)
        .execute();
  }

  private ResultActions search(Account account, String q) throws Exception {
    return searchPage(account, q, null);
  }

  private ResultActions searchPage(Account account, String q, String cursor) throws Exception {
    var request =
        get("/api/users/search").param("q", q).header(HttpHeaders.AUTHORIZATION, account.bearer());
    if (cursor != null) {
      request.param("cursor", cursor);
    }
    return mockMvc.perform(request);
  }
}
