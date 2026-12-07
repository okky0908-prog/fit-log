package com.okimoto.fitlog.goal.calc;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 目標の達成率のもとになる値（SQL が目標ごとに求めるもの。種類で使わない値は null）。
 *
 * @param goalId 目標
 * @param trainingDays 頻度：今の週（月）のトレーニング日数
 * @param volumeKg 量（総挙上量）：今の週（月）の重量 × 回数の合計
 * @param durationSec 量（有酸素の時間）：今の週（月）の時間の合計（秒）
 * @param distanceKm 量（距離）：今の週（月）の距離の合計
 * @param personalBestKg 重量：今の自己ベスト（1回以上のセットの最大重量）
 * @param startWeightKg 体重：開始時の体重（作った日以前で一番近い記録。なければ後で一番近い記録）
 * @param startRecordedOn 体重：開始時の体重の記録の日付
 * @param currentWeightKg 体重：今の体重（一番新しい記録）
 * @param achievedPeriods くり返しの目標：達成した期間の数
 * @param lastAchievedOn くり返しの目標：最後に達成した日
 */
public record GoalMeasures(
    long goalId,
    Integer trainingDays,
    BigDecimal volumeKg,
    Integer durationSec,
    BigDecimal distanceKm,
    BigDecimal personalBestKg,
    BigDecimal startWeightKg,
    LocalDate startRecordedOn,
    BigDecimal currentWeightKg,
    int achievedPeriods,
    LocalDate lastAchievedOn) {}
