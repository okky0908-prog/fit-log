package com.okimoto.fitlog.common.config;

import com.okimoto.fitlog.auth.config.SecurityConfig;
import com.okimoto.fitlog.common.controller.ApiError;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.common.controller.Password;
import com.okimoto.fitlog.common.controller.TextLength;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.customizers.ParameterCustomizer;
import org.springdoc.core.customizers.PropertyCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * API 仕様書（OpenAPI）の設定（docs/api.md「この文書と API 仕様書（OpenAPI）の分担」。前回の SNS アプリと同じ）。
 *
 * <p>仕様書の中身は springdoc がコントローラー・record・Javadoc から作る。ここでは、自動では載らないこのアプリの決まりごとを補う。
 *
 * <ul>
 *   <li>認証：JWT（Authorization: Bearer）を全体の既定にし、ログインなしで呼べる API だけ外す
 *   <li>エラー：共通のエラー形式（{@link ApiError}）と、code の一覧（{@link ErrorCode}）
 *   <li>独自の入力チェック（{@link TextLength}）の文字数
 *   <li>分類（タグ）：機能のパッケージごとに、docs/api.md の API 一覧の見出しに分ける
 *   <li>operationId・概要・タグの並びを、実行のたびに変わらない形にする（docs/openapi.yaml の差分を CI で確認するため）
 * </ul>
 */
@Configuration
public class OpenApiConfig {

  private static final String BEARER_AUTH = "bearerAuth";
  private static final String BASE_PACKAGE = "com.okimoto.fitlog.";

  /**
   * 分類（タグ）と、そこに入る機能のパッケージ。並びは docs/api.md の API 一覧の見出しと同じ。機能のパッケージを足したら、ここにも足す（足し忘れると
   * OpenApiSpecTest が落ちる）
   */
  private static final Map<String, List<String>> TAGS = new LinkedHashMap<>();

  static {
    TAGS.put("認証・アカウント", List.of("auth", "account"));
    TAGS.put("記録・種目・テンプレート", List.of("workout", "exercise", "template"));
    TAGS.put("タイムライン・検索・コメント・ナイストレーニング", List.of("timeline", "search", "comment", "like"));
    TAGS.put("フォロー・プロフィール・ユーザー検索", List.of("follow", "user"));
    TAGS.put("集計", List.of("stats"));
    TAGS.put("体重・目標", List.of("body", "goal"));
    TAGS.put("通知・そのほか", List.of("notification", "logging"));
  }

