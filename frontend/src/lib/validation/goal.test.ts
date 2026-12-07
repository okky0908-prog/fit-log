import { describe, expect, test } from 'vitest'
import type { Goal } from '../api/types'
import type { Units } from '../format/workout'
import {
  autoGoalName,
  emptyGoalForm,
  formFromGoal,
  type GoalForm,
  toGoalInput,
  validateGoalForm,
} from './goal'

// S-24 目標の作成・編集の入力（docs/screens.md S-24、docs/features.md「目標」）。決まりと文言はサーバー（GoalRules）と同じ

const KG: Units = { weightUnit: 'kg', distanceUnit: 'km' }
const LB: Units = { weightUnit: 'lb', distanceUnit: 'mi' }
const TODAY = '2026-11-28'

function form(values: Partial<GoalForm>): GoalForm {
  return { ...emptyGoalForm(), name: '目標', ...values }
}

function errorsOf(
  values: Partial<GoalForm>,
  units: Units = KG,
  keptDeadline: string | null = null,
) {
  return validateGoalForm(form(values), units, TODAY, keptDeadline)
}

describe('はじめの値', () => {
  test('頻度・毎週・4日・自分のみ', () => {
    expect(emptyGoalForm()).toMatchObject({
      goalType: 'frequency',
      period: 'week',
      target: '4',
      filter: 'none',
      visibility: 'private',
      deadline: '',
    })
  })
})

describe('目標値の範囲と刻み', () => {
  test.each([
    ['frequency', 'week', '1'],
    ['frequency', 'week', '7'],
    ['frequency', 'month', '31'],
  ] as const)('頻度 %s %s %s日は通る', (goalType, period, target) => {
    expect(errorsOf({ goalType, period, target })).toEqual({})
  })

  test.each([
    ['week', '0'],
    ['week', '8'],
    ['month', '32'],
    ['week', '3.5'],
    ['week', ''],
  ] as const)('頻度 %s %s は通らない', (period, target) => {
    expect(errorsOf({ period, target })).toEqual({
      targetValue: '目標の日数は、毎週なら1〜7日、毎月なら1〜31日で入力してください',
    })
  })

  test.each([
    ['volume', '999999', KG],
    ['volume', '1', LB],
    ['duration', '44640', KG],
    ['distance', '15500', KG],
    ['distance', '9631.25', LB],
    ['distance', '0.01', KG],
  ] as const)('量 %s %s は通る', (metric, target, units) => {
    expect(errorsOf({ goalType: 'volume', metric, target }, units)).toEqual({})
  })

  test.each([
    ['volume', '1000000', KG, '総挙上量は1〜999,999kgの整数で入力してください'],
    ['volume', '100.5', LB, '総挙上量は1〜999,999lbの整数で入力してください'],
    ['duration', '44641', KG, '有酸素の時間は1〜44,640分の整数で入力してください'],
    ['distance', '15500.01', KG, '距離は0.01〜15,500kmの範囲で、小数第2位まで入力してください'],
    ['distance', '5.005', KG, '距離は0.01〜15,500kmの範囲で、小数第2位まで入力してください'],
    [
      'distance',
      '9631.26',
      LB,
      '距離は0.01〜9,631.25マイルの範囲で、小数第2位まで入力してください',
    ],
  ] as const)('量 %s %s は通らない', (metric, target, units, message) => {
    expect(errorsOf({ goalType: 'volume', metric, target }, units)).toEqual({
      targetValue: message,
    })
  })

  test.each([
    ['0.25', KG],
    ['500', KG],
    ['100.75', KG],
    ['0.5', LB],
    ['1100', LB],
  ] as const)('重量 %s は通る', (target, units) => {
    expect(errorsOf({ goalType: 'weight', target, exerciseId: 1 }, units)).toEqual({})
  })

  test.each([
    ['500.25', KG, '目標の重さは0.25〜500kgの範囲で、0.25kg刻みで入力してください'],
    ['100.1', KG, '目標の重さは0.25〜500kgの範囲で、0.25kg刻みで入力してください'],
    ['225.25', LB, '目標の重さは0.5〜1100lbの範囲で、0.5lb刻みで入力してください'],
  ] as const)('重量 %s は通らない', (target, units, message) => {
    expect(errorsOf({ goalType: 'weight', target, exerciseId: 1 }, units)).toEqual({
      targetValue: message,
    })
  })

  test.each([
    ['20.0', KG],
    ['300.0', KG],
    ['44.0', LB],
    ['661.0', LB],
  ] as const)('体重 %s は通る', (target, units) => {
    expect(errorsOf({ goalType: 'body_weight', target }, units)).toEqual({})
  })

  test.each([
    ['19.9', KG, '目標の体重は20.0〜300.0kgの範囲で、0.1kg刻みで入力してください'],
    ['73.05', KG, '目標の体重は20.0〜300.0kgの範囲で、0.1kg刻みで入力してください'],
    ['150.1', LB, '目標の体重は44.0〜661.0lbの範囲で、0.2lb刻みで入力してください'],
  ] as const)('体重 %s は通らない', (target, units, message) => {
    expect(errorsOf({ goalType: 'body_weight', target }, units)).toEqual({ targetValue: message })
  })
})

