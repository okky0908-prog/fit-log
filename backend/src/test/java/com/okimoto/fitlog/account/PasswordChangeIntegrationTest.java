package com.okimoto.fitlog.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** パスワードの変更（A-11。F-07）。ほかの端末はログアウトし、変更した端末だけはログインしたままにする（docs/test-plan.md 4.8・5.7） */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordChangeIntegrationTest {

  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final String PASSWORD = "password123";
  private static final String NEW_PASSWORD = "new-password-456";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void 変更すると_新しいパスワードでログインでき_この端末用の新しいトークンを返す() throws Exception {
    Session session = signup();

    MvcResult result =
        change(session, PASSWORD, NEW_PASSWORD)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.user.email").value(session.email()))
            .andReturn();

    Cookie cookie = result.getResponse().getCookie("refresh_token");
    assertThat(cookie).isNotNull();
    assertThat(cookie.getValue()).isNotEmpty();
    assertThat(cookie.isHttpOnly()).isTrue();
    assertThat(cookie.getPath()).isEqualTo("/api/auth");
    // 返したトークンで、この端末はログインしたまま
    String accessToken = accessTokenOf(result);
    mockMvc
        .perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
        .andExpect(status().isOk());
    mockMvc.perform(post("/api/auth/refresh").cookie(cookie)).andExpect(status().isOk());

    login(session.email(), NEW_PASSWORD).andExpect(status().isOk());
    login(session.email(), PASSWORD).andExpect(status().isUnauthorized());
  }

  @Test
  void 変更すると_ほかの端末のリフレッシュトークンは使えない() throws Exception {
    Session session = signup();
    Cookie otherDevice = refreshCookieOf(login(session.email(), PASSWORD).andReturn());

    change(session, PASSWORD, NEW_PASSWORD).andExpect(status().isOk());

    mockMvc
        .perform(post("/api/auth/refresh").cookie(otherDevice))
        .andExpect(status().isUnauthorized());
    // 変更する前のこの端末のトークンも、新しいトークンに置き換わったので使えない
    mockMvc
        .perform(post("/api/auth/refresh").cookie(session.refreshCookie()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void 今のパスワードが違えば400のINCORRECT_PASSWORDで_401にせず_何も変えない() throws Exception {
    Session session = signup();

    change(session, "wrong-password", NEW_PASSWORD)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INCORRECT_PASSWORD"));

    login(session.email(), PASSWORD).andExpect(status().isOk());
    mockMvc
        .perform(post("/api/auth/refresh").cookie(session.refreshCookie()))
        .andExpect(status().isOk());
  }

  @Test
  void 新しいパスワードは新規登録と同じ決まり() throws Exception {
    Session session = signup();

    for (String password : new String[] {"1234567", "a".repeat(73), "あ".repeat(25)}) {
      change(session, PASSWORD, password)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
    }
    change(session, "", NEW_PASSWORD)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("currentPassword"))
        .andExpect(jsonPath("$.errors[0].message").value("今のパスワードを入力してください"));

    login(session.email(), PASSWORD).andExpect(status().isOk());
    change(session, PASSWORD, "a".repeat(72)).andExpect(status().isOk());
  }

  @Test
  void ログインしていなければ401() throws Exception {
    mockMvc
        .perform(
            put("/api/account/password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD))))
        .andExpect(status().isUnauthorized());
  }

  private Session signup() throws Exception {
    String username = "pc_" + SEQUENCE.incrementAndGet() + "_" + (System.nanoTime() % 10_000);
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
                                PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn();
    return new Session(email, accessTokenOf(result), refreshCookieOf(result));
  }

  private ResultActions change(Session session, String current, String next) throws Exception {
    return mockMvc.perform(
        put("/api/account/password")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("currentPassword", current, "newPassword", next))));
  }

  private ResultActions login(String email, String password) throws Exception {
    return mockMvc.perform(
        post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("email", email, "password", password))));
  }

  private String accessTokenOf(MvcResult result) throws Exception {
    return objectMapper
        .readTree(result.getResponse().getContentAsString())
        .get("accessToken")
        .asString();
  }

  private static Cookie refreshCookieOf(MvcResult result) {
    Cookie cookie = result.getResponse().getCookie("refresh_token");
    assertThat(cookie).isNotNull();
    return cookie;
  }

  private String json(Object value) throws Exception {
    return objectMapper.writeValueAsString(value);
  }

  private record Session(String email, String accessToken, Cookie refreshCookie) {}
}
