package com.okimoto.fitlog.goal.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 達成の判定で、くり返しの目標のどの期間を判定するか（docs/features.md「目標」の判定のタイミング、docs/test-plan.md 5.6） */
class GoalJudgeRulesTest {

  /** 2026-11-28（土）。今週は 11/23 から */
  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  @Test
  void 記録の日を含む週を判定する_同じ週の日はまとめる() {
    assertThat(
            GoalJudgeRules.periodsToJudge(
                "week",
                LocalDate.parse("2026-11-01"),
                Set.of(
                    LocalDate.parse("2026-11-24"),
                    LocalDate.parse("2026-11-28"),
                    LocalDate.parse("2026-11-17")),
                TODAY))
        .containsExactly(LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-23"));
  }

  @Test
  void 目標を作った週より前の期間は判定しない_作った週は判定する() {
    LocalDate startedOn = LocalDate.parse("2026-11-19");
    assertThat(
            GoalJudgeRules.periodsToJudge(
                "week",
                startedOn,
                Set.of(LocalDate.parse("2026-11-15"), LocalDate.parse("2026-11-16")),
                TODAY))
        .containsExactly(LocalDate.parse("2026-11-16"));
  }

  @Test
  void 月の目標は月の1日_未来の期間は判定しない() {
    assertThat(
            GoalJudgeRules.periodsToJudge(
                "month",
                LocalDate.parse("2026-09-15"),
                Set.of(
                    LocalDate.parse("2026-10-31"),
                    LocalDate.parse("2026-12-01"),
                    LocalDate.parse("2026-09-01")),
                TODAY))
        .containsExactly(LocalDate.parse("2026-09-01"), LocalDate.parse("2026-10-01"));
  }
}