describe('種目・名前・期限', () => {
  test('重量の目標と、種目で絞る量の目標は、種目を選ぶ', () => {
    expect(errorsOf({ goalType: 'weight', target: '100' })).toEqual({
      exerciseId: '種目を選んでください',
    })
    expect(
      errorsOf({ goalType: 'volume', metric: 'volume', target: '1000', filter: 'exercise' }),
    ).toEqual({ exerciseId: '種目を選んでください' })
    expect(
      errorsOf({ goalType: 'volume', metric: 'volume', target: '1000', filter: 'part' }),
    ).toEqual({})
  })

  test.each(['', '   ', 'あ'.repeat(31)])('名前「%s」は通らない', (name) => {
    expect(errorsOf({ name })).toEqual({ name: '目標の名前は1〜30文字で入力してください' })
  })

  test('名前は前後の空白を除いて30文字まで、絵文字も1文字', () => {
    expect(errorsOf({ name: ` ${'🏋'.repeat(30)} ` })).toEqual({})
  })

  test('期限は明日以降。編集で今の期限のままなら、過ぎていても通る', () => {
    const weight = { goalType: 'weight', target: '100', exerciseId: 1 } as const
    expect(errorsOf({ ...weight, deadline: '2026-11-29' })).toEqual({})
    expect(errorsOf({ ...weight, deadline: TODAY })).toEqual({
      deadline: '期限は明日以降の日付にしてください',
    })
    expect(errorsOf({ ...weight, deadline: '2026-11-20' }, KG, '2026-11-20')).toEqual({})
    expect(errorsOf({ ...weight, deadline: '2026-11-21' }, KG, '2026-11-20')).toEqual({
      deadline: '期限は明日以降の日付にしてください',
    })
  })

  test('くり返しの目標では期限を見ない', () => {
    expect(errorsOf({ deadline: '2026-01-01' })).toEqual({})
  })
})

describe('自動の名前', () => {
  test('頻度は「週4日トレーニング」「月12日トレーニング」', () => {
    expect(autoGoalName(form({}), KG)).toBe('週4日トレーニング')
    expect(autoGoalName(form({ period: 'month', target: '12' }), KG)).toBe('月12日トレーニング')
  })

  test('量は期間・対象・何の合計か・目標値と単位', () => {
    expect(
      autoGoalName(
        form({ goalType: 'volume', period: 'month', metric: 'distance', target: '100' }),
        KG,
      ),
    ).toBe('月間ランニング 100km')
    expect(
      autoGoalName(
        form({
          goalType: 'volume',
          metric: 'volume',
          target: '5000',
          filter: 'part',
          bodyPart: 'legs',
        }),
        LB,
      ),
    ).toBe('週間脚の総挙上量 5000lb')
    expect(
      autoGoalName(
        form({
          goalType: 'volume',
          metric: 'duration',
          target: '120',
          filter: 'exercise',
          exerciseId: 80,
          exerciseName: 'サイクリング',
        }),
        KG,
      ),
    ).toBe('週間サイクリングの時間 120分')
    // 有酸素の時間は、絞り込みがないときだけ「有酸素の」を付ける（「有酸素の有酸素の時間」にしない）
    expect(autoGoalName(form({ goalType: 'volume', metric: 'duration', target: '120' }), KG)).toBe(
      '週間有酸素の時間 120分',
    )
    expect(
      autoGoalName(
        form({
          goalType: 'volume',
          metric: 'duration',
          target: '120',
          filter: 'part',
          bodyPart: 'cardio',
        }),
        KG,
      ),
    ).toBe('週間有酸素の時間 120分')
    expect(autoGoalName(form({ goalType: 'volume', metric: 'volume', target: '' }), KG)).toBe(
      '週間総挙上量 ?kg',
    )
  })

  test('重量は「ベンチプレス 100kg」、体重は「体重 70kg」。30文字を超えたら切る', () => {
    expect(
      autoGoalName(
        form({ goalType: 'weight', target: '100', exerciseId: 1, exerciseName: 'ベンチプレス' }),
        KG,
      ),
    ).toBe('ベンチプレス 100kg')
    expect(autoGoalName(form({ goalType: 'weight', target: '100' }), LB)).toBe('種目 100lb')
    expect(autoGoalName(form({ goalType: 'body_weight', target: '70' }), KG)).toBe('体重 70kg')
    expect(
      autoGoalName(
        form({ goalType: 'weight', target: '100', exerciseId: 9, exerciseName: 'あ'.repeat(30) }),
        KG,
      ),
    ).toHaveLength(30)
  })
})

