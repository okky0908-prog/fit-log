package com.okimoto.fitlog.stats.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.stats.calc.CalorieRules.Calories;
import com.okimoto.fitlog.stats.service.CalorieService;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A-24 記録の消費カロリー（docs/api.md）。本人の記録だけ */
@RestController
public class CalorieController {

  private final CalorieService calorieService;

  public CalorieController(CalorieService calorieService) {
    this.calorieService = calorieService;
  }

  /**
   * A-24 の応答。体重の値そのものは返さない（記録した日だけ）。
   *
   * @param status {@code ok}（計算できた）か {@code no_body_record}（実施日以前の体重の記録がない。数値の項目は null）
   * @param totalKcal 合計（kcal）
   * @param aerobicKcal 有酸素の部分
   * @param strengthKcal 筋トレの部分
   * @param strengthIncluded 筋トレの部分を計算したか（トレーニング時間がない・筋トレの種目がない記録は false）
   * @param bodyWeightRecordedOn 使った体重を記録した日
   */
  public record CaloriesResponse(
      String status,
      Integer totalKcal,
      Integer aerobicKcal,
      Integer strengthKcal,
      Boolean strengthIncluded,
      LocalDate bodyWeightRecordedOn) {

    static CaloriesResponse from(Calories calories) {
      return new CaloriesResponse(
          calories.status().name().toLowerCase(Locale.ROOT),
          calories.totalKcal(),
          calories.aerobicKcal(),
          calories.strengthKcal(),
          calories.strengthIncluded(),
          calories.bodyWeightRecordedOn());
    }
  }

  /** A-24 記録の消費カロリーの目安。本人の記録だけ（他人の記録は公開でも 404） */
  @GetMapping("/api/workouts/{workoutId}/calories")
  public CaloriesResponse calories(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long workoutId) {
    return CaloriesResponse.from(calorieService.workout(user.id(), workoutId));
  }
}
