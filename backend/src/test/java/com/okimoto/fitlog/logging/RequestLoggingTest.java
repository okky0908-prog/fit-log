package com.okimoto.fitlog.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.okimoto.fitlog.logging.config.RequestLoggingFilter;
import com.okimoto.fitlog.support.LogCapture;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/**
 * リクエスト ID とアクセスログ（docs/observability.md「3. ログの設計」。前回の SNS アプリと同じ決まり）。
 *
 * <p>ログの中身（MDC・キーと値）を受け取って確かめるので、出力の形式（テキスト・JSON）には左右されない
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestLoggingTest {

  @RegisterExtension final LogCapture logs = new LogCapture();

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;

  private Account account;

  @BeforeEach
  void setUp() throws Exception {
    account = new TestAccounts(mockMvc, objectMapper, dsl).signup();
  }

  /** アクセスログ（1リクエスト1行）。準備（新規登録）のぶんは数えない */
  private List<ILoggingEvent> accessLogs() {
    return logs.from(RequestLoggingFilter.class).stream()
        .filter(e -> !"/api/auth/signup".equals(LogCapture.keyValues(e).get("url.path")))
        .toList();
  }

  private ILoggingEvent onlyAccessLog() {
    assertThat(accessLogs()).hasSize(1);
    return accessLogs().getFirst();
  }

  private MockHttpServletRequestBuilder asUser(MockHttpServletRequestBuilder request) {
    return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + account.token());
  }

  private String requestIdOf(MockHttpServletRequestBuilder request) throws Exception {
    return mockMvc
        .perform(request)
        .andReturn()
        .getResponse()
        .getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
  }

  // ===== リクエスト ID =====

  @Test
  void リクエストIDを作って応答のヘッダーに返し_アクセスログにも同じIDを入れる() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/api/no-such-api"))
            .andExpect(header().exists(RequestLoggingFilter.REQUEST_ID_HEADER))
            .andReturn();

    String requestId = result.getResponse().getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
    assertThat(requestId).matches("[0-9a-f]{32}");
    assertThat(onlyAccessLog().getMDCPropertyMap()).containsEntry("request_id", requestId);
  }

  @Test
  void リクエストごとに違うIDにする() throws Exception {
    assertThat(requestIdOf(get("/api/no-such-api")))
        .isNotEqualTo(requestIdOf(get("/api/no-such-api")));
  }

  @Test
  void ALBが付けたトレースIDがあれば_それをリクエストIDにする() throws Exception {
    String traceId =
        "Self=1-67891234-12456789abcdef012345678;Root=1-67891233-abcdef012345678912345678";

    mockMvc
        .perform(get("/api/no-such-api").header("X-Amzn-Trace-Id", traceId))
        .andExpect(header().string(RequestLoggingFilter.REQUEST_ID_HEADER, traceId));

    assertThat(onlyAccessLog().getMDCPropertyMap()).containsEntry("request_id", traceId);
  }

  // エラー推測：ヘッダーは外から自由に送れるので、ログを壊す文字（改行など）や長すぎる値はそのまま使わない
  @ParameterizedTest
  @ValueSource(strings = {"Root=1-abc\nINFO 偽のログ", "Root=1-abc\"}", "", " "})
  void トレースIDに使えない文字があれば_使わずに作る(String traceId) throws Exception {
    assertThat(requestIdOf(get("/api/no-such-api").header("X-Amzn-Trace-Id", traceId)))
        .matches("[0-9a-f]{32}");
  }

  // 境界値：200文字までは使い、201文字からは使わない
  @Test
  void トレースIDは200文字までなら使い_201文字なら使わずに作る() throws Exception {
    String max = "Root=1-" + "a".repeat(193);
    String tooLong = max + "a";

    assertThat(requestIdOf(get("/api/no-such-api").header("X-Amzn-Trace-Id", max))).isEqualTo(max);
    assertThat(requestIdOf(get("/api/no-such-api").header("X-Amzn-Trace-Id", tooLong)))
        .matches("[0-9a-f]{32}");
  }

  @Test
  void リクエストが終わったら_リクエストIDなどを残さない() throws Exception {
    mockMvc.perform(asUser(get("/api/workouts/999999999")));

    // MockMvc は同じスレッドで動く。次のリクエスト（同じスレッドを使い回す）に持ち越さない
    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
  }

  // ===== アクセスログ =====

  @Test
  void アクセスログは1リクエスト1行で_メソッド_パス_状態コード_時間を出す() throws Exception {
    // ログインしていないと、存在しない URL でも先に 401 になるので、ログインして呼ぶ
    mockMvc.perform(asUser(get("/api/no-such-api")));

    ILoggingEvent log = onlyAccessLog();
    assertThat(log.getLevel()).isEqualTo(Level.INFO);
    Map<String, Object> values = LogCapture.keyValues(log);
    assertThat(values)
        .containsEntry("http.method", "GET")
        .containsEntry("url.path", "/api/no-such-api")
        .containsEntry("http.status", "404")
        .containsKey("duration_ms");
    assertThat(Long.parseLong((String) values.get("duration_ms"))).isNotNegative();
    // 手元のテキストの出力でも読めるように、文言にも主な項目を入れる
    assertThat(log.getFormattedMessage()).startsWith("GET /api/no-such-api 404 ");
  }

  @Test
  void ログイン中ならユーザーIDを入れる() throws Exception {
    mockMvc.perform(asUser(get("/api/auth/me")));

    assertThat(onlyAccessLog().getMDCPropertyMap())
        .containsEntry("user_id", String.valueOf(account.id()));
  }

  @Test
  void ログインしていなければユーザーIDを入れない() throws Exception {
    mockMvc.perform(get("/api/auth/me"));

    assertThat(onlyAccessLog().getMDCPropertyMap()).doesNotContainKey("user_id");
  }

  @Test
  void Controllerより手前で返したエラーも_エラーコードを入れる() throws Exception {
    mockMvc.perform(get("/api/auth/me")); // ログインしていない → Spring Security が 401

    ILoggingEvent log = onlyAccessLog();
    assertThat(LogCapture.keyValues(log)).containsEntry("http.status", "401");
    assertThat(log.getMDCPropertyMap()).containsEntry("error_code", "UNAUTHENTICATED");
  }

  @Test
  void Controllerの先で起きたエラーも_エラーコードを入れる() throws Exception {
    mockMvc.perform(asUser(get("/api/workouts/999999999")));

    assertThat(onlyAccessLog().getMDCPropertyMap())
        .containsEntry("error_code", "WORKOUT_NOT_FOUND");
  }

  @Test
  void エラーの転送先で返したエラーも_エラーコードを入れる() throws Exception {
    // /error を直接開く（Controller より手前のエラーの転送先。ApiErrorController）
    mockMvc.perform(asUser(get("/error")));

    assertThat(onlyAccessLog().getMDCPropertyMap())
        .containsEntry("error_code", "RESOURCE_NOT_FOUND");
  }

  @Test
  void 成功したときはエラーコードを入れない() throws Exception {
    mockMvc.perform(asUser(get("/api/auth/me")));

    assertThat(onlyAccessLog().getMDCPropertyMap()).doesNotContainKey("error_code");
  }

  @Test
  void URLの検索条件は出さない() throws Exception {
    // 検索のキーワードは利用者の入力なので、ログに残さない（docs/observability.md「3.5 出さない情報」）。
    // ブラウザと同じく URL に ?q= を書いて送る（.param() で渡すと、URL の ? 以降としては扱われない）
    mockMvc.perform(asUser(get("/api/users/search?q={q}", "やまだ")));

    assertThat(LogCapture.keyValues(onlyAccessLog()))
        .containsEntry("url.path", "/api/users/search");
    assertThat(logs.allText()).doesNotContain("やまだ").doesNotContain("q=");
  }

  @Test
  void ヘルスチェックはアクセスログに出さない() throws Exception {
    // ALB が数秒ごとに呼ぶので、出すと量が多いわりに役に立たない（docs/observability.md「4.3 費用の考え方」）
    mockMvc.perform(get("/api/health"));

    assertThat(accessLogs()).isEmpty();
  }
}