describe('送る値', () => {
  test('種類で使わない項目は null、目標値は数にし、名前の前後の空白を除く', () => {
    expect(toGoalInput(form({ name: ' 週4日 ', deadline: '2026-12-31' }), KG)).toEqual({
      goalType: 'frequency',
      name: '週4日',
      period: 'week',
      metric: null,
      targetValue: 4,
      weightUnit: 'kg',
      distanceUnit: 'km',
      exerciseId: null,
      bodyPart: null,
      deadline: null,
      visibility: 'private',
    })
    expect(
      toGoalInput(
        form({
          goalType: 'volume',
          metric: 'distance',
          target: '9631.25',
          filter: 'part',
          bodyPart: 'cardio',
          exerciseId: 48,
          visibility: 'public',
        }),
        LB,
      ),
    ).toMatchObject({
      metric: 'distance',
      targetValue: 9631.25,
      exerciseId: null,
      bodyPart: 'cardio',
      distanceUnit: 'mi',
    })
    expect(
      toGoalInput(
        form({
          goalType: 'body_weight',
          target: '70.0',
          deadline: '2026-12-31',
          visibility: 'public',
        }),
        KG,
      ),
    ).toMatchObject({ period: null, deadline: '2026-12-31', visibility: 'private' })
    expect(
      toGoalInput(form({ goalType: 'weight', target: '100', exerciseId: 1 }), KG),
    ).toMatchObject({ exerciseId: 1, deadline: null })
    // 絞り込みがなければ、選んでおいた部位・種目は送らない
    expect(
      toGoalInput(
        form({
          goalType: 'volume',
          metric: 'volume',
          target: '1000',
          bodyPart: 'legs',
          exerciseId: 1,
        }),
        KG,
      ),
    ).toMatchObject({ bodyPart: null, exerciseId: null })
  })
})

describe('編集のはじめの値', () => {
  function goal(values: Partial<Goal>): Goal {
    return {
      id: 7,
      goalType: 'weight',
      name: 'ベンチプレス 100kg',
      period: null,
      metric: null,
      targetValue: 102.285,
      exercise: { id: 1, name: 'ベンチプレス' },
      bodyPart: null,
      startedOn: '2026-11-01',
      deadline: '2026-12-31',
      achievedOn: null,
      expired: false,
      visibility: 'followers',
      cheerCount: 0,
      progress: { periodStart: null, current: 0, rate: 0 },
      history: null,
      bodyWeight: null,
      ...values,
    }
  }

  test('保存した値を単位に換算して入れ、名前は自動で変えない', () => {
    expect(formFromGoal(goal({}), LB)).toMatchObject({
      goalType: 'weight',
      target: '225.5',
      exerciseId: 1,
      exerciseName: 'ベンチプレス',
      deadline: '2026-12-31',
      name: 'ベンチプレス 100kg',
      visibility: 'followers',
      nameEdited: true,
    })
    expect(
      formFromGoal(
        goal({
          goalType: 'volume',
          period: 'month',
          metric: 'distance',
          targetValue: 16.09344,
          exercise: null,
          deadline: null,
        }),
        LB,
      ),
    ).toMatchObject({
      period: 'month',
      metric: 'distance',
      target: '10',
      filter: 'none',
      deadline: '',
    })
    expect(
      formFromGoal(
        goal({
          goalType: 'volume',
          period: 'week',
          metric: 'volume',
          targetValue: 453.59237,
          exercise: null,
          bodyPart: 'legs',
        }),
        LB,
      ),
    ).toMatchObject({ target: '1000', filter: 'part', bodyPart: 'legs' })
    expect(
      formFromGoal(goal({ goalType: 'body_weight', targetValue: 70, exercise: null }), KG),
    ).toMatchObject({
      target: '70.0',
    })
    expect(
      formFromGoal(
        goal({ goalType: 'frequency', period: 'week', targetValue: 4, exercise: null }),
        KG,
      ),
    ).toMatchObject({
      target: '4',
    })
  })
})
