import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { Exercise, UserListItem, WorkoutCard } from '../lib/api/types'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-11 投稿の検索・S-44 ユーザー検索（docs/screens.md、F-25〜F-27・F-70・F-71）。
// 通信の関数が呼ばれたかは waitFor で待って確かめる（キーワードは入力が止まってから0.3秒後に検索する）

function card(id: number, body: string, exerciseName = 'ベンチプレス'): WorkoutCard {
  return {
    id,
    author: { username: 'sato', displayName: '佐藤花子', iconUrl: null, isPrivate: false },
    performedOn: '2026-11-14',
    createdAt: '2026-11-14T19:00:00+09:00',
    editedAt: null,
    body,
    visibility: 'public',
    exerciseSummaries: [
      {
        exerciseId: 1,
        name: exerciseName,
        recordType: 'weight_reps',
        personalBest: false,
        setCount: 1,
        uniform: true,
        weightKg: 60,
        reps: 10,
        totalReps: null,
        durationSec: null,
        distanceKm: null,
        paceSecPerKm: null,
      },
    ],
    otherExerciseCount: 0,
    images: [],
    likeCount: 0,
    likedByMe: false,
    commentCount: 0,
    mine: false,
  }
}

function page<T>(items: T[], nextCursor: string | null = null) {
  return { items, nextCursor, hasNext: nextCursor !== null }
}

function user(username: string, displayName: string): UserListItem {
  return {
    username,
    displayName,
    iconUrl: null,
    isPrivate: false,
    bio: null,
    followStatus: 'none',
    me: false,
  }
}

const BENCH: Exercise = {
  id: 1,
  name: 'ベンチプレス',
  bodyPart: 'chest',
  recordType: 'weight_reps',
  isRunning: false,
  custom: false,
}

beforeEach(() => {
  vi.mocked(api.searchWorkouts).mockReset()
  vi.mocked(api.searchWorkouts).mockResolvedValue(page([]))
  vi.mocked(api.fetchMyHashtags).mockReset()
  vi.mocked(api.fetchMyHashtags).mockResolvedValue([])
  vi.mocked(api.searchUsers).mockReset()
  vi.mocked(api.searchUsers).mockResolvedValue(page([]))
  vi.mocked(api.followUser).mockReset()
  vi.mocked(api.fetchRecentExercises).mockResolvedValue([BENCH])
  vi.mocked(api.searchExercises).mockResolvedValue([BENCH])
  startAs(ME)
})

