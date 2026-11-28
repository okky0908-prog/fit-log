package com.okimoto.fitlog.goal.repository;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 目標1件（本人の目標。種目の名前と応援の数つき）。
 *
 * @param exerciseName 対象の種目の名前。種目がなければ null
 * @param cheerCount 応援の数
 */
public record GoalRow(
    long id,
    String goalType,
    String name,
    String period,
    String metric,
    BigDecimal targetValue,
    Long exerciseId,
    String exerciseName,
    String bodyPart,
    LocalDate startedOn,
    LocalDate deadline,
    LocalDate achievedOn,
    String visibility,
    int cheerCount) {}
