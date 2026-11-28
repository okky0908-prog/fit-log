package com.okimoto.fitlog.goal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.okimoto.fitlog.goal.repository.GoalCheerRepository;
import com.okimoto.fitlog.notification.service.NotificationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 応援の通知が、まだ正しいか（docs/test-plan.md 5.9「取り消し」と同じ考え方） */
class GoalCheerNotificationGuardTest {

  private final GoalCheerRepository repository = mock(GoalCheerRepository.class);
  private final GoalCheerNotificationGuard guard = new GoalCheerNotificationGuard(repository);

  @Test
  void 応援の通知だけを確かめる() {
    assertThat(guard.supports("goal_cheer")).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"like", "comment", "reply", "follow", "goal_achieved"})
  void ほかの種類は確かめない(String type) {
    assertThat(guard.supports(type)).isFalse();
  }

  @ParameterizedTest(name = "付いている {0} → {0}")
  @CsvSource({"true", "false"})
  void 操作した人の応援がその目標に残っていれば正しい(boolean exists) {
    // 操作した人（2）が、目標（40）を応援した。受け取る人（1）は目標の持ち主
    when(repository.lockExists(40L, 2L)).thenReturn(exists);

    assertThat(guard.isStillValid(new NotificationEvent("goal_cheer", 1L, 2L, null, null, 40L)))
        .isEqualTo(exists);
  }
}
