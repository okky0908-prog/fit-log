package com.okimoto.fitlog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.JsonKeys;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 健康に関わる情報を本人以外に出さないこと（docs/test-plan.md 4.2）。他人が呼ぶ API
 * の応答のキーが、応答の形ごとに決めた「出してよいキーの一覧」（許可リスト）と完全に同じかを確かめる。 値が null
 * でもキーがあれば失敗にする。キーを足したら、本人以外に出してよいかを考えてから、ここに足す。
 *
 * <p>ここで見る形：WorkoutCard（タイムライン・検索・プロフィールの記録）・Comment（コメント一覧・返信の続き）・ユーザー検索の行・PublicGoal（公開した目標）。
 * Workout（A-21）・フォロー一覧の行・プロフィール（A-80）・Notification（A-120）は、それぞれの機能の結合テストで見ている。
 *
 * <p>値でも確かめる：投稿者の体重を 73.4kg・体脂肪率を 18.7% のように、ほかの値と重ならない値で記録しておき、他人が呼ぶ応答の文字列にその値が出てこないこと
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HealthDataAllowListIntegrationTest {

  /** 投稿者の体重と体脂肪率。ほかの値（重量・距離・回数）と重ならない値にする */
  private static final String WEIGHT = "73.4";

  private static final String BODY_FAT = "18.7";

  /** 投稿カード（WorkoutCard）。重量（weightKg）はセットの重さで、体重ではない。消費カロリーは入れない */
  private static final Set<String> WORKOUT_CARD =
      Set.of(
          "author",
          "author.displayName",
          "author.iconUrl",
          "author.isPrivate",
          "author.username",
          "body",
          "commentCount",
          "createdAt",
          "editedAt",
          "exerciseSummaries",
          "exerciseSummaries[].distanceKm",
          "exerciseSummaries[].durationSec",
          "exerciseSummaries[].exerciseId",
          "exerciseSummaries[].name",
          "exerciseSummaries[].paceSecPerKm",
          "exerciseSummaries[].personalBest",
          "exerciseSummaries[].recordType",
          "exerciseSummaries[].reps",
          "exerciseSummaries[].setCount",
          "exerciseSummaries[].totalReps",
          "exerciseSummaries[].uniform",
          "exerciseSummaries[].weightKg",
          "id",
          "images",
          "likeCount",
          "likedByMe",
          "mine",
          "otherExerciseCount",
          "performedOn",
          "visibility");

  /** コメント（返信を3件まで含む） */
  private static final Set<String> COMMENT =
      Set.of(
          "author",
          "author.displayName",
          "author.iconUrl",
          "author.isPrivate",
          "author.username",
          "body",
          "createdAt",
          "deletable",
          "id",
          "replies",
          "repliesNextCursor",
          "replies[].author",
          "replies[].author.displayName",
          "replies[].author.iconUrl",
          "replies[].author.isPrivate",
          "replies[].author.username",
          "replies[].body",
          "replies[].createdAt",
          "replies[].deletable",
          "replies[].id",
          "replies[].replyToUser",
          "replies[].replyToUser.displayName",
          "replies[].replyToUser.iconUrl",
          "replies[].replyToUser.isPrivate",
          "replies[].replyToUser.username",
          "replyCount");

  /** 返信の続き（A-65） */
  private static final Set<String> REPLY =
      Set.of(
          "author",
          "author.displayName",
          "author.iconUrl",
          "author.isPrivate",
          "author.username",
          "body",
          "createdAt",
          "deletable",
          "id",
          "replyToUser",
          "replyToUser.displayName",
          "replyToUser.iconUrl",
          "replyToUser.isPrivate",
          "replyToUser.username");

  /** ユーザー検索の行。メールアドレスは入れない */
  private static final Set<String> USER_ROW =
      Set.of("bio", "displayName", "followStatus", "iconUrl", "isPrivate", "me", "username");

  /** 公開した目標。達成率（rate）は出してよい（docs/api.md）。もとになった値（progress・history・bodyWeight）は入れない */
  private static final Set<String> PUBLIC_GOAL =
      Set.of(
          "[].achievedOn",
          "[].cheerCount",
          "[].cheeredByMe",
          "[].deadline",
          "[].goalType",
          "[].id",
          "[].metric",
          "[].name",
          "[].period",
          "[].rate",
          "[].targetValue");

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private WorkoutRepository workoutRepository;

  private Account author;
  private Account viewer;
  private long workoutId;
  private long commentId;

  @BeforeEach
  void setUp() throws Exception {
    TestAccounts accounts = new TestAccounts(mockMvc, objectMapper, dsl);
    author = accounts.signup();
    viewer = accounts.signup();
    // 投稿者の体重（消費カロリーの計算・体重の目標のもとになる値）
    send(
        author,
        put("/api/body-records/2026-11-01"),
        Map.of(
            "weight",
            Double.valueOf(WEIGHT),
            "weightUnit",
            "kg",
            "bodyFatPct",
            Double.valueOf(BODY_FAT)));
    workoutId =
        new WorkoutFixture(dsl, workoutRepository)
            .of(author.id())
            .performedOn(LocalDate.of(2026, 11, 20))
            .body("許可リストの確認 #胸トレ")
            .durationMin(60)
            .weightReps("ベンチプレス", 60, 10, 3)
            .timeDistance("ランニング", 1800, 5.0)
            .save();
    JsonNode posted =
        json(
            send(author, post("/api/workouts/" + workoutId + "/comments"), Map.of("body", "コメント")));
    commentId = posted.get("comment").get("id").asLong();
    send(
        viewer,
        post("/api/workouts/" + workoutId + "/comments"),
        Map.of("body", "返信", "replyToCommentId", commentId));
    // 公開した重量の目標（進み具合のもとの値を、本人以外に出さない）
    send(
        author,
        post("/api/goals"),
        Map.of(
            "goalType",
            "weight",
            "name",
            "ベンチ 100kg",
            "exerciseId",
            1,
            "targetValue",
            100,
            "weightUnit",
            "kg",
            "visibility",
            "public"));
  }

  @Test
  void 投稿カードは_許可リストと同じキーだけを返す_タイムライン_検索_プロフィールの記録() throws Exception {
    for (String path :
        new String[] {
          "/api/timeline/all",
          "/api/workouts/search?q=許可リスト",
          "/api/users/" + author.username() + "/workouts"
        }) {
      assertThat(items(viewer, path)).as(path).containsExactlyInAnyOrderElementsOf(WORKOUT_CARD);
    }
  }

  @Test
  void コメントは_許可リストと同じキーだけを返す_一覧と返信の続き() throws Exception {
    assertThat(items(viewer, "/api/workouts/" + workoutId + "/comments"))
        .containsExactlyInAnyOrderElementsOf(COMMENT);
    assertThat(items(viewer, "/api/comments/" + commentId + "/replies"))
        .containsExactlyInAnyOrderElementsOf(REPLY);
  }

  @Test
  void ユーザー検索の行は_許可リストと同じキーだけを返す() throws Exception {
    assertThat(items(viewer, "/api/users/search?q=" + author.username()))
        .containsExactlyInAnyOrderElementsOf(USER_ROW);
  }

  @Test
  void 公開した目標は_許可リストと同じキーだけを返し_もとになった値を出さない() throws Exception {
    JsonNode goals = json(send(viewer, get("/api/users/" + author.username() + "/goals"), null));
    assertThat(goals.size()).isEqualTo(1);
    assertThat(JsonKeys.paths(goals)).containsExactlyInAnyOrderElementsOf(PUBLIC_GOAL);
  }

  @Test
  void ほかの人が呼ぶ応答には_投稿者の体重と体脂肪率の値が出てこない() throws Exception {
    for (String path :
        new String[] {
          "/api/workouts/" + workoutId,
          "/api/timeline/all",
          "/api/workouts/search?q=許可リスト",
          "/api/users/" + author.username(),
          "/api/users/" + author.username() + "/workouts",
          "/api/users/" + author.username() + "/goals",
          "/api/workouts/" + workoutId + "/comments",
          "/api/users/search?q=" + author.username()
        }) {
      String body = send(viewer, get(path), null);
      assertThat(body).as(path).doesNotContain(WEIGHT).doesNotContain(BODY_FAT);
    }
  }

  /** 一覧の応答（{@code items}）の、1件目から最後までのキーの道のり（items[] の下） */
  private Set<String> items(Account account, String path) throws Exception {
    JsonNode body = json(send(account, get(path), null));
    assertThat(body.get("items").size()).as(path + " の件数").isPositive();
    Set<String> keys = new TreeSet<>();
    for (String key : JsonKeys.paths(body.get("items"))) {
      keys.add(key.substring(key.indexOf('.') + 1));
    }
    return keys;
  }

  private String send(
      Account account,
      org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
      Object body)
      throws Exception {
    request.header(HttpHeaders.AUTHORIZATION, account.bearer());
    if (body != null) {
      request
          .contentType(MediaType.APPLICATION_JSON)
          .content(objectMapper.writeValueAsString(body));
    }
    return mockMvc
        .perform(request)
        .andExpect(status().is2xxSuccessful())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private JsonNode json(String body) {
    return objectMapper.readTree(body);
  }
}
