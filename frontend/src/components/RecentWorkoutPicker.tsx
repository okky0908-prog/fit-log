import { useQuery } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState } from 'react'
import { errorMessage, fetchUserWorkouts } from '../lib/api/client'
import type { WorkoutCard } from '../lib/api/types'
import { formatPerformedOn } from '../lib/format/date'
import dialogStyles from './ConfirmDialog.module.css'
import styles from './TemplatePicker.module.css'

/** 選べる記録の数 */
const RECENT_COUNT = 10

interface Props {
  username: string
  onSelect: (workout: WorkoutCard) => void
  onClose: () => void
}

/**
 * 記録の作成の「⧉ 前回の記録」で開く、自分の直近の記録10件（docs/screens.md S-13、F-19）。実施日と種目の名前を出す。
 * 自分の記録一覧（A-81。実施日の新しい順）の1ページ目から取る。Esc・「閉じる」・外側のクリックで閉じる
 */
export function RecentWorkoutPicker({ username, onSelect, onClose }: Props) {
  const titleId = useId()
  const closeRef = useRef<HTMLButtonElement>(null)
  // プロフィールの記録一覧（無限スクロール）とは形が違うので、別のキーで持つ
  const query = useQuery({
    queryKey: ['recent-workouts', username],
    queryFn: async () => (await fetchUserWorkouts(username)).items.slice(0, RECENT_COUNT),
  })
  // 「◯日前」などの基準。開いたときの時刻
  const [now] = useState(() => new Date())

  useEffect(() => {
    closeRef.current?.focus()
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') onClose()
    }
    document.addEventListener('keydown', onKeyDown)
    return () => document.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  return (
    <div className={dialogStyles.backdrop}>
      <button
        type="button"
        className={dialogStyles.outside}
        aria-label="ダイアログを閉じる"
        tabIndex={-1}
        onClick={onClose}
      />
      <dialog open className={dialogStyles.dialog} aria-modal="true" aria-labelledby={titleId}>
        <h2 id={titleId} className={dialogStyles.title}>
          前回の記録
        </h2>
        {query.error ? (
          <p className={styles.message}>{errorMessage(query.error)}</p>
        ) : !query.data ? (
          <p className={styles.message}>読み込み中…</p>
        ) : query.data.length === 0 ? (
          <p className={styles.message}>まだ記録がありません</p>
        ) : (
          <ul className={styles.list}>
            {query.data.map((workout) => (
              <li key={workout.id}>
                <button type="button" className={styles.item} onClick={() => onSelect(workout)}>
                  <span className={styles.name}>{formatPerformedOn(workout.performedOn, now)}</span>
                  <span className={styles.exercises}>{exerciseNames(workout)}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
        <div className={dialogStyles.actions}>
          <button ref={closeRef} type="button" className="button-secondary" onClick={onClose}>
            閉じる
          </button>
        </div>
      </dialog>
    </div>
  )
}

/** 種目の名前（「スクワット・ランニング ほか 2 種目」） */
function exerciseNames(workout: WorkoutCard): string {
  const names = workout.exerciseSummaries.map((summary) => summary.name).join('・')
  return workout.otherExerciseCount > 0 ? `${names} ほか ${workout.otherExerciseCount} 種目` : names
}
