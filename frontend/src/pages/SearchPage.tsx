import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ExercisePicker } from '../components/ExercisePicker'
import { LoadMore } from '../components/LoadMore'
import { UserListRow } from '../components/UserListRow'
import { WorkoutCard } from '../components/WorkoutCard'
import {
  errorMessage,
  fetchMyHashtags,
  searchUsers,
  searchWorkouts,
  type WorkoutSearch,
} from '../lib/api/client'
import { normalizeTag } from '../lib/search/hashtag'
import styles from './SearchPage.module.css'

type Kind = 'workouts' | 'users'

/** 入力が止まってから検索するまでの時間（F-25） */
const DEBOUNCE_MS = 300

/** キーワードの長さの上限（サーバーと同じ） */
const KEYWORD_MAX_LENGTH = 50

/**
 * S-11 投稿の検索（/search?q=&tag=&exercise=）と S-44 ユーザー検索（/search/users?q=）（docs/screens.md）。同じ画面のタブで切り替え、キーワードは残す。
 *
 * キーワードは入力が止まってから0.3秒後に検索する（Enter ならすぐ）。条件は URL に入れる（履歴は増やさない）。
 * 投稿の検索で `#` から始まる語を Enter で決めたら、ハッシュタグの条件（「#脚トレ ×」）に移す（入力の途中で移さないよう、待って検索するときは移さない）。
 * 先に送った検索の結果が後から届いても、条件ごとに分けて持つので、今の条件の結果だけを出す
 */