  @Bean
  OpenAPI openApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("FIT LOG API")
                .version("v1")
                .description(
                    """
                    筋トレ・運動記録の SNS の REST API。共通のルール（日時の形式・単位・ページング・閲覧の制御・\
                    エラーの code の使い分け）と、各 API の決まり・画面との対応は docs/api.md を参照。

                    ログインが必要な API は、右上の「Authorize」にアクセストークン（ログイン・新規登録の \
                    accessToken）を入れてから試す。\
                    """))
        // 仕様書を開いたサーバー自身に送る（手元なら http://localhost:8080）
        .addServersItem(new Server().url("/").description("この API を動かしているサーバー"))
        .components(
            new Components()
                .addSecuritySchemes(
                    BEARER_AUTH,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("アクセストークン。期限が切れたら A-04 で再発行する")))
        .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
  }

  /**
   * operationId を「コントローラー名＋メソッド名」にし（例：workoutDetail・commentDelete）、分類を機能のパッケージから決める。
   *
   * <p>springdoc の標準の operationId はメソッド名だけで、重なると delete_1 のような連番になる。連番は読み込み順で入れ替わることがあるので使わない
   */
  @Bean
  OperationCustomizer operationCustomizer() {
    return (operation, handlerMethod) -> {
      Class<?> controller = handlerMethod.getBeanType();
      operation.setOperationId(
          StringUtils.uncapitalize(controller.getSimpleName().replace("Controller", ""))
              + StringUtils.capitalize(handlerMethod.getMethod().getName()));
      String tag = tagOf(controller.getPackageName());
      // 分類の表にない機能は、分類なしにする（OpenApiSpecTest が見つける）
      operation.setTags(tag == null ? null : List.of(tag));
      return operation;
    };
  }

  /** 機能のパッケージ（{@code com.okimoto.fitlog.workout.controller} の workout）が入る分類。表になければ null */
  private static String tagOf(String packageName) {
    if (!packageName.startsWith(BASE_PACKAGE)) {
      return null;
    }
    String feature = packageName.substring(BASE_PACKAGE.length()).split("\\.")[0];
    return TAGS.entrySet().stream()
        .filter(entry -> entry.getValue().contains(feature))
        .map(Map.Entry::getKey)
        .findFirst()
        .orElse(null);
  }

  /**
   * {@link TextLength}・{@link Password} の文字数を、仕様書の minLength・maxLength に載せる（標準の @Size などは springdoc
   * が載せる）。JSON の record の項目に効く
   */
  @Bean
  PropertyCustomizer textLengthPropertyCustomizer() {
    return (property, type) -> {
      if (type.getCtxAnnotations() != null) {
        // パスワード（@Password）は、重ねた決まりを springdoc が読まないので、文字数を載せる
        if (Arrays.stream(type.getCtxAnnotations()).anyMatch(Password.class::isInstance)) {
          property.setMinLength(Password.MIN);
          property.setMaxLength(Password.MAX);
          if (type.getParent() != null && type.getPropertyName() != null) {
            type.getParent().addRequiredItem(type.getPropertyName());
          }
        }
        Arrays.stream(type.getCtxAnnotations())
            .filter(TextLength.class::isInstance)
            .findFirst()
            .ifPresent(annotation -> {
              TextLength length = (TextLength) annotation;
              applyTextLength(property, length);
              // 1文字以上なら null も通らないので、必須にする（例：新規登録の displayName）
              if (length.min() > 0 && type.getParent() != null && type.getPropertyName() != null) {
                type.getParent().addRequiredItem(type.getPropertyName());
              }
            });
      }
      return property;
    };
  }

  /** {@link TextLength} の文字数を載せる（クエリの項目に効く。例：種目の検索の q） */
  @Bean
  ParameterCustomizer textLengthParameterCustomizer() {
    return (parameter, methodParameter) -> {
      TextLength length = methodParameter.getParameterAnnotation(TextLength.class);
      if (parameter != null && length != null && parameter.getSchema() != null) {
        applyTextLength(parameter.getSchema(), length);
        if (length.min() > 0) {
          parameter.setRequired(true);
        }
      }
      return parameter;
    };
  }

  private static void applyTextLength(Schema<?> schema, TextLength length) {
    if (length.min() > 0) {
      schema.setMinLength(length.min());
    }
    schema.setMaxLength(length.max());
  }

  /** 認証・エラー・説明文・タグを、このアプリの決まりに合わせる（仕様書ができあがったあとに1回だけ動く） */
  @Bean
  OpenApiCustomizer apiConventionsCustomizer() {
    return openApi -> {
      addErrorSchemas(openApi);
      Set<String> publicPaths = Set.copyOf(Arrays.asList(SecurityConfig.PUBLIC_POST_PATHS));
      openApi
          .getPaths()
          .forEach((path, item) ->
              item.readOperationsMap()
                  .forEach((method, operation) -> {
                    boolean isPublic =
                        method == PathItem.HttpMethod.POST && publicPaths.contains(path);
                    customizeOperation(operation, isPublic);
                  }));
      openApi.getComponents().getSchemas().values().forEach(OpenApiConfig::cleanSchema);
      // 一覧がないと Swagger UI は URL の順に並べるので、docs/api.md と同じ順を明示する
      openApi.setTags(TAGS.keySet().stream().map(name -> new Tag().name(name)).toList());
    };
  }

  private static void customizeOperation(Operation operation, boolean isPublic) {
    if (isPublic) {
      // 空にすると、全体の既定（bearerAuth）を打ち消して「認証なし」になる
      operation.setSecurity(List.of());
    } else {
      operation
          .getResponses()
          .addApiResponse(
              "401",
              errorResponse("アクセストークンがない・無効・期限切れ（code: UNAUTHENTICATED）。A-04 で再発行して1回だけやり直す"));
    }
    operation
        .getResponses()
        .addApiResponse(
            "default", errorResponse("エラー。種類はステータスや文言ではなく code で見分ける（docs/api.md「エラー」）"));
    // 概要は Javadoc の最初の文（「A-21 記録の詳細」など）。説明は Javadoc の全文
    String description = cleanText(operation.getDescription());
    operation.setDescription(description);
    operation.setSummary(summaryOf(description));
  }

  private static ApiResponse errorResponse(String description) {
    return new ApiResponse()
        .description(description)
        .content(
            new Content()
                .addMediaType(
                    org.springframework.http.MediaType.APPLICATION_JSON_VALUE,
                    new MediaType().schema(new Schema<>().$ref("#/components/schemas/ApiError"))));
  }

  /**
   * エラーのレスポンス（{@link ApiError}）を仕様書に加え、code に {@link ErrorCode} の一覧を載せる。
   *
   * <p>ApiError はコントローラーの戻り値に出てこないので、springdoc は自動では載せない
   */
  @SuppressWarnings({"unchecked", "rawtypes"})
  private static void addErrorSchemas(OpenAPI openApi) {
    boolean openapi31 = openApi.getOpenapi() != null && openApi.getOpenapi().startsWith("3.1");
    Map<String, Schema> schemas = ModelConverters.getInstance(openapi31).readAll(ApiError.class);
    Schema<String> code = (Schema<String>) schemas.get("ApiError").getProperties().get("code");
    code.setEnum(Arrays.stream(ErrorCode.values()).map(ErrorCode::name).toList());
    code.setDescription(
        "エラーの種類。画面側はステータスや文言ではなく、これで見分ける\n\n| code | ステータス | 標準の文言 |\n|---|---|---|\n"
            + Arrays.stream(ErrorCode.values())
                .map(error ->
                    "| `%s` | %d | %s |"
                        .formatted(error.name(), error.status().value(), error.message()))
                .collect(Collectors.joining("\n")));
    schemas.forEach(openApi.getComponents()::addSchemas);
  }

  private static void cleanSchema(Schema<?> schema) {
    schema.setDescription(cleanText(schema.getDescription()));
    if (schema.getProperties() != null) {
      schema.getProperties().values().forEach(OpenApiConfig::cleanSchema);
    }
  }

  /**
   * Javadoc の HTML（段落の {@code <p>}・{@code <pre>}・{@code <code>}）を、Swagger UI で読みやすい Markdown にする
   */
  public static String cleanText(String text) {
    if (text == null) {
      return null;
    }
    return text.replaceAll("\\s*<pre>\\s*", "\n\n```\n")
        .replaceAll("\\s*</pre>", "\n```")
        .replaceAll("\\s*<p>\\s*", "\n\n")
        .replaceAll("<code>(.*?)</code>", "`$1`")
        .replaceAll("\\{@code ([^}]*)}", "`$1`")
        .strip();
  }

  /**
   * 説明の最初の文（括弧の外の「。」まで）。「A-20 記録の作成。画像を一緒に…」なら「A-20 記録の作成」。
   *
   * <p>Javadoc は長い文を途中で折り返すので、最初の段落の行をつないでから探す。google-java-format
   * は空白の位置でだけ折り返すので、「改行＋行頭の空白」は空白1つに戻す
   */
  public static String summaryOf(String description) {
    if (description == null) {
      return null;
    }
    String firstLine = description.split("\\n\\s*\\n", 2)[0].replaceAll("\\n[ \\t]*", " ").strip();
    // 括弧の中の「。」（例：「A-13 設定の変更（鍵アカウント。単位）。」）では区切らない
    int depth = 0;
    for (int i = 0; i < firstLine.length(); i++) {
      switch (firstLine.charAt(i)) {
        case '（' -> depth++;
        case '）' -> depth = Math.max(0, depth - 1);
        case '。' -> {
          if (depth == 0) {
            return firstLine.substring(0, i);
          }
        }
        default -> {}
      }
    }
    return firstLine;
  }
}
