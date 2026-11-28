package com.okimoto.fitlog.goal.calc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 目標の入力チェックと、保存する目標値への換算（docs/features.md「目標」、docs/database.md「goals」）。
 *
 * <p>種類ごとに必要な項目・使わない項目を確かめ、目標値の範囲と刻みは送った単位（weightUnit・distanceUnit）で確かめる。種類が正しくなければ、ほかの項目は確かめない。
 * 種目が見てよい種目か・重量の目標なら「重量 × 回数」か、は DB を見るので呼ぶ側で確かめる
 */
public final class GoalRules {

  static final String GOAL_TYPE = "目標の種類を選んでください";
  static final String NAME = "目標の名前は1〜30文字で入力してください";
  static final String VISIBILITY = "公開範囲を選んでください";
  static final String NOT_ALLOWED = "この種類の目標では入力できません";
  static final String PERIOD = "期間（毎週・毎月）を選んでください";
  static final String METRIC = "何の合計かを選んでください";
  static final String WEIGHT_UNIT = "重量の単位を選んでください";
  static final String DISTANCE_UNIT = "距離の単位を選んでください";
  static final String FREQUENCY_TARGET = "目標の日数は、毎週なら1〜7日、毎月なら1〜31日で入力してください";
  static final String VOLUME_KG = "総挙上量は1〜999,999kgの整数で入力してください";
  static final String VOLUME_LB = "総挙上量は1〜999,999lbの整数で入力してください";
  static final String DURATION = "運動時間は1〜44,640分の整数で入力してください";
  static final String DISTANCE_KM = "距離は0.01〜15,500kmの範囲で、小数第2位まで入力してください";
  static final String DISTANCE_MI = "距離は0.01〜9,631.25マイルの範囲で、小数第2位まで入力してください";
  static final String WEIGHT_KG = "目標の重さは0.25〜500kgの範囲で、0.25kg刻みで入力してください";
  static final String WEIGHT_LB = "目標の重さは0.5〜1100lbの範囲で、0.5lb刻みで入力してください";
  static final String BODY_WEIGHT_KG = "目標の体重は20.0〜300.0kgの範囲で、0.1kg刻みで入力してください";
  static final String BODY_WEIGHT_LB = "目標の体重は44.0〜661.0lbの範囲で、0.2lb刻みで入力してください";
  static final String EXERCISE_OR_PART = "種目と部位は、どちらか1つだけ選べます";
  static final String BODY_PART = "部位を選んでください";
  static final String EXERCISE_REQUIRED = "種目を選んでください";
  static final String BODY_WEIGHT_PRIVATE = "体重の目標は自分だけが見られます";
  static final String DEADLINE = "期限は明日以降の日付にしてください";

  private static final int NAME_MAX_LENGTH = 30;
  private static final Set<String> GOAL_TYPES =
      Set.of("frequency", "volume", "weight", "body_weight");
  private static final Set<String> VISIBILITIES = Set.of("public", "followers", "private");
  private static final Set<String> PERIODS = Set.of("week", "month");
  private static final Set<String> METRICS = Set.of("volume", "duration", "distance");
  private static final Set<String> BODY_PARTS =
      Set.of("chest", "back", "legs", "shoulders", "arms", "abs", "full_body", "cardio");

  private static final BigDecimal KG_PER_LB = new BigDecimal("0.45359237");
  private static final BigDecimal KM_PER_MILE = new BigDecimal("1.609344");
  private static final BigDecimal MAX_DISTANCE_KM = new BigDecimal("15500");

  /** 保存する目標値の小数の桁 */
  private static final int STORED_SCALE = 3;

  private GoalRules() {}

