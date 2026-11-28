package com.okimoto.fitlog.goal.repository;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 目標の、作成・編集で決める値（種類・作った日は作成のときだけ）。目標値は保存する形（日数・kg・分・km）。
 *
 * @param name 名前（前後の空白を除いたもの）
 * @param period くり返しの期間（頻度・量）
 * @param metric 何の合計か（量）
 * @param targetValue 目標値
 * @param exerciseId 対象の種目
 * @param bodyPart 対象の部位
 * @param deadline 期限
 * @param visibility 公開範囲
 */
public record GoalValues(
    String name,
    String period,
    String metric,
    BigDecimal targetValue,
    Long exerciseId,
    String bodyPart,
    LocalDate deadline,
    String visibility) {}
