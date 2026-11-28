import type { Goal, GoalAchievements } from '../api/types'
import { distanceValue, formatBodyWeight, KG_PER_LB, weightValue } from '../format/units'
import type { Units } from '../format/workout'
import { addDays } from '../stats/period'

/*
 * S-23 目標一覧の表示（docs/screens.md S-23、docs/api.md「Goal」）。
 * API の値は保存した単位（日数・kg・分・km）。表示するときにユーザーの単位に換算する
 */

/** 期間・期限（「毎週」「毎月」「〜2026/12/31」「期限なし」） */
export function goalTerm(goal: Pick<Goal, 'period' | 'deadline'>): string {
  if (goal.period !== null) {
    return goal.period === 'week' ? '毎週' : '毎月'
  }
  return goal.deadline === null ? '期限なし' : `〜${slashed(goal.deadline)}`
}

/** くり返しの目標の今の期間（「今週」「今月」）。それ以外は null */
export function periodLabel(goal: Goal): string | null {
  if (goal.period === null) {
    return null
  }
  return goal.period === 'week' ? '今週' : '今月'
}

/** 達成率の値（「3/4日」「1,200/2,400kg」「91/100分」「5.00/10.00mi」「95/100kg」「開始 75.0kg → 今 73.0kg」） */
export function progressText(goal: Goal, units: Units): string {
  const current = goal.progress.current ?? 0
  switch (goal.goalType) {
    case 'frequency':
      return `${current}/${goal.targetValue}日`
    case 'weight':
      return `${weightValue(current, units.weightUnit)}/${weightValue(goal.targetValue, units.weightUnit)}${units.weightUnit}`
    case 'body_weight':
      return goal.bodyWeight === null
        ? '体重の記録がありません'
        : `開始 ${formatBodyWeight(goal.bodyWeight.startKg, units.weightUnit)} → 今 ${formatBodyWeight(goal.bodyWeight.currentKg, units.weightUnit)}`
    default:
      switch (goal.metric) {
        case 'volume':
          return `${volume(current, units)}/${volume(goal.targetValue, units)}${units.weightUnit}`
        case 'duration':
          return `${Math.round(current)}/${goal.targetValue}分`
        default:
          return `${distanceValue(current, units.distanceUnit)}/${distanceValue(goal.targetValue, units.distanceUnit)}${units.distanceUnit}`
      }
  }
}

/** くり返しの目標の「これまで：達成 2週 / 4週」（月なら「か月」）。それ以外は null */
export function historyText(goal: Goal): string | null {
  if (goal.history === null) {
    return null
  }
  const unit = goal.period === 'month' ? 'か月' : '週'
  return `これまで：達成 ${goal.history.achievedPeriods}${unit} / ${goal.history.totalPeriods}${unit}`
}

/** 達成の履歴の行（「2026/11/23〜11/29（11/25 に達成）」「2026年11月（11/20 に達成）」） */
export function achievementText(
  achievement: GoalAchievements['achievements'][number],
  period: 'week' | 'month',
): string {
  const { periodStart, achievedOn } = achievement
  const achieved = `（${Number(achievedOn.slice(5, 7))}/${Number(achievedOn.slice(8, 10))} に達成）`
  if (period === 'month') {
    return `${periodStart.slice(0, 4)}年${Number(periodStart.slice(5, 7))}月${achieved}`
  }
  const end = addDays(periodStart, 6)
  const endLabel =
    end.slice(0, 4) === periodStart.slice(0, 4) ? slashed(end.slice(5)) : slashed(end)
  return `${slashed(periodStart)}〜${endLabel}${achieved}`
}

/** 総挙上量を重量の単位に換算し、整数にして3桁ごとに区切る */
function volume(kg: number, units: Units): string {
  return Math.round(units.weightUnit === 'lb' ? kg / KG_PER_LB : kg).toLocaleString('ja-JP')
}

function slashed(date: string): string {
  return date.replaceAll('-', '/')
}
