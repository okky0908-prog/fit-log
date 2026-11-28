package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.goal.repository.GoalCheerRepository;
import com.okimoto.fitlog.goal.repository.GoalRepository;
import com.okimoto.fitlog.notification.repository.NotificationRepository;
import com.okimoto.fitlog.notification.service.NotificationEvent;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 目標への応援（F-107、docs/api.md A-116・A-117）。応援するのも取り消すのも、何回呼んでも結果が同じ（ナイストレーニングと同じ形）。
 *
 * <p>応援したら持ち主に goal_cheer の通知を作り、取り消したらその通知を消す。見てはいけない目標は、ない目標と同じ 404。自分の目標は 400
 */
@Service
public class GoalCheerService {

  /** 応援の通知の種類 */
  static final String GOAL_CHEER = "goal_cheer";

  private final GoalRepository goalRepository;
  private final GoalCheerRepository cheerRepository;
  private final NotificationRepository notificationRepository;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public GoalCheerService(
      GoalRepository goalRepository,
      GoalCheerRepository cheerRepository,
      NotificationRepository notificationRepository,
      ApplicationEventPublisher events,
      Clock clock) {
    this.goalRepository = goalRepository;
    this.cheerRepository = cheerRepository;
    this.notificationRepository = notificationRepository;
    this.events = events;
    this.clock = clock;
  }

  /**
   * 操作のあとの、応援の数と自分が応援したか。
   *
   * @param cheerCount 数
   * @param cheeredByMe 自分が応援したか
   */
  public record CheerState(int cheerCount, boolean cheeredByMe) {}

  /** A-116 応援する。すでに応援していれば、今の状態を返す（通知も作らない） */
  @Transactional
  public CheerState cheer(long me, long goalId) {
    long owner = findOthersVisibleGoal(me, goalId);
    if (cheerRepository.insertIfAbsent(goalId, me, OffsetDateTime.now(clock))) {
      events.publishEvent(new NotificationEvent(GOAL_CHEER, owner, me, null, null, goalId));
    }
    return new CheerState(cheerRepository.count(goalId), true);
  }

  /** A-117 応援を取り消す。応援していなくてもエラーにしない */
  @Transactional
  public CheerState uncheer(long me, long goalId) {
    findOthersVisibleGoal(me, goalId);
    if (cheerRepository.delete(goalId, me)) {
      notificationRepository.deleteFromActorOnGoal(me, goalId, GOAL_CHEER);
    }
    return new CheerState(cheerRepository.count(goalId), false);
  }

  /** 見てよい、他人の目標の持ち主。見てはいけない・ない目標は 404、自分の目標は 400 */
  private long findOthersVisibleGoal(long me, long goalId) {
    long owner =
        goalRepository
            .lockVisibleOwner(goalId, me)
            .orElseThrow(() -> new ApiException(ErrorCode.GOAL_NOT_FOUND));
    if (owner == me) {
      throw new ApiException(ErrorCode.CANNOT_CHEER_OWN_GOAL);
    }
    return owner;
  }
}
