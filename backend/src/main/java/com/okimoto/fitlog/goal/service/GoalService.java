package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.body.repository.BodyRecordRepository;
import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.goal.calc.GoalInput;
import com.okimoto.fitlog.goal.calc.GoalRules;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.goal.repository.GoalRow;
import com.okimoto.fitlog.goal.repository.GoalValues;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 目標の作成・取得・編集・削除（F-100〜F-102、docs/api.md A-111〜A-114）。本人の目標だけを扱う。
 *
 * <p>達成率（progress・history・bodyWeight）は段階 3 の 1-2、作成・編集のあとの達成の判定は 2 で足す
 */
@Service
public class GoalService {

  /** 達成済み以外の目標の上限 */
  static final int MAX_ACTIVE_GOALS = 10;

  static final String EXERCISE_NOT_FOUND = "種目が見つかりません";
  static final String WEIGHT_REPS_REQUIRED = "重量 × 回数の種目を選んでください";
  static final String GOAL_TYPE_FIXED = "目標の種類は変えられません";

  private final GoalRepository goalRepository;
  private final ExerciseRepository exerciseRepository;
  private final BodyRecordRepository bodyRecordRepository;
  private final UserRepository userRepository;
  private final Clock clock;

  public GoalService(
      GoalRepository goalRepository,
      ExerciseRepository exerciseRepository,
      BodyRecordRepository bodyRecordRepository,
      UserRepository userRepository,
      Clock clock) {
    this.goalRepository = goalRepository;
    this.exerciseRepository = exerciseRepository;
    this.bodyRecordRepository = bodyRecordRepository;
    this.userRepository = userRepository;
    this.clock = clock;
  }

  /**
   * 目標1件と、表示のたびに決める値。
   *
   * @param expired 期限切れか（期限を過ぎて未達成）
   */
  public record Goal(GoalRow row, boolean expired) {}

  /** A-111 目標の作成。達成済み以外の目標が10件あれば 409、体重の記録がないのに体重の目標を作るなら 400（BODY_RECORD_REQUIRED） */
  @Transactional
  public Goal create(long me, GoalInput input) {
    LocalDate today = JapanTime.today(clock);
    validate(me, input, today, null);
    // 同時に2件作っても10件を超えないよう、数える前に users の行をロックする
    if (!userRepository.lockById(me)) {
      // トークンは有効なまま、退会した直後など
      throw new ApiException(ErrorCode.UNAUTHENTICATED);
    }
    if (goalRepository.countActive(me) >= MAX_ACTIVE_GOALS) {
      throw new ApiException(ErrorCode.GOAL_LIMIT_EXCEEDED);
    }
    if ("body_weight".equals(input.goalType()) && !bodyRecordRepository.exists(me)) {
      throw new ApiException(ErrorCode.BODY_RECORD_REQUIRED);
    }
    long id =
        goalRepository.insert(
            me, input.goalType(), values(input), today, OffsetDateTime.now(clock));
    return get(me, id);
  }

  /** A-112 本人の目標1件。他人の目標は、公開した目標でも 404 */
  @Transactional(readOnly = true)
  public Goal get(long me, long id) {
    GoalRow row = findOwn(me, id);
    return new Goal(
        row, GoalRules.isExpired(row.deadline(), row.achievedOn(), JapanTime.today(clock)));
  }

  /** A-113 目標の編集。種類は変えられない（違えば 400）。期限は、今の期限のままなら過ぎていても受け付ける */
  @Transactional
  public Goal update(long me, long id, GoalInput input) {
    GoalRow current = findOwn(me, id);
    if (!current.goalType().equals(input.goalType())) {
      throw new ApiException(
          ErrorCode.VALIDATION_FAILED, List.of(new FieldError("goalType", GOAL_TYPE_FIXED)));
    }
    validate(me, input, JapanTime.today(clock), current.deadline());
    goalRepository.update(id, me, values(input), OffsetDateTime.now(clock));
    return get(me, id);
  }

  /** A-114 目標の削除（応援・達成の記録・通知も消える）。他人の目標・ない目標は 404 */
  @Transactional
  public void delete(long me, long id) {
    if (!goalRepository.delete(id, me)) {
      throw new ApiException(ErrorCode.GOAL_NOT_FOUND);
    }
  }

  private GoalRow findOwn(long me, long id) {
    return goalRepository
        .findOwn(id, me)
        .orElseThrow(() -> new ApiException(ErrorCode.GOAL_NOT_FOUND));
  }

  /** 入力のチェックと、種目が見てよい種目か（重量の目標なら「重量 × 回数」か）。誤りがあれば 400（すべての項目のエラー） */
  private void validate(long me, GoalInput input, LocalDate today, LocalDate keptDeadline) {
    Map<String, String> errors = GoalRules.check(input, today, keptDeadline);
    if (input.exerciseId() != null && !errors.containsKey("exerciseId")) {
      String recordType =
          exerciseRepository.findUsable(me, List.of(input.exerciseId())).get(input.exerciseId());
      if (recordType == null) {
        errors.put("exerciseId", EXERCISE_NOT_FOUND);
      } else if ("weight".equals(input.goalType()) && !"weight_reps".equals(recordType)) {
        errors.put("exerciseId", WEIGHT_REPS_REQUIRED);
      }
    }
    if (!errors.isEmpty()) {
      throw new ApiException(
          ErrorCode.VALIDATION_FAILED,
          errors.entrySet().stream().map(e -> new FieldError(e.getKey(), e.getValue())).toList());
    }
  }

  private static GoalValues values(GoalInput input) {
    return new GoalValues(
        input.name().strip(),
        input.period(),
        input.metric(),
        GoalRules.storedTarget(input),
        input.exerciseId(),
        input.bodyPart(),
        input.deadline(),
        input.visibility());
  }
}
