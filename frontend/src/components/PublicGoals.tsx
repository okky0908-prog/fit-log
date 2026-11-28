import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { cheerGoal, errorMessage, fetchPublicGoals, uncheerGoal } from '../lib/api/client'
import type { CheerState, PublicGoal } from '../lib/api/types'
import { goalTerm } from '../lib/goal/goal'
import { useToast } from '../lib/toast'
import styles from './PublicGoals.module.css'

/** はじめに出す件数。残りは「すべて見る」で出す */
const SHOWN_AT_FIRST = 3

interface Props {
  username: string
  /** 自分のプロフィールか（応援のボタンの代わりに数だけを出す） */
  me: boolean
}

/**
 * S-40 プロフィールの「公開している目標」（docs/screens.md S-40、F-106・F-107）。見てよい目標を最大3件と「すべて見る」。
 * 目標ごとに期間か期限・達成日・達成率のバーと「📣 応援する」ボタン（押すと応援、もう一度で取り消し）。
 * 0件・読み込めないときは区画を出さない（記録の一覧はそのまま使える）
 */
export function PublicGoals({ username, me }: Props) {
  const titleId = useId()
  const [showAll, setShowAll] = useState(false)
  const query = useQuery({
    queryKey: publicGoalsKey(username),
    queryFn: () => fetchPublicGoals(username),
  })
  const goals = query.data ?? []
  if (goals.length === 0) {
    return null
  }
  const shown = showAll ? goals : goals.slice(0, SHOWN_AT_FIRST)
  return (
    <section aria-labelledby={titleId} className={styles.section}>
      <h2 id={titleId} className={styles.title}>
        公開している目標
      </h2>
      <ul className={styles.list}>
        {shown.map((goal) => (
          <li key={goal.id} className={styles.item}>
            <GoalRow goal={goal} username={username} me={me} />
          </li>
        ))}
      </ul>
      {!showAll && goals.length > SHOWN_AT_FIRST && (
        <button type="button" className={styles.more} onClick={() => setShowAll(true)}>
          すべて見る（{goals.length}件）
        </button>
      )}
    </section>
  )
}

function publicGoalsKey(username: string) {
  return ['users', username, 'goals'] as const
}

function GoalRow({ goal, username, me }: { goal: PublicGoal; username: string; me: boolean }) {
  return (
    <>
      <div className={styles.head}>
        <span className={styles.name}>{goal.name}</span>
        <span className={styles.sub}>{goalTerm(goal)}</span>
        {goal.achievedOn !== null && (
          <span className={styles.achieved}>達成 {goal.achievedOn.replaceAll('-', '/')}</span>
        )}
      </div>
      <div className={styles.progress}>
        <progress
          aria-label={`${goal.name}の達成率`}
          max={100}
          value={goal.rate}
          className={styles.bar}
        />
        <strong>{goal.rate}%</strong>
        {me ? (
          goal.cheerCount > 0 && <span className={styles.sub}>📣 応援 {goal.cheerCount}</span>
        ) : (
          <CheerButton goal={goal} username={username} />
        )}
      </div>
    </>
  )
}

/**
 * 📣 応援するボタン（F-107）。押した瞬間に表示を変え、送り終えたら返ってきた値に合わせる。
 * 失敗したら押す前に戻してお知らせで理由を出す。応援しているときは読み上げで「押されている」と伝える（aria-pressed）。送信中は押せない
 */
function CheerButton({ goal, username }: { goal: PublicGoal; username: string }) {
  const queryClient = useQueryClient()
  const toast = useToast()
  const key = publicGoalsKey(username)
  const apply = (state: CheerState) =>
    queryClient.setQueryData<PublicGoal[]>(key, (goals) =>
      goals?.map((g) => (g.id === goal.id ? { ...g, ...state } : g)),
    )
  const mutation = useMutation({
    mutationFn: (current: CheerState) =>
      current.cheeredByMe ? uncheerGoal(goal.id) : cheerGoal(goal.id),
    onMutate: async (current: CheerState) => {
      await queryClient.cancelQueries({ queryKey: key })
      const snapshot = queryClient.getQueryData<PublicGoal[]>(key)
      apply({
        cheeredByMe: !current.cheeredByMe,
        cheerCount: Math.max(current.cheerCount + (current.cheeredByMe ? -1 : 1), 0),
      })
      return { snapshot }
    },
    onSuccess: (state) => apply(state),
    onError: (err, _current, context) => {
      queryClient.setQueryData(key, context?.snapshot)
      toast(errorMessage(err))
    },
  })
  return (
    <button
      type="button"
      aria-pressed={goal.cheeredByMe}
      className={goal.cheeredByMe ? styles.cheered : styles.cheer}
      disabled={mutation.isPending}
      onClick={() =>
        mutation.mutate({ cheerCount: goal.cheerCount, cheeredByMe: goal.cheeredByMe })
      }
    >
      <span aria-hidden="true">📣</span> 応援する
      {goal.cheerCount > 0 && <span> {goal.cheerCount}</span>}
    </button>
  )
}
