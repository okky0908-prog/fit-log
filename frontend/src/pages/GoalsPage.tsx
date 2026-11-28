import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router'
import { GoalCard } from '../components/GoalCard'
import { errorMessage, fetchGoals } from '../lib/api/client'
import type { Goal } from '../lib/api/types'
import { useAuth } from '../lib/auth/authContext'
import type { Units } from '../lib/format/workout'
import styles from './GoalsPage.module.css'

/** 達成済み以外の目標の上限（F-100） */
const MAX_ACTIVE_GOALS = 10

const TABS = [
  { tab: 'active', label: '進行中', path: '/goals' },
  { tab: 'achieved', label: '達成済み', path: '/goals?tab=achieved' },
] as const

/**
 * S-23 目標一覧（/goals）（docs/screens.md S-23、F-102・F-103・F-105）。進行中・達成済みのタブ（`?tab=achieved`）。
 * 進行中の目標が10件あれば「＋ 目標を作る」を押せなくする（達成済みのタブでも、進行中の数で決める）
 */
export function GoalsPage() {
  const { user } = useAuth()
  const units: Units = {
    weightUnit: user?.weightUnit ?? 'kg',
    distanceUnit: user?.distanceUnit ?? 'km',
  }
  const [searchParams] = useSearchParams()
  const tab = searchParams.get('tab') === 'achieved' ? 'achieved' : 'active'
  const queryClient = useQueryClient()
  const active = useQuery({ queryKey: ['goals', 'active'], queryFn: () => fetchGoals('active') })
  const achieved = useQuery({
    queryKey: ['goals', 'achieved'],
    queryFn: () => fetchGoals('achieved'),
    enabled: tab === 'achieved',
  })
  const query = tab === 'active' ? active : achieved
  const full = (active.data?.length ?? 0) >= MAX_ACTIVE_GOALS

  return (
    <>
      <div className={styles.head}>
        <h1 className={styles.title}>目標</h1>
        {full ? (
          <button type="button" className="button-primary" disabled>
            ＋ 目標を作る
          </button>
        ) : (
          <Link to="/goals/new" className="button-primary">
            ＋ 目標を作る
          </Link>
        )}
      </div>
      {full && <p className={styles.notice}>進行中の目標は10件までです</p>}
      <div role="tablist" className={styles.tabs}>
        {TABS.map((t) => (
          <Link
            key={t.tab}
            to={t.path}
            replace
            role="tab"
            aria-selected={t.tab === tab}
            className={styles.tab}
          >
            {t.label}
          </Link>
        ))}
      </div>
      <div role="tabpanel" aria-label={tab === 'active' ? '進行中' : '達成済み'}>
        {query.error ? (
          <div className={styles.message}>
            <p>{errorMessage(query.error)}</p>
            <button type="button" className="button-secondary" onClick={() => void query.refetch()}>
              もう一度読み込む
            </button>
          </div>
        ) : !query.data ? (
          <p className={styles.message}>読み込み中…</p>
        ) : query.data.length === 0 ? (
          <Empty tab={tab} />
        ) : (
          query.data.map((goal: Goal) => (
            <GoalCard
              key={goal.id}
              goal={goal}
              units={units}
              onDeleted={() => void queryClient.invalidateQueries({ queryKey: ['goals'] })}
            />
          ))
        )}
      </div>
    </>
  )
}

function Empty({ tab }: { tab: 'active' | 'achieved' }) {
  if (tab === 'achieved') {
    return <p className={styles.message}>達成した目標はまだありません</p>
  }
  return (
    <div className={styles.message}>
      <p>目標を立てて、続ける力にしましょう</p>
      <Link to="/goals/new" className="button-primary">
        ＋ 目標を作る
      </Link>
    </div>
  )
}
