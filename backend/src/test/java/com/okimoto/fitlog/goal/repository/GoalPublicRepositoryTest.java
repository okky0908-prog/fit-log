package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.NOTIFICATIONS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.notification.repository.NewNotification;
import com.okimoto.fitlog.notification.repository.NotificationRepository;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.user.repository.NewUser;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jooq.test.autoconfigure.JooqTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * 公開した目標と応援の SQL（docs/database.md「閲覧の制御の条件」「goal_cheers」、docs/test-plan.md
 * 4.1）。目標の見え方は、投稿と同じ規則で決める。 テストごとに新しいユーザーを作り、ロールバックする
 */
@JooqTest
@Import({
  TestcontainersConfiguration.class,
  GoalRepository.class,
  GoalCheerRepository.class,
  NotificationRepository.class,
  UserRepository.class
})
@ActiveProfiles("test")
class GoalPublicRepositoryTest {

  private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-28T10:00:00+09:00");
  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  @Autowired private GoalRepository goalRepository;
  @Autowired private GoalCheerRepository cheerRepository;
  @Autowired private NotificationRepository notificationRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private DSLContext dsl;

  private long owner;
  private long other;

  @BeforeEach
  void setUp() {
    owner = user("pub_owner");
    other = user("pub_other");
  }

  /** docs/test-plan.md 4.1 の表（投稿と同じ） */
  @ParameterizedTest(name = "[{index}] 公開範囲 {0}・鍵アカウント {1} → 承認済み {2}・リクエスト中 {3}・逆向き {4}・関係なし {5}")
  @CsvSource({
    "public,    false, true,  true,  true,  true",
    "public,    true,  true,  false, false, false",
    "followers, false, true,  false, false, false",
    "followers, true,  true,  false, false, false",
    "private,   false, false, false, false, false",
    "private,   true,  false, false, false, false",
  })
  void 本人はすべて見られ_ほかの人はフォローの状態と公開範囲と鍵アカウントで決まる(
      String visibility,
      boolean ownerPrivate,
      boolean byFollower,
      boolean byRequester,
      boolean byReverse,
      boolean byStranger) {
    dsl.update(USERS).set(USERS.IS_PRIVATE, ownerPrivate).where(USERS.ID.eq(owner)).execute();
    long follower = user("pub_follower");
    long requester = user("pub_requester");
    long reverse = user("pub_reverse");
    follow(follower, owner, "accepted");
    follow(requester, owner, "pending");
    // 持ち主が相手をフォローしているだけ（向きが逆）
    follow(owner, reverse, "accepted");
    long id = goal(owner, "週4日", visibility);

    assertThat(goalRepository.lockVisibleOwner(id, owner)).as("本人").contains(owner);
    assertThat(goalRepository.lockVisibleOwner(id, follower).isPresent())
        .as("承認済みのフォロワー")
        .isEqualTo(byFollower);
    assertThat(goalRepository.lockVisibleOwner(id, requester).isPresent())
        .as("リクエスト中")
        .isEqualTo(byRequester);
    assertThat(goalRepository.lockVisibleOwner(id, reverse).isPresent())
        .as("逆向き")
        .isEqualTo(byReverse);
    assertThat(goalRepository.lockVisibleOwner(id, other).isPresent())
        .as("関係なし")
        .isEqualTo(byStranger);
    assertThat(goalRepository.findPublic(owner, other).isEmpty()).isEqualTo(!byStranger);
  }

  @Test
  void ない目標は空() {
    assertThat(goalRepository.lockVisibleOwner(Long.MAX_VALUE, owner)).isEmpty();
  }

  @Nested
  class 公開した目標の一覧 {

    @Test
    void 達成済み以外を作った新しい順に_そのあと達成済みを達成日の新しい順に() {
      long older = goal(owner, "古い", "public");
      long newer = goal(owner, "新しい", "public");
      long achievedEarly = achieved(goal(owner, "早く達成", "public"), "2026-11-10");
      long achievedLate = achieved(goal(owner, "あとで達成", "public"), "2026-11-20");
      goal(owner, "自分のみ", "private");
      goal(other, "ほかの人", "public");

      assertThat(goalRepository.findPublic(owner, other))
          .extracting(PublicGoalRow::id)
          .containsExactly(newer, older, achievedLate, achievedEarly);
    }

