import { useQuery, useQueryClient } from '@tanstack/react-query'
import { type FormEvent, type ReactNode, useId, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ExercisePicker } from '../components/ExercisePicker'
import { FormField } from '../components/FormField'
import {
  ApiError,
  createGoal,
  errorMessage,
  fetchBodyRecords,
  fetchExerciseTrend,
  fetchGoal,
  updateGoal,
} from '../lib/api/client'
import type { Goal, GoalType, Visibility } from '../lib/api/types'
import { useAuth } from '../lib/auth/authContext'
import { tokyoDate } from '../lib/format/date'
import { formatBodyWeight, formatWeight } from '../lib/format/units'
import { bodyPartLabel, type Units } from '../lib/format/workout'
import { addDays } from '../lib/stats/period'
import { useToast } from '../lib/toast'
import {
  autoGoalName,
  emptyGoalForm,
  formFromGoal,
  type GoalErrors,
  type GoalForm,
  toGoalInput,
  validateGoalForm,
} from '../lib/validation/goal'
import { countCharacters } from '../lib/validation/workout'
import styles from './GoalEditorPage.module.css'

const GOAL_TYPES: { value: GoalType; label: string; description: string }[] = [
  { value: 'frequency', label: '頻度', description: '週・月に何日トレーニングするか' },
  { value: 'volume', label: '量', description: '週・月の合計（距離など）' },
  { value: 'weight', label: '重量', description: '種目の重さ' },
  { value: 'body_weight', label: '体重', description: '' },
]

const BODY_PARTS = ['chest', 'back', 'legs', 'shoulders', 'arms', 'abs', 'full_body', 'cardio']

const VISIBILITIES: { value: Visibility; icon: string; label: string }[] = [
  { value: 'public', icon: '🌐', label: '公開' },
  { value: 'followers', icon: '👥', label: 'フォロワー限定' },
  { value: 'private', icon: '🔒', label: '自分のみ' },
]

/** サーバーの誤りのうち、項目の下に出すもの（それ以外は上に出す） */
const FIELDS = new Set(['targetValue', 'exerciseId', 'name', 'deadline'])

/**
 * S-24 目標の作成（/goals/new）・編集（/goals/:goalId/edit）（docs/screens.md S-24、F-100・F-101・F-106）。
 * 名前は入力に合わせて自動で入れ、自分で書き換えたら自動で変えない。編集では種類を変えられない
 */
export function GoalEditorPage() {
  const params = useParams()
  if (params.goalId === undefined) {
    return <GoalEditor goal={null} />
  }
  return <EditLoader goalIdParam={params.goalId} />
}

/** 編集する目標を読み込む。見えない・ない目標は「この目標は見つかりません」 */
function EditLoader({ goalIdParam }: { goalIdParam: string }) {
  const goalId = /^[1-9]\d*$/.test(goalIdParam) ? Number(goalIdParam) : null
  const query = useQuery({
    queryKey: ['goals', 'detail', goalId],
    queryFn: () => fetchGoal(goalId ?? 0),
    enabled: goalId !== null,
  })
  const notFound =
    goalId === null || (query.error instanceof ApiError && query.error.code === 'GOAL_NOT_FOUND')
  if (notFound || query.error) {
    return (
      <div className={styles.message}>
        <h1 className={styles.title}>目標を編集</h1>
        <p>{notFound ? 'この目標は見つかりません' : errorMessage(query.error)}</p>
        <Link to="/goals">目標の一覧へ</Link>
      </div>
    )
  }
  if (!query.data) {
    return <p className={styles.message}>読み込み中…</p>
  }
  return <GoalEditor goal={query.data} />
}

