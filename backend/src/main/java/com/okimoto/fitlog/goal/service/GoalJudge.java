package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.goal.calc.GoalJudgeRules;
import com.okimoto.fitlog.goal.calc.GoalMeasures;
import com.okimoto.fitlog.goal.calc.GoalProgressRules;
import com.okimoto.fitlog.goal.calc.GoalRules;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.goal.repository.GoalRow;
import com.okimoto.fitlog.notification.repository.NewNotification;
import com.okimoto.fitlog.notification.repository.NotificationRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 目標の達成の判定（F-104、docs/test-plan.md 5.6）。保存の確定後に {@link GoalJudgeListener} から呼ばれる。
 *
 * <ul>
 *   <li>重量・体重の目標：達成率が 100% なら達成日（日本時間の今日）を入れる。未達成で期限切れでない目標だけ（期限の当日は判定する）。達成したあと 100% を下回っても取り消さない
 *   <li>頻度・量の目標：保存した記録の日を含む週（月）が 100% なら、その期間の達成の行を作る（目標を作る前・今日より後の期間は判定しない）
 *   <li>達成日を入れられた・達成の行を作れたときだけ通知（goal_achieved）を作る。同時に判定しても、目標・期間ごとに1回だけ（UPDATE の条件と ON CONFLICT）
 * </ul>
 */
@Service
public class GoalJudge {

  private static final String GOAL_ACHIEVED = "goal_achieved";

  private final GoalRepository goalRepository;
  private final NotificationRepository notificationRepository;
  private final Clock clock;

  public GoalJudge(
      GoalRepository goalRepository, NotificationRepository notificationRepository, Clock clock) {
    this.goalRepository = goalRepository;
    this.notificationRepository = notificationRepository;
    this.clock = clock;
  }

  /**
   * その人の目標の達成を判定する。
   *
   * @param dates 保存した記録の実施日（くり返しの目標は、この日を含む週（月）を判定する）
   */
  @Transactional
  public void judge(long userId, Set<LocalDate> dates) {
    LocalDate today = JapanTime.today(clock);
    OffsetDateTime now = OffsetDateTime.now(clock);
    // 期間の日ごとの、すべての目標の達成率のもとになる値（同じ日は1回だけ求める）
    Map<LocalDate, Map<Long, GoalMeasures>> measuresByDate = new HashMap<>();
    for (GoalRow goal : goalRepository.findAllOwn(userId)) {
      if (goal.period() == null) {
        boolean judgeable =
            goal.achievedOn() == null && !GoalRules.isExpired(goal.deadline(), null, today);
        if (judgeable
            && reached(goal, measuresOn(userId, today, measuresByDate), today)
            && goalRepository.markAchieved(goal.id(), today)) {
          notifyAchieved(userId, goal.id(), null, now);
        }
        continue;
      }
      for (LocalDate periodStart :
          GoalJudgeRules.periodsToJudge(goal.period(), goal.startedOn(), dates, today)) {
        if (reached(goal, measuresOn(userId, periodStart, measuresByDate), periodStart)) {
          goalRepository
              .insertAchievement(goal.id(), periodStart, today, now)
              .ifPresent(achievementId -> notifyAchieved(userId, goal.id(), achievementId, now));
        }
      }
    }
  }

  /** その日（くり返しの目標は、その日を含む週（月））に達成率が 100% か */
  private static boolean reached(GoalRow goal, Map<Long, GoalMeasures> measures, LocalDate date) {
    return GoalProgressRules.progress(
                goal.goalType(),
                goal.period(),
                goal.metric(),
                goal.targetValue(),
                null,
                measures.get(goal.id()),
                date)
            .rate()
        == 100;
  }

  private Map<Long, GoalMeasures> measuresOn(
      long userId, LocalDate date, Map<LocalDate, Map<Long, GoalMeasures>> cache) {
    return cache.computeIfAbsent(
        date,
        d ->
            goalRepository.measures(userId, null, d).stream()
                .collect(Collectors.toMap(GoalMeasures::goalId, m -> m)));
  }

  private void notifyAchieved(long userId, long goalId, Long achievementId, OffsetDateTime now) {
    notificationRepository.insert(
        new NewNotification(userId, null, GOAL_ACHIEVED, null, null, goalId, achievementId, now));
  }
}
