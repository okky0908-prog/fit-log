package com.okimoto.fitlog.goal.calc;

import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.goal.calc.GoalProgressRules.ActiveItem;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.BodyWeight;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.History;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.Progress;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 目標の達成率・達成の履歴・一覧の並び（docs/features.md「目標」、docs/api.md「Goal」、docs/test-plan.md 5.6） */
class GoalProgressRulesTest {

  /** 2026-11-28（土） */
  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  private static GoalMeasures measures() {
    return new GoalMeasures(1L, 0, null, null, null, null, null, null, null, 0, null);
  }

  @Nested
  class 期間 {

    @Test
    void 週は月曜から日曜_月は1日から末日() {
      assertThat(GoalProgressRules.periodStart("week", TODAY))
          .isEqualTo(LocalDate.parse("2026-11-23"));
      assertThat(GoalProgressRules.periodEnd("week", TODAY))
          .isEqualTo(LocalDate.parse("2026-11-29"));
      assertThat(GoalProgressRules.periodStart("month", TODAY))
          .isEqualTo(LocalDate.parse("2026-11-01"));
      assertThat(GoalProgressRules.periodEnd("month", TODAY))
          .isEqualTo(LocalDate.parse("2026-11-30"));
      // うるう年の2月
      assertThat(GoalProgressRules.periodEnd("month", LocalDate.parse("2028-02-10")))
          .isEqualTo(LocalDate.parse("2028-02-29"));
    }
  }

  @Nested
  class 達成率 {

    @ParameterizedTest
    @CsvSource({"0, 4, 0", "3, 4, 75", "4, 4, 100", "5, 4, 100", "1, 3, 33", "2, 3, 66"})
    void 今の値を目標値で割って_0から100の整数に切り捨てる(String current, String target, int rate) {
      assertThat(GoalProgressRules.rate(new BigDecimal(current), new BigDecimal(target)))
          .isEqualTo(rate);
    }

    @Test
    void 九十九点九パーセントは99() {
      assertThat(GoalProgressRules.rate(new BigDecimal("99.9"), new BigDecimal("100")))
          .isEqualTo(99);
    }

    @Test
    void 頻度はその週のトレーニング日数() {
      GoalMeasures m = new GoalMeasures(1L, 3, null, null, null, null, null, null, null, 0, null);
      assertThat(progress("frequency", "week", null, "4", null, m))
          .isEqualTo(new Progress(LocalDate.parse("2026-11-23"), new BigDecimal("3"), 75));
    }

    @Test
    void 量は合計で_有酸素の時間は分にする() {
      GoalMeasures m =
          new GoalMeasures(
              1L,
              0,
              new BigDecimal("1200.000"),
              5430,
              new BigDecimal("35.200"),
              null,
              null,
              null,
              null,
              0,
              null);
      assertThat(progress("volume", "month", "volume", "2400", null, m))
          .isEqualTo(new Progress(LocalDate.parse("2026-11-01"), new BigDecimal("1200.000"), 50));
      // 5430 秒 ＝ 90.5 分
      assertThat(progress("volume", "week", "duration", "100", null, m))
          .isEqualTo(new Progress(LocalDate.parse("2026-11-23"), new BigDecimal("90.500"), 90));
      assertThat(progress("volume", "month", "distance", "100", null, m).current())
          .isEqualTo(new BigDecimal("35.200"));
    }

    @Test
    void 量で記録がなければ0() {
      assertThat(progress("volume", "week", "distance", "100", null, measures()))
          .isEqualTo(new Progress(LocalDate.parse("2026-11-23"), BigDecimal.ZERO, 0));
    }

    @Test
    void 重量は今の自己ベスト_記録がなければ0() {
      GoalMeasures m =
          new GoalMeasures(
              1L, 0, null, null, null, new BigDecimal("95.000"), null, null, null, 0, null);
      assertThat(progress("weight", null, null, "100", null, m))
          .isEqualTo(new Progress(null, new BigDecimal("95.000"), 95));
      assertThat(progress("weight", null, null, "100", null, measures()))
          .isEqualTo(new Progress(null, BigDecimal.ZERO, 0));
    }

    @Test
    void 達成済みの重量と体重の目標は_記録が変わっても100() {
      GoalMeasures m =
          new GoalMeasures(
              1L, 0, null, null, null, new BigDecimal("90.000"), null, null, null, 0, null);
      assertThat(progress("weight", null, null, "100", TODAY, m).rate()).isEqualTo(100);
    }
  }

  @Nested
  class 体重の目標 {

    @ParameterizedTest(name = "[{index}] 開始 {0} → 今 {1}、目標 {2} → {3}%")
    @CsvSource({
      // 減らす目標
      "75, 73, 70, 40",
      "75, 70, 70, 100",
      "75, 69, 70, 100",
      // 反対の向きに動いたら 0
      "75, 76, 70, 0",
      // 増やす目標（同じ式）
      "60, 62, 65, 40",
      "60, 59, 65, 0",
      // 維持する目標は、今の体重によらず 100
      "70, 70, 70, 100",
      "70, 69, 70, 100",
      "70, 71, 70, 100"
    })
    void 開始時との差で達成率を出す(String start, String current, String target, int rate) {
      GoalMeasures m =
          new GoalMeasures(
              1L,
              0,
              null,
              null,
              null,
              null,
              new BigDecimal(start),
              TODAY.minusDays(10),
              new BigDecimal(current),
              0,
              null);
      Progress progress = progress("body_weight", null, null, target, null, m);
      assertThat(progress.rate()).isEqualTo(rate);
      assertThat(progress.current()).isEqualTo(new BigDecimal(current));
    }

