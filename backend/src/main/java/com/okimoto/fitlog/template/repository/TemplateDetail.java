package com.okimoto.fitlog.template.repository;

import com.okimoto.fitlog.workout.calc.StoredSet;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * テンプレート1件（A-41・A-42・A-43 の元のデータ）。セットの値は kg・km・秒。
 *
 * @param exercises 種目（並び順のとおり。自分専用の種目を消して外れたものは入らない）
 */
public record TemplateDetail(
    long id,
    String name,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    List<Exercise> exercises) {

  /**
   * テンプレートの種目。
   *
   * @param isRunning ランニングの種目か
   * @param sets セット（並び順のとおり）
   */
  public record Exercise(
      long exerciseId,
      String name,
      String bodyPart,
      String recordType,
      boolean isRunning,
      List<StoredSet> sets) {}
}
