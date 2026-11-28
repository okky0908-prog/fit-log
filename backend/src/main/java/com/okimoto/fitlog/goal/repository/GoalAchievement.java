package com.okimoto.fitlog.goal.repository;

import java.time.LocalDate;

/**
 * くり返しの目標の、ある期間の達成（A-115 の要素）。
 *
 * @param periodStart 達成した期間の初日（週なら月曜日、月なら1日）
 * @param achievedOn 達成した日
 */
public record GoalAchievement(LocalDate periodStart, LocalDate achievedOn) {}
