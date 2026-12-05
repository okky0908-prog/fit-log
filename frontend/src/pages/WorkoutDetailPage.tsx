import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { BackButton } from '../components/BackButton'
import { CommentCount } from '../components/CommentCount'
import { CommentSection } from '../components/CommentSection'
import { EmojiIcon } from '../components/EmojiIcon'
import { LikeButton } from '../components/LikeButton'
import { WorkoutHeader } from '../components/WorkoutHeader'
import { WorkoutImages } from '../components/WorkoutImages'
import { ApiError, errorMessage, fetchWorkout, fetchWorkoutCalories } from '../lib/api/client'
import type { Workout, WorkoutExercise } from '../lib/api/types'
import { useAuth } from '../lib/auth/authContext'
import { bodyPartLabel, formatSet, type Units } from '../lib/format/workout'
import styles from './WorkoutDetailPage.module.css'
import { BodyText } from '../components/BodyText'

/**
 * S-12 投稿詳細（docs/screens.md）。本人の記録のときだけ、消費カロリーの目安（F-86）を出す
 */
export function WorkoutDetailPage() {
  const { workoutId } = useParams()
  const id = /^\d+$/.test(workoutId ?? '') ? Number(workoutId) : null
  const query = useQuery({
    queryKey: ['workout', id],
    queryFn: () => fetchWorkout(id as number),
    enabled: id !== null,
  })

  return (
    <>
      <BackButton fallback="/">記録</BackButton>
      {/* 見出しで画面の中を移動する読み上げのために、どの画面かを伝える（見た目には、投稿者と実施日の行が見出しの役をしている） */}
      <h1 className="visually-hidden">記録の詳細</h1>
      {id === null || isNotFound(query.error) ? (
        <p className={styles.message}>この記録は見つかりません</p>
      ) : query.error ? (
        <div className={styles.message}>
          <p>{errorMessage(query.error)}</p>
          <button type="button" className="button-secondary" onClick={() => void query.refetch()}>
            もう一度読み込む
          </button>
        </div>
      ) : query.data ? (
        <WorkoutView workout={query.data} />
      ) : (
        <p className={styles.message}>読み込み中…</p>
      )}
    </>
  )
}

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.code === 'WORKOUT_NOT_FOUND'
}

function WorkoutView({ workout }: { workout: Workout }) {
  const { user } = useAuth()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const units: Units = {
    weightUnit: user?.weightUnit ?? 'kg',
    distanceUnit: user?.distanceUnit ?? 'km',
  }
  // 「◯分前に投稿」の基準。描き直すたびに変わらないよう、開いたときの時刻を持つ
  const [now] = useState(() => new Date())
  // 💬 を押したときと、投稿カードの 💬 から来たときに、コメントの入力欄にカーソルを合わせる
  const inputRef = useRef<HTMLTextAreaElement>(null)
  const location = useLocation()
  const focusComment = (location.state as { focusComment?: boolean } | null)?.focusComment === true
  useEffect(() => {
    if (focusComment) inputRef.current?.focus()
  }, [focusComment])

  return (
    <>
      <article className={styles.card}>
        <WorkoutHeader
          workout={workout}
          now={now}
          onDeleted={() => {
            queryClient.removeQueries({ queryKey: ['workout', workout.id] })
            void navigate('/')
          }}
        />

        {workout.body && <BodyText body={workout.body} className={styles.body} />}
        {workout.durationMin !== null && (
          <p className={styles.duration}>トレーニング時間 {workout.durationMin}分</p>
        )}

        {workout.exercises.map((exercise, index) => (
          <ExerciseView key={index} exercise={exercise} units={units} />
        ))}

        {workout.images.length > 0 && <WorkoutImages urls={workout.images.map((i) => i.url)} />}

        {workout.mine && (
          <WorkoutCaloriesView workoutId={workout.id} hasDuration={workout.durationMin !== null} />
        )}

        <p className={styles.counts}>
          <CommentCount
            count={workout.commentCount}
            onFocusInput={() => inputRef.current?.focus()}
          />
          <LikeButton
            workoutId={workout.id}
            likeCount={workout.likeCount}
            likedByMe={workout.likedByMe}
          />
        </p>
      </article>
      <CommentSection workoutId={workout.id} visibility={workout.visibility} inputRef={inputRef} />
    </>
  )
}

function ExerciseView({ exercise, units }: { exercise: WorkoutExercise; units: Units }) {
  const title = `${exercise.name}（${bodyPartLabel(exercise.bodyPart)}）`
  return (
    <section className={styles.exercise} aria-label={title}>
      <h2 className={styles.exerciseName}>
        <span>■ {title}</span>
        {exercise.personalBest && <span className={styles.best}>🏆自己ベスト更新</span>}
      </h2>
      <ol className={styles.sets}>
        {exercise.sets.map((set, index) => (
          <li key={index} className={styles.set}>
            <span className={styles.setNumber}>{index + 1}</span>
            {formatSet(set, exercise.recordType, exercise.isRunning, units).map((part) => (
              <span key={part}>{part}</span>
            ))}
            {set.personalBest && <EmojiIcon emoji="🏆" label="自己ベスト" />}
          </li>
        ))}
      </ol>
    </section>
  )
}

/**
 * 消費カロリーの目安（F-86・A-24）。本人の記録のときだけ出す（他人の記録では問い合わせもしない）。
 * 体重の記録がなければ、記録するよう案内する。筋トレの部分を計算しなかったら（トレーニング時間がない・筋トレの種目がない）、有酸素の分だけと書き添える
 */
function WorkoutCaloriesView({
  workoutId,
  hasDuration,
}: {
  workoutId: number
  hasDuration: boolean
}) {
  const query = useQuery({
    queryKey: ['workout', workoutId, 'calories'],
    queryFn: () => fetchWorkoutCalories(workoutId),
  })
  if (query.isPending) {
    // 読み込み中も同じ高さを取る（出たときに、下のナイストレーニング・コメント欄がずれないように）
    return <div className={styles.calories} aria-hidden="true" />
  }
  if (query.isError) {
    return (
      <p className={styles.calories}>
        消費カロリーの目安を読み込めませんでした：{errorMessage(query.error)}
      </p>
    )
  }
  const calories = query.data
  if (calories.status === 'no_body_record') {
    return (
      <p className={styles.calories}>
        体重を記録すると消費カロリーの目安が表示されます <Link to="/body">体重を記録する</Link>
      </p>
    )
  }
  return (
    <div className={styles.calories}>
      <p className={styles.caloriesValue}>
        {`🔥 消費カロリーの目安 約 ${(calories.totalKcal ?? 0).toLocaleString('ja-JP')}kcal`}
      </p>
      {!calories.strengthIncluded && (
        <p className={styles.caloriesNote}>
          {hasDuration
            ? '有酸素の分だけの目安です'
            : '有酸素の分だけの目安です。トレーニング時間を入れると筋トレの分も計算します'}
        </p>
      )}
    </div>
  )
}
