package com.okimoto.fitlog.goal.calc;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 目標の作成・編集の入力（docs/api.md A-111・A-113）。
 *
 * @param goalType 種類（frequency・volume・weight・body_weight）
 * @param name 名前
 * @param period くり返しの期間（week・month。頻度・量）
 * @param metric 何の合計か（volume・duration・distance。量）
 * @param targetValue 目標値（重量・体重・総挙上量は weightUnit、距離は distanceUnit、有酸素の時間は分、頻度は日数）
 * @param weightUnit kg・lb
 * @param distanceUnit km・mi
 * @param exerciseId 対象の種目（重量は必須、量は任意）
 * @param bodyPart 対象の部位（量のときに任意）
 * @param deadline 期限（重量・体重のときに任意）
 * @param visibility 公開範囲
 */
public record GoalInput(
    String goalType,
    String name,
    String period,
    String metric,
    BigDecimal targetValue,
    String weightUnit,
    String distanceUnit,
    Long exerciseId,
    String bodyPart,
    LocalDate deadline,
    String visibility) {}
