package com.okimoto.fitlog.goal.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.goal.calc.GoalInput;
import com.okimoto.fitlog.goal.repository.GoalAchievement;
import com.okimoto.fitlog.goal.service.GoalService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 自分の目標（docs/api.md A-110〜A-115）。公開した目標と応援は {@link GoalCheerController} */
@RestController
@RequestMapping("/api/goals")
public class GoalController {

  private final GoalService goalService;

  public GoalController(GoalService goalService) {
    this.goalService = goalService;
  }

  /** A-111・A-113 のリクエスト */
  public record GoalRequest(
      String goalType,
      String name,
      String period,
      String metric,
      BigDecimal targetValue,
      String weightUnit,
      String distanceUnit,
      Long exerciseId,
      String bodyPart,
      LocalDate deadline,
      String visibility) {

    GoalInput toInput() {
      return new GoalInput(
          goalType,
          name,
          period,
          metric,
          targetValue,
          weightUnit,
          distanceUnit,
          exerciseId,
          bodyPart,
          deadline,
          visibility);
    }
  }

  /** A-110 自分の目標の一覧。status は active（進行中。初期値）・achieved（達成済み）。それ以外は 400 */
  @GetMapping
  public List<GoalResponse> list(
      @AuthenticationPrincipal AuthenticatedUser user,
      @RequestParam(defaultValue = "active") String status) {
    boolean achieved =
        switch (status) {
          case "active" -> false;
          case "achieved" -> true;
          default -> throw new ApiException(ErrorCode.MALFORMED_REQUEST);
        };
    return goalService.list(user.id(), achieved).stream().map(GoalResponse::from).toList();
  }

  /** A-111 目標の作成 */
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public GoalResponse create(
      @AuthenticationPrincipal AuthenticatedUser user, @RequestBody GoalRequest request) {
    return GoalResponse.from(goalService.create(user.id(), request.toInput()));
  }

  /** A-112 目標1件（編集の画面用） */
  @GetMapping("/{goalId}")
  public GoalResponse get(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long goalId) {
    return GoalResponse.from(goalService.get(user.id(), goalId));
  }

  /** A-113 目標の編集 */
  @PutMapping("/{goalId}")
  public GoalResponse update(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable long goalId,
      @RequestBody GoalRequest request) {
    return GoalResponse.from(goalService.update(user.id(), goalId, request.toInput()));
  }

  /** A-115 の応答 */
  public record AchievementsResponse(List<GoalAchievement> achievements, int totalPeriods) {}

  /** A-115 くり返しの目標の達成の履歴（達成した期間の新しい順と、期間の数） */
  @GetMapping("/{goalId}/achievements")
  public AchievementsResponse achievements(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long goalId) {
    GoalService.Achievements result = goalService.achievements(user.id(), goalId);
    return new AchievementsResponse(result.achievements(), result.totalPeriods());
  }

  /** A-114 目標の削除 */
  @DeleteMapping("/{goalId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long goalId) {
    goalService.delete(user.id(), goalId);
  }
}
