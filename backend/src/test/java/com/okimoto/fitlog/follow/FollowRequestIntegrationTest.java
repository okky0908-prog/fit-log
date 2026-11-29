package com.okimoto.fitlog.follow;

import static com.okimoto.fitlog.jooq.Tables.NOTIFICATIONS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * フォローのリクエストの一覧・承認・拒否（A-74〜A-76）と、設定の鍵アカウントの切り替え（A-13 の isPrivate）（docs/api.md、docs/test-plan.md
 * 5.8 の状態遷移の表・4.6・4.7）
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FollowRequestIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private SqlCounter sqlCounter;
  @Autowired private TransactionTemplate transactions;
  @Autowired private UserRepository userRepository;

  private TestAccounts accounts;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
  }

  @Nested
  class リクエスト一覧_A74 {

    @Test
    void 自分へのリクエストだけを新しい順に返す_承認済みのフォロワーとほかの人へのリクエストは出ない() throws Exception {
      Account me = accounts.signup();
      Account follower = accounts.signup();
      Account older = accounts.signup();
      Account newer = accounts.signup();
      Account other = accounts.signup();
      // 鍵アカウントにする前のフォローは承認済み
      follow(follower, me.username());
      accounts.makePrivate(me);
      accounts.makePrivate(other);
      follow(older, me.username());
      follow(newer, me.username());
      follow(newer, other.username());
      // 自分も相手をフォローしているなら、自分から見た状態を付ける
      follow(me, newer.username());

      requests(me, null)
          .andExpect(status().isOk())
          .andExpect(
              jsonPath("$.items[*].username").value(contains(newer.username(), older.username())))
          .andExpect(jsonPath("$.items[0].displayName").value("表示名"))
          .andExpect(jsonPath("$.items[0].followStatus").value("following"))
          .andExpect(jsonPath("$.items[0].me").value(false))
          .andExpect(jsonPath("$.items[1].followStatus").value("none"))
          .andExpect(jsonPath("$.hasNext").value(false))
          .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    @Test
    void 一度に20件ずつ返し_続きはカーソルで取る() throws Exception {
      Account me = accounts.signup();
      accounts.makePrivate(me);
      List<String> requesters = new ArrayList<>();
      for (int i = 0; i < 21; i++) {
        Account requester = accounts.signup();
        follow(requester, me.username());
        requesters.add(requester.username());
      }

      String cursor =
          objectMapper
              .readTree(
                  requests(me, null)
                      .andExpect(jsonPath("$.items", hasSize(20)))
                      .andExpect(jsonPath("$.items[0].username").value(requesters.get(20)))
                      .andExpect(jsonPath("$.hasNext").value(true))
                      .andReturn()
                      .getResponse()
                      .getContentAsString())
              .get("nextCursor")
              .asString();
      requests(me, cursor)
          .andExpect(jsonPath("$.items[*].username").value(contains(requesters.getFirst())))
          .andExpect(jsonPath("$.hasNext").value(false));
      requests(me, "壊れた").andExpect(status().isBadRequest());
    }

    /** docs/test-plan.md 4.7。リクエストの数によらず SQL の数が同じ */
    @Test
    void リクエストの数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      accounts.makePrivate(me);
      follow(accounts.signup(), me.username());
      int one =
          sqlCounter.count(() -> requests(me, null).andExpect(jsonPath("$.items", hasSize(1))));
      for (int i = 0; i < 4; i++) {
        follow(accounts.signup(), me.username());
      }

      assertThat(one).isPositive();
      assertThat(
              sqlCounter.count(() -> requests(me, null).andExpect(jsonPath("$.items", hasSize(5)))))
          .isEqualTo(one);
    }
  }

  @Nested
  class 承認_A75 {

    @Test
    void 承認すると相手がフォロワーになり_相手にfollow_acceptedが届き_follow_requestの通知は消える() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(me);
      follow(sato, me.username());
      awaitTypes(me, List.of("follow_request"));

      approve(me, sato.username()).andExpect(status().isNoContent());

      profile(sato, me.username())
          .andExpect(jsonPath("$.followStatus").value("following"))
          .andExpect(jsonPath("$.followerCount").value(1))
          .andExpect(jsonPath("$.canViewRecords").value(true));
      awaitTypes(sato, List.of("follow_accepted"));
      assertThat(actorOfLast(sato)).isEqualTo(me.id());
      assertThat(types(me)).isEmpty();
      unreadCount(me).andExpect(jsonPath("$.followRequestCount").value(0));
      requests(me, null).andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void リクエストがなければ404_フォロー中_取り消されたあと_2回目_いないユーザー_自分() throws Exception {
      Account me = accounts.signup();
      Account follower = accounts.signup();
      Account canceled = accounts.signup();
      Account twice = accounts.signup();
      follow(follower, me.username());
      accounts.makePrivate(me);
      follow(canceled, me.username());
      unfollow(canceled, me.username());
      follow(twice, me.username());
      approve(me, twice.username()).andExpect(status().isNoContent());

      for (String username :
          List.of(
              follower.username(),
              canceled.username(),
              twice.username(),
              "no_such_user",
              me.username())) {
        approve(me, username)
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("FOLLOW_REQUEST_NOT_FOUND"));
      }
    }

    @Test
    void ほかの人へのリクエストは承認できない() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(other);
      follow(sato, other.username());

      approve(me, sato.username()).andExpect(status().isNotFound());
      profile(sato, other.username()).andExpect(jsonPath("$.followStatus").value("requested"));
    }

    /** docs/test-plan.md 4.6。同時に2回承認しても、承認は1回で通知も1件 */
    @Test
    void 同時に2回承認しても_1回だけ成功し通知は1件() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(me);
      follow(sato, me.username());
      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        List<Future<Integer>> results =
            List.of(1, 2).stream()
                .map(i ->
                    executor.submit(() -> {
                      start.await();
                      return approve(me, sato.username()).andReturn().getResponse().getStatus();
                    }))
                .toList();
        start.countDown();
        assertThat(List.of(results.get(0).get(), results.get(1).get()))
            .containsExactlyInAnyOrder(204, 404);
      }

      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(() -> assertThat(types(sato)).containsExactly("follow_accepted"));
    }

    @Test
    void 承認の直後に相手が解除しても_follow_acceptedは残らない() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(me);
      follow(sato, me.username());

      approve(me, sato.username());
      unfollow(sato, me.username());

      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(() -> assertThat(types(sato)).isEmpty());
    }
  }

  @Nested
  class 拒否_A76 {

    @Test
    void 拒否するとなしになり_follow_requestの通知が消え_相手には届かない_もう一度リクエストできる() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(me);
      follow(sato, me.username());
      awaitTypes(me, List.of("follow_request"));

      reject(me, sato.username()).andExpect(status().isNoContent());

      profile(sato, me.username())
          .andExpect(jsonPath("$.followStatus").value("none"))
          .andExpect(jsonPath("$.followerCount").value(0));
      assertThat(types(me)).isEmpty();
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(() -> assertThat(types(sato)).isEmpty());
      follow(sato, me.username()).andExpect(jsonPath("$.followStatus").value("requested"));
    }

    @Test
    void リクエストがなければ404_フォロー中のフォロワーは拒否で消えない() throws Exception {
      Account me = accounts.signup();
      Account follower = accounts.signup();
      follow(follower, me.username());
      accounts.makePrivate(me);

      reject(me, follower.username())
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("FOLLOW_REQUEST_NOT_FOUND"));
      reject(me, "no_such_user").andExpect(status().isNotFound());
      profile(follower, me.username()).andExpect(jsonPath("$.followStatus").value("following"));
    }
  }

  @Nested
  class 鍵アカウントの切り替え_A13 {

    @Test
    void 鍵アカウントにすると_新しいフォローはリクエストになり_今のフォロワーはそのまま() throws Exception {
      Account me = accounts.signup();
      Account follower = accounts.signup();
      Account newcomer = accounts.signup();
      follow(follower, me.username());

      settings(me, "{\"isPrivate\": true}")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.username").value(me.username()))
          .andExpect(jsonPath("$.isPrivate").value(true));

      profile(follower, me.username()).andExpect(jsonPath("$.followStatus").value("following"));
      follow(newcomer, me.username()).andExpect(jsonPath("$.followStatus").value("requested"));
      mockMvc
          .perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, me.bearer()))
          .andExpect(jsonPath("$.isPrivate").value(true));
    }

    /** docs/test-plan.md 5.8「相手が鍵アカウントをやめる」。3人からのリクエストで確かめる */
    @Test
    void 鍵アカウントをやめると_承認待ちをすべて承認し_通知は1件ずつ承認したときと同じ() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      accounts.makePrivate(me);
      accounts.makePrivate(other);
      List<Account> requesters = List.of(accounts.signup(), accounts.signup(), accounts.signup());
      for (Account requester : requesters) {
        follow(requester, me.username());
      }
      // ほかの人へのリクエストはそのまま
      follow(requesters.getFirst(), other.username());
      awaitTypes(me, List.of("follow_request", "follow_request", "follow_request"));

      settings(me, "{\"isPrivate\": false}")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.isPrivate").value(false));

      for (Account requester : requesters) {
        profile(requester, me.username()).andExpect(jsonPath("$.followStatus").value("following"));
        awaitTypes(requester, List.of("follow_accepted"));
        assertThat(actorOfLast(requester)).isEqualTo(me.id());
      }
      assertThat(types(me)).isEmpty();
      profile(me, me.username()).andExpect(jsonPath("$.followerCount").value(3));
      profile(requesters.getFirst(), other.username())
          .andExpect(jsonPath("$.followStatus").value("requested"));
      // 鍵アカウントでなくなったので、新しいフォローはすぐ承認済み
      follow(accounts.signup(), me.username())
          .andExpect(jsonPath("$.followStatus").value("following"));
    }

    /**
     * docs/test-plan.md 4.6。鍵アカウントをやめている途中（ユーザーの行をロックしている間）に来たフォローは、やめ終わるのを待ってから
     * 「鍵アカウントでない」として承認済みで作る（承認待ちが残らない）
     */
    @Test
    void 鍵アカウントをやめている途中に来たフォローは_やめ終わるのを待って承認済みになる() throws Exception {
      Account me = accounts.signup();
      Account sato = accounts.signup();
      accounts.makePrivate(me);
      CountDownLatch locked = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        Future<?> switching =
            executor.submit(() ->
                transactions.executeWithoutResult(status -> {
                  userRepository.lockById(me.id());
                  userRepository.updatePrivacy(me.id(), false);
                  locked.countDown();
                  try {
                    release.await();
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }
                }));
        locked.await();
        Future<String> following =
            executor.submit(
                () -> follow(sato, me.username()).andReturn().getResponse().getContentAsString());
        // フォローが、ユーザーの行のロックが外れるのを待っている
        await().atMost(Duration.ofSeconds(5)).until(() -> lockWaits() > 0);
        release.countDown();
        switching.get();

        assertThat(following.get()).contains("\"following\"");
      }
      requests(me, null).andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void 同じ値を送っても_送らなくても_エラーにせず今の設定を返す() throws Exception {
      Account me = accounts.signup();

      settings(me, "{\"isPrivate\": false}")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.isPrivate").value(false));
      settings(me, "{}").andExpect(status().isOk()).andExpect(jsonPath("$.isPrivate").value(false));
      settings(me, "{\"isPrivate\": true}");
      settings(me, "{\"isPrivate\": true}")
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.isPrivate").value(true));
    }

    @Test
    void 真偽値でなければ400() throws Exception {
      Account me = accounts.signup();

      settings(me, "{\"isPrivate\": \"yes\"}").andExpect(status().isBadRequest());
    }
  }

  @Test
  void ログインしていなければ_どれも401() throws Exception {
    mockMvc.perform(get("/api/follow-requests")).andExpect(status().isUnauthorized());
    mockMvc.perform(post("/api/follow-requests/sato/approve")).andExpect(status().isUnauthorized());
    mockMvc.perform(delete("/api/follow-requests/sato")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            patch("/api/account/settings")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"isPrivate\": true}"))
        .andExpect(status().isUnauthorized());
  }

  // ===== 補助 =====

  private ResultActions requests(Account account, String cursor) throws Exception {
    var request = get("/api/follow-requests").header(HttpHeaders.AUTHORIZATION, account.bearer());
    if (cursor != null) {
      request.param("cursor", cursor);
    }
    return mockMvc.perform(request);
  }

  private ResultActions approve(Account account, String username) throws Exception {
    return mockMvc.perform(
        post("/api/follow-requests/" + username + "/approve")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions reject(Account account, String username) throws Exception {
    return mockMvc.perform(
        delete("/api/follow-requests/" + username)
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions settings(Account account, String body) throws Exception {
    return mockMvc.perform(
        patch("/api/account/settings")
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions follow(Account account, String username) throws Exception {
    return mockMvc.perform(
        post("/api/users/" + username + "/follow")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions unfollow(Account account, String username) throws Exception {
    return mockMvc.perform(
        delete("/api/users/" + username + "/follow")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions profile(Account account, String username) throws Exception {
    return mockMvc.perform(
        get("/api/users/" + username).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions unreadCount(Account account) throws Exception {
    return mockMvc.perform(
        get("/api/notifications/unread-count").header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  /** 受け取った通知の種類（古い順） */
  private List<String> types(Account recipient) {
    return dsl.select(NOTIFICATIONS.TYPE)
        .from(NOTIFICATIONS)
        .where(NOTIFICATIONS.RECIPIENT_ID.eq(recipient.id()))
        .orderBy(NOTIFICATIONS.ID)
        .fetch(NOTIFICATIONS.TYPE);
  }

  /** 一番新しい通知の、操作した人 */
  private Long actorOfLast(Account recipient) {
    return dsl.select(NOTIFICATIONS.ACTOR_ID)
        .from(NOTIFICATIONS)
        .where(NOTIFICATIONS.RECIPIENT_ID.eq(recipient.id()))
        .orderBy(NOTIFICATIONS.ID.desc())
        .limit(1)
        .fetchOne(NOTIFICATIONS.ACTOR_ID);
  }

  /** ロックが外れるのを待っている DB の接続の数 */
  private int lockWaits() {
    return dsl.fetch(
            "select count(*) from pg_stat_activity"
                + " where wait_event_type = 'Lock' and datname = current_database()")
        .get(0)
        .get(0, Integer.class);
  }

  /** 通知は保存の確定後に別のスレッドで作るので、できるのを待つ */
  private void awaitTypes(Account recipient, List<String> expected) {
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(types(recipient)).isEqualTo(expected));
  }
}
