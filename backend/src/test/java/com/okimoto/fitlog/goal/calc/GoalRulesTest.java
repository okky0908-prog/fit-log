package com.okimoto.fitlog.goal.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 目標の入力チェックと、保存する目標値への換算（docs/features.md「目標」、docs/database.md「goals」、docs/test-plan.md 5.1 の目標の行）。
 * 範囲・刻みは、送った単位で確かめる
 */
class GoalRulesTest {

  private static final LocalDate TODAY = LocalDate.parse("2026-11-28");

  private static GoalInput frequency(String period, String target) {
    return new GoalInput(
        "frequency", "週4日", period, null, dec(target), null, null, null, null, null, "private");
  }

  private static GoalInput volume(
      String metric, String target, String weightUnit, String distanceUnit) {
    return new GoalInput(
        "volume",
        "月間",
        "month",
        metric,
        dec(target),
        weightUnit,
        distanceUnit,
        null,
        null,
        null,
        "public");
  }

  private static GoalInput weight(String target, String unit) {
    return new GoalInput(
        "weight", "ベンチ", null, null, dec(target), unit, null, 1L, null, null, "followers");
  }

  private static GoalInput bodyWeight(String target, String unit) {
    return new GoalInput(
        "body_weight", "体重", null, null, dec(target), unit, null, null, null, null, "private");
  }

  private static Map<String, String> check(GoalInput input) {
    return GoalRules.check(input, TODAY, null);
  }

  @Nested
  class 頻度 {

    @ParameterizedTest
    @CsvSource({"week, 1", "week, 7", "month, 1", "month, 31", "week, 4.000"})
    void 毎週1から7_毎月1から31の整数は通る(String period, String target) {
      assertThat(check(frequency(period, target))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"week, 0", "week, 8", "month, 32", "week, 3.5"})
    void 範囲の外と小数は通らない(String period, String target) {
      assertThat(check(frequency(period, target)))
          .containsExactly(Map.entry("targetValue", GoalRules.FREQUENCY_TARGET));
    }

    @Test
    void 期間がなければ通らない() {
      assertThat(check(frequency(null, "4"))).containsKey("period");
      assertThat(check(frequency("day", "4"))).containsKey("period");
    }

    @Test
    void 使わない項目に値があれば通らない() {
      GoalInput input =
          new GoalInput(
              "frequency",
              "週4日",
              "week",
              "volume",
              dec("4"),
              null,
              null,
              1L,
              "chest",
              TODAY.plusDays(1),
              "private");
      assertThat(check(input))
          .containsOnlyKeys("metric", "exerciseId", "bodyPart", "deadline")
          .containsValue(GoalRules.NOT_ALLOWED);
    }
  }

  @Nested
  class 量 {

    @ParameterizedTest
    @CsvSource({
      "volume, 1, kg, ''",
      "volume, 999999, kg, ''",
      "volume, 999999, lb, ''",
      "duration, 1, '', ''",
      "duration, 44640, '', ''",
      "distance, 0.01, '', km",
      "distance, 15500, '', km",
      "distance, 9631.25, '', mi"
    })
    void 単位ごとの範囲の中は通る(String metric, String target, String wu, String du) {
      assertThat(check(volume(metric, target, blank(wu), blank(du)))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
      "volume, 0, kg, '', 総挙上量", "volume, 1000000, kg, '', 総挙上量", "volume, 100.5, kg, '', 総挙上量",
      "duration, 0, '', '', 有酸素の時間", "duration, 44641, '', '', 有酸素の時間",
          "duration, 30.5, '', '', 有酸素の時間",
      "distance, 0, '', km, 距離", "distance, 15500.01, '', km, 距離", "distance, 5.005, '', km, 距離",
      "distance, 9631.26, '', mi, 距離"
    })
    void 範囲の外と刻みに合わない値は通らない(String metric, String target, String wu, String du, String name) {
      assertThat(check(volume(metric, target, blank(wu), blank(du))))
          .containsOnlyKeys("targetValue")
          .hasValueSatisfying(new org.assertj.core.api.Condition<>(m -> m.contains(name), name));
    }

    @Test
    void 何の合計か_単位がなければ通らない() {
      assertThat(check(volume(null, "100", "kg", null))).containsOnlyKeys("metric");
      assertThat(check(volume("volume", "100", null, null))).containsOnlyKeys("weightUnit");
      assertThat(check(volume("distance", "100", null, "yd"))).containsOnlyKeys("distanceUnit");
    }

