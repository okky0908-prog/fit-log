import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { fetchThisWeek } from '../lib/api/client'
import { GoalBar } from './GoalBar'
import styles from './ThisWeekLink.module.css'

/**
 * S-10 ホームの「今週のひとこと」（docs/screens.md S-10、A-97）。自分の今週のトレーニング日数と、毎週の頻度の目標があれば
 * その達成率のバーを出す。押すと記録（ダッシュボード。S-20）へ。読み込めないときは出さない（タイムラインはそのまま使える）
 */
export function ThisWeekLink() {
  const query = useQuery({ queryKey: ['stats', 'this-week'], queryFn: fetchThisWeek })
  if (!query.data) {
    return null
  }
  const { trainingDays, frequencyGoal } = query.data
  return (
    <Link to="/records" className={styles.link}>
      <span className={styles.days}>
        今週 {trainingDays}日{frequencyGoal && ` / 目標 ${frequencyGoal.targetValue}日`}
      </span>
      {frequencyGoal && (
        <>
          <GoalBar name={frequencyGoal.name} rate={frequencyGoal.rate} />
          <strong>{frequencyGoal.rate}%</strong>
        </>
      )}
      <span className={styles.more}>記録を見る ›</span>
    </Link>
  )
}