function GoalEditor({ goal }: { goal: Goal | null }) {
  const { user } = useAuth()
  const units: Units = {
    weightUnit: user?.weightUnit ?? 'kg',
    distanceUnit: user?.distanceUnit ?? 'km',
  }
  const navigate = useNavigate()
  const toast = useToast()
  const queryClient = useQueryClient()
  // 「今日」（日本時間）。描き直すたびに変わらないよう、開いたときの日付を持つ
  const [today] = useState(() => tokyoDate(new Date()))
  const [form, setForm] = useState<GoalForm>(() => {
    if (goal !== null) {
      return formFromGoal(goal, units)
    }
    const initial = emptyGoalForm()
    return { ...initial, name: autoGoalName(initial, units) }
  })
  const [errors, setErrors] = useState<GoalErrors>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const [picking, setPicking] = useState(false)
  const editing = goal !== null

  /** 入力を変える。名前を自分で書き換えていなければ、名前も合わせて変える */
  function change(patch: Partial<GoalForm>) {
    setForm((current) => {
      const next = { ...current, ...patch }
      return next.nameEdited ? next : { ...next, name: autoGoalName(next, units) }
    })
  }

  // 体重の目標の開始時の体重：作成では、今日以前で一番新しい記録（作った日以前で一番近い記録）
  const bodyRecords = useQuery({
    queryKey: ['goals', 'body-start'],
    queryFn: () => fetchBodyRecords(),
    enabled: !editing && form.goalType === 'body_weight',
  })
  const noBodyRecord =
    !editing && form.goalType === 'body_weight' && bodyRecords.data?.items.length === 0
  const bodyStart = editing
    ? goal.bodyWeight === null
      ? null
      : { weightKg: goal.bodyWeight.startKg, recordedOn: goal.bodyWeight.startRecordedOn }
    : (bodyRecords.data?.items[0] ?? null)

  async function submit(event: FormEvent) {
    event.preventDefault()
    const found = validateGoalForm(form, units, today, goal?.deadline ?? null)
    setErrors(found)
    setFailure(null)
    if (Object.keys(found).length > 0) return
    setSaving(true)
    try {
      const input = toGoalInput(form, units)
      await (goal === null ? createGoal(input) : updateGoal(goal.id, input))
      toast('目標を保存しました')
      void queryClient.invalidateQueries({ queryKey: ['goals'] })
      void navigate('/goals')
    } catch (err) {
      const known =
        err instanceof ApiError ? err.fieldErrors.filter((e) => FIELDS.has(e.field)) : []
      if (known.length > 0) {
        setErrors(Object.fromEntries(known.map((e) => [e.field, e.message])))
      } else {
        setFailure(errorMessage(err))
      }
      setSaving(false)
    }
  }

  const unit = targetUnit(form, units)
  const recurring = form.goalType === 'frequency' || form.goalType === 'volume'
  const nameLength = countCharacters(form.name.trim())

  return (
    <>
      <div className={styles.bar}>
        <Link to="/goals" className={styles.close} aria-label="閉じる">
          ×
        </Link>
        <h1 className={styles.title}>{editing ? '目標を編集' : '目標を作る'}</h1>
        <button
          type="submit"
          form="goal-form"
          className="button-primary"
          disabled={saving || noBodyRecord}
        >
          保存する
        </button>
      </div>
      {failure && (
        <p role="alert" className={styles.failure}>
          {failure}
        </p>
      )}
      <form id="goal-form" className={styles.form} onSubmit={(e) => void submit(e)} noValidate>
        <Choices legend={editing ? '種類（編集では変えられません）' : '種類'}>
          {GOAL_TYPES.map((type) => (
            <Radio
              key={type.value}
              name="goalType"
              checked={form.goalType === type.value}
              disabled={editing}
              onChange={() =>
                change({
                  goalType: type.value,
                  target: type.value === 'frequency' ? '4' : '',
                  exerciseId: null,
                  exerciseName: null,
                  filter: 'none',
                  deadline: '',
                })
              }
            >
              {type.label}
              {type.description && <span className={styles.note}>　{type.description}</span>}
            </Radio>
          ))}
        </Choices>

        {recurring && (
          <Choices legend="期間">
            <Radio
              name="period"
              checked={form.period === 'week'}
              onChange={() => change({ period: 'week' })}
            >
              毎週
            </Radio>
            <Radio
              name="period"
              checked={form.period === 'month'}
              onChange={() => change({ period: 'month' })}
            >
              毎月
            </Radio>
          </Choices>
        )}

        {form.goalType === 'volume' && (
          <>
            <Choices legend="何の合計か">
              <Radio
                name="metric"
                checked={form.metric === 'volume'}
                onChange={() => change({ metric: 'volume' })}
              >
                総挙上量
              </Radio>
              <Radio
                name="metric"
                checked={form.metric === 'duration'}
                onChange={() => change({ metric: 'duration' })}
              >
                運動時間
              </Radio>
              <Radio
                name="metric"
                checked={form.metric === 'distance'}
                onChange={() => change({ metric: 'distance' })}
              >
                距離
              </Radio>
            </Choices>
            <Choices legend="絞り込み">
              <Radio
                name="filter"
                checked={form.filter === 'none'}
                onChange={() => change({ filter: 'none' })}
              >
                なし
              </Radio>
              <Radio
                name="filter"
                checked={form.filter === 'exercise'}
                onChange={() => change({ filter: 'exercise' })}
              >
                種目1つ
              </Radio>
              <Radio
                name="filter"
                checked={form.filter === 'part'}
                onChange={() => change({ filter: 'part' })}
              >
                部位1つ
              </Radio>
            </Choices>
            {form.filter === 'exercise' && (
              <ExerciseChoice
                form={form}
                error={errors.exerciseId}
                onPick={() => setPicking(true)}
              />
            )}
            {form.filter === 'part' && (
              <BodyPartSelect value={form.bodyPart} onChange={(bodyPart) => change({ bodyPart })} />
            )}
          </>
        )}

        {form.goalType === 'weight' && (
          <>
            <ExerciseChoice form={form} error={errors.exerciseId} onPick={() => setPicking(true)} />
            {form.exerciseId !== null && (
              <PersonalBest exerciseId={form.exerciseId} units={units} />
            )}
          </>
        )}

        {noBodyRecord ? (
          <div className={styles.notice}>
            <p>先に体重を記録してください</p>
            <Link to="/body" className="button-secondary">
              体重を記録する
            </Link>
          </div>
        ) : (
          <>
            <FormField
              label={`目標（${unit}）`}
              inputMode="decimal"
              value={form.target}
              error={errors.targetValue}
              onChange={(e) => change({ target: e.target.value })}
            />
            {form.goalType === 'body_weight' && bodyStart !== null && (
              <p className={styles.note}>
                開始時の体重：{formatBodyWeight(bodyStart.weightKg, units.weightUnit)}（
                {Number(bodyStart.recordedOn.slice(5, 7))}/
                {Number(bodyStart.recordedOn.slice(8, 10))} の記録）
              </p>
            )}
          </>
        )}

        {(form.goalType === 'weight' || form.goalType === 'body_weight') && (
          <FormField
            label="期限（任意）"
            type="date"
            min={addDays(today, 1)}
            value={form.deadline}
            error={errors.deadline}
            onChange={(e) => change({ deadline: e.target.value })}
          />
        )}

        <FormField
          label="名前"
          value={form.name}
          error={errors.name}
          onChange={(e) => setForm({ ...form, name: e.target.value, nameEdited: true })}
        />
        <p className={styles.count}>{nameLength} / 30</p>

        {form.goalType === 'body_weight' ? (
          <p className={styles.note}>🔒 体重の目標は自分だけが見られます</p>
        ) : (
          <Choices legend="公開範囲">
            {VISIBILITIES.map((v) => (
              <Radio
                key={v.value}
                name="visibility"
                checked={form.visibility === v.value}
                onChange={() => change({ visibility: v.value })}
              >
                <span aria-hidden="true">{v.icon} </span>
                {v.label}
              </Radio>
            ))}
            {form.goalType === 'volume' && form.visibility !== 'private' && (
              <p className={styles.note}>達成率から合計がおおよそ分かります</p>
            )}
          </Choices>
        )}
      </form>
      {picking && (
        <ExercisePicker
          recordType={form.goalType === 'weight' ? 'weight_reps' : undefined}
          onSelect={(exercise) => {
            change({ exerciseId: exercise.id, exerciseName: exercise.name })
            setPicking(false)
          }}
          onClose={() => setPicking(false)}
        />
      )}
    </>
  )
}

