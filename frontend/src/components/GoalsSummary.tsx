import { useQuery } from '@tanstack/react-query'
import { useId } from 'react'
import { Link } from 'react-router'
import type { Units } from '../lib/format/workout'
import { progressText } from '../lib/goal/goal'
import { GoalBar } from './GoalBar'
import { activeGoalsQuery } from '../lib/queries'
import styles from './GoalsSummary.module.css'

/** 出す件数 */
const MAX_SHOWN = 3

/**
 * S-20 記録（ダッシュボード）の目標の欄（docs/screens.md S-20）。達成済み以外の目標を最大3件（目標一覧と同じ、期限・期間が近い順）。
 * 押すと目標一覧（S-23）へ。目標一覧と同じデータ（A-110 の進行中）を使う。読み込めないときは出さない
 */
export function GoalsSummary({ units }: { units: Units }) {
  const titleId = useId()
  // 記録の画面は、これがそろうまで目標の欄とカレンダーを出さない（lib/queries.ts）
  const query = useQuery(activeGoalsQuery)
  if (!query.data) {
    return null
  }
  const goals = query.data.slice(0, MAX_SHOWN)
  return (
    <section aria-labelledby={titleId} className={styles.card}>
      <div className={styles.head}>
        <h2 id={titleId} className={styles.title}>
          目標
        </h2>
        {goals.length > 0 && (
          <Link to="/goals" className={styles.all}>
            すべて見る ›
          </Link>
        )}
      </div>
      {goals.length === 0 ? (
        <div className={styles.empty}>
          <p>目標を立てると、ここに達成率が表示されます</p>
          <Link to="/goals/new" className="button-secondary">
            ＋ 目標を作る
          </Link>
        </div>
      ) : (
        <ul className={styles.list}>
          {goals.map((goal) => (
            <li key={goal.id}>
              <Link to="/goals" className={styles.row}>
                <span className={styles.name}>{goal.name}</span>
                <GoalBar name={goal.name} rate={goal.progress.rate} />
                <span className={styles.value}>{progressText(goal, units)}</span>
                <strong className={styles.rate}>{goal.progress.rate}%</strong>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
