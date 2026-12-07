package com.okimoto.fitlog.goal.calc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;

/**
 * 目標の達成率・達成の履歴・一覧の並び（docs/features.md「目標」、docs/api.md「Goal」・A-110）。
 *
 * <p>達成率は 0〜100 の整数に切り捨てる（99.9% は 99%。100% は目標値に届いたときだけ）。達成済みの重量・体重の目標は、そのあと記録が変わっても 100%
 */
public final class GoalProgressRules {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal SECONDS_PER_MINUTE = BigDecimal.valueOf(60);

  private GoalProgressRules() {}

  /**
   * 今の達成率。
   *
   * @param periodStart くり返しの目標の、今の週（月）の初日。それ以外は null
   * @param current 今の値（日数・kg・分・km）。体重の記録がなくなった体重の目標は null
   * @param rate 0〜100 の整数
   */
  public record Progress(LocalDate periodStart, BigDecimal current, int rate) {}

  /** くり返しの目標の「これまで：達成 6週 / 8週」 */
  public record History(int achievedPeriods, int totalPeriods) {}

  /** 体重の目標の開始時の体重と今の体重 */
  public record BodyWeight(BigDecimal startKg, LocalDate startRecordedOn, BigDecimal currentKg) {}

  /**
   * 進行中の一覧で並べる1件。
   *
   * @param expired 期限切れか
   * @param due 並びに使う日（{@link #dueDate}）。期限なしは null
   */
  public record ActiveItem(long id, boolean expired, LocalDate due) {}

  /** 進行中の一覧の並び：期限切れでないものを、期限・期間の終わりが近い順（期限なしはその後）。期限切れは最後。同じなら作った順 */
  public static final Comparator<ActiveItem> ACTIVE_ORDER =
      Comparator.comparing(ActiveItem::expired)
          .thenComparing(ActiveItem::due, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparingLong(ActiveItem::id);

  /** その日を含む週（月曜から）・月の初日 */
  public static LocalDate periodStart(String period, LocalDate date) {
    return "week".equals(period)
        ? date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        : date.withDayOfMonth(1);
  }

  /** その日を含む週（日曜まで）・月の最終日 */
  public static LocalDate periodEnd(String period, LocalDate date) {
    return "week".equals(period)
        ? periodStart(period, date).plusDays(6)
        : date.with(TemporalAdjusters.lastDayOfMonth());
  }

  /** 今の値 ÷ 目標値を、0〜100 の整数に切り捨てる */
  public static int rate(BigDecimal current, BigDecimal target) {
    return clamp(current.multiply(HUNDRED).divide(target, 0, RoundingMode.FLOOR));
  }

  /**
   * 今の達成率。
   *
   * @param goalType 種類
   * @param period くり返しの期間（頻度・量）
   * @param metric 何の合計か（量）
   * @param target 目標値（保存した単位）
   * @param achievedOn 達成した日（重量・体重）
   * @param measures SQL が求めたもとの値
   * @param today 今日（日本時間）
   */
  public static Progress progress(
      String goalType,
      String period,
      String metric,
      BigDecimal target,
      LocalDate achievedOn,
      GoalMeasures measures,
      LocalDate today) {
    return switch (goalType) {
      case "frequency" ->
          recurring(period, today, BigDecimal.valueOf(measures.trainingDays()), target);
      case "volume" -> recurring(period, today, volumeOf(metric, measures), target);
      case "weight" -> {
        BigDecimal best = orZero(measures.personalBestKg());
        yield new Progress(null, best, achievedOn != null ? 100 : rate(best, target));
      }
      default -> {
        BigDecimal start = measures.startWeightKg();
        BigDecimal current = measures.currentWeightKg();
        if (start == null || current == null) {
          yield new Progress(null, null, achievedOn != null ? 100 : 0);
        }
        yield new Progress(
            null, current, achievedOn != null ? 100 : bodyRate(start, current, target));
      }
    };
  }

  /** 体重の目標の開始時の体重と今の体重。体重の目標でないとき・記録がないときは null */
  public static BodyWeight bodyWeight(String goalType, GoalMeasures measures) {
    if (!"body_weight".equals(goalType) || measures.startWeightKg() == null) {
      return null;
    }
    return new BodyWeight(
        measures.startWeightKg(), measures.startRecordedOn(), measures.currentWeightKg());
  }

  /**
   * くり返しの目標の達成の履歴。作った日を含む期間から、今日を含む期間までの数。くり返しでない目標は null
   *
   * @param period くり返しの期間（week・month）。くり返しでない目標は null
   */
  public static History history(
      String period, LocalDate startedOn, int achievedPeriods, LocalDate today) {
    if (period == null) {
      return null;
    }
    LocalDate first = periodStart(period, startedOn);
    LocalDate current = periodStart(period, today);
    long between =
        "week".equals(period)
            ? ChronoUnit.WEEKS.between(first, current)
            : ChronoUnit.MONTHS.between(first, current);
    return new History(achievedPeriods, (int) between + 1);
  }

  /** 進行中の一覧で並べる日：くり返しの目標は今の期間の最終日、ほかは期限（なければ null） */
  public static LocalDate dueDate(String period, LocalDate deadline, LocalDate today) {
    return period != null ? periodEnd(period, today) : deadline;
  }

  /**
   * 最後に達成した日。達成済みの一覧に入るか（null なら入らない）と、その並び（新しい順）に使う
   *
   * @param achievedOn 重量・体重の目標の達成日
   * @param lastPeriodAchievedOn くり返しの目標の、最後に達成した日
   */
  public static LocalDate lastAchievedOn(
      String goalType, LocalDate achievedOn, LocalDate lastPeriodAchievedOn) {
    return "frequency".equals(goalType) || "volume".equals(goalType)
        ? lastPeriodAchievedOn
        : achievedOn;
  }

  private static Progress recurring(
      String period, LocalDate today, BigDecimal current, BigDecimal target) {
    return new Progress(periodStart(period, today), current, rate(current, target));
  }

  /** 量の目標の今の値：総挙上量（kg）・有酸素の時間（分。秒を小数第3位まで）・距離（km） */
  private static BigDecimal volumeOf(String metric, GoalMeasures measures) {
    return switch (metric) {
      case "volume" -> orZero(measures.volumeKg());
      case "duration" ->
          measures.durationSec() == null
              ? BigDecimal.ZERO
              : BigDecimal.valueOf(measures.durationSec())
                  .divide(SECONDS_PER_MINUTE, 3, RoundingMode.HALF_UP);
      default -> orZero(measures.distanceKm());
    };
  }

  /** 体重の目標の達成率：（開始時の体重 − 今の体重）÷（開始時の体重 − 目標値）。減らす目標でも増やす目標でも同じ式。開始時の体重と目標値が同じ（維持する目標）なら 100 */
  private static int bodyRate(BigDecimal start, BigDecimal current, BigDecimal target) {
    BigDecimal denominator = start.subtract(target);
    if (denominator.signum() == 0) {
      return 100;
    }
    return clamp(
        start.subtract(current).multiply(HUNDRED).divide(denominator, 0, RoundingMode.FLOOR));
  }

  private static int clamp(BigDecimal percent) {
    return Math.max(0, Math.min(100, percent.intValue()));
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
