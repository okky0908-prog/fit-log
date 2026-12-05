package com.okimoto.fitlog.workout.service;

import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.image.calc.ImageRules;
import com.okimoto.fitlog.workout.calc.SetInput;
import com.okimoto.fitlog.workout.calc.SetRules;
import com.okimoto.fitlog.workout.calc.WorkoutRules;
import com.okimoto.fitlog.workout.repository.WorkoutDetail;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 記録の入力チェック（docs/features.md「記録の項目」、docs/test-plan.md 5.1・5.2）。違反を1つで止めず、すべての項目のエラーを集める。
 *
 * <p>エラーの項目の場所は {@code exercises[1].sets[0].weight} の形（docs/api.md「エラー」）
 */
@Component
public class WorkoutInputValidator {

  static final int MAX_EXERCISES = 20;
  static final int MAX_SETS = 20;

  private static final Set<String> VISIBILITIES = Set.of("public", "followers", "private");
  private static final Set<String> WEIGHT_UNITS = Set.of("kg", "lb");
  private static final Set<String> DISTANCE_UNITS = Set.of("km", "mi");

  private final ExerciseRepository exerciseRepository;
  private final Clock clock;

  public WorkoutInputValidator(ExerciseRepository exerciseRepository, Clock clock) {
    this.exerciseRepository = exerciseRepository;
    this.clock = clock;
  }

  /**
   * 新しい画像のチェック（docs/api.md A-20・A-22）。残す画像と合わせて5枚以上なら {@code images}、1枚ごとの違反（大きさ・形式・位置情報）は {@code
   * images[0]} の形で返す。枚数の違反のときは、1枚ごとのチェックをしない
   *
   * @param images 新しい画像の中身（選んだ順）
   * @param keptCount 編集で残す画像の数（作成では 0）
   * @return 項目ごとのエラー。なければ空
   */
  public List<FieldError> validateImages(List<byte[]> images, int keptCount) {
    if (keptCount + images.size() > ImageRules.MAX_COUNT) {
      return List.of(new FieldError("images", ImageRules.COUNT_MESSAGE));
    }
    List<FieldError> errors = new ArrayList<>();
    for (int i = 0; i < images.size(); i++) {
      String field = "images[" + i + "]";
      ImageRules.problem(images.get(i))
          .ifPresent(message -> errors.add(new FieldError(field, message)));
    }
    return errors;
  }

  /**
   * 編集で残す画像の指定のチェック（docs/api.md A-22）。指定がなければ {@code keepImageIds}（指定し忘れて画像がすべて消えないように）。その記録の画像でない
   * ID・2回目に出てきた ID は {@code keepImageIds[1]} の形で返す
   *
   * @param current その記録の今の画像
   */
  public List<FieldError> validateKeepImageIds(
      List<Long> keepImageIds, List<WorkoutDetail.Image> current) {
    if (keepImageIds == null) {
      return List.of(new FieldError("keepImageIds", "残す画像を指定してください"));
    }
    Set<Long> currentIds = new HashSet<>();
    current.forEach(image -> currentIds.add(image.id()));
    Set<Long> seen = new HashSet<>();
    List<FieldError> errors = new ArrayList<>();
    for (int i = 0; i < keepImageIds.size(); i++) {
      Long id = keepImageIds.get(i);
      String field = "keepImageIds[" + i + "]";
      if (!currentIds.contains(id)) {
        errors.add(new FieldError(field, "画像が見つかりません"));
      } else if (!seen.add(id)) {
        errors.add(new FieldError(field, "同じ画像を2回指定しています"));
      }
    }
    return errors;
  }

  /**
   * @param me 記録する人（その人の自分専用の種目だけを使える）
   * @return 項目ごとのエラー。なければ空
   */
  public List<FieldError> validate(long me, WorkoutInput input) {
    List<FieldError> errors = new ArrayList<>();
    if (input.performedOn() == null) {
      errors.add(new FieldError("performedOn", "実施日を入力してください"));
    } else if (input.performedOn().isAfter(JapanTime.today(clock))) {
      errors.add(new FieldError("performedOn", "未来の日付は選べません"));
    }
    if (WorkoutRules.bodyTooLong(WorkoutRules.normalizeBody(input.body()))) {
      errors.add(new FieldError("body", "ひとことは280文字以内で入力してください"));
    }
    if (input.durationMin() != null && !integerBetween(input.durationMin(), 1, 1440)) {
      errors.add(new FieldError("durationMin", "トレーニング時間は1〜1440分で入力してください"));
    }
    if (!isOneOf(VISIBILITIES, input.visibility())) {
      errors.add(new FieldError("visibility", "公開範囲を選んでください"));
    }
    errors.addAll(
        validateExercises(me, input.weightUnit(), input.distanceUnit(), input.exercises()));
    return errors;
  }

