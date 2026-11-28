package com.okimoto.fitlog.goal.controller;

import com.okimoto.fitlog.goal.calc.GoalProgressRules.BodyWeight;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.History;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.Progress;
import com.okimoto.fitlog.goal.repository.GoalRow;
import com.okimoto.fitlog.goal.service.GoalService;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 自分の目標（docs/api.md「Goal」）。目標値は保存した単位（日数・kg・分・km）。
 *
 * <p>まだ作っていない項目は、決まった値を返す：{@code progress}・{@code history}・{@code bodyWeight} は null（段階 3 の 1-2
 * で計算する）
 *
 * @param exercise 対象の種目。なければ null
 * @param expired 期限切れか（期限を過ぎて未達成）
 * @param cheerCount 応援の数
 */
public record GoalResponse(
    long id,
    String goalType,
    String name,
    String period,
    String metric,
    BigDecimal targetValue,
    ExerciseRef exercise,
    String bodyPart,
    LocalDate startedOn,
    LocalDate deadline,
    LocalDate achievedOn,
    boolean expired,
    String visibility,
    int cheerCount,
    Progress progress,
    History history,
    BodyWeight bodyWeight) {

  /** 対象の種目 */
  public record ExerciseRef(long id, String name) {}

  static GoalResponse from(GoalService.Goal goal) {
    GoalRow row = goal.row();
    return new GoalResponse(
        row.id(),
        row.goalType(),
        row.name(),
        row.period(),
        row.metric(),
        row.targetValue(),
        row.exerciseId() == null ? null : new ExerciseRef(row.exerciseId(), row.exerciseName()),
        row.bodyPart(),
        row.startedOn(),
        row.deadline(),
        row.achievedOn(),
        goal.expired(),
        row.visibility(),
        row.cheerCount(),
        goal.progress(),
        goal.history(),
        goal.bodyWeight());
  }
}
