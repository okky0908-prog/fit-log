package com.okimoto.fitlog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import org.jooq.DSLContext;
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
import tools.jackson.databind.ObjectMapper;

/** ALB のヘルスチェック（GET /api/health。docs/api.md。前回と同じ） */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HealthCheckIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;

  @Test
  void ログインしていなくても200で_状態だけを返し_中身の詳しいことは出さない() throws Exception {
    mockMvc
        .perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"))
        .andExpect(jsonPath("$.components").doesNotExist())
        .andExpect(jsonPath("$.details").doesNotExist());
  }

  /** health 以外の管理用の窓口（設定の値・メトリクスなど）は公開しない。ログインしていても 404 */
  @ParameterizedTest
  @ValueSource(strings = {"/api/env", "/api/metrics", "/api/info", "/api/beans", "/api"})
  void health以外の管理用の窓口は_ログインしていても出さない(String path) throws Exception {
    Account account = new TestAccounts(mockMvc, objectMapper, dsl).signup();

    mockMvc
        .perform(get(path).header(HttpHeaders.AUTHORIZATION, account.bearer()))
        .andExpect(status().isNotFound());
  }
}
