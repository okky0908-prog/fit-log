import { useMutation, useQuery } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { useNavigate } from 'react-router'
import { deleteGoal, errorMessage, fetchGoalAchievements } from '../lib/api/client'
import type { Goal } from '../lib/api/types'
import type { Units } from '../lib/format/workout'
import { achievementText, goalTerm, historyText, periodLabel, progressText } from '../lib/goal/goal'
import { useToast } from '../lib/toast'
import { ConfirmDialog } from './ConfirmDialog'
import { VisibilityIcon } from './EmojiIcon'
import styles from './GoalCard.module.css'
import menuStyles from './WorkoutOwnerMenu.module.css'

interface Props {
  goal: Goal
  units: Units
  /** 削除したあと（お知らせは出し終えている） */
  onDeleted: () => void
}

/**
 * 目標1件（docs/screens.md S-23）。名前・期間か期限・期限切れと達成日の印・公開範囲・応援の数・達成率のバーと値、
 * くり返しの目標の「これまで」と達成の履歴、`…` のメニュー（編集・削除）
 */
export function GoalCard({ goal, units, onDeleted }: Props) {
  const nameId = useId()
  const period = periodLabel(goal)
  const history = historyText(goal)
  return (
    <article aria-labelledby={nameId} className={styles.card}>
      <div className={styles.head}>
        <h2 id={nameId} className={styles.name}>
          {goal.name}
        </h2>
        <span className={styles.sub}>{goalTerm(goal)}</span>
        {goal.expired && <span className={`${styles.tag} ${styles.warn}`}>期限切れ</span>}
        {goal.achievedOn !== null && (
          <span className={`${styles.tag} ${styles.ok}`}>
            達成 {goal.achievedOn.replaceAll('-', '/')}
          </span>
        )}
        <VisibilityIcon visibility={goal.visibility} />
        {goal.cheerCount > 0 && <span className={styles.sub}>📣 応援 {goal.cheerCount}</span>}
        <GoalMenu goal={goal} onDeleted={onDeleted} />
      </div>
      <div className={styles.progress}>
        {period !== null && <span className={styles.sub}>{period}</span>}
        <progress
          aria-label={`${goal.name}の達成率`}
          max={100}
          value={goal.progress.rate}
          className={styles.bar}
        />
        <span className={styles.value}>{progressText(goal, units)}</span>
        <strong>{goal.progress.rate}%</strong>
      </div>
      {history !== null && goal.period !== null && (
        <History goalId={goal.id} period={goal.period} text={history} />
      )}
    </article>
  )
}

/** くり返しの目標の「これまで：達成 N週 / M週」と、「履歴」で開く達成した期間の一覧（A-115。開いたときに読み込む） */
function History({
  goalId,
  period,
  text,
}: {
  goalId: number
  period: 'week' | 'month'
  text: string
}) {
  const [open, setOpen] = useState(false)
  const listId = useId()
  const query = useQuery({
    queryKey: ['goals', 'achievements', goalId],
    queryFn: () => fetchGoalAchievements(goalId),
    enabled: open,
  })
  return (
    <div className={styles.history}>
      <div className={styles.historyHead}>
        <span className={styles.sub}>{text}</span>
        <button
          type="button"
          className={styles.toggle}
          aria-expanded={open}
          aria-controls={listId}
          onClick={() => setOpen(!open)}
        >
          履歴
        </button>
      </div>
      {open && (
        <div id={listId}>
          {query.error ? (
            <p className={styles.sub}>{errorMessage(query.error)}</p>
          ) : !query.data ? (
            <p className={styles.sub}>読み込み中…</p>
          ) : query.data.achievements.length === 0 ? (
            <p className={styles.sub}>まだ達成した期間はありません</p>
          ) : (
            <ul className={styles.achievements}>
              {query.data.achievements.map((achievement) => (
                <li key={achievement.periodStart}>{achievementText(achievement, period)}</li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  )
}

/** 目標の `…` メニュー：編集（S-24）と、確認してからの削除（応援・達成の記録・通知も消える） */
function GoalMenu({ goal, onDeleted }: { goal: Goal; onDeleted: () => void }) {
  const [open, setOpen] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const navigate = useNavigate()
  const toast = useToast()
  const removal = useMutation({
    mutationFn: () => deleteGoal(goal.id),
    onSuccess: () => {
      setConfirming(false)
      toast('目標を削除しました')
      onDeleted()
    },
    onError: (err) => {
      setConfirming(false)
      toast(errorMessage(err))
    },
  })
  return (
    <div className={`${menuStyles.menu} ${styles.menu}`}>
      <button
        type="button"
        className={menuStyles.menuButton}
        aria-label={`${goal.name}のメニュー`}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
      >
        …
      </button>
      {open && (
        <ul role="menu" className={menuStyles.menuList}>
          <li role="none">
            <button
              type="button"
              role="menuitem"
              className={menuStyles.menuItemPlain}
              onClick={() => void navigate(`/goals/${goal.id}/edit`)}
            >
              編集
            </button>
          </li>
          <li role="none">
            <button
              type="button"
              role="menuitem"
              className={menuStyles.menuItem}
              onClick={() => {
                setOpen(false)
                setConfirming(true)
              }}
            >
              削除
            </button>
          </li>
        </ul>
      )}
      {confirming && (
        <ConfirmDialog
          title={`「${goal.name}」を削除しますか？`}
          description="応援も消えます。元に戻せません"
          confirmLabel="削除する"
          busy={removal.isPending}
          onConfirm={() => removal.mutate()}
          onCancel={() => setConfirming(false)}
        />
      )}
    </div>
  )
}
