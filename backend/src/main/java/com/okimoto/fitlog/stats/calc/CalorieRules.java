package com.okimoto.fitlog.stats.calc;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * 消費カロリーの計算（F-86。docs/features.md・docs/database.md「消費カロリー」）。
 *
 * <p>消費カロリー（kcal）＝ METs × 体重（kg）× 時間（時間）× 1.05
 *
 * <ul>
 *   <li>有酸素の部分：セットごとの METs × 秒の合計（SQL でまとめる。ランニングで距離があるセットは速さの METs）
 *   <li>筋トレの部分：トレーニング時間があり、筋トレのセットがあるときだけ。METs はセット数で重みづけた平均、時間はトレーニング時間 − 有酸素の時間（0 以下なら 0）
 *   <li>それぞれと合計を、整数に四捨五入する（HALF_UP。合計は丸める前の値を足してから丸める）
 * </ul>
 */
public final class CalorieRules {

  private static final BigDecimal FACTOR = new BigDecimal("1.05");
  private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);
  private static final MathContext PRECISION = MathContext.DECIMAL64;

  private CalorieRules() {}

  /** 計算できたか */
  public enum Status {
    OK,
    NO_BODY_RECORD
  }

  /**
   * 記録1件の、計算のもとになる値（SQL でまとめたもの）。
   *
   * @param durationMin トレーニング時間（分）。なければ null
   * @param bodyWeightKg 実施日以前で一番近い日の体重。なければ null
   * @param bodyWeightRecordedOn その体重を記録した日
   * @param aerobicMetsSeconds 有酸素のセットごとの METs × 秒の合計
   * @param aerobicSeconds 有酸素のセットの秒の合計
   * @param strengthMetsSum 筋トレのセットごとの種目の METs の合計（セット数で重みづけた平均の分子）
   * @param strengthSetCount 筋トレのセット数
   */
  public record WorkoutEnergy(
      Integer durationMin,
      BigDecimal bodyWeightKg,
      LocalDate bodyWeightRecordedOn,
      BigDecimal aerobicMetsSeconds,
      int aerobicSeconds,
      BigDecimal strengthMetsSum,
      int strengthSetCount) {}

  /** 記録1件の消費カロリー（kcal に四捨五入）。体重の記録がなければ、数値の項目は null */
  public record Calories(
      Status status,
      Integer totalKcal,
      Integer aerobicKcal,
      Integer strengthKcal,
      Boolean strengthIncluded,
      LocalDate bodyWeightRecordedOn) {}

  /** 期間の合計。計算できた記録がなければ kcal は null */
  public record Total(Integer kcal, int excludedWorkoutCount) {}

  /** 記録1件の消費カロリー。体重の記録がなければ計算しない */
  public static Calories of(WorkoutEnergy energy) {
    BigDecimal weight = energy.bodyWeightKg();
    if (weight == null) {
      return new Calories(Status.NO_BODY_RECORD, null, null, null, null, null);
    }
    BigDecimal aerobic = kcal(energy.aerobicMetsSeconds(), weight);
    boolean strengthIncluded = energy.durationMin() != null && energy.strengthSetCount() > 0;
    BigDecimal strength = BigDecimal.ZERO;
    if (strengthIncluded) {
      int strengthSeconds = Math.max(0, energy.durationMin() * 60 - energy.aerobicSeconds());
      BigDecimal averageMets =
          energy.strengthMetsSum().divide(BigDecimal.valueOf(energy.strengthSetCount()), PRECISION);
      strength = kcal(averageMets.multiply(BigDecimal.valueOf(strengthSeconds)), weight);
    }
    return new Calories(
        Status.OK,
        round(aerobic.add(strength)),
        round(aerobic),
        round(strength),
        strengthIncluded,
        energy.bodyWeightRecordedOn());
  }

  /** 期間の合計。計算できた記録の値（四捨五入したもの）を足し、計算できなかった記録の数を数える */
  public static Total total(List<Calories> calories) {
    Integer sum = null;
    int excluded = 0;
    for (Calories each : calories) {
      if (each.status() == Status.NO_BODY_RECORD) {
        excluded++;
      } else {
        sum = (sum == null ? 0 : sum) + each.totalKcal();
      }
    }
    return new Total(sum, excluded);
  }

  /** METs × 秒 の値から、体重をかけて kcal にする（丸める前） */
  private static BigDecimal kcal(BigDecimal metsSeconds, BigDecimal weight) {
    return metsSeconds.multiply(weight).multiply(FACTOR).divide(SECONDS_PER_HOUR, PRECISION);
  }

  private static int round(BigDecimal kcal) {
    return kcal.setScale(0, RoundingMode.HALF_UP).intValueExact();
  }
}
