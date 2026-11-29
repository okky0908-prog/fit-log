import { useInfiniteQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { BackButton } from '../components/BackButton'
import { FollowRequestActions } from '../components/FollowRequestActions'
import { LoadMore } from '../components/LoadMore'
import { UserListRow } from '../components/UserListRow'
import { errorMessage, fetchFollowRequests } from '../lib/api/client'
import { useAuth } from '../lib/auth/authContext'
import styles from './FollowListPage.module.css'

/**
 * S-43 フォローのリクエスト一覧（/follow-requests。docs/screens.md、F-54〜F-56）。自分へのリクエストを新しい順に20件ずつ出す。
 * 行の「承認」で相手がフォロワーになり、「拒否」は確認のあとに消す。どちらも終わったら行を消す（元に戻す操作は用意しない）。
 * 鍵アカウントでなければ、リクエストは届かないので、設定へ案内する
 */
export function FollowRequestsPage() {
  const { user } = useAuth()
  const query = useInfiniteQuery({
    queryKey: ['follow-requests'],
    queryFn: ({ pageParam }) => fetchFollowRequests(pageParam ?? undefined),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.nextCursor,
  })
  // 承認・拒否した人（取り直しを待たずに、すぐ行を消す）
  const [done, setDone] = useState<ReadonlySet<string>>(new Set())
  const items = (query.data?.pages.flatMap((page) => page.items) ?? []).filter(
    (item) => !done.has(item.username),
  )

  return (
    <>
      <BackButton fallback="/">フォローのリクエスト</BackButton>
      <h1 className="visually-hidden">フォローのリクエスト</h1>
      {user && !user.isPrivate && items.length === 0 ? (
        <div className={styles.message}>
          <p>鍵アカウントにすると、フォローを承認制にできます</p>
          <Link to="/settings" className="button-secondary">
            設定へ
          </Link>
        </div>
      ) : query.error ? (
        <div className={styles.message}>
          <p>{errorMessage(query.error)}</p>
          <button type="button" className="button-secondary" onClick={() => void query.refetch()}>
            もう一度読み込む
          </button>
        </div>
      ) : !query.data ? (
        <p className={styles.message}>読み込み中…</p>
      ) : items.length === 0 ? (
        <p className={styles.message}>フォローのリクエストはありません</p>
      ) : (
        <>
          <ul className={styles.list}>
            {items.map((item) => (
              <UserListRow
                key={item.username}
                user={item}
                actions={
                  <FollowRequestActions
                    username={item.username}
                    displayName={item.displayName}
                    onDone={() => setDone((prev) => new Set(prev).add(item.username))}
                  />
                }
              />
            ))}
          </ul>
          {query.hasNextPage && (
            <LoadMore
              loading={query.isFetchingNextPage}
              onLoad={() => void query.fetchNextPage()}
            />
          )}
        </>
      )}
    </>
  )
}
