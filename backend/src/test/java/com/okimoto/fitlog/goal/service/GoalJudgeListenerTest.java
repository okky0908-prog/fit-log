package com.okimoto.fitlog.goal.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 目標の達成の判定のイベントを受け取る役（docs/test-plan.md 4.5「失敗しても、もとの操作は成功」） */
class GoalJudgeListenerTest {

  private static final GoalJudgeEvent EVENT =
      new GoalJudgeEvent(1L, Set.of(LocalDate.parse("2026-11-28")));

  @Test
  void イベントの人と日で判定する() {
    GoalJudge judge = mock(GoalJudge.class);

    new GoalJudgeListener(judge).onEvent(EVENT);

    verify(judge).judge(1L, Set.of(LocalDate.parse("2026-11-28")));
  }

  @Test
  void 判定が失敗しても例外を外に出さない() {
    GoalJudge judge = mock(GoalJudge.class);
    willThrow(new IllegalStateException("DB に届かない")).given(judge).judge(1L, EVENT.dates());

    assertThatCode(() -> new GoalJudgeListener(judge).onEvent(EVENT)).doesNotThrowAnyException();
  }
}
