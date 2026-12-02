package com.okimoto.fitlog.account;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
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
 * A-13 設定の変更のうち、単位の切り替え（F-63）。鍵アカウントの切り替えは FollowRequestIntegrationTest で確かめる。
 *
 * <p>単位は同値分割（重量 kg・lb、距離 km・mi と、それ以外）で選ぶ
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountSettingsIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;

  private TestAccounts accounts;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
  }

  @Test
  void 新規登録したときは_kgとkm() throws Exception {
    Account me = accounts.signup();

    me(me)
        .andExpect(jsonPath("$.weightUnit").value("kg"))
        .andExpect(jsonPath("$.distanceUnit").value("km"));
  }

  @Test
  void 重量と距離の単位を変えると_変えたあとのMeを返し_ログイン中のユーザーの情報にも残る() throws Exception {
    Account me = accounts.signup();

    settings(me, "{\"weightUnit\": \"lb\", \"distanceUnit\": \"mi\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value(me.username()))
        .andExpect(jsonPath("$.weightUnit").value("lb"))
        .andExpect(jsonPath("$.distanceUnit").value("mi"));
    me(me)
        .andExpect(jsonPath("$.weightUnit").value("lb"))
        .andExpect(jsonPath("$.distanceUnit").value("mi"));

    settings(me, "{\"weightUnit\": \"kg\", \"distanceUnit\": \"km\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightUnit").value("kg"))
        .andExpect(jsonPath("$.distanceUnit").value("km"));
  }

  @Test
  void 送った項目だけを変え_ほかの設定はそのまま() throws Exception {
    Account me = accounts.signup();
    accounts.makePrivate(me);

    settings(me, "{\"weightUnit\": \"lb\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightUnit").value("lb"))
        .andExpect(jsonPath("$.distanceUnit").value("km"))
        .andExpect(jsonPath("$.isPrivate").value(true));
    settings(me, "{\"distanceUnit\": \"mi\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightUnit").value("lb"))
        .andExpect(jsonPath("$.distanceUnit").value("mi"))
        .andExpect(jsonPath("$.isPrivate").value(true));
    settings(me, "{\"isPrivate\": false, \"weightUnit\": null}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightUnit").value("lb"))
        .andExpect(jsonPath("$.distanceUnit").value("mi"))
        .andExpect(jsonPath("$.isPrivate").value(false));
  }

  @Test
  void 同じ値を送っても_エラーにしない() throws Exception {
    Account me = accounts.signup();

    settings(me, "{\"weightUnit\": \"kg\", \"distanceUnit\": \"km\"}").andExpect(status().isOk());
    settings(me, "{\"weightUnit\": \"kg\", \"distanceUnit\": \"km\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightUnit").value("kg"))
        .andExpect(jsonPath("$.distanceUnit").value("km"));
  }

  @Test
  void 決まった値でない単位は400で_どちらの項目かを返し_何も変えない() throws Exception {
    Account me = accounts.signup();

    settings(me, "{\"weightUnit\": \"g\", \"distanceUnit\": \"km\", \"isPrivate\": true}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").value("weightUnit"))
        .andExpect(jsonPath("$.errors[0].message").value("重量の単位を選んでください"));
    settings(me, "{\"weightUnit\": \"lb\", \"distanceUnit\": \"m\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").value("distanceUnit"))
        .andExpect(jsonPath("$.errors[0].message").value("距離の単位を選んでください"));
    // 大文字・空文字も決まった値ではない。両方とも違えば、両方のエラーを返す
    settings(me, "{\"weightUnit\": \"KG\", \"distanceUnit\": \"\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("weightUnit"))
        .andExpect(jsonPath("$.errors[1].field").value("distanceUnit"));

    me(me)
        .andExpect(jsonPath("$.weightUnit").value("kg"))
        .andExpect(jsonPath("$.distanceUnit").value("km"))
        .andExpect(jsonPath("$.isPrivate").value(false));
  }

  private ResultActions settings(Account account, String body) throws Exception {
    return mockMvc.perform(
        patch("/api/account/settings")
            .header(HttpHeaders.AUTHORIZATION, account.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions me(Account account) throws Exception {
    return mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }
}