  /**
   * 目標の入力のチェック。すべての項目のエラーを集める。
   *
   * @param today 今日（日本時間）。期限は今日より後
   * @param keptDeadline 編集のときの今の期限（同じ期限のままなら、過ぎていても受け付ける）。作成では null
   * @return 項目ごとのエラーの文言。なければ空
   */
  public static Map<String, String> check(
      GoalInput input, LocalDate today, LocalDate keptDeadline) {
    Map<String, String> errors = new LinkedHashMap<>();
    if (!isOneOf(GOAL_TYPES, input.goalType())) {
      errors.put("goalType", GOAL_TYPE);
      return errors;
    }
    String name = input.name() == null ? "" : input.name().strip();
    int length = name.codePointCount(0, name.length());
    if (length < 1 || length > NAME_MAX_LENGTH) {
      errors.put("name", NAME);
    }
    if (!isOneOf(VISIBILITIES, input.visibility())) {
      errors.put("visibility", VISIBILITY);
    }
    switch (input.goalType()) {
      case "frequency" -> checkFrequency(input, errors);
      case "volume" -> checkVolume(input, errors);
      case "weight" -> checkWeight(input, errors);
      default -> checkBodyWeight(input, errors);
    }
    LocalDate deadline = input.deadline();
    if (deadline != null && !deadline.isAfter(today) && !deadline.equals(keptDeadline)) {
      errors.put("deadline", DEADLINE);
    }
    return errors;
  }

  /** 期限切れか（期限を過ぎて未達成。期限の当日は期限切れでない）。列には持たず、表示のたびに決める */
  public static boolean isExpired(LocalDate deadline, LocalDate achievedOn, LocalDate today) {
    return deadline != null && achievedOn == null && deadline.isBefore(today);
  }

  /** {@link #check} を通った目標値を、保存する形（日数・kg・分・km。小数第3位に四捨五入）にする */
  public static BigDecimal storedTarget(GoalInput input) {
    BigDecimal target = input.targetValue();
    boolean weightInLb =
        "lb".equals(input.weightUnit())
            && ("weight".equals(input.goalType())
                || "body_weight".equals(input.goalType())
                || "volume".equals(input.metric()));
    boolean distanceInMile = "distance".equals(input.metric()) && "mi".equals(input.distanceUnit());
    if (weightInLb) {
      target = target.multiply(KG_PER_LB);
    } else if (distanceInMile) {
      target = target.multiply(KM_PER_MILE);
    }
    return target.setScale(STORED_SCALE, RoundingMode.HALF_UP);
  }

  private static void checkFrequency(GoalInput input, Map<String, String> errors) {
    boolean periodValid = checkPeriod(input, errors);
    rejectIfPresent(errors, "metric", input.metric());
    rejectIfPresent(errors, "exerciseId", input.exerciseId());
    rejectIfPresent(errors, "bodyPart", input.bodyPart());
    rejectIfPresent(errors, "deadline", input.deadline());
    int max = periodValid && "month".equals(input.period()) ? 31 : 7;
    if (!inSteps(input.targetValue(), "1", String.valueOf(max), "1")) {
      errors.put("targetValue", FREQUENCY_TARGET);
    }
  }

  private static void checkVolume(GoalInput input, Map<String, String> errors) {
    checkPeriod(input, errors);
    rejectIfPresent(errors, "deadline", input.deadline());
    if (input.exerciseId() != null && input.bodyPart() != null) {
      errors.put("bodyPart", EXERCISE_OR_PART);
    } else if (input.bodyPart() != null && !BODY_PARTS.contains(input.bodyPart())) {
      errors.put("bodyPart", BODY_PART);
    }
    if (!isOneOf(METRICS, input.metric())) {
      errors.put("metric", METRIC);
      return;
    }
    BigDecimal target = input.targetValue();
    switch (input.metric()) {
      case "volume" -> {
        if (checkWeightUnit(input, errors) && !inSteps(target, "1", "999999", "1")) {
          errors.put("targetValue", "lb".equals(input.weightUnit()) ? VOLUME_LB : VOLUME_KG);
        }
      }
      case "duration" -> {
        if (!inSteps(target, "1", "44640", "1")) {
          errors.put("targetValue", DURATION);
        }
      }
      default -> {
        if (!isOneOf(Set.of("km", "mi"), input.distanceUnit())) {
          errors.put("distanceUnit", DISTANCE_UNIT);
        } else if (!validDistance(target, input.distanceUnit())) {
          errors.put("targetValue", "mi".equals(input.distanceUnit()) ? DISTANCE_MI : DISTANCE_KM);
        }
      }
    }
  }

