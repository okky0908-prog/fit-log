package com.okimoto.fitlog.stats.service;

import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.stats.calc.CalorieRules;
import com.okimoto.fitlog.stats.calc.CalorieRules.Calories;
import com.okimoto.fitlog.stats.calc.CalorieRules.Total;
import com.okimoto.fitlog.stats.calc.StatsRules.Period;
import com.okimoto.fitlog.stats.repository.CalorieRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 消費カロリー（F-86）。本人の記録と、本人の集計だけで計算する（docs/test-plan.md 4.2） */
@Service
public class CalorieService {

  private final CalorieRepository repository;

  public CalorieService(CalorieRepository repository) {
    this.repository = repository;
  }

  /**
   * A-24 記録1件の消費カロリー。
   *
   * @throws ApiException 自分の記録でない（見てよい他人の記録でも、消費カロリーがあることを知らせないため 404 WORKOUT_NOT_FOUND）
   */
  @Transactional(readOnly = true)
  public Calories workout(long me, long workoutId) {
    return repository
        .find(me, workoutId)
        .map(CalorieRules::of)
        .orElseThrow(() -> new ApiException(ErrorCode.WORKOUT_NOT_FOUND));
  }

  /** 期間の合計（A-90・A-91）。計算できなかった記録は除き、その数を数える */
  public Total total(long me, Period period) {
    return CalorieRules.total(
        repository.findAll(me, period).stream().map(CalorieRules::of).toList());
  }
}
