package com.okimoto.fitlog.goal.calc;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 達成の判定の決まり（F-104、docs/features.md「目標」の判定のタイミング） */
public final class GoalJudgeRules {

  private GoalJudgeRules() {}

  /**
   * くり返しの目標で判定する期間の初日（古い順）。保存した記録の日を含む期間を判定する（過去の日付の記録で、過去の期間が 100% になった場合も）。
   * 目標を作った期間より前と、今日より後の期間は判定しない
   *
   * @param period week・month
   * @param startedOn 目標を作った日
   * @param dates 保存した記録の日（目標の作成・編集なら今日）
   * @param today 今日（日本時間）
   */
  public static List<LocalDate> periodsToJudge(
      String period, LocalDate startedOn, Set<LocalDate> dates, LocalDate today) {
    LocalDate first = GoalProgressRules.periodStart(period, startedOn);
    LocalDate last = GoalProgressRules.periodStart(period, today);
    return dates.stream()
        .map(date -> GoalProgressRules.periodStart(period, date))
        .filter(start -> !start.isBefore(first) && !start.isAfter(last))
        .distinct()
        .sorted()
        .toList();
  }
}
