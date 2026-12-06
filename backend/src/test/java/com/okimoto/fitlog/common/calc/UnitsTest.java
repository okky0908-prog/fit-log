package com.okimoto.fitlog.common.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 単位（kg・lb・km・mi）の決まり（docs/test-plan.md 4.3） */
class UnitsTest {

  @ParameterizedTest
  @ValueSource(strings = {"kg", "lb"})
  void 重量の単位はkgとlb(String unit) {
    assertThat(Units.isWeightUnit(unit)).isTrue();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"KG", "km", "g", "pound"})
  void それ以外は重量の単位ではない(String unit) {
    assertThat(Units.isWeightUnit(unit)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"km", "mi"})
  void 距離の単位はkmとmi(String unit) {
    assertThat(Units.isDistanceUnit(unit)).isTrue();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"KM", "kg", "m", "mile"})
  void それ以外は距離の単位ではない(String unit) {
    assertThat(Units.isDistanceUnit(unit)).isFalse();
  }

  @Test
  void lbとmiかを見分ける_nullはどちらでもない() {
    assertThat(Units.isLb("lb")).isTrue();
    assertThat(Units.isLb("kg")).isFalse();
    assertThat(Units.isLb(null)).isFalse();
    assertThat(Units.isMile("mi")).isTrue();
    assertThat(Units.isMile("km")).isFalse();
    assertThat(Units.isMile(null)).isFalse();
  }

  /** 換算は丸めない（上限の判定に使う）。1lb ＝ 0.45359237kg、1mi ＝ 1.609344km（定義の値） */
  @Test
  void 換算は定義の値で_丸めない() {
    assertThat(Units.toKg(new BigDecimal("1"), "lb")).isEqualByComparingTo("0.45359237");
    assertThat(Units.toKg(new BigDecimal("60.25"), "kg")).isEqualByComparingTo("60.25");
    assertThat(Units.toKm(new BigDecimal("1"), "mi")).isEqualByComparingTo("1.609344");
    assertThat(Units.toKm(new BigDecimal("5.5"), "km")).isEqualByComparingTo("5.5");
  }

  /** 保存する値は、小数第3位に四捨五入する（docs/database.md の単位） */
  @ParameterizedTest
  @CsvSource({
    "135, lb, 61.235",
    "0.5, lb, 0.227",
    "1100, lb, 498.952",
    "60.25, kg, 60.250",
  })
  void 保存するkgは小数第3位に四捨五入する(String weight, String unit, String expected) {
    BigDecimal kg = Units.storedKg(new BigDecimal(weight), unit);
    assertThat(kg).isEqualByComparingTo(expected);
    assertThat(kg.scale()).isEqualTo(3);
  }

  @ParameterizedTest
  @CsvSource({
    "3.1, mi, 4.989", // 4.9889664
    "0.01, mi, 0.016", // 0.01609344
    "5, km, 5.000",
  })
  void 保存するkmは小数第3位に四捨五入する(String distance, String unit, String expected) {
    BigDecimal km = Units.storedKm(new BigDecimal(distance), unit);
    assertThat(km).isEqualByComparingTo(expected);
    assertThat(km.scale()).isEqualTo(3);
  }
}
