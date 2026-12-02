package com.okimoto.fitlog.account;

import static com.okimoto.fitlog.jooq.Tables.COMMENTS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUTS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_IMAGES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestImages;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 退会（A-12。F-09）。ユーザーに関係する行はすべて消え（docs/database.md「削除で一緒に消えるもの」）、S3 の画像も確定後に消える。
 *
 * <p>「すべて消えた」は、users を参照する外部キーの列を DB の情報から一覧して確かめる（あとで表を足しても、確かめ漏れが起きないように）
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountDeletionIntegrationTest {

  private static final String PASSWORD = "password123";
  private static final long PUSH_UP = 8;

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private S3Client s3Client;

  private TestAccounts accounts;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
  }

  @Test
  void 退会すると_関係する行がすべて消え_ほかの人の返信は返信先だけ消えて残り_S3の画像も消える() throws Exception {
    Account me = accounts.signup();
    Account other = accounts.signup();
    // 自分のデータ：アイコン・自分専用の種目・その種目と画像を使った記録・テンプレート・体重・目標（その種目を使う目標も）
    String iconKey = uploadIcon(me);
    long myExercise = createExercise(me);
    long myWorkout = createWorkout(me, myExercise, TestImages.jpeg());
    String imageKey = imageKeyOf(myWorkout);
    send(me, post("/api/templates"), template(myExercise)).andExpect(status().isCreated());
    send(me, put("/api/body-records/2026-11-30"), Map.of("weight", 70.0, "weightUnit", "kg"))
        .andExpect(status().is2xxSuccessful());
    send(me, post("/api/goals"), frequencyGoal()).andExpect(status().isCreated());
    send(me, post("/api/goals"), weightGoal(myExercise)).andExpect(status().isCreated());
    // ほかの人とのつながり：フォロー（両方向）・ナイストレーニング・コメントと返信・応援・自分の投稿へのコメント
    send(me, post("/api/users/" + other.username() + "/follow"), null)
        .andExpect(status().is2xxSuccessful());
    send(other, post("/api/users/" + me.username() + "/follow"), null)
        .andExpect(status().is2xxSuccessful());
    long otherWorkout = createWorkout(other, PUSH_UP, TestImages.png());
    String otherImageKey = imageKeyOf(otherWorkout);
    send(me, post("/api/workouts/" + otherWorkout + "/likes"), null)
        .andExpect(status().is2xxSuccessful());
    long otherComment = comment(other, otherWorkout, "コメント", null);
    long myReply = comment(me, otherWorkout, "自分の返信", otherComment);
    long otherReplyToMe = comment(other, otherWorkout, "自分への返信", myReply);
    comment(other, myWorkout, "自分の投稿へのコメント", null);
    long otherGoal = idOf(send(other, post("/api/goals"), frequencyGoal()));
    send(me, post("/api/goals/" + otherGoal + "/cheers"), null)
        .andExpect(status().is2xxSuccessful());
    assertThat(rowsReferring(me.id())).isNotEmpty();

    MvcResult result =
        send(me, delete("/api/account"), Map.of("password", PASSWORD))
            .andExpect(status().isNoContent())
            .andReturn();

    // リフレッシュトークンの Cookie を消す
    Cookie cookie = result.getResponse().getCookie("refresh_token");
    assertThat(cookie).isNotNull();
    assertThat(cookie.getMaxAge()).isZero();
    assertThat(cookie.getPath()).isEqualTo("/api/auth");
    // users を参照するどの列にも、自分を指す行が残らない（返信先は NULL になる）
    assertThat(dsl.fetchCount(USERS, USERS.ID.eq(me.id()))).isZero();
    assertThat(rowsReferring(me.id())).isEmpty();
    assertThat(dsl.fetchCount(WORKOUTS, WORKOUTS.ID.eq(myWorkout))).isZero();
    // ほかの人のデータは残る。自分への返信は、返信先だけが消える（`@xxx` が出ない）
    assertThat(dsl.fetchCount(COMMENTS, COMMENTS.ID.eq(myReply))).isZero();
    assertThat(
            dsl.select(COMMENTS.REPLY_TO_USER_ID)
                .from(COMMENTS)
                .where(COMMENTS.ID.eq(otherReplyToMe))
                .fetchSingle(COMMENTS.REPLY_TO_USER_ID))
        .isNull();
    assertThat(dsl.fetchCount(COMMENTS, COMMENTS.ID.eq(otherComment))).isOne();
    send(other, get("/api/workouts/" + otherWorkout), null)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.likeCount").value(0));
    // S3 の画像（記録の画像・アイコン）は、確定後に別のスレッドで消える
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(exists(imageKey)).as("記録の画像").isFalse();
          assertThat(exists(iconKey)).as("アイコン").isFalse();
        });
    // ほかの人の記録の画像は消さない
    assertThat(exists(otherImageKey)).as("ほかの人の記録の画像").isTrue();
  }

  @Test
  void 退会したら_ログインできず_同じメールアドレスとユーザー名ですぐに登録し直せる() throws Exception {
    Account me = accounts.signup();
    String email = me.username() + "@example.com";

    send(me, delete("/api/account"), Map.of("password", PASSWORD))
        .andExpect(status().isNoContent());

    send(me, get("/api/auth/me"), null).andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("email", email, "password", PASSWORD))))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json(
                        Map.of(
                            "username",
                            me.username(),
                            "displayName",
                            "表示名",
                            "email",
                            email,
                            "password",
                            PASSWORD))))
        .andExpect(status().isCreated());
  }

  @Test
  void パスワードが違えば400のINCORRECT_PASSWORDで_401にせず_何も消さない() throws Exception {
    Account me = accounts.signup();

    send(me, delete("/api/account"), Map.of("password", "wrong-password"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INCORRECT_PASSWORD"));
    send(me, delete("/api/account"), Map.of("password", ""))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("password"))
        .andExpect(jsonPath("$.errors[0].message").value("パスワードを入力してください"));

    assertThat(dsl.fetchCount(USERS, USERS.ID.eq(me.id()))).isOne();
    send(me, get("/api/auth/me"), null).andExpect(status().isOk());
  }

  @Test
  void ログインしていなければ401() throws Exception {
    mockMvc
        .perform(
            delete("/api/account")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("password", PASSWORD))))
        .andExpect(status().isUnauthorized());
  }

  // ===== 道具 =====

  /** users を参照する外部キーの列のうち、そのユーザーを指す行がある「表.列」 */
  private List<String> rowsReferring(long userId) {
    List<String> columns =
        dsl.fetch(
                """
                SELECT kcu.table_name || '.' || kcu.column_name
                FROM information_schema.referential_constraints rc
                JOIN information_schema.key_column_usage kcu
                  ON kcu.constraint_name = rc.constraint_name
                JOIN information_schema.constraint_column_usage ccu
                  ON ccu.constraint_name = rc.unique_constraint_name
                WHERE ccu.table_name = 'users' AND ccu.column_name = 'id'
                """)
            .getValues(0, String.class);
    assertThat(columns).as("users を参照する列").hasSizeGreaterThan(10);
    return columns.stream()
        .filter(column -> {
          String[] parts = column.split("\\.");
          return dsl.fetchValue(
                      "SELECT COUNT(*) FROM " + parts[0] + " WHERE " + parts[1] + " = ?", userId)
                  instanceof Number n
              && n.longValue() > 0;
        })
        .toList();
  }

  private String uploadIcon(Account account) throws Exception {
    var request =
        multipart(HttpMethod.PUT, "/api/users/me")
            .file(
                new MockMultipartFile(
                    "data",
                    "",
                    MediaType.APPLICATION_JSON_VALUE,
                    objectMapper.writeValueAsBytes(Map.of("displayName", "表示名"))))
            .file(new MockMultipartFile("icon", "icon.png", "image/png", TestImages.png()));
    mockMvc
        .perform(request.header(HttpHeaders.AUTHORIZATION, account.bearer()))
        .andExpect(status().isOk());
    String key =
        dsl.select(USERS.ICON_KEY)
            .from(USERS)
            .where(USERS.ID.eq(account.id()))
            .fetchSingle(USERS.ICON_KEY);
    assertThat(exists(key)).isTrue();
    return key;
  }

  private long createExercise(Account account) throws Exception {
    return idOf(
        send(
            account,
            post("/api/exercises"),
            Map.of("name", "自分の種目", "bodyPart", "chest", "recordType", "weight_reps")));
  }

  private long createWorkout(Account account, long exerciseId, byte[]... images) throws Exception {
    Map<String, Object> set =
        exerciseId == PUSH_UP ? Map.of("reps", 20) : Map.of("weight", 60, "reps", 10);
    Map<String, Object> data = new HashMap<>();
    data.put("performedOn", "2026-11-30");
    data.put("visibility", "public");
    data.put("weightUnit", "kg");
    data.put("distanceUnit", "km");
    data.put("exercises", List.of(Map.of("exerciseId", exerciseId, "sets", List.of(set))));
    var request =
        multipart("/api/workouts")
            .file(
                new MockMultipartFile(
                    "data",
                    "",
                    MediaType.APPLICATION_JSON_VALUE,
                    objectMapper.writeValueAsBytes(data)));
    for (byte[] image : images) {
      request.file(new MockMultipartFile("images", "photo.jpg", "image/jpeg", image));
    }
    return idOf(mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, account.bearer())));
  }

  private String imageKeyOf(long workoutId) {
    String key =
        dsl.select(WORKOUT_IMAGES.IMAGE_KEY)
            .from(WORKOUT_IMAGES)
            .where(WORKOUT_IMAGES.WORKOUT_ID.eq(workoutId))
            .fetchSingle(WORKOUT_IMAGES.IMAGE_KEY);
    assertThat(exists(key)).isTrue();
    return key;
  }

  private long comment(Account account, long workoutId, String body, Long replyTo)
      throws Exception {
    Map<String, Object> request = new HashMap<>();
    request.put("body", body);
    if (replyTo != null) {
      request.put("replyToCommentId", replyTo);
    }
    String posted =
        send(account, post("/api/workouts/" + workoutId + "/comments"), request)
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    // A-61 は { comment: {...}, commentCount } を返す
    return objectMapper.readTree(posted).get("comment").get("id").asLong();
  }

  private static Map<String, Object> template(long exerciseId) {
    return Map.of(
        "name",
        "胸の日",
        "weightUnit",
        "kg",
        "distanceUnit",
        "km",
        "exercises",
        List.of(
            Map.of("exerciseId", exerciseId, "sets", List.of(Map.of("weight", 60, "reps", 10)))));
  }

  private static Map<String, Object> frequencyGoal() {
    return Map.of(
        "goalType",
        "frequency",
        "name",
        "週3日",
        "period",
        "week",
        "targetValue",
        3,
        "visibility",
        "public");
  }

  private static Map<String, Object> weightGoal(long exerciseId) {
    return Map.of(
        "goalType",
        "weight",
        "name",
        "自分の種目 100kg",
        "exerciseId",
        exerciseId,
        "targetValue",
        100,
        "weightUnit",
        "kg",
        "visibility",
        "private");
  }

  private ResultActions send(
      Account account,
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
      Object body)
      throws Exception {
    request.header(HttpHeaders.AUTHORIZATION, account.bearer());
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).content(json(body));
    }
    return mockMvc.perform(request);
  }

  private long idOf(ResultActions created) throws Exception {
    JsonNode body =
        objectMapper.readTree(
            created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    return body.get("id").asLong();
  }

  private boolean exists(String key) {
    try {
      s3Client.headObject(r -> r.bucket(TestcontainersConfiguration.BUCKET).key(key));
      return true;
    } catch (NoSuchKeyException e) {
      return false;
    } catch (software.amazon.awssdk.services.s3.model.S3Exception e) {
      if (e.statusCode() == 404) {
        return false;
      }
      throw e;
    }
  }

  private String json(Object value) throws Exception {
    return objectMapper.writeValueAsString(value);
  }
}
