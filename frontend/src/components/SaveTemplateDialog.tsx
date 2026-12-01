import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState } from 'react'
import { createTemplate, errorMessage, fetchWorkout } from '../lib/api/client'
import { useAuth } from '../lib/auth/authContext'
import type { Units } from '../lib/format/workout'
import { useToast } from '../lib/toast'
import { formFromWorkout, templateNameProblem, toTemplateInput } from '../lib/validation/workout'
import dialogStyles from './ConfirmDialog.module.css'
import styles from './SaveTemplateDialog.module.css'

/** 名前の初期値の長さの上限（テンプレートの名前は30文字まで） */
const NAME_MAX_LENGTH = 30

interface Props {
  workoutId: number
  onClose: () => void
}

/**
 * 自分の記録の `…` の「テンプレートとして保存」（docs/screens.md S-12、F-17）。名前を入れて、その記録の種目とセットを保存する
 * （記録は A-21 で取った種目とセットを A-42 で送る。専用の API は作らない）。名前の初期値は、種目の名前を「・」でつないだもの。
 * 保存できなければ（20件あるなど）、理由をお知らせで出してダイアログは開いたまま
 */
export function SaveTemplateDialog({ workoutId, onClose }: Props) {
  const titleId = useId()
  const nameId = useId()
  const errorId = useId()
  const inputRef = useRef<HTMLInputElement>(null)
  const { user } = useAuth()
  const units: Units = {
    weightUnit: user?.weightUnit ?? 'kg',
    distanceUnit: user?.distanceUnit ?? 'km',
  }
  const toast = useToast()
  const queryClient = useQueryClient()
  // 詳細の画面では読み込み済み。カードから開いたときは、ここで取る
  const workout = useQuery({
    queryKey: ['workout', workoutId],
    queryFn: () => fetchWorkout(workoutId),
  })
  const [name, setName] = useState<string | null>(null)
  const value =
    name ??
    [...(workout.data?.exercises.map((exercise) => exercise.name).join('・') ?? '')]
      .slice(0, NAME_MAX_LENGTH)
      .join('')
  const problem = templateNameProblem(value)

  const save = useMutation({
    mutationFn: () => {
      const form = formFromWorkout(workout.data!, units)
      return createTemplate(toTemplateInput({ name: value, exercises: form.exercises }, units))
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['templates', 'list'] })
      toast('テンプレートを保存しました')
      onClose()
    },
    onError: (err) => toast(errorMessage(err)),
  })

  useEffect(() => {
    inputRef.current?.focus()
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
          テンプレートとして保存
        </h2>
        {workout.error ? (
          <p className={dialogStyles.description}>{errorMessage(workout.error)}</p>
        ) : (
          <form
            onSubmit={(event) => {
              event.preventDefault()
              if (problem === null && workout.data) save.mutate()
            }}
          >
            <label htmlFor={nameId} className={styles.label}>
              名前
            </label>
            <input
              ref={inputRef}
              id={nameId}
              className={styles.input}
              value={value}
              aria-invalid={problem !== null && value !== '' ? true : undefined}
              aria-describedby={problem !== null && value !== '' ? errorId : undefined}
              onChange={(event) => setName(event.target.value)}
            />
            {problem !== null && value !== '' && (
              <p id={errorId} className={styles.error}>
                {problem}
              </p>
            )}
            <div className={dialogStyles.actions}>
              <button type="button" className="button-secondary" onClick={onClose}>
                キャンセル
              </button>
              <button
                type="submit"
                className="button-primary"
                disabled={problem !== null || !workout.data || save.isPending}
              >
                保存する
              </button>
            </div>
          </form>
        )}
      </dialog>
    </div>
  )
}
