package com.okimoto.fitlog.stats.calc;

import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.stats.calc.CalorieRules.Calories;
import com.okimoto.fitlog.stats.calc.CalorieRules.Status;
import com.okimoto.fitlog.stats.calc.CalorieRules.Total;
import com.okimoto.fitlog.stats.calc.CalorieRules.WorkoutEnergy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 消費カロリーの計算（F-86）。docs/test-plan.md 5.5 のデシジョンテーブル。体重はどれも 70kg。
 *
 * <p>式：METs × 体重（kg）× 時間（時間）× 1.05。有酸素はセットごとの METs × 秒の合計で、筋トレはセット数で重みづけた平均の METs ×（トレーニング時間 −
 * 有酸素の時間）
 */
class CalorieRulesTest {

  private static final LocalDate RECORDED_ON = LocalDate.of(2026, 11, 13);
  private static final BigDecimal WEIGHT = new BigDecimal("70.000");

  @Test
  void ケース1_体重の記録がなければ_no_body_recordで数値はnull() {
    Calories calories =
        CalorieRules.of(new WorkoutEnergy(60, null, null, metsSec(0), 0, mets(18), 3));

    assertThat(calories)
        .isEqualTo(new Calories(Status.NO_BODY_RECORD, null, null, null, null, null));
  }

  @Test
  void ケース2_トレーニング時間も有酸素もなければ_0kcalで筋トレは含まない() {
    Calories calories =
        CalorieRules.of(new WorkoutEnergy(null, WEIGHT, RECORDED_ON, metsSec(0), 0, mets(12), 2));

    assertThat(calories).isEqualTo(new Calories(Status.OK, 0, 0, 0, false, RECORDED_ON));
  }

  @Test
  void ケース3_有酸素がなければ_筋トレの部分だけ() {
    // 6.0 × 70 × 1時間 × 1.05 ＝ 441
    Calories calories =
        CalorieRules.of(new WorkoutEnergy(60, WEIGHT, RECORDED_ON, metsSec(0), 0, mets(18), 3));

    assertThat(calories).isEqualTo(new Calories(Status.OK, 441, 0, 441, true, RECORDED_ON));
  }

  @Test
  void ケース4_有酸素と筋トレ_筋トレの時間はトレーニング時間から有酸素の時間を引く_四捨五入はHALF_UP() {
    // 有酸素：7.0 × 1800秒 → 70 × 12600 ÷ 3600 × 1.05 ＝ 257.25 → 257
    // 筋トレ：6.0 × 70 × （60分 − 30分）× 1.05 ＝ 220.5 → 221（x.5 は切り上げ）
    // 合計：477.75 → 478（それぞれを丸めてから足さない）
    Calories calories =
        CalorieRules.of(
            new WorkoutEnergy(60, WEIGHT, RECORDED_ON, metsSec(7.0 * 1800), 1800, mets(18), 3));

    assertThat(calories).isEqualTo(new Calories(Status.OK, 478, 257, 221, true, RECORDED_ON));
  }

  @Test
  void ケース5_有酸素の時間がトレーニング時間以上なら_筋トレは0() {
    // 8.3 × 70 × 1時間 × 1.05 ＝ 610.05 → 610。筋トレの時間は 30分 − 60分 < 0 なので 0
    for (int durationMin : new int[] {30, 60}) {
      Calories calories =
          CalorieRules.of(
              new WorkoutEnergy(
                  durationMin, WEIGHT, RECORDED_ON, metsSec(8.3 * 3600), 3600, mets(6), 1));

      assertThat(calories).isEqualTo(new Calories(Status.OK, 610, 610, 0, true, RECORDED_ON));
    }
  }

  @Test
  void ケース7_トレーニング時間がなければ_有酸素だけで筋トレは含まない() {
    Calories calories =
        CalorieRules.of(
            new WorkoutEnergy(null, WEIGHT, RECORDED_ON, metsSec(8.3 * 3600), 3600, mets(6), 1));

    assertThat(calories).isEqualTo(new Calories(Status.OK, 610, 610, 0, false, RECORDED_ON));
  }

  /** 筋トレの種目がない記録は、平均の分母（セット数）が 0 でも例外にならず、筋トレは 0・含まない（休憩とみなす） */
  @Test
  void 筋トレの種目がなければ_トレーニング時間が有酸素より長くても有酸素だけ() {
    Calories calories =
        CalorieRules.of(
            new WorkoutEnergy(60, WEIGHT, RECORDED_ON, metsSec(8.3 * 1800), 1800, mets(0), 0));

    // 8.3 × 70 × 0.5 × 1.05 ＝ 305.025 → 305
    assertThat(calories).isEqualTo(new Calories(Status.OK, 305, 305, 0, false, RECORDED_ON));
  }

  @Test
  void 筋トレのMETsはセット数で重みづけた平均で_単純平均ではない() {
    // 6.0 を3セット・3.5 を1セット：(18 + 3.5) ÷ 4 ＝ 5.375（単純平均なら 4.75）
    // 5.375 × 70 × 1時間 × 1.05 ＝ 395.0625 → 395（単純平均なら 349）
    Calories calories =
        CalorieRules.of(new WorkoutEnergy(60, WEIGHT, RECORDED_ON, metsSec(0), 0, mets(21.5), 4));

    assertThat(calories.strengthKcal()).isEqualTo(395);
  }

  /** 合計は、有酸素と筋トレを丸める前の値を足してから丸める（それぞれを丸めてから足すと、端数の分だけ少なくなる） */
  @Test
  void 合計は丸める前の値を足してから丸める() {
    // 体重 60kg。有酸素：4.6 × 600秒 → 60 × 2760 ÷ 3600 × 1.05 ＝ 48.3 → 48
    // 筋トレ：6.0 × 60 × （21分 − 10分）× 1.05 ＝ 69.3 → 69
    // 合計：117.6 → 118（丸めてから足すと 117）
    Calories calories =
        CalorieRules.of(
            new WorkoutEnergy(
                21, new BigDecimal("60.000"), RECORDED_ON, metsSec(4.6 * 600), 600, mets(6), 1));

    assertThat(calories).isEqualTo(new Calories(Status.OK, 118, 48, 69, true, RECORDED_ON));
  }

  @Test
  void 週間月間の合計は_計算できた記録だけを足し_除いた数を数える() {
    Calories ok441 = new Calories(Status.OK, 441, 0, 441, true, RECORDED_ON);
    Calories ok610 = new Calories(Status.OK, 610, 610, 0, false, RECORDED_ON);
    Calories none = new Calories(Status.NO_BODY_RECORD, null, null, null, null, null);

    assertThat(CalorieRules.total(List.of(ok441, none, ok610))).isEqualTo(new Total(1051, 1));
    assertThat(CalorieRules.total(List.of(none, none))).isEqualTo(new Total(null, 2));
    assertThat(CalorieRules.total(List.of())).isEqualTo(new Total(null, 0));
  }

  private static BigDecimal metsSec(double value) {
    return BigDecimal.valueOf(value);
  }

  private static BigDecimal mets(double value) {
    return BigDecimal.valueOf(value);
  }
}
