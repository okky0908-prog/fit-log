package com.okimoto.fitlog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.common.config.OpenApiConfig;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * API 仕様書（OpenAPI）のテスト（docs/api.md「この文書と API 仕様書（OpenAPI）の分担」。前回の SNS アプリと同じ）。
 *
 * <p>springdoc が作る仕様書を docs/openapi.yaml に書き出す。CI はこのあと docs/openapi.yaml に差分がないかを確かめるので、API
 * を変えたのに仕様書をコミットし忘れると CI が落ちる
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiSpecTest {

  /** テストは backend/ で動くので、リポジトリ直下の docs/ は1つ上 */
  private static final Path SPEC_FILE = Path.of("../docs/openapi.yaml");

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping mapping;

  @Test
  void API仕様書をdocsに書き出す() throws Exception {
    String yaml =
        mockMvc
            .perform(get("/v3/api-docs.yaml"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    Files.writeString(SPEC_FILE, yaml, StandardCharsets.UTF_8);
  }

  @Test
  void ログインなしでSwagger_UIを開ける() throws Exception {
    mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
  }

  @Test
  void ログインなしで呼べるAPIだけが認証なしになる() throws Exception {
    mockMvc
        .perform(get("/v3/api-docs"))
        .andExpect(jsonPath("$.security[0]", hasKey("bearerAuth")))
        .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
        // SecurityConfig.PUBLIC_POST_PATHS と同じ
        .andExpect(jsonPath("$.paths['/api/auth/signup'].post.security", empty()))
        .andExpect(jsonPath("$.paths['/api/auth/login'].post.security", empty()))
        .andExpect(jsonPath("$.paths['/api/client-errors'].post.security", empty()))
        .andExpect(jsonPath("$.paths['/api/auth/login'].post.responses", not(hasKey("401"))))
        // それ以外は全体の既定（bearerAuth）のままで、401 のレスポンスがある
        .andExpect(jsonPath("$.paths['/api/auth/me'].get", not(hasKey("security"))))
        .andExpect(jsonPath("$.paths['/api/timeline'].get.responses", hasKey("401")));
  }

  @Test
  void エラーの形式とcodeの一覧を載せる() throws Exception {
    String[] codes = Arrays.stream(ErrorCode.values()).map(ErrorCode::name).toArray(String[]::new);
    mockMvc
        .perform(get("/v3/api-docs"))
        .andExpect(jsonPath("$.components.schemas.ApiError.properties.code.enum", contains(codes)))
        .andExpect(
            jsonPath(
                    "$.paths['/api/workouts/{workoutId}'].get.responses.default.content['application/json'].schema['$ref']")
                .value("#/components/schemas/ApiError"));
  }

  @Test
  void 分類はdocsのAPI一覧と同じ順に並べ_概要はJavadocの最初の文にする() throws Exception {
    mockMvc
        .perform(get("/v3/api-docs"))
        .andExpect(
            jsonPath(
                "$.tags[*].name",
                contains(
                    "認証・アカウント",
                    "記録・種目・テンプレート",
                    "タイムライン・検索・コメント・ナイストレーニング",
                    "フォロー・プロフィール・ユーザー検索",
                    "集計",
                    "体重・目標",
                    "通知・そのほか")))
        .andExpect(jsonPath("$.paths['/api/workouts/{workoutId}'].get.summary").value("A-21 記録の詳細"))
        .andExpect(
            jsonPath("$.paths['/api/workouts/{workoutId}'].get.tags", contains("記録・種目・テンプレート")))
        .andExpect(
            jsonPath("$.paths['/api/users/{username}/following'].get.summary")
                .value("A-72 フォロー中一覧"));
  }

  @Test
  void どのAPIも_決めた分類のどれか1つに入る() throws Exception {
    JsonNode spec = spec();
    Set<String> tags = new TreeSet<>();
    spec.get("tags").forEach(tag -> tags.add(tag.get("name").asString()));
    Set<String> unknown = new TreeSet<>();
    spec.get("paths")
        .properties()
        .forEach(path ->
            path.getValue()
                .properties()
                .forEach(operation -> {
                  JsonNode operationTags = operation.getValue().get("tags");
                  if (operationTags == null
                      || operationTags.size() != 1
                      || !tags.contains(operationTags.get(0).asString())) {
                    unknown.add(operation.getKey() + " " + path.getKey() + " " + operationTags);
                  }
                }));
    // 機能のパッケージを足したら、OpenApiConfig の分類の表にも足す
    assertThat(unknown).isEmpty();
  }

  @Test
  void どのAPIにも_A番号で始まる概要がある() throws Exception {
    Set<String> missing = new TreeSet<>();
    spec()
        .get("paths")
        .properties()
        .forEach(path ->
            path.getValue()
                .properties()
                .forEach(operation -> {
                  JsonNode summary = operation.getValue().get("summary");
                  if (summary == null || !summary.asString().matches("A-\\d+ .+")) {
                    missing.add(operation.getKey() + " " + path.getKey());
                  }
                }));
    // Controller のメソッドの Javadoc の最初の文が概要になる（「A-21 記録の詳細」のように書く）
    assertThat(missing).isEmpty();
  }

  /**
   * 仕様書の型の名前は、クラスの単純な名前（入れ子でも外側の名前を付けない）。API に出てくる2つの型が同じ名前だと、仕様書では片方に上書きされ、もう片方の形が消える。 そこで、API
   * の応答・リクエストからたどれる型の名前が重ならないことを確かめる
   */
  @Test
  void APIに出てくる型の名前が重ならない() {
    Map<String, Set<String>> byName = new TreeMap<>();
    mapping
        .getHandlerMethods()
        .forEach((info, handler) -> {
          if (info.getPatternValues().stream().noneMatch(p -> p.startsWith("/api/"))) {
            return;
          }
          Set<Class<?>> types = new HashSet<>();
          collect(handler.getMethod().getGenericReturnType(), types);
          for (java.lang.reflect.Parameter parameter : handler.getMethod().getParameters()) {
            collect(parameter.getParameterizedType(), types);
          }
          types.forEach(type ->
              byName
                  .computeIfAbsent(type.getSimpleName(), k -> new TreeSet<>())
                  .add(type.getName()));
        });
    byName.values().removeIf(classes -> classes.size() < 2);
    // 重なったら、record の名前を変えて区別する（JSON の形は変わらない）
    assertThat(byName).isEmpty();
  }

  /** このアプリの record・クラスを、項目・リストの中身・型引数までたどって集める */
  private static void collect(Type type, Set<Class<?>> found) {
    if (type instanceof ParameterizedType parameterized) {
      collect(parameterized.getRawType(), found);
      for (Type argument : parameterized.getActualTypeArguments()) {
        collect(argument, found);
      }
    } else if (type instanceof Class<?> cls) {
      if (cls.isArray()) {
        collect(cls.getComponentType(), found);
      } else if (cls.getName().startsWith("com.okimoto.fitlog.") && found.add(cls)) {
        if (cls.isRecord()) {
          for (RecordComponent component : cls.getRecordComponents()) {
            collect(component.getGenericType(), found);
          }
        }
      }
    }
  }

  @Test
  void 文字数の決まりを載せる() throws Exception {
    String signup = "$.components.schemas.SignupRequest";
    mockMvc
        .perform(get("/v3/api-docs"))
        // TextLength（1文字以上なら必須にする）
        .andExpect(jsonPath(signup + ".properties.displayName.minLength").value(1))
        .andExpect(jsonPath(signup + ".properties.displayName.maxLength").value(50))
        .andExpect(jsonPath(signup + ".required", hasItem("displayName")))
        // パスワード（@Password。新規登録・再設定・変更で同じ）
        .andExpect(jsonPath(signup + ".properties.password.minLength").value(8))
        .andExpect(jsonPath(signup + ".properties.password.maxLength").value(72))
        .andExpect(jsonPath(signup + ".required", hasItem("password")))
        .andExpect(
            jsonPath("$.components.schemas.PasswordChangeRequest.properties.newPassword.maxLength")
                .value(72))
        .andExpect(
            jsonPath(
                    "$.components.schemas.PasswordResetConfirmRequest.properties.newPassword.minLength")
                .value(8))
        // ステータス（@ResponseStatus・ResponseEntity）
        .andExpect(jsonPath("$.paths['/api/auth/signup'].post.responses", hasKey("201")))
        .andExpect(jsonPath("$.paths['/api/client-errors'].post.responses", hasKey("204")))
        // ResponseEntity で返す API は、@ApiResponse で実際のステータスを書く
        .andExpect(jsonPath("$.paths['/api/auth/signup'].post.responses", not(hasKey("200"))))
        .andExpect(jsonPath("$.paths['/api/auth/logout'].post.responses", hasKey("204")))
        .andExpect(jsonPath("$.paths['/api/auth/logout'].post.responses", not(hasKey("200"))))
        .andExpect(jsonPath("$.paths['/api/account'].delete.responses", hasKey("204")))
        .andExpect(jsonPath("$.paths['/api/body-records/{date}'].put.responses", hasKey("200")))
        .andExpect(jsonPath("$.paths['/api/body-records/{date}'].put.responses", hasKey("201")));
  }

  @Test
  void 概要はJavadocの1文目が折り返されていても途中で切らない() {
    // Javadoc の折り返しは「改行＋行頭の空白」で届く
    assertThat(OpenApiConfig.summaryOf("A-99 とても長い名前の\n API の説明（補足。括弧の中）。続きの文。"))
        .isEqualTo("A-99 とても長い名前の API の説明（補足。括弧の中）");
    assertThat(OpenApiConfig.summaryOf("A-98 名前\n 続き。\n\n次の段落。")).isEqualTo("A-98 名前 続き");
    assertThat(OpenApiConfig.summaryOf("A-97 句点のない説明")).isEqualTo("A-97 句点のない説明");
    assertThat(OpenApiConfig.summaryOf(null)).isNull();
  }

  @Test
  void JavadocのHTMLをMarkdownにする() {
    assertThat(OpenApiConfig.cleanText("説明。<p>次の段落の {@code data} と <code>icon</code>"))
        .isEqualTo("説明。\n\n次の段落の `data` と `icon`");
    assertThat(OpenApiConfig.cleanText(null)).isNull();
  }

  private JsonNode spec() throws Exception {
    return objectMapper.readTree(
        mockMvc
            .perform(get("/v3/api-docs"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8));
  }

  /** 本番の設定（application-production.yml）では、環境変数 SPRINGDOC_ENABLED を設定しなくても、仕様書も Swagger UI も開けない */
  @Nested
  @SpringBootTest
  @AutoConfigureMockMvc
  @ActiveProfiles({"test", "production"})
  class 本番の設定 {

    @Autowired private MockMvc mockMvc;

    @Test
    void 仕様書もSwagger_UIも開けない() throws Exception {
      mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
      mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }
  }
}
