package com.okimoto.fitlog.auth;

import static com.okimoto.fitlog.jooq.Tables.PASSWORD_RESET_TOKENS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.mail.repository.MailSendLogRepository;
import com.okimoto.fitlog.mail.repository.MailType;
import com.okimoto.fitlog.support.MailpitClient;
import com.okimoto.fitlog.support.MailpitClient.Mail;
import com.okimoto.fitlog.support.MutableClock;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * パスワードのリセット（A-08・A-09）を、API から DB・Mailpit まで通して確かめる。状態遷移は docs/test-plan.md
 * 5.7「再設定用のトークン」、送信の上限と同じ応答は 4.8、同時の操作は 4.6。
 *
 * <p>A-08 のメールは別のスレッドで送るので、届くのを Awaitility で待つ。DB と Mailpit はテスト全体で共有するので、テストごとに違うアドレスを使う
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordResetIntegrationTest {

  private static final Instant START = Instant.parse("2026-12-02T03:00:00Z");
  private static final MutableClock CLOCK = new MutableClock(START);
  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final Pattern LINK =
      Pattern.compile("http://localhost:5173/password-reset/confirm\\?token=(\\S+)");
  private static final String SUBJECT = "【FIT LOG】パスワードの再設定";
  private static final String OLD_PASSWORD = "password123";
  private static final String NEW_PASSWORD = "new-password-456";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private MailSendLogRepository mailSendLogRepository;
  @Autowired private DSLContext dsl;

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
    CLOCK.set(START);
  }

  // ===== A-08 申請 =====

  @Test
  void 登録されていれば_未確認でも再設定のリンクが届き_新しいパスワードでログインできる() throws Exception {
    User user = signup();

    request(user.email()).andExpect(status().isAccepted()).andExpect(content().string(""));
    Mail mail = awaitResetMails(user.email(), 1).getFirst();
    assertThat(mail.text()).contains("30分");

    confirm(tokenIn(mail), NEW_PASSWORD).andExpect(status().isNoContent());

    login(user.email(), NEW_PASSWORD).andExpect(status().isOk());
    login(user.email(), OLD_PASSWORD)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
  }

  @Test
  void 前後の空白と大文字は_登録したアドレスにそろえて送る() throws Exception {
    User user = signup();

    request("  " + user.email().toUpperCase() + " ").andExpect(status().isAccepted());

    awaitResetMails(user.email(), 1);
  }

  @Test
  void 登録されていないアドレスでも同じ202と同じ本文を返し_メールは送らず送信の記録も残さない() throws Exception {
    User user = signup();
    String unknown = "unknown_" + user.email();

    String registered = request(user.email()).andReturn().getResponse().getContentAsString();
    request(unknown).andExpect(status().isAccepted()).andExpect(content().string(registered));

    awaitResetMails(user.email(), 1);
    assertThat(MailpitClient.messagesTo(unknown)).isEmpty();
    assertThat(
            mailSendLogRepository.countSentAfter(unknown, OffsetDateTime.now(CLOCK).minusHours(1)))
        .isZero();
  }

  /** ログイン（A-02）と同じく、空かどうかだけを確かめる。形の違うアドレスは登録されていないアドレスと同じ 202 */
  @Test
  void 空なら400_形の違うアドレスは202() throws Exception {
    for (String email : new String[] {"", "   "}) {
      request(email)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[0].field").value("email"))
          .andExpect(jsonPath("$.errors[0].message").value("メールアドレスを入力してください"));
    }
    mockMvc
        .perform(
            post("/api/auth/password-reset").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    request("yamada").andExpect(status().isAccepted());
  }

  /** docs/test-plan.md 4.8。確認メールとリセットメールは、同じアドレスなら合わせて数える。上限を超えても 202 */
  @Test
  void 確認メールと合わせて1時間に5通まで_6通目は202で届かず_1時間たてばまた送れる() throws Exception {
    User user = signup();
    awaitMails(user.email(), 1); // 新規登録の確認メール

    for (int i = 0; i < 4; i++) {
      request(user.email()).andExpect(status().isAccepted());
    }
    awaitResetMails(user.email(), 4);
    request(user.email()).andExpect(status().isAccepted());

    // 6通目は送らない（送信の記録が増えないことを、別のスレッドの処理が終わるまで確かめる）
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(3))
        .until(() -> MailpitClient.messagesTo(user.email()).size() == 5);

    // 1通目（新規登録の確認メール）からちょうど1時間たてば、6通目を送れる
    CLOCK.advance(Duration.ofHours(1));
    request(user.email()).andExpect(status().isAccepted());
    awaitResetMails(user.email(), 5);
  }

  /** docs/test-plan.md 4.6。4通送ったアドレスに同時に2回申請しても、送るのは1通だけ（合計5通） */
  @Test
  void 四通送ったアドレスに同時に2回申請しても_送るのは1通だけ() throws Exception {
    User user = signup();
    awaitMails(user.email(), 1);
    for (int i = 0; i < 3; i++) {
      mailSendLogRepository.insert(user.email(), MailType.VERIFY_EMAIL, OffsetDateTime.now(CLOCK));
    }

    List<Integer> statuses =
        together(
            () -> request(user.email()).andReturn().getResponse().getStatus(),
            () -> request(user.email()).andReturn().getResponse().getStatus());

    assertThat(statuses).containsExactly(202, 202);
    awaitResetMails(user.email(), 1);
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(3))
        .until(() -> MailpitClient.messagesTo(user.email()).size() == 2);
    assertThat(
            mailSendLogRepository.countSentAfter(
                user.email(), OffsetDateTime.now(CLOCK).minusHours(1)))
        .isEqualTo(5);
  }

  @Test
  void 再設定用のトークンはDBにハッシュだけが入り_期限は30分() throws Exception {
    User user = signup();
    request(user.email());
    String token = tokenIn(awaitResetMails(user.email(), 1).getFirst());

    var saved =
        dsl.select(PASSWORD_RESET_TOKENS.TOKEN_HASH, PASSWORD_RESET_TOKENS.EXPIRES_AT)
            .from(PASSWORD_RESET_TOKENS)
            .join(USERS)
            .on(USERS.ID.eq(PASSWORD_RESET_TOKENS.USER_ID))
            .where(USERS.EMAIL.eq(user.email()))
            .fetchSingle();
    assertThat(saved.value1()).isEqualTo(sha256(token)).isNotEqualTo(token);
    assertThat(saved.value2().toInstant()).isEqualTo(START.plus(Duration.ofMinutes(30)));
  }

  // ===== A-09 再設定 =====

  @Test
  void 再設定したら_ほかの端末のリフレッシュトークンは使えず_ログイン状態にはしない() throws Exception {
    User user = signup();
    Cookie otherDevice = user.refreshCookie();
    String token = issueToken(user);

    MvcResult result = confirm(token, NEW_PASSWORD).andExpect(status().isNoContent()).andReturn();

    assertThat(result.getResponse().getContentAsString()).isEmpty();
    assertThat(result.getResponse().getCookie("refresh_token")).isNull();
    mockMvc
        .perform(post("/api/auth/refresh").cookie(otherDevice))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void 一度使ったリンクはもう使えない() throws Exception {
    User user = signup();
    String token = issueToken(user);
    confirm(token, NEW_PASSWORD).andExpect(status().isNoContent());

    confirm(token, "another-password-789")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    login(user.email(), NEW_PASSWORD).andExpect(status().isOk());
  }

  @Test
  void 再設定したら_まだ使っていないほかのリンクも使えなくなる() throws Exception {
    User user = signup();
    request(user.email());
    request(user.email());
    List<Mail> mails = awaitResetMails(user.email(), 2);

    confirm(tokenIn(mails.get(0)), NEW_PASSWORD).andExpect(status().isNoContent());

    confirm(tokenIn(mails.get(1)), "another-password-789")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
  }

  /** 発行からちょうど30分で使えなくなる。1秒前は使える（docs/test-plan.md 3章「トークンの期限」） */
  @Test
  void 期限の1秒前は使え_ちょうど30分では使えない() throws Exception {
    User early = signup();
    User late = signup();
    String earlyToken = issueToken(early);
    String lateToken = issueToken(late);

    CLOCK.advance(Duration.ofMinutes(30));
    confirm(lateToken, NEW_PASSWORD)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

    CLOCK.advance(Duration.ofSeconds(-1));
    confirm(earlyToken, NEW_PASSWORD).andExpect(status().isNoContent());
    login(late.email(), OLD_PASSWORD).andExpect(status().isOk());
  }

  @Test
  void 新しいパスワードが規則に合わなければ400で_リンクは使えるまま() throws Exception {
    User user = signup();
    String token = issueToken(user);

    for (String password : new String[] {"1234567", "a".repeat(73), "あ".repeat(25)}) {
      confirm(token, password)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
    }
    login(user.email(), OLD_PASSWORD).andExpect(status().isOk());

    // 8文字・72文字はちょうど使える。もう一度同じリンクで再設定できる
    confirm(token, "a".repeat(72)).andExpect(status().isNoContent());
    login(user.email(), "a".repeat(72)).andExpect(status().isOk());
  }

  @Test
  void 形の壊れたトークン_空_なしは400のINVALID_TOKEN() throws Exception {
    for (String body :
        new String[] {
          json(Map.of("token", "not-a-token", "newPassword", NEW_PASSWORD)),
          json(Map.of("token", "", "newPassword", NEW_PASSWORD)),
          json(Map.of("newPassword", NEW_PASSWORD))
        }) {
      mockMvc
          .perform(
              post("/api/auth/password-reset/confirm")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }
  }

  /** 2つの端末で同時に同じリンクを使っても、再設定は1回だけ（docs/database.md password_reset_tokens） */
  @Test
  void 同じリンクを同時に2回使っても_1回だけ成功する() throws Exception {
    User user = signup();
    String token = issueToken(user);

    List<Integer> statuses =
        together(
            () -> confirm(token, "first-password-1").andReturn().getResponse().getStatus(),
            () -> confirm(token, "second-password-2").andReturn().getResponse().getStatus());

    assertThat(statuses).containsExactlyInAnyOrder(204, 400);
  }

  @Test
  void ログインしていなくても呼べる_ログイン中でも呼べる() throws Exception {
    User user = signup();

    mockMvc
        .perform(
            post("/api/auth/password-reset")
                .header("Authorization", "Bearer " + user.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", user.email()))))
        .andExpect(status().isAccepted());
    awaitResetMails(user.email(), 1);
  }

  // ===== 道具 =====

  private String issueToken(User user) throws Exception {
    int before = resetMails(user.email()).size();
    request(user.email()).andExpect(status().isAccepted());
    return tokenIn(awaitResetMails(user.email(), before + 1).getFirst());
  }

  private User signup() throws Exception {
    String username = "pr_" + SEQUENCE.incrementAndGet() + "_" + (System.nanoTime() % 10_000);
    String email = username + "@example.com";
    MvcResult result =
        mockMvc
            .perform(
                post("/api/auth/signup")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json(
                            Map.of(
                                "username",
                                username,
                                "displayName",
                                "表示名",
                                "email",
                                email,
                                "password",
                                OLD_PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn();
    return new User(
        email,
        objectMapper
            .readTree(result.getResponse().getContentAsString())
            .get("accessToken")
            .asString(),
        result.getResponse().getCookie("refresh_token"));
  }

  private ResultActions request(String email) throws Exception {
    return mockMvc.perform(
        post("/api/auth/password-reset")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("email", email))));
  }

  private ResultActions confirm(String token, String newPassword) throws Exception {
    return mockMvc.perform(
        post("/api/auth/password-reset/confirm")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("token", token, "newPassword", newPassword))));
  }

  private ResultActions login(String email, String password) throws Exception {
    return mockMvc.perform(
        post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("email", email, "password", password))));
  }

  private String json(Object value) throws Exception {
    return objectMapper.writeValueAsString(value);
  }

  /** 2つの処理を同時に始め、結果を始めた順に返す */
  @SafeVarargs
  private static List<Integer> together(Callable<Integer>... calls) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newFixedThreadPool(calls.length)) {
      List<Future<Integer>> results =
          List.of(calls).stream()
              .map(call ->
                  executor.submit(() -> {
                    start.await();
                    return call.call();
                  }))
              .toList();
      start.countDown();
      List<Integer> statuses = new java.util.ArrayList<>();
      for (Future<Integer> result : results) {
        statuses.add(result.get());
      }
      return statuses;
    }
  }

  private static List<Mail> resetMails(String email) {
    return MailpitClient.messagesTo(email).stream()
        .filter(m -> m.subject().equals(SUBJECT))
        .toList();
  }

  /** 宛先に再設定のメールが count 通届くまで待ち、新しい順に返す */
  private static List<Mail> awaitResetMails(String email, int count) {
    return await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> resetMails(email), mails -> mails.size() >= count);
  }

  /** 宛先にメール（種類を問わない）が count 通届くまで待つ */
  private static List<Mail> awaitMails(String email, int count) {
    return await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> MailpitClient.messagesTo(email), mails -> mails.size() >= count);
  }

  private static String tokenIn(Mail mail) {
    Matcher matcher = LINK.matcher(mail.text());
    assertThat(matcher.find()).as("本文にリンクがある：%s", mail.text()).isTrue();
    return matcher.group(1);
  }

  private static String sha256(String value) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
  }

  private record User(String email, String accessToken, Cookie refreshCookie) {}
}
