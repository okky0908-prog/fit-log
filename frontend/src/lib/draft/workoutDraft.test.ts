import { beforeEach, describe, expect, test } from 'vitest'
import type { WorkoutForm } from '../validation/workout'
import { clearDraft, loadDraft, saveDraft, type WorkoutDraft } from './workoutDraft'

// 書きかけの記録の一時保存（docs/screens.md S-13「入力中の内容の一時保存」）。
// 入力した単位も一緒に保存する（あとで設定の単位を変えても、入力した値が別の単位にならない。docs/test-plan.md 5.10）

const FORM: WorkoutForm = {
  performedOn: '2026-11-22',
  durationMin: '45',
  body: '書きかけ',
  visibility: 'followers',
  exercises: [
    {
      exerciseId: 1,
      name: 'ベンチプレス',
      bodyPart: 'chest',
      recordType: 'weight_reps',
      isRunning: false,
      sets: [{ weight: '60', reps: '10', duration: '', distance: '' }],
    },
  ],
}

const DRAFT: WorkoutDraft = { form: FORM, units: { weightUnit: 'lb', distanceUnit: 'mi' } }

/** 保存できない端末（プライベートモード・容量いっぱい・使えない設定）の代わり */
const BROKEN_STORAGE = {
  getItem: () => {
    throw new Error('SecurityError')
  },
  setItem: () => {
    throw new Error('QuotaExceededError')
  },
  removeItem: () => {
    throw new Error('SecurityError')
  },
} as unknown as Storage

beforeEach(() => {
  localStorage.clear()
})

describe('保存と読み込み', () => {
  test('保存した内容と単位をそのまま読み込める', () => {
    saveDraft('yamada', DRAFT)

    expect(loadDraft('yamada')).toEqual(DRAFT)
  })

  test('ユーザーごとに分ける（同じ端末の別のアカウントには出さない）', () => {
    saveDraft('yamada', DRAFT)

    expect(loadDraft('sato')).toBeNull()
  })

  test('消すと、読み込めなくなる', () => {
    saveDraft('yamada', DRAFT)

    clearDraft('yamada')

    expect(loadDraft('yamada')).toBeNull()
  })

  test('保存していなければ null', () => {
    expect(loadDraft('yamada')).toBeNull()
  })
})

describe('壊れた中身・保存できない端末', () => {
  test('読めない中身は null にして、捨てる', () => {
    localStorage.setItem('fitlog:workout-draft:yamada', '{壊れた')

    expect(loadDraft('yamada')).toBeNull()
    expect(localStorage.getItem('fitlog:workout-draft:yamada')).toBeNull()
  })

  test.each([
    ['null', 'null'],
    ['文字', '"文字"'],
    // 単位を入れる前の形（入力の内容だけ）。どの単位で入力したか分からないので捨てる
    ['単位がない', JSON.stringify(FORM)],
    ['入力の内容がない', JSON.stringify({ units: DRAFT.units })],
    ['重量の単位が知らない値', withUnits({ weightUnit: 'g', distanceUnit: 'km' })],
    ['距離の単位が知らない値', withUnits({ weightUnit: 'kg', distanceUnit: 'm' })],
    ['単位が null', withUnits(null)],
    ['種目が配列でない', withForm({ ...FORM, exercises: 'なし' })],
    ['実施日が文字でない', withForm({ ...FORM, performedOn: 20261122 })],
    ['公開範囲が知らない値', withForm({ ...FORM, visibility: 'everyone' })],
    [
      'セットの値が文字でない',
      withForm({ ...FORM, exercises: [{ ...FORM.exercises[0], sets: [{ reps: 10 }] }] }),
    ],
    [
      '記録方式が知らない値',
      withForm({ ...FORM, exercises: [{ ...FORM.exercises[0], recordType: 'unknown' }] }),
    ],
    [
      '種目の ID が数でない',
      withForm({ ...FORM, exercises: [{ ...FORM.exercises[0], exerciseId: '1' }] }),
    ],
    ['種目が null', withForm({ ...FORM, exercises: [null] })],
  ])('形が違う中身（%s）は null にして、捨てる', (_name, broken) => {
    localStorage.setItem('fitlog:workout-draft:yamada', broken)

    expect(loadDraft('yamada')).toBeNull()
    expect(localStorage.getItem('fitlog:workout-draft:yamada')).toBeNull()
  })

  test('保存できない端末でも、エラーにせず何もしない', () => {
    expect(() => saveDraft('yamada', DRAFT, BROKEN_STORAGE)).not.toThrow()
    expect(loadDraft('yamada', BROKEN_STORAGE)).toBeNull()
    expect(() => clearDraft('yamada', BROKEN_STORAGE)).not.toThrow()
  })
})

/** 入力の内容だけを差し替えた、保存した中身の文字列 */
function withForm(form: unknown): string {
  return JSON.stringify({ ...DRAFT, form })
}

/** 単位だけを差し替えた、保存した中身の文字列 */
function withUnits(units: unknown): string {
  return JSON.stringify({ ...DRAFT, units })
}