    @Test
    void 種目と部位は_どちらか1つだけ_部位は決まった値だけ() {
      GoalInput both =
          new GoalInput(
              "volume",
              "月間",
              "month",
              "volume",
              dec("1000"),
              "kg",
              null,
              1L,
              "chest",
              null,
              "public");
      assertThat(check(both)).containsExactly(Map.entry("bodyPart", GoalRules.EXERCISE_OR_PART));
      GoalInput unknownPart =
          new GoalInput(
              "volume",
              "月間",
              "month",
              "volume",
              dec("1000"),
              "kg",
              null,
              null,
              "neck",
              null,
              "public");
      assertThat(check(unknownPart)).containsOnlyKeys("bodyPart");
    }
  }

  @Nested
  class 重量 {

    @ParameterizedTest
    @CsvSource({"0.25, kg", "500, kg", "100.75, kg", "0.5, lb", "1100, lb", "225.5, lb"})
    void 記録の重量と同じ範囲と刻みは通る(String target, String unit) {
      assertThat(check(weight(target, unit))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"0, kg", "500.25, kg", "100.1, kg", "0, lb", "1100.5, lb", "225.25, lb"})
    void 範囲の外と刻みに合わない値は通らない(String target, String unit) {
      assertThat(check(weight(target, unit))).containsOnlyKeys("targetValue");
    }

    @Test
    void 種目がなければ通らない() {
      GoalInput input =
          new GoalInput(
              "weight", "ベンチ", null, null, dec("100"), "kg", null, null, null, null, "public");
      assertThat(check(input))
          .containsExactly(Map.entry("exerciseId", GoalRules.EXERCISE_REQUIRED));
    }
  }

  @Nested
  class 体重 {

    @ParameterizedTest
    @CsvSource({"20.0, kg", "300.0, kg", "44.0, lb", "661.0, lb"})
    void 体重の記録と同じ範囲と刻みは通る(String target, String unit) {
      assertThat(check(bodyWeight(target, unit))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"19.9, kg", "300.1, kg", "73.05, kg", "43.8, lb", "661.2, lb", "150.1, lb"})
    void 範囲の外と刻みに合わない値は通らない(String target, String unit) {
      assertThat(check(bodyWeight(target, unit))).containsOnlyKeys("targetValue");
    }

    @ParameterizedTest
    @ValueSource(strings = {"public", "followers"})
    void 自分のみ以外にはできない(String visibility) {
      GoalInput input =
          new GoalInput(
              "body_weight", "体重", null, null, dec("70"), "kg", null, null, null, null, visibility);
      assertThat(check(input))
          .containsExactly(Map.entry("visibility", GoalRules.BODY_WEIGHT_PRIVATE));
    }
  }

  @Nested
  class 共通の項目 {

    @Test
    void 種類が正しくなければ_ほかの項目は確かめない() {
      GoalInput input =
          new GoalInput("streak", "", null, null, null, null, null, null, null, null, "x");
      assertThat(check(input)).containsExactly(Map.entry("goalType", GoalRules.GOAL_TYPE));
      assertThat(
              check(new GoalInput(null, "", null, null, null, null, null, null, null, null, "x")))
          .containsOnlyKeys("goalType");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほま"})
    void 名前は前後の空白を除いて1から30文字(String name) {
      GoalInput input =
          new GoalInput(
              "frequency", name, "week", null, dec("4"), null, null, null, null, null, "private");
      assertThat(check(input)).containsExactly(Map.entry("name", GoalRules.NAME));
    }

    @Test
    void 名前は30文字まで_絵文字も1文字() {
      String thirty = "🏋".repeat(30);
      GoalInput input =
          new GoalInput(
              "frequency",
              " " + thirty + " ",
              "week",
              null,
              dec("4"),
              null,
              null,
              null,
              null,
              null,
              "private");
      assertThat(check(input)).isEmpty();
    }

    @Test
    void 公開範囲は3つのどれか() {
      GoalInput input =
          new GoalInput(
              "frequency", "週4日", "week", null, dec("4"), null, null, null, null, null, "friends");
      assertThat(check(input)).containsExactly(Map.entry("visibility", GoalRules.VISIBILITY));
    }

    @Test
    void 目標値がなければ通らない() {
      GoalInput input =
          new GoalInput(
              "frequency", "週4日", "week", null, null, null, null, null, null, null, "private");
      assertThat(check(input)).containsOnlyKeys("targetValue");
    }

    @Test
    void 期限は明日以降_今日以前は通らない() {
      assertThat(check(withDeadline(TODAY.plusDays(1)))).isEmpty();
      assertThat(check(withDeadline(TODAY)))
          .containsExactly(Map.entry("deadline", GoalRules.DEADLINE));
      assertThat(check(withDeadline(null))).isEmpty();
    }

    @Test
    void 編集で期限を変えなければ_過ぎた期限のままでも通る() {
      LocalDate past = TODAY.minusDays(3);
      assertThat(GoalRules.check(withDeadline(past), TODAY, past)).isEmpty();
      assertThat(GoalRules.check(withDeadline(past), TODAY, past.plusDays(1)))
          .containsOnlyKeys("deadline");
    }

    private GoalInput withDeadline(LocalDate deadline) {
      return new GoalInput(
          "weight", "ベンチ", null, null, dec("100"), "kg", null, 1L, null, deadline, "public");
    }
  }

