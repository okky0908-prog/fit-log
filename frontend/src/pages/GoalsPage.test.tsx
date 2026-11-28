import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { Goal } from '../lib/api/types'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-23 目標一覧（docs/screens.md S-23、F-102・F-103・F-105）。通信の関数が呼ばれたかは waitFor で待って確かめる

function goal(values: Partial<Goal>): Goal {
  return {
    id: 1,
    goalType: 'frequency',
    name: '週4日トレーニング',
    period: 'week',
    metric: null,
    targetValue: 4,
    exercise: null,
    bodyPart: null,
    startedOn: '2026-11-01',
    deadline: null,
    achievedOn: null,
    expired: false,
    visibility: 'followers',
    cheerCount: 3,
    progress: { periodStart: '2026-11-23', current: 3, rate: 75 },
    history: { achievedPeriods: 2, totalPeriods: 4 },
    bodyWeight: null,
    ...values,
  }
}

const WEEKLY = goal({})
const BENCH = goal({
  id: 2,
  goalType: 'weight',
  name: 'ベンチプレス 100kg',
  period: null,
  targetValue: 100,
  exercise: { id: 1, name: 'ベンチプレス' },
  deadline: '2026-12-31',
  visibility: 'private',
  cheerCount: 0,
  progress: { periodStart: null, current: 95, rate: 95 },
  history: null,
})
const EXPIRED = goal({
  id: 3,
  goalType: 'body_weight',
  name: '体重 70kg',
  period: null,
  targetValue: 70,
  deadline: '2026-11-20',
  expired: true,
  visibility: 'private',
  cheerCount: 0,
  progress: { periodStart: null, current: 73, rate: 40 },
  history: null,
  bodyWeight: { startKg: 75, startRecordedOn: '2026-11-14', currentKg: 73 },
})
const ACHIEVED = { ...BENCH, id: 4, name: 'スクワット 120kg', achievedOn: '2026-11-20' }

beforeEach(() => {
  vi.mocked(api.fetchGoals).mockReset()
  vi.mocked(api.fetchGoals).mockImplementation(async (status) =>
    status === 'active' ? [WEEKLY, BENCH, EXPIRED] : [{ ...WEEKLY }, ACHIEVED],
  )
  vi.mocked(api.fetchGoalAchievements).mockReset()
  vi.mocked(api.fetchGoalAchievements).mockResolvedValue({
    achievements: [
      { periodStart: '2026-11-16', achievedOn: '2026-11-20' },
      { periodStart: '2026-11-02', achievedOn: '2026-11-05' },
    ],
    totalPeriods: 4,
  })
  vi.mocked(api.deleteGoal).mockReset()
  vi.mocked(api.deleteGoal).mockResolvedValue(undefined)
  startAs(ME)
})

describe('進行中', () => {
  test('目標ごとに期間・公開範囲・応援の数・達成率を出し、期限切れには印を付ける', async () => {
    renderApp('/goals')

    expect(await screen.findByRole('heading', { level: 1, name: '目標' })).toBeInTheDocument()
    expect(screen.getByRole('tab', { name: '進行中' })).toHaveAttribute('aria-selected', 'true')
    await waitFor(() => expect(api.fetchGoals).toHaveBeenCalledWith('active'))

    const weekly = await screen.findByRole('article', { name: '週4日トレーニング' })
    expect(weekly).toHaveTextContent('毎週')
    expect(within(weekly).getByText('フォロワー限定')).toBeInTheDocument()
    expect(weekly).toHaveTextContent('📣 応援 3')
    expect(
      within(weekly).getByRole('progressbar', { name: '週4日トレーニングの達成率' }),
    ).toHaveAttribute('value', '75')
    expect(weekly).toHaveTextContent('今週')
    expect(weekly).toHaveTextContent('3/4日')
    expect(weekly).toHaveTextContent('75%')
    expect(weekly).toHaveTextContent('これまで：達成 2週 / 4週')

    const bench = screen.getByRole('article', { name: 'ベンチプレス 100kg' })
    expect(bench).toHaveTextContent('〜2026/12/31')
    expect(bench).toHaveTextContent('95/100kg')
    expect(bench).not.toHaveTextContent('応援')
    expect(within(bench).getByText('自分のみ')).toBeInTheDocument()

    const expired = screen.getByRole('article', { name: '体重 70kg' })
    expect(expired).toHaveTextContent('期限切れ')
    expect(expired).toHaveTextContent('開始 75.0kg → 今 73.0kg')
    expect(screen.queryByText('進行中の目標は10件までです')).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: '＋ 目標を作る' })).toHaveAttribute(
      'href',
      '/goals/new',
    )
  })

  test('くり返しの目標は「履歴」で達成した期間を出す', async () => {
    const user = userEvent.setup()
    renderApp('/goals')

    const weekly = await screen.findByRole('article', { name: '週4日トレーニング' })
    // 履歴は開いたときに読み込む（目標ごとに読まない）
    expect(api.fetchGoalAchievements).not.toHaveBeenCalled()
    await user.click(within(weekly).getByRole('button', { name: '履歴' }))

    expect(within(weekly).getByRole('button', { name: '履歴' })).toHaveAttribute(
      'aria-expanded',
      'true',
    )
    await waitFor(() => expect(api.fetchGoalAchievements).toHaveBeenCalledWith(1))
    const items = await within(weekly).findAllByRole('listitem')
    expect(items.map((item) => item.textContent)).toEqual([
      '2026/11/16〜11/22（11/20 に達成）',
      '2026/11/02〜11/08（11/5 に達成）',
    ])
  })

  test('ポンド表示なら、重さをポンドで出す', async () => {
    startAs({ ...ME, weightUnit: 'lb' })
    renderApp('/goals')
    expect(await screen.findByRole('article', { name: 'ベンチプレス 100kg' })).toHaveTextContent(
      '209.5/220.5lb',
    )
  })

  test('進行中の目標が10件なら、作るボタンを押せなくし、そう出す', async () => {
    vi.mocked(api.fetchGoals).mockResolvedValue(
      Array.from({ length: 10 }, (_, i) => goal({ id: i + 1, name: `目標${i + 1}` })),
    )
    renderApp('/goals')

    expect(await screen.findByText('進行中の目標は10件までです')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '＋ 目標を作る' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '＋ 目標を作る' })).toBeDisabled()
  })

  test('目標がなければ、作るように案内する', async () => {
    vi.mocked(api.fetchGoals).mockResolvedValue([])
    renderApp('/goals')
    expect(await screen.findByText('目標を立てて、続ける力にしましょう')).toBeInTheDocument()
  })
})