    @Test
    void 達成済みは最大10件() {
      for (int day = 1; day <= 11; day++) {
        achieved(goal(owner, "達成" + day, "public"), "2026-11-%02d".formatted(day));
      }
      long active = goal(owner, "進行中", "public");

      var goals = goalRepository.findPublic(owner, other);
      assertThat(goals).hasSize(11);
      assertThat(goals.getFirst().id()).isEqualTo(active);
      assertThat(goals.getLast().name()).isEqualTo("達成2");
    }

    @Test
    void 応援の数と_見ている人が応援したか() {
      long id = goal(owner, "週4日", "public");
      long third = user("pub_third");
      cheerRepository.insertIfAbsent(id, other, NOW);
      cheerRepository.insertIfAbsent(id, third, NOW);

      PublicGoalRow byOther = goalRepository.findPublic(owner, other).getFirst();
      assertThat(byOther.cheerCount()).isEqualTo(2);
      assertThat(byOther.cheeredByMe()).isTrue();
      assertThat(goalRepository.findPublic(owner, owner).getFirst().cheeredByMe()).isFalse();
    }
  }

  @Nested
  class 応援 {

    @Test
    void 応援は1人1回_取り消しは付いていたときだけ() {
      long id = goal(owner, "週4日", "public");

      assertThat(cheerRepository.insertIfAbsent(id, other, NOW)).isTrue();
      assertThat(cheerRepository.insertIfAbsent(id, other, NOW)).isFalse();
      assertThat(cheerRepository.count(id)).isEqualTo(1);
      assertThat(cheerRepository.lockExists(id, other)).isTrue();

      assertThat(cheerRepository.delete(id, other)).isTrue();
      assertThat(cheerRepository.delete(id, other)).isFalse();
      assertThat(cheerRepository.count(id)).isZero();
      assertThat(cheerRepository.lockExists(id, other)).isFalse();
    }

    @Test
    void 取り消しでは_その人のその目標の応援の通知だけを消す() {
      long id = goal(owner, "週4日", "public");
      long otherGoal = goal(owner, "月12日", "public");
      long third = user("pub_third");
      long target = cheerNotification(other, id);
      long otherActor = cheerNotification(third, id);
      long otherTarget = cheerNotification(other, otherGoal);

      assertThat(notificationRepository.deleteFromActorOnGoal(other, id, "goal_cheer"))
          .isEqualTo(1);

      assertThat(dsl.fetchExists(NOTIFICATIONS, NOTIFICATIONS.ID.eq(target))).isFalse();
      assertThat(dsl.fetchExists(NOTIFICATIONS, NOTIFICATIONS.ID.eq(otherActor))).isTrue();
      assertThat(dsl.fetchExists(NOTIFICATIONS, NOTIFICATIONS.ID.eq(otherTarget))).isTrue();
    }
  }

  private long cheerNotification(long actor, long goalId) {
    return notificationRepository.insert(
        new NewNotification(owner, actor, "goal_cheer", null, null, goalId, null, NOW));
  }

  private long goal(long userId, String name, String visibility) {
    return goalRepository.insert(
        userId,
        "frequency",
        new GoalValues(name, "week", null, new BigDecimal("4"), null, null, null, visibility),
        TODAY,
        NOW);
  }

  private long achieved(long goalId, String achievedOn) {
    // くり返しの目標は達成日を持たないので、重量の目標と同じ扱いになるよう、達成日だけを入れる
    dsl.update(GOALS)
        .set(GOALS.GOAL_TYPE, "weight")
        .setNull(GOALS.PERIOD)
        .set(GOALS.EXERCISE_ID, 1L)
        .set(GOALS.ACHIEVED_ON, LocalDate.parse(achievedOn))
        .where(GOALS.ID.eq(goalId))
        .execute();
    return goalId;
  }

  private void follow(long follower, long followee, String status) {
    dsl.insertInto(FOLLOWS)
        .set(FOLLOWS.FOLLOWER_ID, follower)
        .set(FOLLOWS.FOLLOWEE_ID, followee)
        .set(FOLLOWS.STATUS, status)
        .set(FOLLOWS.CREATED_AT, NOW)
        .set(FOLLOWS.ACCEPTED_AT, "accepted".equals(status) ? NOW : null)
        .execute();
  }

  private long user(String username) {
    return userRepository
        .insert(
            new NewUser(
                username,
                "表示名",
                username + "@example.com",
                "hash",
                OffsetDateTime.parse("2026-01-01T00:00:00+09:00")))
        .getId();
  }
}
