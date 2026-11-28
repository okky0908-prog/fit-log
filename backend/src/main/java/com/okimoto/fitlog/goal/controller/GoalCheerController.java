package com.okimoto.fitlog.goal.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.goal.service.GoalCheerService;
import com.okimoto.fitlog.goal.service.GoalCheerService.CheerState;
import com.okimoto.fitlog.goal.service.PublicGoalService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** 公開した目標と応援（docs/api.md A-84・A-116・A-117） */
@RestController
public class GoalCheerController {

  private final GoalCheerService cheerService;
  private final PublicGoalService publicGoalService;

  public GoalCheerController(GoalCheerService cheerService, PublicGoalService publicGoalService) {
    this.cheerService = cheerService;
    this.publicGoalService = publicGoalService;
  }

  /**
   * 他人の公開した目標（docs/api.md「PublicGoal」）。もとになった記録の値（progress.current・history・bodyWeight）は入れない
   *
   * @param rate 0〜100 の整数
   * @param cheeredByMe 見ている人が応援したか
   */
  public record PublicGoalResponse(
      long id,
      String goalType,
      String name,
      String period,
      String metric,
      BigDecimal targetValue,
      LocalDate deadline,
      LocalDate achievedOn,
      int rate,
      int cheerCount,
      boolean cheeredByMe) {

    static PublicGoalResponse from(PublicGoalService.PublicGoal goal) {
      var row = goal.row();
      return new PublicGoalResponse(
          row.id(),
          row.goalType(),
          row.name(),
          row.period(),
          row.metric(),
          row.targetValue(),
          row.deadline(),
          row.achievedOn(),
          goal.rate(),
          row.cheerCount(),
          row.cheeredByMe());
    }
  }

  /** A-84 そのユーザーの公開した目標（見てよい目標。達成済み以外を先に） */
  @GetMapping("/api/users/{username}/goals")
  public List<PublicGoalResponse> publicGoals(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable String username) {
    return publicGoalService.list(user.id(), username).stream()
        .map(PublicGoalResponse::from)
        .toList();
  }

  /** A-116 応援する */
  @PostMapping("/api/goals/{goalId}/cheers")
  public CheerState cheer(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long goalId) {
    return cheerService.cheer(user.id(), goalId);
  }

  /** A-117 応援を取り消す */
  @DeleteMapping("/api/goals/{goalId}/cheers")
  public CheerState uncheer(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long goalId) {
    return cheerService.uncheer(user.id(), goalId);
  }
}
