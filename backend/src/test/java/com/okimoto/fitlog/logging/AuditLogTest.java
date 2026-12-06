package com.okimoto.fitlog.logging;

import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.okimoto.fitlog.auth.config.JwtProperties;
import com.okimoto.fitlog.auth.repository.PasswordResetTokenRepository;
import com.okimoto.fitlog.logging.config.RequestLoggingFilter;
import com.okimoto.fitlog.logging.service.AuditLog;
import com.okimoto.fitlog.support.LogCapture;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 監査ログ（誰が何をしたか）とセキュリティのログ（攻撃・不正の疑い）。docs/observability.md「3.1 ログの種類」（前回の SNS アプリと同じ決まり）。
 *
 * <p>実際の API を呼んで、出たログを確かめる。DB はテスト全体で共有するので、テストごとに違うユーザーを作る
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditLogTest {

  private static final String PASSWORD = "secret-pass-123";
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @RegisterExtension final LogCapture logs = new LogCapture();

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private WorkoutRepository workoutRepository;
  @Autowired private PasswordResetTokenRepository passwordResetTokenRepository;
  @Autowired private JwtProperties jwtProperties;

  // ===== 道具 =====

  /** 監査ログのうち、指定した操作のもの */
  private List<ILoggingEvent> audit(String action) {
    return logs.from(AuditLog.class).stream()
        .filter(e -> action.equals(LogCapture.keyValues(e).get("event.action")))
        .toList();
  }

  private ILoggingEvent onlyAudit(String action) {
    assertThat(audit(action)).as("操作 %s の監査ログ", action).hasSize(1);
    return audit(action).getFirst();
  }

  private static String uniqueName() {
    return "au_" + SEQUENCE.incrementAndGet() + "_" + (System.nanoTime() % 100_000);
  }

  /** 新規登録した人（ログの確認に、パスワードとメールアドレスも使う） */
  private record Registered(long id, String email, MvcResult result) {}

  private Registered signup() throws Exception {
    String username = uniqueName();
    String email = username + "@example.com";
    String body =
        objectMapper.writeValueAsString(
            Map.of(
                "username", username,
                "displayName", "表示名",
                "email", email,
                "password", PASSWORD));
    MvcResult result =
        mockMvc
            .perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andReturn();
    long id =
        dsl.select(USERS.ID).from(USERS).where(USERS.USERNAME.eq(username)).fetchSingle().value1();
    return new Registered(id, email, result);
  }

  private MvcResult login(String email, String password) throws Exception {
    String body = objectMapper.writeValueAsString(Map.of("email", email, "password", password));
    return mockMvc
        .perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
        .andReturn();
  }

  private JsonNode json(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  private static Cookie refreshCookie(MvcResult result) {
    return result.getResponse().getCookie("refresh_token");
  }

  private MockHttpServletRequestBuilder as(Account account, MockHttpServletRequestBuilder request) {
    return request.header(HttpHeaders.AUTHORIZATION, account.bearer());
  }

  private MockHttpServletRequestBuilder jsonBody(
      MockHttpServletRequestBuilder request, Object body) {
    return request
        .contentType(MediaType.APPLICATION_JSON)
        .content(objectMapper.writeValueAsString(body));
  }

  private Account account() throws Exception {
    return new TestAccounts(mockMvc, objectMapper, dsl).signup();
  }

  private long workoutOf(Account account, String body) {
    return new WorkoutFixture(dsl, workoutRepository)
        .of(account.id())
        .body(body)
        .weightReps("ベンチプレス", 60, 10, 3)
        .save();
  }

  private static String sha256(String text) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }

  // ===== 認証 =====

  @Test
  void 新規登録したら_登録したユーザーのIDで記録する() throws Exception {
    Registered user = signup();

    ILoggingEvent log = onlyAudit("signup");
    assertThat(log.getLevel()).isEqualTo(Level.INFO);
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(user.id()));
  }

  @Test
  void ログインしたら_そのユーザーのIDで記録し_アクセスログにも入れる() throws Exception {
    Registered user = signup();
    int before = logs.from(RequestLoggingFilter.class).size();

    login(user.email(), PASSWORD);

    ILoggingEvent log = onlyAudit("login");
    assertThat(log.getLevel()).isEqualTo(Level.INFO);
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(user.id()));
    ILoggingEvent access = logs.from(RequestLoggingFilter.class).get(before);
    assertThat(access.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(user.id()));
  }

  // 同値分割：パスワード違い・登録されていないメールアドレス（どちらも同じに扱う）
  @ParameterizedTest
  @CsvSource({"true, wrong-password", "false, " + PASSWORD})
  void ログインに失敗したら_一部を隠したメールアドレスで警告として記録する(boolean registered, String password) throws Exception {
    Registered user = signup();
    String email = registered ? user.email() : "nobody_" + uniqueName() + "@example.com";

    login(email, password);

    ILoggingEvent log = onlyAudit("login_failed");
    assertThat(log.getLevel()).isEqualTo(Level.WARN);
    String masked = email.charAt(0) + "***@example.com";
    assertThat(LogCapture.keyValues(log)).containsEntry("user.email", masked);
    // メールアドレスそのものは、どのログにも出さない
    assertThat(logs.allText()).doesNotContain(email);
  }

  @Test
  void ログインの失敗が続いてロックしたら_1回だけ警告で記録し_ロック中の429は記録しない() throws Exception {
    Registered user = signup();
    for (int i = 0; i < 5; i++) {
      login(user.email(), "wrong-password");
    }

    login(user.email(), PASSWORD); // ロック中なので 429

    ILoggingEvent log = onlyAudit("login_locked");
    assertThat(log.getLevel()).isEqualTo(Level.WARN);
    assertThat(LogCapture.keyValues(log)).containsEntry("user.email", "a***@example.com");
    assertThat(audit("login_failed")).hasSize(5);
    assertThat(audit("login")).isEmpty();
    assertThat(logs.allText()).doesNotContain(user.email());
  }

  @Test
  void ログアウトしたら_そのユーザーのIDで記録する() throws Exception {
    Registered user = signup();

    mockMvc.perform(post("/api/auth/logout").cookie(refreshCookie(user.result())));

    assertThat(onlyAudit("logout").getMDCPropertyMap())
        .containsEntry("user_id", String.valueOf(user.id()));
  }

  @Test
  void 知らないトークンでログアウトしても記録しない() throws Exception {
    mockMvc.perform(post("/api/auth/logout").cookie(new Cookie("refresh_token", "unknown")));

    assertThat(audit("logout")).isEmpty();
  }

  @Test
  void ログアウトしたトークンがもう一度使われたら_盗まれた疑いとして警告で記録する() throws Exception {
    Registered user = signup();
    Cookie cookie = refreshCookie(user.result());
    mockMvc.perform(post("/api/auth/logout").cookie(cookie));

    mockMvc.perform(post("/api/auth/refresh").cookie(cookie));

    ILoggingEvent log = onlyAudit("refresh_token_reuse");
    assertThat(log.getLevel()).isEqualTo(Level.WARN);
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(user.id()));
  }

  @Test
  void ふつうの再発行は記録しない() throws Exception {
    Registered user = signup();

    mockMvc.perform(post("/api/auth/refresh").cookie(refreshCookie(user.result())));

    assertThat(audit("refresh_token_reuse")).isEmpty();
  }

  // ===== アカウント =====

  @Test
  void パスワードを変えたら記録する() throws Exception {
    Registered user = signup();
    String token = json(user.result()).at("/accessToken").asString();

    mockMvc
        .perform(
            jsonBody(
                put("/api/account/password").header(HttpHeaders.AUTHORIZATION, "Bearer " + token),
                Map.of("currentPassword", PASSWORD, "newPassword", "new-secret-456")))
        .andExpect(status().isOk());

    assertThat(onlyAudit("password_change").getMDCPropertyMap())
        .containsEntry("user_id", String.valueOf(user.id()));
    assertThat(logs.allText()).doesNotContain("new-secret-456");
  }

  @Test
  void パスワードを再設定したら_そのユーザーのIDで記録する() throws Exception {
    Registered user = signup();
    String token = "reset-token-" + uniqueName();
    OffsetDateTime now = OffsetDateTime.now();
    passwordResetTokenRepository.insert(user.id(), sha256(token), now.plusMinutes(30), now);

    mockMvc
        .perform(
            jsonBody(
                post("/api/auth/password-reset/confirm"),
                Map.of("token", token, "newPassword", "new-secret-789")))
        .andExpect(status().isNoContent());

    assertThat(onlyAudit("password_reset").getMDCPropertyMap())
        .containsEntry("user_id", String.valueOf(user.id()));
    assertThat(logs.allText()).doesNotContain(token).doesNotContain("new-secret-789");
  }

  @Test
  void 退会したら_そのユーザーのIDで記録する() throws Exception {
    Registered user = signup();
    String token = json(user.result()).at("/accessToken").asString();

    mockMvc
        .perform(
            jsonBody(
                delete("/api/account").header(HttpHeaders.AUTHORIZATION, "Bearer " + token),
                Map.of("password", PASSWORD)))
        .andExpect(status().isNoContent());

    ILoggingEvent log = onlyAudit("account_delete");
    assertThat(log.getLevel()).isEqualTo(Level.INFO);
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(user.id()));
  }

  // ===== 記録・コメント・プロフィール =====

  @Test
  void 記録を削除したら_記録のIDを記録する() throws Exception {
    Account account = account();
    long workoutId = workoutOf(account, "消す記録のひとこと");

    mockMvc
        .perform(as(account, delete("/api/workouts/" + workoutId)))
        .andExpect(status().isNoContent());

    ILoggingEvent log = onlyAudit("workout_delete");
    assertThat(LogCapture.keyValues(log)).containsEntry("workout.id", String.valueOf(workoutId));
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(account.id()));
    // 本文（ひとこと）は出さない
    assertThat(logs.allText()).doesNotContain("消す記録のひとこと");
  }

  @Test
  void コメントを削除したら_コメントのIDを記録する() throws Exception {
    Account account = account();
    long workoutId = workoutOf(account, "");
    MvcResult created =
        mockMvc
            .perform(
                jsonBody(
                    as(account, post("/api/workouts/" + workoutId + "/comments")),
                    Map.of("body", "消すコメント")))
            .andExpect(status().isCreated())
            .andReturn();
    long commentId = json(created).at("/comment/id").asLong();

    mockMvc.perform(as(account, delete("/api/comments/" + commentId))).andExpect(status().isOk());

    assertThat(LogCapture.keyValues(onlyAudit("comment_delete")))
        .containsEntry("comment.id", String.valueOf(commentId));
    assertThat(logs.allText()).doesNotContain("消すコメント");
  }

  @Test
  void プロフィールを変えたら記録する() throws Exception {
    Account account = account();
    MockMultipartFile data =
        new MockMultipartFile(
            "data",
            "",
            MediaType.APPLICATION_JSON_VALUE,
            objectMapper.writeValueAsBytes(Map.of("displayName", "新しい名前", "bio", "新しい自己紹介")));

    mockMvc
        .perform(
            multipart(HttpMethod.PUT, "/api/users/me")
                .file(data)
                .header(HttpHeaders.AUTHORIZATION, account.bearer()))
        .andExpect(status().isOk());

    assertThat(onlyAudit("profile_update").getMDCPropertyMap())
        .containsEntry("user_id", String.valueOf(account.id()));
    assertThat(logs.allText()).doesNotContain("新しい自己紹介");
  }

  @Test
  void 他人の記録を削除しようとしたら_権限のない操作として警告で記録する() throws Exception {
    Account author = account();
    Account other = account();
    long workoutId = workoutOf(author, "");

    mockMvc
        .perform(as(other, delete("/api/workouts/" + workoutId)))
        .andExpect(status().isForbidden());

    ILoggingEvent log = onlyAudit("forbidden");
    assertThat(log.getLevel()).isEqualTo(Level.WARN);
    assertThat(log.getMDCPropertyMap()).containsEntry("user_id", String.valueOf(other.id()));
    assertThat(audit("workout_delete")).isEmpty();
  }

  @Test
  void 見られない記録の404は_権限のない操作として記録しない() throws Exception {
    Account account = account();

    mockMvc
        .perform(as(account, delete("/api/workouts/999999999")))
        .andExpect(status().isNotFound());

    assertThat(audit("forbidden")).isEmpty();
  }

  // ===== 正しくないアクセストークン =====

  @Test
  void 署名が合わないアクセストークンは_理由を付けて警告で記録し_トークンは出さない() throws Exception {
    String forged =
        Jwts.builder()
            .subject("1")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor("another-secret-key-0123456789-abcdefghij".getBytes()))
            .compact();

    mockMvc
        .perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + forged))
        .andExpect(status().isUnauthorized());

    ILoggingEvent log = onlyAudit("invalid_token");
    assertThat(log.getLevel()).isEqualTo(Level.WARN);
    assertThat(LogCapture.keyValues(log)).containsEntry("reason", "signature_invalid");
    assertThat(logs.allText()).doesNotContain(forged);
  }

  @Test
  void 形のおかしいアクセストークンは_理由を付けて警告で記録する() throws Exception {
    mockMvc
        .perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
        .andExpect(status().isUnauthorized());

    assertThat(LogCapture.keyValues(onlyAudit("invalid_token")))
        .containsEntry("reason", "malformed");
  }

  @Test
  void 期限切れのアクセストークンは_ふつうに起きるので記録しない() throws Exception {
    // 画面は期限切れ（15分）のたびに再発行するので、これを数えると攻撃の疑いと区別できない
    String expired =
        Jwts.builder()
            .subject("1")
            .expiration(new Date(System.currentTimeMillis() - 60_000))
            .signWith(Keys.hmacShaKeyFor(jwtProperties.secret().getBytes(StandardCharsets.UTF_8)))
            .compact();

    mockMvc
        .perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
        .andExpect(status().isUnauthorized());

    assertThat(audit("invalid_token")).isEmpty();
  }

  // ===== 出さない情報 =====

  @Test
  void 登録からログアウトまでの間に_パスワード_トークン_メールアドレスをどのログにも出さない() throws Exception {
    Registered user = signup();
    MvcResult loggedIn = login(user.email(), PASSWORD);
    MvcResult refreshed =
        mockMvc.perform(post("/api/auth/refresh").cookie(refreshCookie(loggedIn))).andReturn();
    mockMvc.perform(post("/api/auth/logout").cookie(refreshCookie(refreshed)));

    String all = logs.allText();
    assertThat(all).doesNotContain(PASSWORD).doesNotContain(user.email());
    for (MvcResult result : List.of(user.result(), loggedIn, refreshed)) {
      assertThat(all)
          .doesNotContain(json(result).at("/accessToken").asString())
          .doesNotContain(refreshCookie(result).getValue());
    }
  }

  // ===== メールアドレスの隠し方 =====

  // 同値分割：ふつう・1文字・ドットを含む / エラー推測：@ がない・@ から始まる
  @ParameterizedTest
  @CsvSource({
    "alice@example.com, a***@example.com",
    "a@example.com, a***@example.com",
    "Bob.Smith@mail.example.co.jp, B***@mail.example.co.jp",
    "not-an-email, ***",
    "@example.com, ***",
  })
  void メールアドレスは_先頭の1文字とドメインだけを残す(String email, String masked) {
    assertThat(AuditLog.maskEmail(email)).isEqualTo(masked);
  }
}
