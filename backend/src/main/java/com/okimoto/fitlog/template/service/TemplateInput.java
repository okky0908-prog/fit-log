package com.okimoto.fitlog.template.service;

import com.okimoto.fitlog.workout.service.WorkoutInput;
import java.util.List;

/**
 * テンプレートの作成・変更の入力（A-42・A-43）。種目とセットは記録（A-20）と同じ形で、入力した単位のまま。
 *
 * @param name 名前（前後の空白を除いて1〜30文字）
 * @param weightUnit 重量の単位（kg・lb）
 * @param distanceUnit 距離の単位（km・mi）
 * @param exercises 種目とセット
 */
public record TemplateInput(
    String name,
    String weightUnit,
    String distanceUnit,
    List<WorkoutInput.ExerciseInput> exercises) {}