  /**
   * 単位と、種目・セットのチェック。記録（A-20・A-22）とテンプレート（A-42・A-43）で同じ決まり。
   *
   * @param me 入力する人（その人の自分専用の種目だけを使える）
   * @return 項目ごとのエラー（weightUnit・distanceUnit・exercises…）。なければ空
   */
  public List<FieldError> validateExercises(
      long me, String weightUnit, String distanceUnit, List<WorkoutInput.ExerciseInput> exercises) {
    List<FieldError> errors = new ArrayList<>();
    boolean unitsValid = true;
    if (!isOneOf(WEIGHT_UNITS, weightUnit)) {
      errors.add(new FieldError("weightUnit", "重量の単位を選んでください"));
      unitsValid = false;
    }
    if (!isOneOf(DISTANCE_UNITS, distanceUnit)) {
      errors.add(new FieldError("distanceUnit", "距離の単位を選んでください"));
      unitsValid = false;
    }
    validateExerciseList(me, exercises, unitsValid ? weightUnit : null, distanceUnit, errors);
    return errors;
  }

  /**
   * @param weightUnit 単位が正しくないときは null（セットの値は確かめない）
   */
  private void validateExerciseList(
      long me,
      List<WorkoutInput.ExerciseInput> exercises,
      String weightUnit,
      String distanceUnit,
      List<FieldError> errors) {
    if (exercises == null || exercises.isEmpty() || exercises.size() > MAX_EXERCISES) {
      errors.add(new FieldError("exercises", "種目は1〜20件で入力してください"));
      if (exercises == null) {
        return;
      }
    }
    Map<Long, String> recordTypes =
        exerciseRepository.findUsable(
            me,
            exercises.stream()
                .filter(Objects::nonNull)
                .map(WorkoutInput.ExerciseInput::exerciseId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
    for (int i = 0; i < exercises.size(); i++) {
      String path = "exercises[" + i + "]";
      WorkoutInput.ExerciseInput exercise = exercises.get(i);
      if (exercise == null) {
        errors.add(new FieldError(path, "種目を入力してください"));
        continue;
      }
      // 他人の自分専用の種目も「ない種目」と同じエラーにする（他人の種目があると分からないように）
      String recordType =
          exercise.exerciseId() == null ? null : recordTypes.get(exercise.exerciseId());
      if (recordType == null) {
        errors.add(new FieldError(path + ".exerciseId", "種目が見つかりません"));
      }
      validateSets(exercise.sets(), recordType, weightUnit, distanceUnit, path, errors);
    }
  }

  /** 種目が使えないとき・単位が正しくないとき（weightUnit が null）は、セットの値は確かめない（どの決まりで確かめるか決まらないため） */
  private static void validateSets(
      List<SetInput> sets,
      String recordType,
      String weightUnit,
      String distanceUnit,
      String path,
      List<FieldError> errors) {
    if (sets == null || sets.isEmpty() || sets.size() > MAX_SETS) {
      errors.add(new FieldError(path + ".sets", "セットは1〜20件で入力してください"));
      if (sets == null) {
        return;
      }
    }
    for (int j = 0; j < sets.size(); j++) {
      String setPath = path + ".sets[" + j + "]";
      SetInput set = sets.get(j);
      if (set == null) {
        errors.add(new FieldError(setPath, "セットを入力してください"));
      } else if (recordType != null && weightUnit != null) {
        SetRules.check(set, recordType, weightUnit, distanceUnit)
            .forEach(
                (field, message) -> errors.add(new FieldError(setPath + "." + field, message)));
      }
    }
  }

  /** Set.of の contains は null で例外を投げるので、null を先に見る */
  private static boolean isOneOf(Set<String> values, String value) {
    return value != null && values.contains(value);
  }

  private static boolean integerBetween(BigDecimal value, int min, int max) {
    return value.stripTrailingZeros().scale() <= 0
        && value.compareTo(BigDecimal.valueOf(min)) >= 0
        && value.compareTo(BigDecimal.valueOf(max)) <= 0;
  }
}