  private static void checkWeight(GoalInput input, Map<String, String> errors) {
    rejectIfPresent(errors, "period", input.period());
    rejectIfPresent(errors, "metric", input.metric());
    rejectIfPresent(errors, "bodyPart", input.bodyPart());
    if (input.exerciseId() == null) {
      errors.put("exerciseId", EXERCISE_REQUIRED);
    }
    if (!checkWeightUnit(input, errors)) {
      return;
    }
    boolean lb = "lb".equals(input.weightUnit());
    if (!inSteps(
        input.targetValue(), lb ? "0.5" : "0.25", lb ? "1100" : "500", lb ? "0.5" : "0.25")) {
      errors.put("targetValue", lb ? WEIGHT_LB : WEIGHT_KG);
    }
  }

  private static void checkBodyWeight(GoalInput input, Map<String, String> errors) {
    rejectIfPresent(errors, "period", input.period());
    rejectIfPresent(errors, "metric", input.metric());
    rejectIfPresent(errors, "exerciseId", input.exerciseId());
    rejectIfPresent(errors, "bodyPart", input.bodyPart());
    if (input.visibility() != null && !"private".equals(input.visibility())) {
      errors.put("visibility", BODY_WEIGHT_PRIVATE);
    }
    if (!checkWeightUnit(input, errors)) {
      return;
    }
    boolean lb = "lb".equals(input.weightUnit());
    if (!inSteps(
        input.targetValue(), lb ? "44.0" : "20.0", lb ? "661.0" : "300.0", lb ? "0.2" : "0.1")) {
      errors.put("targetValue", lb ? BODY_WEIGHT_LB : BODY_WEIGHT_KG);
    }
  }

  /** くり返しの期間。正しければ true */
  private static boolean checkPeriod(GoalInput input, Map<String, String> errors) {
    if (!isOneOf(PERIODS, input.period())) {
      errors.put("period", PERIOD);
      return false;
    }
    return true;
  }

  /** 重量の単位。正しければ true */
  private static boolean checkWeightUnit(GoalInput input, Map<String, String> errors) {
    if (!isOneOf(Set.of("kg", "lb"), input.weightUnit())) {
      errors.put("weightUnit", WEIGHT_UNIT);
      return false;
    }
    return true;
  }

  /** 距離は小数第2位まで。上限は km にして 15,500km（マイルでは 9,631.25） */
  private static boolean validDistance(BigDecimal distance, String unit) {
    if (distance == null) {
      return false;
    }
    BigDecimal km = "mi".equals(unit) ? distance.multiply(KM_PER_MILE) : distance;
    return distance.stripTrailingZeros().scale() <= 2
        && distance.compareTo(new BigDecimal("0.01")) >= 0
        && km.compareTo(MAX_DISTANCE_KM) <= 0;
  }

  /** min〜max の範囲で、step の倍数か */
  private static boolean inSteps(BigDecimal value, String min, String max, String step) {
    return value != null
        && value.compareTo(new BigDecimal(min)) >= 0
        && value.compareTo(new BigDecimal(max)) <= 0
        && value.remainder(new BigDecimal(step)).signum() == 0;
  }

  private static boolean isOneOf(Set<String> values, String value) {
    return value != null && values.contains(value);
  }

  private static void rejectIfPresent(Map<String, String> errors, String field, Object value) {
    if (value != null) {
      errors.put(field, NOT_ALLOWED);
    }
  }
}