describe('投稿の検索', () => {
  test('条件がなければ案内と、よく使うハッシュタグを出す。押すとそのハッシュタグで探す', async () => {
    vi.mocked(api.fetchMyHashtags).mockResolvedValue(['脚トレ', '朝トレ'])
    const { router } = renderApp('/search')

    expect(await screen.findByRole('heading', { level: 1, name: '検索' })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: '投稿' })).toHaveAttribute('aria-selected', 'true')
    expect(screen.getByText('キーワード・ハッシュタグ・種目で記録を探せます')).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('link', { name: '#脚トレ' }))

    expect(router.state.location.search).toBe(`?tag=${encodeURIComponent('脚トレ')}`)
    await waitFor(() =>
      expect(api.searchWorkouts).toHaveBeenCalledWith({ tag: '脚トレ' }, undefined),
    )
    expect(api.searchWorkouts).toHaveBeenCalledTimes(1)
  })

  test('キーワードは入力が止まってから検索し、URL に入れる。結果は投稿カード', async () => {
    vi.mocked(api.searchWorkouts).mockResolvedValue(page([card(1, '脚の日')]))
    const { router } = renderApp('/search')

    await userEvent.type(await screen.findByRole('searchbox', { name: 'キーワード' }), '脚')

    await waitFor(() => expect(router.state.location.search).toBe(`?q=${encodeURIComponent('脚')}`))
    // 通信は画面を描いたあとに始まるので、URL が変わった時点ではまだ呼ばれていないことがある
    await waitFor(() => expect(api.searchWorkouts).toHaveBeenCalledWith({ q: '脚' }, undefined))
    expect(await screen.findByRole('article', { name: '佐藤花子の記録' })).toHaveTextContent(
      '脚の日',
    )
    // 入力欄で51文字目を入れられない
    expect(screen.getByRole('searchbox', { name: 'キーワード' })).toHaveAttribute('maxlength', '50')
  })

  test('Enter ならすぐ検索する。× でキーワードを消す', async () => {
    const { router } = renderApp('/search')
    const input = await screen.findByRole('searchbox', { name: 'キーワード' })

    await userEvent.type(input, 'ベンチ{Enter}')
    expect(router.state.location.search).toBe(`?q=${encodeURIComponent('ベンチ')}`)

    await userEvent.click(screen.getByRole('button', { name: 'キーワードを消す' }))
    expect(input).toHaveValue('')
    await waitFor(() => expect(router.state.location.search).toBe(''))
  })

  test('# から始まる語は、ハッシュタグの条件に移す。× で外す', async () => {
    const { router } = renderApp('/search')
    const input = await screen.findByRole('searchbox', { name: 'キーワード' })

    await userEvent.type(input, '#脚トレ{Enter}')

    expect(router.state.location.search).toBe(`?tag=${encodeURIComponent('脚トレ')}`)
    expect(input).toHaveValue('')
    expect(await screen.findByRole('heading', { name: '「#脚トレ」の投稿' })).toBeInTheDocument()
    await userEvent.click(
      screen.getByRole('button', { name: 'ハッシュタグ「#脚トレ」の条件を外す' }),
    )
    expect(router.state.location.search).toBe('')
  })

  test('種目を選ぶと条件に入れ、外せる', async () => {
    const { router } = renderApp('/search?q=朝')

    await userEvent.click(await screen.findByRole('button', { name: '種目：すべて' }))
    await userEvent.click(
      within(screen.getByRole('dialog', { name: '種目を選ぶ' })).getByRole('button', {
        name: 'ベンチプレス',
      }),
    )

    expect(new URLSearchParams(router.state.location.search).get('exercise')).toBe('1')
    expect(screen.getByRole('button', { name: '種目：ベンチプレス' })).toBeInTheDocument()
    await waitFor(() =>
      expect(api.searchWorkouts).toHaveBeenLastCalledWith({ q: '朝', exerciseId: 1 }, undefined),
    )
    await userEvent.click(screen.getByRole('button', { name: '種目の条件を外す' }))
    expect(new URLSearchParams(router.state.location.search).get('exercise')).toBeNull()
  })

  test('URL から開いたときは、結果の投稿カードから種目の名前を出す', async () => {
    vi.mocked(api.searchWorkouts).mockResolvedValue(page([card(1, '胸の日')]))
    renderApp('/search?exercise=1')

    expect(await screen.findByRole('button', { name: '種目：ベンチプレス' })).toBeInTheDocument()
  })

  test('0件なら「条件に合う記録は見つかりませんでした」。続きがあれば読み込める', async () => {
    vi.mocked(api.searchWorkouts)
      .mockResolvedValueOnce(page([card(1, '1件目')], 'next'))
      .mockResolvedValueOnce(page([card(2, '2件目')]))
    renderApp('/search?q=脚')

    await userEvent.click(await screen.findByRole('button', { name: 'さらに表示' }))
    expect(await screen.findByText('2件目')).toBeInTheDocument()
    expect(api.searchWorkouts).toHaveBeenLastCalledWith({ q: '脚' }, 'next')

    vi.mocked(api.searchWorkouts).mockResolvedValue(page([]))
    await userEvent.clear(screen.getByRole('searchbox', { name: 'キーワード' }))
    await userEvent.type(screen.getByRole('searchbox', { name: 'キーワード' }), 'なし{Enter}')
    expect(await screen.findByText('条件に合う記録は見つかりませんでした')).toBeInTheDocument()
  })

  test('先に送った検索の結果が後から届いても、捨てて今の条件の結果を出す', async () => {
    let finishFirst: (value: ReturnType<typeof page<WorkoutCard>>) => void = () => {}
    vi.mocked(api.searchWorkouts).mockImplementation(({ q }) =>
      q === 'a'
        ? new Promise((resolve) => (finishFirst = resolve))
        : Promise.resolve(page([card(2, '新しい条件の結果')])),
    )
    const { router } = renderApp('/search')
    const input = await screen.findByRole('searchbox', { name: 'キーワード' })

    await userEvent.type(input, 'a{Enter}')
    await userEvent.type(input, 'b{Enter}')
    expect(router.state.location.search).toBe('?q=ab')
    expect(await screen.findByText('新しい条件の結果')).toBeInTheDocument()
    finishFirst(page([card(1, '古い条件の結果')]))

    await waitFor(() => expect(screen.queryByText('古い条件の結果')).not.toBeInTheDocument())
    expect(screen.getByText('新しい条件の結果')).toBeInTheDocument()
  })
})

describe('ユーザー検索', () => {
  test('タブを切り替えても、キーワードは残す', async () => {
    const { router } = renderApp('/search?q=yama')

    await userEvent.click(await screen.findByRole('tab', { name: 'ユーザー' }))

    expect(router.state.location.pathname).toBe('/search/users')
    expect(router.state.location.search).toBe('?q=yama')
    expect(screen.getByRole('searchbox', { name: 'キーワード' })).toHaveValue('yama')
    await waitFor(() => expect(api.searchUsers).toHaveBeenCalledWith('yama', undefined))
  })

  test('キーワードがなければ、最近参加したユーザーを出し、行からフォローできる', async () => {
    vi.mocked(api.searchUsers).mockResolvedValue(page([user('yamada', '山田花子')]))
    renderApp('/search/users')

    expect(await screen.findByRole('heading', { name: '最近参加したユーザー' })).toBeInTheDocument()
    expect(await screen.findByText('@yamada')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'フォローする' })).toBeInTheDocument()
    expect(api.searchUsers).toHaveBeenCalledWith('', undefined)
  })

  test('結果の行からフォローすると、ボタンが「フォロー中」に変わる', async () => {
    vi.mocked(api.searchUsers)
      .mockResolvedValueOnce(page([user('yamada', '山田花子')]))
      .mockResolvedValue(page([{ ...user('yamada', '山田花子'), followStatus: 'following' }]))
    vi.mocked(api.followUser).mockResolvedValue({ followStatus: 'following' })
    renderApp('/search/users?q=yamada')

    await userEvent.click(await screen.findByRole('button', { name: 'フォローする' }))

    await waitFor(() => expect(api.followUser).toHaveBeenCalledWith('yamada'))
    expect(await screen.findByRole('button', { name: 'フォロー中' })).toBeInTheDocument()
  })

  test('キーワードありは「の検索結果」。0件ならそう出す', async () => {
    renderApp('/search/users?q=zzz')

    expect(await screen.findByRole('heading', { name: '「zzz」の検索結果' })).toBeInTheDocument()
    expect(
      await screen.findByText('「zzz」に一致するユーザーは見つかりませんでした'),
    ).toBeInTheDocument()
  })
})
