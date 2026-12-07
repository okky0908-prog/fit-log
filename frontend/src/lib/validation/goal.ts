import type { Goal, GoalInput, GoalType, Visibility } from '../api/types'
import { bodyWeightValue, distanceValue, KG_PER_LB, weightValue } from '../format/units'
import { bodyPartLabel, type Units } from '../format/workout'
import { countCharacters } from './workout'

/*
 * S-24 目標の作成・編集の入力（docs/screens.md S-24、docs/features.md「目標」）。決まりと文言はサーバー（GoalRules）と同じ。
 * 目標値の範囲と刻みは、ユーザーの単位で確かめる。2進数の誤差で刻みの判定がずれないよう、文字のまま小数の桁を数え、整数にして比べる
 */

/** 入力欄の値（目標値は文字のまま。種類で使わない欄の値も、種類を戻したときのために持っておく） */
export interface GoalForm {
  goalType: GoalType
  period: 'week' | 'month'
  metric: 'volume' | 'duration' | 'distance'
  /** 目標値（ユーザーの単位） */
  target: string
  /** 量の目標の絞り込み */
  filter: 'none' | 'exercise' | 'part'
  exerciseId: number | null
  /** 選んだ種目の名前（自動の名前と、種目のボタンに出す） */
  exerciseName: string | null
  bodyPart: string
  /** 期限（YYYY-MM-DD）。なければ空 */
  deadline: string
  name: string
  /** 名前を自分で書き換えたか（書き換えたら、自動では変えない） */
  nameEdited: boolean
  visibility: Visibility
}

export type GoalErrors = Partial<Record<'targetValue' | 'exerciseId' | 'name' | 'deadline', string>>

const NAME_MAX_LENGTH = 30

const MESSAGES = {
  frequency: '目標の日数は、毎週なら1〜7日、毎月なら1〜31日で入力してください',
  volumeKg: '総挙上量は1〜999,999kgの整数で入力してください',
  volumeLb: '総挙上量は1〜999,999lbの整数で入力してください',
  duration: '有酸素の時間は1〜44,640分の整数で入力してください',
  distanceKm: '距離は0.01〜15,500kmの範囲で、小数第2位まで入力してください',
  distanceMi: '距離は0.01〜9,631.25マイルの範囲で、小数第2位まで入力してください',
  weightKg: '目標の重さは0.25〜500kgの範囲で、0.25kg刻みで入力してください',
  weightLb: '目標の重さは0.5〜1100lbの範囲で、0.5lb刻みで入力してください',
  bodyKg: '目標の体重は20.0〜300.0kgの範囲で、0.1kg刻みで入力してください',
  bodyLb: '目標の体重は44.0〜661.0lbの範囲で、0.2lb刻みで入力してください',
  exercise: '種目を選んでください',
  name: '目標の名前は1〜30文字で入力してください',
  deadline: '期限は明日以降の日付にしてください',
} as const

/**
 * 範囲と刻み。値は小数第 decimals 位までの数として読み、10^decimals 倍した整数で比べる（min・max・step も同じ倍率）。
 * 例：重量 kg は小数第2位まで、25〜50000（0.25〜500）の 25 刻み
 */
interface Range {
  decimals: number
  min: number
  max: number
  step: number
}

/** 作成のはじめの値：頻度・毎週・4日・自分のみ */
export function emptyGoalForm(): GoalForm {
  return {
    goalType: 'frequency',
    period: 'week',
    metric: 'distance',
    target: '4',
    filter: 'none',
    exerciseId: null,
    exerciseName: null,
    bodyPart: 'chest',
    deadline: '',
    name: '',
    nameEdited: false,
    visibility: 'private',
  }
}

/** 編集のはじめの値。保存した目標値をユーザーの単位に換算して入れ、名前は自動で変えない */
export function formFromGoal(goal: Goal, units: Units): GoalForm {
  return {
    ...emptyGoalForm(),
    goalType: goal.goalType,
    period: goal.period ?? 'week',
    metric: goal.metric ?? 'distance',
    target: targetText(goal, units),
    filter: goal.exercise !== null ? 'exercise' : goal.bodyPart !== null ? 'part' : 'none',
    exerciseId: goal.exercise?.id ?? null,
    exerciseName: goal.exercise?.name ?? null,
    bodyPart: goal.bodyPart ?? 'chest',
    deadline: goal.deadline ?? '',
    name: goal.name,
    nameEdited: true,
    visibility: goal.visibility,
  }
}

/** 入力に合わせた名前（「週4日トレーニング」「月間ランニング 100km」「ベンチプレス 100kg」「体重 70kg」）。30文字を超えたら切る */
export function autoGoalName(form: GoalForm, units: Units): string {
  const target = form.target.trim() === '' ? '?' : form.target.trim()
  const term = form.period === 'month' ? '月間' : '週間'
  let name: string
  switch (form.goalType) {
    case 'frequency':
      name = `${form.period === 'month' ? '月' : '週'}${target}日トレーニング`
      break
    case 'volume': {
      const what =
        form.filter === 'exercise' && form.exerciseName !== null
          ? `${form.exerciseName}の`
          : form.filter === 'part'
            ? `${bodyPartLabel(form.bodyPart)}の`
            : ''
      // 有酸素の時間は、種目・部位で絞ったときは「サイクリングの時間」とする（「有酸素の有酸素の時間」にしない）
      const metricName = {
        volume: '総挙上量',
        duration: what === '' ? '有酸素の時間' : '時間',
        distance: '距離',
      }[form.metric]
      const label =
        form.metric === 'distance' && what === '' ? 'ランニング' : `${what}${metricName}`
      const unit = {
        volume: units.weightUnit,
        duration: '分',
        distance: units.distanceUnit,
      }[form.metric]
      name = `${term}${label} ${target}${unit}`
      break
    }
    case 'weight':
      name = `${form.exerciseName ?? '種目'} ${target}${units.weightUnit}`
      break
    default:
      name = `体重 ${target}${units.weightUnit}`
  }
  return [...name].slice(0, NAME_MAX_LENGTH).join('')
}

