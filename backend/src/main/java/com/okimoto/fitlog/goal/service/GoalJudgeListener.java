package com.okimoto.fitlog.goal.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 目標の達成の判定のイベントを受け取る（docs/tech-stack.md 3.6、docs/test-plan.md 4.5）。
 *
 * <ul>
 *   <li>もとの保存が確定したあとに動く（{@code @TransactionalEventListener} の既定は AFTER_COMMIT）。取り消されたら判定しない
 *   <li>別のスレッドで動く（{@code @Async}）。もとの操作の応答を待たせない
 *   <li>判定に失敗しても、もとの保存は成功のまま。失敗はログに残す（次の保存で、もう一度判定される）
 * </ul>
 */
@Component
public class GoalJudgeListener {

  private static final Logger log = LoggerFactory.getLogger(GoalJudgeListener.class);

  private final GoalJudge judge;

  public GoalJudgeListener(GoalJudge judge) {
    this.judge = judge;
  }

  @Async
  @TransactionalEventListener
  public void onEvent(GoalJudgeEvent event) {
    try {
      judge.judge(event.userId(), event.dates());
    } catch (RuntimeException e) {
      log.warn("目標の達成を判定できませんでした（{}）", event, e);
    }
  }
}