function Choices({ legend, children }: { legend: string; children: ReactNode }) {
  return (
    <fieldset className={styles.choices}>
      <legend className={styles.legend}>{legend}</legend>
      {children}
    </fieldset>
  )
}

function Radio({
  name,
  checked,
  disabled = false,
  onChange,
  children,
}: {
  name: string
  checked: boolean
  disabled?: boolean
  onChange: () => void
  children: ReactNode
}) {
  return (
    <label className={styles.radio}>
      <input type="radio" name={name} checked={checked} disabled={disabled} onChange={onChange} />
      {children}
    </label>
  )
}

/** 種目のボタン（押すと種目の選択を開く）と、選んでいないときの誤り */
function ExerciseChoice({
  form,
  error,
  onPick,
}: {
  form: GoalForm
  error?: string
  onPick: () => void
}) {
  const errorId = useId()
  return (
    <div className={styles.field}>
      <span className={styles.legend}>
        {form.goalType === 'weight' ? '種目（重量 × 回数の種目）' : '種目'}
      </span>
      <button
        type="button"
        className="button-secondary"
        aria-describedby={error ? errorId : undefined}
        onClick={onPick}
      >
        {form.exerciseName ?? '種目を選ぶ'}
      </button>
      {error && (
        <p id={errorId} className={styles.error}>
          {error}
        </p>
      )}
    </div>
  )
}

function BodyPartSelect({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  const id = useId()
  return (
    <div className={styles.field}>
      <label htmlFor={id} className={styles.legend}>
        部位
      </label>
      <select
        id={id}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className={styles.select}
      >
        {BODY_PARTS.map((part) => (
          <option key={part} value={part}>
            {bodyPartLabel(part)}
          </option>
        ))}
      </select>
    </div>
  )
}

/** 重量の目標の「今の自己ベスト：95kg」（種目ごとの推移の API の、全期間の自己ベスト） */
function PersonalBest({ exerciseId, units }: { exerciseId: number; units: Units }) {
  const query = useQuery({
    queryKey: ['stats', 'trend', exerciseId, '3m'],
    queryFn: () => fetchExerciseTrend(exerciseId, '3m'),
  })
  if (!query.data) {
    return null
  }
  const best = query.data.personalBest
  return (
    <p className={styles.note}>
      今の自己ベスト：
      {best === null ? 'まだ記録がありません' : formatWeight(best.weightKg, units.weightUnit)}
    </p>
  )
}

/** 目標値の単位（日・kg・lb・分・km・mi） */
function targetUnit(form: GoalForm, units: Units): string {
  switch (form.goalType) {
    case 'frequency':
      return '日'
    case 'weight':
    case 'body_weight':
      return units.weightUnit
    default:
      return form.metric === 'volume'
        ? units.weightUnit
        : form.metric === 'duration'
          ? '分'
          : units.distanceUnit
  }
}
