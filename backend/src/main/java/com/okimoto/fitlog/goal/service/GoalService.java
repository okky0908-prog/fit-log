package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.body.repository.BodyRecordRepository;
import com.okimoto.fitlog.common.calc.JapanTime;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.exercise.repository.ExerciseRepository;
import com.okimoto.fitlog.goal.calc.GoalInput;
import com.okimoto.fitlog.goal.calc.GoalMeasures;
import com.okimoto.fitlog.goal.calc.GoalProgressRules;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.ActiveItem;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.BodyWeight;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.History;
import com.okimoto.fitlog.goal.calc.GoalProgressRules.Progress;
import com.okimoto.fitlog.goal.calc.GoalRules;
import com.okimoto.fitlog.goal.repository.GoalAchievement;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.goal.repository.GoalRow;
import com.okimoto.fitlog.goal.repository.GoalValues;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 目標の作成・取得・編集・削除（F-100〜F-102、docs/api.md A-111〜A-114）。本人の目標だけを扱う。
 *
 * <p>作成・編集の確定後に、達成を判定する（{@link GoalJudgeListener}）
 */
@Service
public class GoalService {

  /** 達成済み以外の目標の上限 */
  static final int MAX_ACTIVE_GOALS = 10;

  static final String EXERCISE_NOT_FOUND = "種目が見つかりません";
  static final String WEIGHT_REPS_REQUIRED = "重量 × 回数の種目を選んでください";
  static final String GOAL_TYPE_FIXED = "目標の種類は変えられません";
  static final String NOT_RECURRING = "くり返しの目標ではありません";

  private final GoalRepository goalRepository;
  private final ExerciseRepository exerciseRepository;
  private final BodyRecordRepository bodyRecordRepository;
  private final UserRepository userRepository;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public GoalService(
      GoalRepository goalRepository,
      ExerciseRepository exerciseRepository,
      BodyRecordRepository bodyRecordRepository,
      UserRepository userRepository,
      ApplicationEventPublisher events,
      Clock clock) {
    this.events = events;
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
   * @param progress 今の達成率
   * @param history くり返しの目標の達成の履歴。それ以外は null
   * @param bodyWeight 体重の目標の開始時の体重と今の体重。それ以外は null
   * @param lastPeriodAchievedOn くり返しの目標の、最後に達成した日（達成済みの一覧の並びに使う）
   */
  public record Goal(
      GoalRow row,
      boolean expired,
      Progress progress,
      History history,
      BodyWeight bodyWeight,
      LocalDate lastPeriodAchievedOn) {}

  /**
   * A-110 自分の目標の一覧。目標の数によらず SQL の数は同じ（目標の行と、達成率のもとになる値の2回）
   *
   * @param achieved false なら進行中（達成済み以外。期限・期間が近い順、期限切れは最後）、true
   *     なら達成済み（達成日のある目標と、1回以上達成したくり返しの目標。最後に達成した日の新しい順）
   */
  @Transactional(readOnly = true)
  public List<Goal> list(long me, boolean achieved) {
    LocalDate today = JapanTime.today(clock);
    Map<Long, GoalMeasures> measures =
        goalRepository.measures(me, null, today).stream()
            .collect(Collectors.toMap(GoalMeasures::goalId, m -> m));
    List<Goal> goals =
        goalRepository.findAllOwn(me).stream()
            .map(row -> toGoal(row, measures.get(row.id()), today))
            .toList();
    if (achieved) {
      return goals.stream()
          .filter(goal -> lastAchievedOn(goal) != null)
          .sorted(
              Comparator.comparing(GoalService::lastAchievedOn)
                  .thenComparingLong(goal -> goal.row().id())
                  .reversed())
          .toList();
    }
    Map<Long, Goal> byId = goals.stream().collect(Collectors.toMap(g -> g.row().id(), g -> g));
    return goals.stream()
        .filter(goal -> goal.row().achievedOn() == null)
        .map(goal ->
            new ActiveItem(
                goal.row().id(),
                goal.expired(),
                GoalProgressRules.dueDate(goal.row().period(), goal.row().deadline(), today)))
        .sorted(GoalProgressRules.ACTIVE_ORDER)
        .map(item -> byId.get(item.id()))
        .toList();
  }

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
    // すでに届いている目標値なら、確定後の判定で達成済みになる
    events.publishEvent(new GoalJudgeEvent(me, Set.of(today)));
    return get(me, id);
  }

  /** A-112 本人の目標1件。他人の目標は、公開した目標でも 404 */
  @Transactional(readOnly = true)
  public Goal get(long me, long id) {
    GoalRow row = findOwn(me, id);
    LocalDate today = JapanTime.today(clock);
    return toGoal(row, goalRepository.measures(me, id, today).getFirst(), today);
  }

  private static Goal toGoal(GoalRow row, GoalMeasures measures, LocalDate today) {
    return new Goal(
        row,
        GoalRules.isExpired(row.deadline(), row.achievedOn(), today),
        GoalProgressRules.progress(
            row.goalType(),
            row.period(),
            row.metric(),
            row.targetValue(),
            row.achievedOn(),
            measures,
            today),
        GoalProgressRules.history(row.period(), row.startedOn(), measures.achievedPeriods(), today),
        GoalProgressRules.bodyWeight(row.goalType(), measures),
        measures.lastAchievedOn());
  }

  private static LocalDate lastAchievedOn(Goal goal) {
    return GoalProgressRules.lastAchievedOn(
        goal.row().goalType(), goal.row().achievedOn(), goal.lastPeriodAchievedOn());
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
    // 目標値を下げた・期限を延ばしたときは、確定後の判定で達成済みになる
    events.publishEvent(new GoalJudgeEvent(me, Set.of(JapanTime.today(clock))));
    return get(me, id);
  }

  /**
   * くり返しの目標の達成の履歴。
   *
   * @param achievements 達成した期間（新しい順）
   * @param totalPeriods 作った日を含む期間から、今日を含む期間までの数
   */
  public record Achievements(List<GoalAchievement> achievements, int totalPeriods) {}

  /** A-115 くり返しの目標の達成の履歴。くり返しでない目標は 400、他人の目標は 404 */
  @Transactional(readOnly = true)
  public Achievements achievements(long me, long id) {
    GoalRow row = findOwn(me, id);
    if (row.period() == null) {
      throw new ApiException(
          ErrorCode.VALIDATION_FAILED, List.of(new FieldError("goalId", NOT_RECURRING)));
    }
    List<GoalAchievement> achievements = goalRepository.achievements(id);
    History history =
        GoalProgressRules.history(
            row.period(), row.startedOn(), achievements.size(), JapanTime.today(clock));
    return new Achievements(achievements, history.totalPeriods());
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