  @Nested
  class 項目ごとの残りのケース {

    @Test
    void 名前がなければ通らない() {
      GoalInput input =
          new GoalInput(
              "frequency", null, "week", null, dec("4"), null, null, null, null, null, "private");
      assertThat(check(input)).containsExactly(Map.entry("name", GoalRules.NAME));
    }

    @Test
    void 量の目標は_種目だけ_部位だけなら通る() {
      GoalInput exerciseOnly =
          new GoalInput(
              "volume", "月間", "month", "volume", dec("1000"), "kg", null, 1L, null, null, "public");
      GoalInput partOnly =
          new GoalInput(
              "volume",
              "月間",
              "month",
              "volume",
              dec("1000"),
              "kg",
              null,
              null,
              "chest",
              null,
              "public");
      assertThat(check(exerciseOnly)).isEmpty();
      assertThat(check(partOnly)).isEmpty();
    }

    @Test
    void ポンドの総挙上量の誤りはポンドで伝える_距離がなければ通らない() {
      assertThat(check(volume("volume", "0", "lb", null)))
          .containsExactly(Map.entry("targetValue", GoalRules.VOLUME_LB));
      assertThat(check(volume("distance", null, null, "km"))).containsOnlyKeys("targetValue");
    }

    @Test
    void 重量と体重の目標は_重量の単位がなければ通らない() {
      assertThat(check(weight("100", "st")))
          .containsExactly(Map.entry("weightUnit", GoalRules.WEIGHT_UNIT));
      assertThat(check(bodyWeight("70", null)))
          .containsExactly(Map.entry("weightUnit", GoalRules.WEIGHT_UNIT));
    }

    @Test
    void 体重の目標で公開範囲がなければ_公開範囲を選ぶように伝える() {
      GoalInput input =
          new GoalInput(
              "body_weight", "体重", null, null, dec("70"), "kg", null, null, null, null, null);
      assertThat(check(input)).containsExactly(Map.entry("visibility", GoalRules.VISIBILITY));
    }

    @Test
    void 単位で換算しない目標値は_そのまま保存する() {
      // 有酸素の時間はポンドを送っても分のまま、距離は km ならそのまま
      assertThat(GoalRules.storedTarget(volume("duration", "600", "lb", null)))
          .isEqualTo(dec("600.000"));
      assertThat(GoalRules.storedTarget(volume("distance", "10.5", null, "km")))
          .isEqualTo(dec("10.500"));
    }
  }

  @Nested
  class 期限切れ {

    @Test
    void 期限を過ぎて未達成なら期限切れ_期限の当日は期限切れでない() {
      assertThat(GoalRules.isExpired(TODAY.minusDays(1), null, TODAY)).isTrue();
      assertThat(GoalRules.isExpired(TODAY, null, TODAY)).isFalse();
      assertThat(GoalRules.isExpired(null, null, TODAY)).isFalse();
      assertThat(GoalRules.isExpired(TODAY.minusDays(1), TODAY.minusDays(2), TODAY)).isFalse();
    }
  }

  @Nested
  class 保存する目標値 {

    @Test
    void 重さはkgに_距離はkmにして小数第3位に四捨五入_日数と分はそのまま() {
      assertThat(GoalRules.storedTarget(weight("225.5", "lb"))).isEqualTo(dec("102.285"));
      assertThat(GoalRules.storedTarget(weight("100", "kg"))).isEqualTo(dec("100.000"));
      // 1lb ＝ 0.45359237kg → 0.454（DB の下限 0.453 の内側）
      assertThat(GoalRules.storedTarget(volume("volume", "1", "lb", null))).isEqualTo(dec("0.454"));
      // 9,631.25 マイル ＝ 15,499.9944km（DB の上限 15,500 の内側）
      assertThat(GoalRules.storedTarget(volume("distance", "9631.25", null, "mi")))
          .isEqualTo(dec("15499.994"));
      assertThat(GoalRules.storedTarget(volume("duration", "600", null, null)))
          .isEqualTo(dec("600.000"));
      assertThat(GoalRules.storedTarget(frequency("week", "4"))).isEqualTo(dec("4.000"));
      assertThat(GoalRules.storedTarget(bodyWeight("44.0", "lb"))).isEqualTo(dec("19.958"));
    }
  }

  private static BigDecimal dec(String value) {
    return value == null ? null : new BigDecimal(value);
  }

  private static String blank(String value) {
    return value == null || value.isEmpty() ? null : value;
  }
}