/**
 * 入力のチェック。すべての項目のエラーを集める
 *
 * @param today 今日（日本時間）。期限は今日より後
 * @param keptDeadline 編集のときの今の期限（同じ期限のままなら、過ぎていても通す）。作成では null
 */
export function validateGoalForm(
  form: GoalForm,
  units: Units,
  today: string,
  keptDeadline: string | null,
): GoalErrors {
  const errors: GoalErrors = {}
  const [range, message] = targetRule(form, units)
  if (!inRange(form.target, range)) {
    errors.targetValue = message
  }
  const needsExercise =
    form.goalType === 'weight' || (form.goalType === 'volume' && form.filter === 'exercise')
  if (needsExercise && form.exerciseId === null) {
    errors.exerciseId = MESSAGES.exercise
  }
  const length = countCharacters(form.name.trim())
  if (length < 1 || length > NAME_MAX_LENGTH) {
    errors.name = MESSAGES.name
  }
  if (
    hasDeadline(form.goalType) &&
    form.deadline !== '' &&
    form.deadline <= today &&
    form.deadline !== keptDeadline
  ) {
    errors.deadline = MESSAGES.deadline
  }
  return errors
}

/** validateGoalForm を通った入力を、A-111・A-113 に送る形にする（種類で使わない項目は null。体重の目標は自分のみ） */
export function toGoalInput(form: GoalForm, units: Units): GoalInput {
  const recurring = form.goalType === 'frequency' || form.goalType === 'volume'
  const volume = form.goalType === 'volume'
  return {
    goalType: form.goalType,
    name: form.name.trim(),
    period: recurring ? form.period : null,
    metric: volume ? form.metric : null,
    targetValue: Number(form.target.trim()),
    weightUnit: units.weightUnit,
    distanceUnit: units.distanceUnit,
    exerciseId:
      form.goalType === 'weight' || (volume && form.filter === 'exercise') ? form.exerciseId : null,
    bodyPart: volume && form.filter === 'part' ? form.bodyPart : null,
    deadline: hasDeadline(form.goalType) && form.deadline !== '' ? form.deadline : null,
    visibility: form.goalType === 'body_weight' ? 'private' : form.visibility,
  }
}

/** 期限を持つ種類（重量・体重） */
function hasDeadline(goalType: GoalType): boolean {
  return goalType === 'weight' || goalType === 'body_weight'
}

/** 目標値の範囲と、合わないときの文言 */
function targetRule(form: GoalForm, units: Units): [Range, string] {
  const lb = units.weightUnit === 'lb'
  switch (form.goalType) {
    case 'frequency':
      return [
        { decimals: 0, min: 1, max: form.period === 'month' ? 31 : 7, step: 1 },
        MESSAGES.frequency,
      ]
    case 'weight':
      return lb
        ? [{ decimals: 1, min: 5, max: 11000, step: 5 }, MESSAGES.weightLb]
        : [{ decimals: 2, min: 25, max: 50000, step: 25 }, MESSAGES.weightKg]
    case 'body_weight':
      return lb
        ? [{ decimals: 1, min: 440, max: 6610, step: 2 }, MESSAGES.bodyLb]
        : [{ decimals: 1, min: 200, max: 3000, step: 1 }, MESSAGES.bodyKg]
    default:
      switch (form.metric) {
        case 'volume':
          return [
            { decimals: 0, min: 1, max: 999999, step: 1 },
            lb ? MESSAGES.volumeLb : MESSAGES.volumeKg,
          ]
        case 'duration':
          return [{ decimals: 0, min: 1, max: 44640, step: 1 }, MESSAGES.duration]
        default:
          return units.distanceUnit === 'mi'
            ? [{ decimals: 2, min: 1, max: 963125, step: 1 }, MESSAGES.distanceMi]
            : [{ decimals: 2, min: 1, max: 1550000, step: 1 }, MESSAGES.distanceKm]
      }
  }
}

/** 小数第 decimals 位までの数で、範囲と刻みに合うか */
function inRange(value: string, range: Range): boolean {
  const match = /^(\d+)(?:\.(\d+))?$/.exec(value.trim())
  if (match === null) {
    return false
  }
  const fraction = (match[2] ?? '').replace(/0+$/, '')
  if (fraction.length > range.decimals) {
    return false
  }
  const scaled =
    Number(match[1]) * 10 ** range.decimals + Number(fraction.padEnd(range.decimals, '0') || 0)
  return scaled >= range.min && scaled <= range.max && scaled % range.step === 0
}

/** 保存した目標値を、入力欄に入れる文字にする（ユーザーの単位） */
function targetText(goal: Goal, units: Units): string {
  switch (goal.goalType) {
    case 'weight':
      return weightValue(goal.targetValue, units.weightUnit)
    case 'body_weight':
      return bodyWeightValue(goal.targetValue, units.weightUnit)
    case 'volume':
      if (goal.metric === 'volume') {
        return String(
          Math.round(units.weightUnit === 'lb' ? goal.targetValue / KG_PER_LB : goal.targetValue),
        )
      }
      if (goal.metric === 'distance') {
        return String(Number(distanceValue(goal.targetValue, units.distanceUnit)))
      }
      return String(goal.targetValue)
    default:
      return String(goal.targetValue)
  }
}
