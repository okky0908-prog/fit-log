import { describe, expect, test } from 'vitest'
import type { Goal } from '../api/types'
import type { Units } from '../format/workout'
import { achievementText, goalTerm, historyText, periodLabel, progressText } from './goal'

// S-23 目標一覧の表示（docs/screens.md S-23、docs/api.md「Goal」）

const KG: Units = { weightUnit: 'kg', distanceUnit: 'km' }
const LB: Units = { weightUnit: 'lb', distanceUnit: 'mi' }

function goal(values: Partial<Goal>): Goal {
  return {
    id: 1,
    goalType: 'frequency',
    name: '週4日トレーニング',
    period: 'week',
    metric: null,
    targetValue: 4,
    exercise: null,
    bodyPart: null,
    startedOn: '2026-11-01',
    deadline: null,
    achievedOn: null,
    expired: false,
    visibility: 'private',
    cheerCount: 0,
    progress: { periodStart: '2026-11-23', current: 3, rate: 75 },
    history: { achievedPeriods: 2, totalPeriods: 4 },
    bodyWeight: null,
    ...values,
  }
}

describe('期間・期限', () => {
  test('くり返しは毎週・毎月、ほかは期限か「期限なし」', () => {
    expect(goalTerm(goal({}))).toBe('毎週')
    expect(goalTerm(goal({ period: 'month' }))).toBe('毎月')
    expect(goalTerm(goal({ goalType: 'weight', period: null, deadline: '2026-12-31' }))).toBe(
      '〜2026/12/31',
    )
    expect(goalTerm(goal({ goalType: 'body_weight', period: null }))).toBe('期限なし')
  })

  test('くり返しの今の期間は「今週」「今月」、ほかはなし', () => {
    expect(periodLabel(goal({}))).toBe('今週')
    expect(periodLabel(goal({ period: 'month' }))).toBe('今月')
    expect(periodLabel(goal({ goalType: 'weight', period: null }))).toBeNull()
  })
})

describe('達成率の値', () => {
  test('頻度は「3/4日」', () => {
    expect(progressText(goal({}), KG)).toBe('3/4日')
  })

  test('量は総挙上量（単位に換算し整数で区切る）・有酸素の時間（分）・距離（単位に換算）', () => {
    const volume = goal({ goalType: 'volume', metric: 'volume', targetValue: 2400 })
    expect(progressText({ ...volume, progress: { ...volume.progress, current: 1200 } }, KG)).toBe(
      '1,200/2,400kg',
    )
    // 2,400kg ＝ 5,291.1…lb → 5,291
    expect(progressText({ ...volume, progress: { ...volume.progress, current: 0 } }, LB)).toBe(
      '0/5,291lb',
    )
    const duration = goal({
      goalType: 'volume',
      metric: 'duration',
      targetValue: 100,
      progress: { periodStart: '2026-11-23', current: 90.5, rate: 90 },
    })
    expect(progressText(duration, KG)).toBe('91/100分')
    const distance = goal({
      goalType: 'volume',
      metric: 'distance',
      targetValue: 16.09344,
      progress: { periodStart: '2026-11-01', current: 8.04672, rate: 50 },
    })
    expect(progressText(distance, LB)).toBe('5.00/10.00mi')
  })

  test('重量は今の自己ベスト/目標（単位に換算）', () => {
    const weight = goal({
      goalType: 'weight',
      period: null,
      targetValue: 100,
      progress: { periodStart: null, current: 95, rate: 95 },
    })
    expect(progressText(weight, KG)).toBe('95/100kg')
    expect(progressText(weight, LB)).toBe('209.5/220.5lb')
  })

  test('体重は「開始 → 今」。記録がなくなったらそう出す', () => {
    const body = goal({
      goalType: 'body_weight',
      period: null,
      targetValue: 70,
      progress: { periodStart: null, current: 73, rate: 40 },
      bodyWeight: { startKg: 75, startRecordedOn: '2026-11-14', currentKg: 73 },
    })
    expect(progressText(body, KG)).toBe('開始 75.0kg → 今 73.0kg')
    expect(
      progressText(
        { ...body, bodyWeight: null, progress: { periodStart: null, current: null, rate: 0 } },
        KG,
      ),
    ).toBe('体重の記録がありません')
  })
})

describe('これまでの達成', () => {
  test('くり返しの目標は「これまで：達成 2週 / 4週」「1か月 / 3か月」、ほかはなし', () => {
    expect(historyText(goal({}))).toBe('これまで：達成 2週 / 4週')
    expect(
      historyText(goal({ period: 'month', history: { achievedPeriods: 1, totalPeriods: 3 } })),
    ).toBe('これまで：達成 1か月 / 3か月')
    expect(historyText(goal({ goalType: 'weight', period: null, history: null }))).toBeNull()
  })

  test('達成の履歴の行は、週なら「11/23〜11/29」、月なら「2026年11月」と、達成した日', () => {
    expect(achievementText({ periodStart: '2026-11-23', achievedOn: '2026-11-25' }, 'week')).toBe(
      '2026/11/23〜11/29（11/25 に達成）',
    )
    expect(achievementText({ periodStart: '2026-12-28', achievedOn: '2027-01-02' }, 'week')).toBe(
      '2026/12/28〜2027/01/03（1/2 に達成）',
    )
    expect(achievementText({ periodStart: '2026-11-01', achievedOn: '2026-11-20' }, 'month')).toBe(
      '2026年11月（11/20 に達成）',
    )
  })
})
