package com.okimoto.fitlog.goal.service;

import java.time.LocalDate;
import java.util.Set;

/**
 * 目標の達成を判定してほしいというイベント（F-104）。記録・体重・目標の保存の処理の中で出し、保存の確定後に {@link GoalJudgeListener} が判定する。
 *
 * @param userId 目標を持っている人（保存した人）
 * @param dates 保存した記録の実施日（くり返しの目標は、この日を含む週（月）を判定する）。体重・目標の保存では今日
 */
public record GoalJudgeEvent(long userId, Set<LocalDate> dates) {}