describe('メニュー', () => {
  test('確認のあとに削除し、お知らせを出して読み直す', async () => {
    const user = userEvent.setup()
    renderApp('/goals')

    const bench = await screen.findByRole('article', { name: 'ベンチプレス 100kg' })
    await user.click(within(bench).getByRole('button', { name: 'ベンチプレス 100kgのメニュー' }))
    await user.click(screen.getByRole('menuitem', { name: '削除' }))
    const dialog = screen.getByRole('dialog', { name: '「ベンチプレス 100kg」を削除しますか？' })
    expect(dialog).toHaveTextContent('応援も消えます')
    await user.click(within(dialog).getByRole('button', { name: '削除する' }))

    await waitFor(() => expect(api.deleteGoal).toHaveBeenCalledWith(2))
    expect(await screen.findByText('目標を削除しました')).toBeInTheDocument()
    await waitFor(() =>
      expect(vi.mocked(api.fetchGoals).mock.calls.filter(([s]) => s === 'active').length).toBe(2),
    )
  })
})

describe('達成済み', () => {
  test('達成日のある目標には達成日を、くり返しの目標にはこれまでの達成を出す', async () => {
    const user = userEvent.setup()
    const { router } = renderApp('/goals')
    await screen.findByRole('article', { name: '週4日トレーニング' })

    await user.click(screen.getByRole('tab', { name: '達成済み' }))

    expect(router.state.location.search).toBe('?tab=achieved')
    await waitFor(() => expect(api.fetchGoals).toHaveBeenCalledWith('achieved'))
    expect(await screen.findByRole('article', { name: 'スクワット 120kg' })).toHaveTextContent(
      '達成 2026/11/20',
    )
    expect(screen.getByRole('article', { name: '週4日トレーニング' })).toHaveTextContent(
      'これまで：達成 2週 / 4週',
    )
  })

  test('達成した目標がなければ、そう出す', async () => {
    vi.mocked(api.fetchGoals).mockImplementation(async (status) =>
      status === 'active' ? [WEEKLY] : [],
    )
    renderApp('/goals?tab=achieved')
    expect(await screen.findByText('達成した目標はまだありません')).toBeInTheDocument()
  })
})

describe('読み込めないとき・ナビゲーション', () => {
  test('読み込みに失敗したら、もう一度読み込める', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchGoals).mockRejectedValueOnce(
      new api.ApiError(400, 'MALFORMED_REQUEST', '読み込めませんでした'),
    )
    renderApp('/goals')

    await user.click(await screen.findByRole('button', { name: 'もう一度読み込む' }))
    expect(await screen.findByRole('article', { name: '週4日トレーニング' })).toBeInTheDocument()
  })

  test('ナビゲーションの「目標」から開く', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchUsedExercises).mockResolvedValue([])
    const { router } = renderApp('/records/exercises')

    await user.click(
      within(await screen.findByRole('navigation', { name: 'メイン' })).getByRole('link', {
        name: '目標',
      }),
    )
    expect(router.state.location.pathname).toBe('/goals')
  })
})
