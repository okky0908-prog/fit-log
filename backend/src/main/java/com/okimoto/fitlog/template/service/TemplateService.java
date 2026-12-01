package com.okimoto.fitlog.template.service;

import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.template.repository.TemplateDetail;
import com.okimoto.fitlog.template.repository.TemplateRepository;
import com.okimoto.fitlog.template.repository.TemplateSummary;
import com.okimoto.fitlog.user.repository.UserRepository;
import com.okimoto.fitlog.workout.service.WorkoutInputValidator;
import com.okimoto.fitlog.workout.service.WorkoutService;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * テンプレートの一覧・取得・作成・変更・削除（F-17・F-18、docs/api.md A-40〜A-44）。種目・セット・単位の決まりと、kg・km への換算は記録と同じ。
 * 他人のテンプレートは、ないテンプレートと同じ 404
 */
@Service
public class TemplateService {

  /** テンプレートの数の上限 */
  static final int MAX_TEMPLATES = 20;

  /** 名前の長さの上限 */
  static final int NAME_MAX_LENGTH = 30;

  private final TemplateRepository templateRepository;
  private final UserRepository userRepository;
  private final WorkoutInputValidator validator;
  private final Clock clock;

  public TemplateService(
      TemplateRepository templateRepository,
      UserRepository userRepository,
      WorkoutInputValidator validator,
      Clock clock) {
    this.templateRepository = templateRepository;
    this.userRepository = userRepository;
    this.validator = validator;
    this.clock = clock;
  }

  /** A-40 自分のテンプレート（更新日時の新しい順にすべて。20件まで） */
  @Transactional(readOnly = true)
  public List<TemplateSummary> list(long me) {
    return templateRepository.findAllOwn(me);
  }

  /** A-41 テンプレート1件 */
  @Transactional(readOnly = true)
  public TemplateDetail find(long me, long id) {
    return templateRepository
        .findOwn(id, me)
        .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
  }

  /** A-42 作成。入力のチェック（400）のあとに、20件あれば 409。数える前にユーザーの行をロックし、同時に作っても20件を超えないようにする */
  @Transactional
  public TemplateDetail create(long me, TemplateInput input) {
    String name = validate(me, input);
    userRepository.lockById(me);
    if (templateRepository.count(me) >= MAX_TEMPLATES) {
      throw new ApiException(ErrorCode.TEMPLATE_LIMIT_EXCEEDED);
    }
    long id = templateRepository.insert(me, name, stored(input), OffsetDateTime.now(clock));
    return find(me, id);
  }

  /** A-43 変更。名前・種目・セットを置き換える。他人のテンプレート・ないテンプレートは 404（入力のチェックより先） */
  @Transactional
  public TemplateDetail update(long me, long id, TemplateInput input) {
    find(me, id);
    String name = validate(me, input);
    templateRepository.update(id, me, name, stored(input), OffsetDateTime.now(clock));
    return find(me, id);
  }

  /** A-44 削除 */
  @Transactional
  public void delete(long me, long id) {
    if (!templateRepository.delete(id, me)) {
      throw new ApiException(ErrorCode.TEMPLATE_NOT_FOUND);
    }
  }

  /** 入力のチェック。通れば前後の空白を除いた名前を返し、違反があれば 400 */
  private String validate(long me, TemplateInput input) {
    List<FieldError> errors = new ArrayList<>();
    String name = input.name() == null ? "" : input.name().strip();
    int length = name.codePointCount(0, name.length());
    if (length < 1 || length > NAME_MAX_LENGTH) {
      errors.add(new FieldError("name", "テンプレートの名前は1〜30文字で入力してください"));
    }
    errors.addAll(
        validator.validateExercises(
            me, input.weightUnit(), input.distanceUnit(), input.exercises()));
    if (!errors.isEmpty()) {
      throw new ApiException(ErrorCode.VALIDATION_FAILED, errors);
    }
    return name;
  }

  private static List<com.okimoto.fitlog.workout.repository.NewWorkout.Exercise> stored(
      TemplateInput input) {
    return WorkoutService.toStored(input.exercises(), input.weightUnit(), input.distanceUnit());
  }
}
