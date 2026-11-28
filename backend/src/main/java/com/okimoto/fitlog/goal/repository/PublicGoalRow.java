package com.okimoto.fitlog.goal.repository;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 公開した目標1件（A-84）。もとになった記録の値は持たない（達成率は呼ぶ側が計算する）。
 *
 * @param cheerCount 応援の数
 * @param cheeredByMe 見ている人が応援したか
 */
public record PublicGoalRow(
    long id,
    String goalType,
    String name,
    String period,
    String metric,
    BigDecimal targetValue,
    LocalDate startedOn,
    LocalDate deadline,
    LocalDate achievedOn,
    int cheerCount,
    boolean cheeredByMe) {}