    @Test
    void 体重の記録がなくなったら_今の値はなく0() {
      assertThat(progress("body_weight", null, null, "70", null, measures()))
          .isEqualTo(new Progress(null, null, 0));
    }

    @Test
    void 開始時の体重と今の体重() {
      GoalMeasures m =
          new GoalMeasures(
              1L,
              0,
              null,
              null,
              null,
              null,
              new BigDecimal("75.000"),
              LocalDate.parse("2026-11-14"),
              new BigDecimal("73.000"),
              0,
              null);
      assertThat(GoalProgressRules.bodyWeight("body_weight", m))
          .isEqualTo(
              new BodyWeight(
                  new BigDecimal("75.000"),
                  LocalDate.parse("2026-11-14"),
                  new BigDecimal("73.000")));
      assertThat(GoalProgressRules.bodyWeight("body_weight", measures())).isNull();
      assertThat(GoalProgressRules.bodyWeight("weight", m)).isNull();
    }
  }

  @Nested
  class 残りのケース {

    @Test
    void 達成済みの体重の目標は_記録がなくなっても今の体重が戻っても100() {
      GoalMeasures back =
          new GoalMeasures(
              1L,
              0,
              null,
              null,
              null,
              null,
              new BigDecimal("75"),
              TODAY,
              new BigDecimal("75"),
              0,
              null);
      assertThat(progress("body_weight", null, null, "70", TODAY, back).rate()).isEqualTo(100);
      assertThat(progress("body_weight", null, null, "70", TODAY, measures()).rate())
          .isEqualTo(100);
    }

    @Test
    void 開始時の体重だけがあり今の体重がないときも0() {
      GoalMeasures onlyStart =
          new GoalMeasures(
              1L, 0, null, null, null, null, new BigDecimal("75"), TODAY, null, 0, null);
      assertThat(progress("body_weight", null, null, "70", null, onlyStart))
          .isEqualTo(new Progress(null, null, 0));
    }

    @Test
    void 有酸素の時間の記録がなければ0分() {
      assertThat(progress("volume", "week", "duration", "100", null, measures()).current())
          .isEqualTo(BigDecimal.ZERO);
    }

    @Test
    void 量の目標の最後に達成した日は_期間の達成の日() {
      assertThat(GoalProgressRules.lastAchievedOn("volume", null, TODAY)).isEqualTo(TODAY);
    }
  }

  @Nested
  class 達成の履歴 {

    @Test
    void 作った週から今の週までの数と_達成した数() {
      // 2026-11-10（火）に作った毎週の目標：11/9・11/16・11/23 の3週
      assertThat(GoalProgressRules.history("week", LocalDate.parse("2026-11-10"), 2, TODAY))
          .isEqualTo(new History(2, 3));
      // 2026-09-30 に作った毎月の目標：9・10・11月の3か月
      assertThat(GoalProgressRules.history("month", LocalDate.parse("2026-09-30"), 0, TODAY))
          .isEqualTo(new History(0, 3));
      // 今日作った目標は1期間
      assertThat(GoalProgressRules.history("week", TODAY, 0, TODAY)).isEqualTo(new History(0, 1));
    }

    @Test
    void くり返しでない目標は履歴を持たない() {
      assertThat(GoalProgressRules.history(null, TODAY, 0, TODAY)).isNull();
    }
  }

  @Nested
  class 一覧の並び {

    @Test
    void 進行中は期限と期間の終わりが近い順_期限なしはその後_期限切れは最後() {
      List<ActiveItem> items =
          new ArrayList<>(
              List.of(
                  new ActiveItem(1L, false, null),
                  new ActiveItem(2L, true, LocalDate.parse("2026-11-20")),
                  new ActiveItem(3L, false, LocalDate.parse("2026-11-30")),
                  new ActiveItem(4L, false, LocalDate.parse("2026-11-29")),
                  new ActiveItem(5L, true, LocalDate.parse("2026-11-10")),
                  new ActiveItem(6L, false, LocalDate.parse("2026-11-29"))));
      items.sort(GoalProgressRules.ACTIVE_ORDER);
      assertThat(items).extracting(ActiveItem::id).containsExactly(4L, 6L, 3L, 1L, 5L, 2L);
    }

    @Test
    void 進行中の並びに使う日は_くり返しなら今の期間の終わり_ほかは期限() {
      assertThat(GoalProgressRules.dueDate("week", null, TODAY))
          .isEqualTo(LocalDate.parse("2026-11-29"));
      assertThat(GoalProgressRules.dueDate("month", null, TODAY))
          .isEqualTo(LocalDate.parse("2026-11-30"));
      assertThat(GoalProgressRules.dueDate(null, LocalDate.parse("2026-12-31"), TODAY))
          .isEqualTo(LocalDate.parse("2026-12-31"));
      assertThat(GoalProgressRules.dueDate(null, null, TODAY)).isNull();
    }

    @Test
    void 達成済みの一覧に入るのは_達成日のある目標と_1回以上達成したくり返しの目標() {
      assertThat(GoalProgressRules.lastAchievedOn("weight", TODAY, null)).isEqualTo(TODAY);
      assertThat(GoalProgressRules.lastAchievedOn("weight", null, null)).isNull();
      assertThat(GoalProgressRules.lastAchievedOn("frequency", null, TODAY.minusDays(3)))
          .isEqualTo(TODAY.minusDays(3));
      assertThat(GoalProgressRules.lastAchievedOn("frequency", null, null)).isNull();
    }
  }

  private static Progress progress(
      String goalType,
      String period,
      String metric,
      String target,
      LocalDate achievedOn,
      GoalMeasures m) {
    return GoalProgressRules.progress(
        goalType, period, metric, new BigDecimal(target), achievedOn, m, TODAY);
  }
}
