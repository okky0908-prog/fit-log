package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.goal.calc.GoalMeasures;
import com.okimoto.fitlog.goal.calc.GoalProgressRules;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.goal.repository.PublicGoalRow;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * そのユーザーの公開した目標（F-106、docs/api.md A-84）。見え方は投稿と同じ規則。
 *
 * <p>達成率だけを返し、もとになった記録の値（今の合計・自己ベスト・体重など）は返さない（docs/test-plan.md 4.2）
 */
@Service
public class PublicGoalService {

  private final GoalRepository goalRepository;
  private final UserRepository userRepository;
  private final Clock clock;

  public PublicGoalService(
      GoalRepository goalRepository, UserRepository userRepository, Clock clock) {
    this.goalRepository = goalRepository;
    this.userRepository = userRepository;
    this.clock = clock;
  }

  /**
   * 公開した目標1件と、達成率。
   *
   * @param rate 0〜100 の整数
   */
  public record PublicGoal(PublicGoalRow row, int rate) {}

  /** A-84 そのユーザーの見てよい目標。ないユーザーは 404。目標の数によらず SQL の数は同じ */
  @Transactional(readOnly = true)
  public List<PublicGoal> list(long me, String username) {
    long owner =
        userRepository
            .findByUsernameIgnoreCase(username)
            .orElseThrow(() -> new ApiException(ErrorCode.USER_NOT_FOUND))
            .getId();
    List<PublicGoalRow> rows = goalRepository.findPublic(owner, me);
    if (rows.isEmpty()) {
      return List.of();
    }
    LocalDate today = JapanTime.today(clock);
    Map<Long, GoalMeasures> measures =
        goalRepository.measures(owner, null, today).stream()
            .collect(Collectors.toMap(GoalMeasures::goalId, m -> m));
    return rows.stream()
        .map(row ->
            new PublicGoal(
                row,
                GoalProgressRules.progress(
                        row.goalType(),
                        row.period(),
                        row.metric(),
                        row.targetValue(),
                        row.achievedOn(),
                        measures.get(row.id()),
                        today)
                    .rate()))
        .toList();
  }
}
