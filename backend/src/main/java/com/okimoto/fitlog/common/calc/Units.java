package com.okimoto.fitlog.common.calc;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 単位（重量の kg・lb、距離の km・mi）の決まり（docs/test-plan.md 4.3。画面の lib/format/units.ts と同じ係数）。
 *
 * <p>DB には kg・km で、小数第3位までを保存する。画面から lb・mi で届いた値は、ここで kg・km にする
 */
public final class Units {

  public static final String KG = "kg";
  public static final String LB = "lb";
  public static final String KM = "km";
  public static final String MI = "mi";

  /** 1lb の kg（国際ポンドの定義の値） */
  private static final BigDecimal KG_PER_LB = new BigDecimal("0.45359237");

  /** 1mi の km（国際マイルの定義の値） */
  private static final BigDecimal KM_PER_MILE = new BigDecimal("1.609344");

  /** 保存する値の小数の桁数 */
  private static final int STORED_SCALE = 3;

  private Units() {}

  /** 重量の単位（kg・lb）か */
  public static boolean isWeightUnit(String unit) {
    return KG.equals(unit) || LB.equals(unit);
  }

  /** 距離の単位（km・mi）か */
  public static boolean isDistanceUnit(String unit) {
    return KM.equals(unit) || MI.equals(unit);
  }

  public static boolean isLb(String unit) {
    return LB.equals(unit);
  }

  public static boolean isMile(String unit) {
    return MI.equals(unit);
  }

  /** kg にする（丸めない。上限の判定に使う）。lb 以外はそのまま */
  public static BigDecimal toKg(BigDecimal weight, String unit) {
    return isLb(unit) ? weight.multiply(KG_PER_LB) : weight;
  }

  /** km にする（丸めない。上限の判定に使う）。mi 以外はそのまま */
  public static BigDecimal toKm(BigDecimal distance, String unit) {
    return isMile(unit) ? distance.multiply(KM_PER_MILE) : distance;
  }

  /** 保存する kg（小数第3位に四捨五入） */
  public static BigDecimal storedKg(BigDecimal weight, String unit) {
    return stored(toKg(weight, unit));
  }

  /** 保存する km（小数第3位に四捨五入） */
  public static BigDecimal storedKm(BigDecimal distance, String unit) {
    return stored(toKm(distance, unit));
  }

  /** 保存する桁（小数第3位に四捨五入）にする。単位を換算したあとの値に使う */
  public static BigDecimal stored(BigDecimal value) {
    return value.setScale(STORED_SCALE, RoundingMode.HALF_UP);
  }
}
