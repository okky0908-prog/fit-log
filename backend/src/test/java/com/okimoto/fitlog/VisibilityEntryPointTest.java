package com.okimoto.fitlog;

import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 閲覧の制御の入口の書き忘れを防ぐ（docs/test-plan.md 4.1「すべての入口」）。
 *
 * <p>Spring に登録された API のうち、パスに変数（{@code
 * {…}}）を持つものは、変数で他人の記録・目標・コメントなどを指せるので、見てはいけない人が呼んだときに止まることを確かめるテストが要る。 そこで、パスに変数を持つすべての API
 * が、次のどちらかに入っていることを確かめる。API を足して閲覧のテストを書き忘れると、このテストが落ちる
 *
 * <ul>
 *   <li>{@link
 *       #COVERED}：見てはいけない人（またはない相手）が呼んだときに止まることを確かめているテスト。テストのメソッドが本当にあることも確かめる（テストを消す・名前を変えると落ちる）
 *   <li>{@link #EXCLUDED}：パスの変数が「自分のデータ」しか指さない API。外す理由を書く
 * </ul>
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class VisibilityEntryPointTest {

  /**
   * 閲覧のテストがある API。
   *
   * @param endpoint 「メソッド パス」（パスの変数の名前は問わない。{@code {}} にそろえて比べる）
   * @param testClass 確かめているテストのクラス（{@code com.okimoto.fitlog.} より後ろ。テストのクラスはほかのパッケージから見えないので、名前で書く）
   * @param testMethod そのテストのメソッドの名前（入れ子のクラスの中でもよい）
   */
  record Covered(String endpoint, String testClass, String testMethod) {}

  private static final String WORKOUT = "workout.WorkoutIntegrationTest";
  private static final String COMMENT = "comment.CommentIntegrationTest";
  private static final String FOLLOW = "follow.FollowIntegrationTest";
  private static final String GOAL = "goal.GoalIntegrationTest";
  private static final String EXERCISE = "exercise.ExerciseIntegrationTest";
  private static final String TEMPLATE = "template.TemplateIntegrationTest";

  static final List<Covered> COVERED =
      List.of(
          // 記録：見てはいけない記録とない記録は同じ 404、見られる他人の記録の編集・削除は 403
          new Covered("GET /api/workouts/{}", WORKOUT, "見てはいけない記録とない記録は_同じ404"),
          new Covered("PUT /api/workouts/{}", WORKOUT, "見られる他人の記録は403_見てはいけない記録とない記録は404_どれも変わらない"),
          new Covered(
              "DELETE /api/workouts/{}", WORKOUT, "見られる他人の記録は403_見てはいけない記録とない記録は404_どれも消えない"),
          new Covered(
              "GET /api/workouts/{}/calories",
              "stats.CalorieIntegrationTest",
              "他人の記録は公開でも404_ない記録も404_ログインしていなければ401"),
          // コメント・ナイストレーニング：鍵アカウントの公開の記録を、リクエスト中の人が触る
          new Covered(
              "GET /api/workouts/{}/comments", COMMENT, "一覧と投稿は404_返信の続きと削除はCOMMENT_NOT_FOUND"),
          new Covered(
              "POST /api/workouts/{}/comments", COMMENT, "一覧と投稿は404_返信の続きと削除はCOMMENT_NOT_FOUND"),
          new Covered(
              "GET /api/comments/{}/replies", COMMENT, "一覧と投稿は404_返信の続きと削除はCOMMENT_NOT_FOUND"),
          new Covered("DELETE /api/comments/{}", COMMENT, "一覧と投稿は404_返信の続きと削除はCOMMENT_NOT_FOUND"),
          new Covered("POST /api/workouts/{}/likes", "like.LikeIntegrationTest", "付けるのも取り消すのも404"),
          new Covered(
              "DELETE /api/workouts/{}/likes", "like.LikeIntegrationTest", "付けるのも取り消すのも404"),
          // ユーザー：いないユーザーは 404、鍵アカウントの一覧は 403、記録・公開した目標は見られる人にだけ出す
          new Covered("POST /api/users/{}/follow", FOLLOW, "いないユーザーは_どれも404"),
          new Covered("DELETE /api/users/{}/follow", FOLLOW, "いないユーザーは_どれも404"),
          new Covered("GET /api/users/{}", FOLLOW, "いないユーザーは_どれも404"),
          new Covered(
              "GET /api/users/{}/following", FOLLOW, "鍵アカウントの一覧は_本人と承認済みのフォロワーだけが見られ_ほかは403"),
          new Covered(
              "GET /api/users/{}/followers", FOLLOW, "鍵アカウントの一覧は_本人と承認済みのフォロワーだけが見られ_ほかは403"),
          new Covered(
              "GET /api/users/{}/workouts",
              "timeline.TimelineIntegrationTest",
              "鍵アカウントで見られなければ0件_エラーにしない"),
          new Covered(
              "GET /api/users/{}/goals", GOAL, "鍵アカウントの公開の目標は_承認済みのフォロワーだけが見られ_リクエスト中は見られない"),
          // 本人だけのもの：他人のもの・ないものは 404
          new Covered("PUT /api/exercises/{}", EXERCISE, "他人の種目_用意された種目_ない種目は404"),
          new Covered("DELETE /api/exercises/{}", EXERCISE, "他人の種目と用意された種目は404で_消えない"),
          new Covered("GET /api/templates/{}", TEMPLATE, "他人のテンプレートとないテンプレートは404"),
          new Covered("PUT /api/templates/{}", TEMPLATE, "他人のテンプレートとないテンプレートは404"),
          new Covered("DELETE /api/templates/{}", TEMPLATE, "他人のテンプレートとないテンプレートは404"),
          new Covered(
              "GET /api/stats/exercises/{}",
              "stats.StatsIntegrationTest",
              "記録していない種目と自分の種目は200_他人の種目と存在しない種目は404"),
          new Covered("GET /api/goals/{}", GOAL, "本人の目標を取り_他人の目標は公開でも404"),
          new Covered("PUT /api/goals/{}", GOAL, "編集で値を変え_種類は変えられない_他人の目標は404"),
          new Covered("DELETE /api/goals/{}", GOAL, "削除は204_もう一度なら404_他人の目標は消せない"),
          new Covered("GET /api/goals/{}/achievements", GOAL, "くり返しでない目標は400_他人の目標は404"),
          new Covered(
              "POST /api/goals/{}/cheers", GOAL, "自分の目標は400_見てはいけない目標とない目標は404_ログインしていなければ401"),
          new Covered(
              "DELETE /api/goals/{}/cheers", GOAL, "自分の目標は400_見てはいけない目標とない目標は404_ログインしていなければ401"));

  /** 閲覧の制御の対象から外す API と、その理由（docs/test-plan.md 4.1 の「対象から外すのは」） */
  static final Map<String, String> EXCLUDED =
      Map.of(
          "PUT /api/body-records/{date}", "{date} は自分の体重の日付で、他人のデータを指さない",
          "DELETE /api/body-records/{date}", "{date} は自分の体重の日付で、他人のデータを指さない",
          "POST /api/follow-requests/{username}/approve",
              "{username} は自分へのリクエストを出した人で、自分へのリクエストしか承認できない",
          "DELETE /api/follow-requests/{username}",
              "{username} は自分へのリクエストを出した人で、自分へのリクエストしか拒否できない");

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping mapping;

  @Test
  void パスに変数を持つすべてのAPIが_閲覧のテストに入っているか_理由つきで外されている() {
    Set<String> listed = new TreeSet<>();
    COVERED.forEach(c -> listed.add(normalize(c.endpoint())));
    EXCLUDED.keySet().forEach(e -> listed.add(normalize(e)));

    Set<String> registered = registered();
    Set<String> unlisted = new TreeSet<>(registered);
    unlisted.removeAll(listed);
    Set<String> stale = new TreeSet<>(listed);
    stale.removeAll(registered);

    assertThat(unlisted)
        .as("閲覧のテストの表にも、外す表にもない API（閲覧のテストを書いて COVERED に足すか、理由を書いて EXCLUDED に足す）")
        .isEmpty();
    assertThat(stale).as("表にあるのに、登録されていない API（消した・パスを変えた API を表から消す）").isEmpty();
  }

  @Test
  void 表に書いたテストのメソッドが_本当にある() {
    List<String> missing = new ArrayList<>();
    for (Covered c : COVERED) {
      if (!hasTestMethod(testClass(c.testClass()), c.testMethod())) {
        missing.add(c.endpoint() + " → " + c.testClass() + "#" + c.testMethod());
      }
    }
    assertThat(missing).isEmpty();
  }

  @Test
  void 同じAPIを_閲覧のテストの表と外す表の両方には書かない() {
    Set<String> covered = new TreeSet<>();
    COVERED.forEach(c -> covered.add(normalize(c.endpoint())));
    Set<String> excluded = new TreeSet<>();
    EXCLUDED.keySet().forEach(e -> excluded.add(normalize(e)));
    covered.retainAll(excluded);
    assertThat(covered).isEmpty();
  }

  /** 登録された API のうち、/api で始まり、パスに変数を持つもの（「メソッド パス」） */
  private Set<String> registered() {
    Set<String> endpoints = new TreeSet<>();
    mapping
        .getHandlerMethods()
        .keySet()
        .forEach(info -> {
          var patterns = info.getPathPatternsCondition();
          if (patterns == null) {
            return;
          }
          for (String path : patterns.getPatternValues()) {
            if (!path.startsWith("/api/") || !path.contains("{")) {
              continue;
            }
            info.getMethodsCondition()
                .getMethods()
                .forEach(method -> endpoints.add(normalize(method.name() + " " + path)));
          }
        });
    return endpoints;
  }

  /** パスの変数の名前をそろえる（{workoutId} と {id} を同じに扱う） */
  private static String normalize(String endpoint) {
    return endpoint.replaceAll("\\{[^}]+}", "{}");
  }

  private static Class<?> testClass(String name) {
    try {
      return Class.forName("com.okimoto.fitlog." + name);
    } catch (ClassNotFoundException e) {
      throw new AssertionError("テストのクラスがない：" + name, e);
    }
  }

  /** そのクラスか、入れ子のクラスに、その名前の @Test のメソッドがあるか */
  private static boolean hasTestMethod(Class<?> type, String name) {
    for (Method method : type.getDeclaredMethods()) {
      if (method.getName().equals(name) && method.isAnnotationPresent(Test.class)) {
        return true;
      }
    }
    for (Class<?> nested : type.getDeclaredClasses()) {
      if (hasTestMethod(nested, name)) {
        return true;
      }
    }
    return false;
  }
}
