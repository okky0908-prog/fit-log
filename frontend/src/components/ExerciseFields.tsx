import { useState } from 'react'
import {
  type Control,
  type FieldErrors,
  useFieldArray,
  useFormState,
  type UseFormRegister,
} from 'react-hook-form'
import { bodyPartLabel, type Units } from '../lib/format/workout'
import {
  EMPTY_SET,
  type ExerciseForm,
  type SetForm,
  type WorkoutForm,
} from '../lib/validation/workout'
import styles from './ExerciseFields.module.css'
import { arrayError } from '../lib/validation/arrayError'
import { FieldError } from './FieldError'

interface Props {
  index: number
  exercise: ExerciseForm
  count: number
  control: Control<WorkoutForm>
  register: UseFormRegister<WorkoutForm>
  errors: FieldErrors<WorkoutForm>
  units: Units
  getSets: () => SetForm[]
  onMove: (to: number) => void
  onRemove: () => void
  onChangeExercise: () => void
}

/** セットの列の見出し（記録方式で変わる） */
function columnLabels(recordType: ExerciseForm['recordType'], units: Units): string[] {
  if (recordType === 'weight_reps') return [`重量（${units.weightUnit}）`, '回数']
  if (recordType === 'reps') return ['回数']
  return ['時間', `距離（${units.distanceUnit}・任意）`]
}

/**
 * 記録の作成・編集（docs/screens.md S-13）の、種目1つとそのセットの入力（記録方式に合わせて欄を出す）。
 * 入力の値は、画面のフォーム（React Hook Form）の `exercises.${index}` に入る
 */
export function ExerciseFields({
  index,
  exercise,
  count,
  control,
  register,
  errors,
  units,
  getSets,
  onMove,
  onRemove,
  onChangeExercise,
}: Props) {
  // メニューを開いているセット（「上へ」「下へ」）
  const [setMenu, setSetMenu] = useState<number | null>(null)
  const sets = useFieldArray({ control, name: `exercises.${index}.sets` })
  // 種目・セットを足すと、React Hook Form は一覧全体を確かめ直し、まだ触っていない欄にもエラーを入れる。
  // 触った欄・投稿しようとしたあと・サーバーのエラーだけを出す
  const { touchedFields, isSubmitted } = useFormState({ control })
  const touchedSets = touchedFields.exercises?.[index]?.sets
  const title = `${exercise.name}（${bodyPartLabel(exercise.bodyPart)}）`
  const setErrors = errors.exercises?.[index]?.sets

  /** 直前のセットと同じ値で足す（同じ重さで何セットもするため）。セットがなければ空で足す */
  function addSet() {
    const current = getSets()
    sets.append({ ...(current.at(-1) ?? EMPTY_SET) })
  }

  function field(j: number, name: keyof SetForm, label: string, wide = false) {
    const path = `exercises.${index}.sets.${j}.${name}` as const
    const fieldError = setErrors?.[j]?.[name]
    const visible =
      isSubmitted || fieldError?.type === 'server' || touchedSets?.[j]?.[name] === true
    const error = visible ? fieldError?.message : undefined
    const errorId = `exercise-${index}-set-${j}-${name}-error`
    return (
      <div className={wide ? styles.cellWide : styles.cell}>
        <input
          aria-label={`${j + 1}セット目の${label}`}
          inputMode={name === 'duration' ? 'text' : 'decimal'}
          placeholder={name === 'duration' ? '0:30:00' : undefined}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          {...register(path)}
        />
        <FieldError id={errorId} message={error} />
      </div>
    )
  }

  return (
    <section className={styles.exercise} aria-label={title}>
      <div className={styles.exerciseHead}>
        <h2 className={styles.exerciseName}>■ {title}</h2>
        <div className={styles.tools}>
          <button
            type="button"
            aria-label="種目を変える"
            title="種目を変える"
            onClick={onChangeExercise}
          >
            ⇄
          </button>
          <button
            type="button"
            aria-label="上へ"
            disabled={index === 0}
            onClick={() => onMove(index - 1)}
          >
            ↑
          </button>
          <button
            type="button"
            aria-label="下へ"
            disabled={index === count - 1}
            onClick={() => onMove(index + 1)}
          >
            ↓
          </button>
          <button type="button" aria-label="種目を削除" onClick={onRemove}>
            ×
          </button>
        </div>
      </div>
      {sets.fields.length > 0 && (
        // 列の見出し（入力の欄には「1セット目の重量（kg）」などの名前があるので、読み上げでは読まない）
        <div className={styles.columns} aria-hidden="true">
          <span className={styles.setNumber}>#</span>
          {columnLabels(exercise.recordType, units).map((label) => (
            <span
              key={label}
              className={exercise.recordType === 'reps' ? styles.cellWide : styles.cell}
            >
              {label}
            </span>
          ))}
          <span className={styles.removeSpace} />
        </div>
      )}
      <ol className={styles.sets}>
        {sets.fields.map((set, j) => (
          <li key={set.id} className={styles.set}>
            <span className={styles.setNumber}>{j + 1}</span>
            {exercise.recordType === 'weight_reps' && (
              <>
                {field(j, 'weight', `重量（${units.weightUnit}）`)}
                {field(j, 'reps', '回数')}
              </>
            )}
            {exercise.recordType === 'reps' && field(j, 'reps', '回数', true)}
            {exercise.recordType === 'time_distance' && (
              <>
                {field(j, 'duration', '時間')}
                {field(j, 'distance', `距離（${units.distanceUnit}）`)}
              </>
            )}
            <div className={styles.setMenu}>
              <button
                type="button"
                className={styles.removeSet}
                aria-label={`${j + 1}セット目のメニュー`}
                aria-haspopup="menu"
                aria-expanded={setMenu === j}
                onClick={() => setSetMenu(setMenu === j ? null : j)}
              >
                ⋮
              </button>
              {setMenu === j && (
                <ul role="menu" className={styles.setMenuList}>
                  {[
                    { label: '上へ', to: j - 1 },
                    { label: '下へ', to: j + 1 },
                  ].map((item) => (
                    <li key={item.label} role="none">
                      <button
                        type="button"
                        role="menuitem"
                        disabled={item.to < 0 || item.to >= sets.fields.length}
                        onClick={() => {
                          sets.move(j, item.to)
                          setSetMenu(null)
                        }}
                      >
                        {item.label}
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
            <button
              type="button"
              className={styles.removeSet}
              aria-label={`${j + 1}セット目を削除`}
              onClick={() => sets.remove(j)}
            >
              ×
            </button>
          </li>
        ))}
      </ol>
      <FieldError message={arrayError(setErrors)} />
      <button type="button" className={styles.addSet} onClick={addSet}>
        ＋ セットを追加
      </button>
    </section>
  )
}
