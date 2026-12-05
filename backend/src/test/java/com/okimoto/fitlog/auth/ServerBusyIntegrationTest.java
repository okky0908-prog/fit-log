package com.okimoto.fitlog.auth;

import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.auth.service.PasswordHashingGate;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * ログイン・新規登録が集中したら 503 {@code SERVER_BUSY}（docs/test-plan.md 4.8。前回と同じ）。
 *
 * <p>パスワードの照合を同時に動かせる数を1にした設定で、1つ目の照合が動いている間に API を呼ぶと 503 になることを、API を通して確かめる。 1つ目の照合は、テストが {@link
 * PasswordHashingGate} の枠を取ったままにして作る（2つの API の呼び出しの重なりを時間で作ると、たまに重ならずに揺れるため）。空きを待つ時間は短くして、テストを速くする
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {"app.password-hashing.max-concurrent=1", "app.password-hashing.max-wait=100ms"})
class ServerBusyIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private PasswordHashingGate gate;

  @Test
  void 照合が1つ動いている間のログインと新規登録は503で_空いたらログインできる() throws Exception {
    Account account = new TestAccounts(mockMvc, objectMapper, dsl).signup();
    String newUser = "busy_" + System.nanoTime() % 1_000_000;

    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CompletableFuture<Void> first =
        CompletableFuture.runAsync(() ->
            gate.run(() -> {
              holding.countDown();
              try {
                release.await(10, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return null;
            }));
    try {
      assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

      login(account)
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.code").value("SERVER_BUSY"));
      signup(newUser)
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.code").value("SERVER_BUSY"));
      assertThat(dsl.fetchCount(USERS, USERS.USERNAME.eq(newUser))).isZero();
    } finally {
      release.countDown();
      first.get(10, TimeUnit.SECONDS);
    }

    login(account).andExpect(status().isOk());
  }

  private ResultActions login(Account account) throws Exception {
    return send(
        "/api/auth/login",
        Map.of("email", account.username() + "@example.com", "password", "password123"));
  }

  private ResultActions signup(String username) throws Exception {
    return send(
        "/api/auth/signup",
        Map.of(
            "username",
            username,
            "displayName",
            "表示名",
            "email",
            username + "@example.com",
            "password",
            "password123"));
  }

  private ResultActions send(String path, Map<String, String> body) throws Exception {
    return mockMvc.perform(
        post(path)
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }
}