export function SearchPage({ kind }: { kind: Kind }) {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const [draft, setDraft] = useState(q)
  // URL のキーワードが外から変わったら（タブの切り替え・リンク）、入力欄も合わせる
  const committed = useRef(q)
  useEffect(() => {
    if (q !== committed.current) {
      committed.current = q
      setDraft(q)
    }
  }, [q])

  function update(change: (next: URLSearchParams) => void) {
    setParams(
      (prev) => {
        const next = new URLSearchParams(prev)
        change(next)
        return next
      },
      { replace: true },
    )
  }

  /** キーワードを決める。fromEnter なら、# から始まる語をハッシュタグの条件に移す */
  function commit(text: string, fromEnter: boolean) {
    const keyword = text.trim()
    const hashtag = /^[#＃](.+)$/u.exec(keyword)
    if (kind === 'workouts' && hashtag) {
      if (!fromEnter) return
      committed.current = ''
      setDraft('')
      update((next) => {
        next.delete('q')
        next.set('tag', hashtag[1].trim())
      })
      return
    }
    committed.current = keyword
    update((next) => {
      if (keyword === '') next.delete('q')
      else next.set('q', keyword)
    })
  }

  // 入力が止まってから検索する
  useEffect(() => {
    if (draft.trim() === committed.current) return
    const timer = setTimeout(() => commit(draft, false), DEBOUNCE_MS)
    return () => clearTimeout(timer)
    // commit は描くたびに作り直すが、入力が変わったときだけ待ち直す
    // oxlint-disable-next-line react-hooks/exhaustive-deps, react/exhaustive-effect-dependencies
  }, [draft])

  const keepQ = q === '' ? '' : `?${new URLSearchParams({ q })}`
  return (
    <>
      <h1 className="visually-hidden">検索</h1>
      <div role="tablist" className={styles.tabs}>
        <Link
          to={`/search${keepQ}`}
          replace
          role="tab"
          aria-selected={kind === 'workouts'}
          className={styles.tab}
        >
          投稿
        </Link>
        <Link
          to={`/search/users${keepQ}`}
          replace
          role="tab"
          aria-selected={kind === 'users'}
          className={styles.tab}
        >
          ユーザー
        </Link>
      </div>
      <div role="tabpanel" aria-label={kind === 'workouts' ? '投稿' : 'ユーザー'}>
        <search>
          <form
            className={styles.searchBox}
            onSubmit={(event) => {
              event.preventDefault()
              commit(draft, true)
            }}
          >
            <span aria-hidden="true" className={styles.searchIcon}>
              🔍
            </span>
            <input
              type="search"
              aria-label="キーワード"
              placeholder={
                kind === 'workouts' ? 'キーワード・#ハッシュタグ' : '@ユーザー名・表示名'
              }
              maxLength={KEYWORD_MAX_LENGTH}
              className={styles.input}
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
            />
            {draft !== '' && (
              <button
                type="button"
                className={styles.clear}
                aria-label="キーワードを消す"
                onClick={() => {
                  setDraft('')
                  commit('', false)
                }}
              >
                ×
              </button>
            )}
          </form>
        </search>
        {kind === 'workouts' ? (
          <WorkoutResults params={params} update={update} />
        ) : (
          <UserResults q={q} />
        )}
      </div>
    </>
  )
}

/** 投稿の検索の条件（種目・ハッシュタグ）と結果 */
function WorkoutResults({
  params,
  update,
}: {
  params: URLSearchParams
  update: (change: (next: URLSearchParams) => void) => void
}) {
  const q = params.get('q') ?? ''
  const tag = params.get('tag') ?? ''
  const exerciseParam = Number(params.get('exercise'))
  const exerciseId = Number.isInteger(exerciseParam) && exerciseParam > 0 ? exerciseParam : null
  const [picking, setPicking] = useState(false)
  // 選んだ種目の名前（URL には ID だけを入れる）
  const [pickedName, setPickedName] = useState<{ id: number; name: string } | null>(null)

  const condition: WorkoutSearch = {
    ...(q !== '' && { q }),
    ...(tag !== '' && { tag }),
    ...(exerciseId !== null && { exerciseId }),
  }
  const hasCondition = Object.keys(condition).length > 0
  const query = useInfiniteQuery({
    queryKey: ['search', 'workouts', condition],
    queryFn: ({ pageParam }) => searchWorkouts(condition, pageParam ?? undefined),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.nextCursor,
    enabled: hasCondition,
  })
  const items = query.data?.pages.flatMap((p) => p.items) ?? []
  // 「◯分前に投稿」の基準。描き直すたびに変わらないよう、開いたときの時刻を持つ
  const [now] = useState(() => new Date())

  const exerciseName =
    exerciseId === null
      ? null
      : pickedName?.id === exerciseId
        ? pickedName.name
        : (items
            .flatMap((item) => item.exerciseSummaries)
            .find((summary) => summary.exerciseId === exerciseId)?.name ?? '選んだ種目')

  return (
    <>
      <div className={styles.conditions}>
        <button type="button" className={styles.condition} onClick={() => setPicking(true)}>
          種目：{exerciseName ?? 'すべて'}
          <span aria-hidden="true"> ▾</span>
        </button>
        {exerciseId !== null && (
          <button
            type="button"
            className={styles.remove}
            aria-label="種目の条件を外す"
            onClick={() => update((next) => next.delete('exercise'))}
          >
            ×
          </button>
        )}
        {tag !== '' && (
          <span className={styles.tagChip}>
            #{tag}
            <button
              type="button"
              className={styles.remove}
              aria-label={`ハッシュタグ「#${tag}」の条件を外す`}
              onClick={() => update((next) => next.delete('tag'))}
            >
              ×
            </button>
          </span>
        )}
      </div>
      {picking && (
        <ExercisePicker
          onSelect={(exercise) => {
            setPickedName({ id: exercise.id, name: exercise.name })
            update((next) => next.set('exercise', String(exercise.id)))
            setPicking(false)
          }}
          onClose={() => setPicking(false)}
        />
      )}
      {!hasCondition ? (
        <NoCondition />
      ) : (
        <section aria-labelledby="search-results">
          <h2 id="search-results" className={tag !== '' ? styles.resultTitle : 'visually-hidden'}>
            {tag !== '' ? `「#${tag}」の投稿` : '検索結果'}
          </h2>
          {query.error ? (
            <div className={styles.message}>
              <p>{errorMessage(query.error)}</p>
              <button
                type="button"
                className="button-secondary"
                onClick={() => void query.refetch()}
              >
                もう一度読み込む
              </button>
            </div>
          ) : !query.data ? (
            <p className={styles.message}>読み込み中…</p>
          ) : items.length === 0 ? (
            <p className={styles.message}>条件に合う記録は見つかりませんでした</p>
          ) : (
            <>
              <ul className={styles.list}>
                {items.map((item) => (
                  <li key={item.id}>
                    <WorkoutCard workout={item} now={now} />
                  </li>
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
        </section>
      )}
    </>
  )
}

/** 条件が何もないとき：案内と、自分がよく使うハッシュタグ（押すとそのハッシュタグで探す） */
function NoCondition() {
  const hashtags = useQuery({ queryKey: ['hashtags', 'mine'], queryFn: fetchMyHashtags })
  return (
    <div className={styles.message}>
      <p>キーワード・ハッシュタグ・種目で記録を探せます</p>
      {hashtags.data && hashtags.data.length > 0 && (
        <ul className={styles.hashtags} aria-label="よく使うハッシュタグ">
          {hashtags.data.map((name) => (
            <li key={name}>
              <Link
                to={`/search?${new URLSearchParams({ tag: normalizeTag(name) })}`}
                replace
                className={styles.hashtag}
              >
                #{name}
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

/** ユーザー検索の結果。キーワードが空なら最近参加したユーザー */
function UserResults({ q }: { q: string }) {
  const query = useInfiniteQuery({
    queryKey: ['search', 'users', q],
    queryFn: ({ pageParam }) => searchUsers(q, pageParam ?? undefined),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.nextCursor,
  })
  const items = query.data?.pages.flatMap((p) => p.items) ?? []
  return (
    <section aria-labelledby="user-results">
      <h2 id="user-results" className={styles.resultTitle}>
        {q === '' ? '最近参加したユーザー' : `「${q}」の検索結果`}
      </h2>
      {query.error ? (
        <div className={styles.message}>
          <p>{errorMessage(query.error)}</p>
          <button type="button" className="button-secondary" onClick={() => void query.refetch()}>
            もう一度読み込む
          </button>
        </div>
      ) : !query.data ? (
        <p className={styles.message}>読み込み中…</p>
      ) : items.length === 0 ? (
        <p className={styles.message}>
          {q === '' ? 'まだユーザーがいません' : `「${q}」に一致するユーザーは見つかりませんでした`}
        </p>
      ) : (
        <>
          <ul className={styles.userList}>
            {items.map((item) => (
              <UserListRow key={item.username} user={item} />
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
    </section>
  )
}
