package com.okimoto.fitlog.goal.service;

import com.okimoto.fitlog.goal.repository.GoalCheerRepository;
import com.okimoto.fitlog.notification.service.NotificationEvent;
import com.okimoto.fitlog.notification.service.NotificationGuard;
import org.springframework.stereotype.Component;

/** 応援（goal_cheer）の通知が、まだ正しいか。操作した人の応援がその目標に残っていれば正しい */
@Component
public class GoalCheerNotificationGuard implements NotificationGuard {

  private final GoalCheerRepository cheerRepository;

  public GoalCheerNotificationGuard(GoalCheerRepository cheerRepository) {
    this.cheerRepository = cheerRepository;
  }

  @Override
  public boolean supports(String type) {
    return GoalCheerService.GOAL_CHEER.equals(type);
  }

  @Override
  public boolean isStillValid(NotificationEvent event) {
    return cheerRepository.lockExists(event.goalId(), event.actorId());
  }
}
