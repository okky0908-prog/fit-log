import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { Exercise, Goal } from '../lib/api/types'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

const BENCH: Exercise = {
  id: 1,
  name: 'ベンチプレス',
  bodyPart: 'chest',
  recordType: 'weight_reps',
  isRunning: false,
  custom: false,
}

// 種目の選択は別の部品なので偽物にし、渡した記録方式を出す
vi.mock('../components/ExercisePicker', () => ({
  ExercisePicker: ({
    onSelect,
    recordType,
  }: {
    onSelect: (exercise: Exercise) => void
    recordType?: string
  }) => (
    <dialog open aria-label="種目を選ぶ">
      <span>{`記録方式：${recordType ?? 'すべて'}`}</span>
      <button type="button" onClick={() => onSelect(BENCH)}>
        ベンチプレス
      </button>
    </dialog>
  ),
}))

// S-24 目標の作成・編集（docs/screens.md S-24、F-100・F-101・F-106）

/** 日本時間 2026-11-28（土） */
const NOW = new Date('2026-11-28T10:00:00+09:00')

const SAVED: Goal = {
  id: 7,
  goalType: 'weight',
  name: 'ベンチプレス 100kg',
  period: null,
  metric: null,
  targetValue: 100,
  exercise: { id: 1, name: 'ベンチプレス' },
  bodyPart: null,
  startedOn: '2026-11-01',
  deadline: '2026-12-31',
  achievedOn: null,
  expired: false,
  visibility: 'followers',
  cheerCount: 0,
  progress: { periodStart: null, current: 95, rate: 95 },
  history: null,
  bodyWeight: null,
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.mocked(api.createGoal).mockReset()
  vi.mocked(api.createGoal).mockResolvedValue(SAVED)
  vi.mocked(api.updateGoal).mockReset()
  vi.mocked(api.updateGoal).mockResolvedValue(SAVED)
  vi.mocked(api.fetchGoal).mockReset()
  vi.mocked(api.fetchGoal).mockImplementation(async (id) => {
    if (id === 7) return SAVED
    throw new api.ApiError(404, 'GOAL_NOT_FOUND', '目標が見つかりません')
  })
  vi.mocked(api.fetchGoals).mockResolvedValue([])
  vi.mocked(api.fetchExerciseTrend).mockReset()
  vi.mocked(api.fetchExerciseTrend).mockResolvedValue({
    exercise: BENCH,
    personalBest: { weightKg: 95, performedOn: '2026-11-20', workoutId: 3 },
    bestE1rm: null,
    points: [],
  })
  vi.mocked(api.fetchBodyRecords).mockReset()
  vi.mocked(api.fetchBodyRecords).mockResolvedValue({
    // 新しい順。開始時の体重は一番新しい記録
    items: [
      { recordedOn: '2026-11-14', weightKg: 75, bodyFatPct: null },
      { recordedOn: '2026-11-01', weightKg: 77, bodyFatPct: null },
    ],
    nextCursor: null,
    hasNext: false,
  })
  startAs(ME)
})

afterEach(() => {
  vi.useRealTimers()
})

describe('作成：頻度', () => {
  test('はじめは頻度・毎週・4日・自分のみで、名前は入力に合わせて自動で入る', async () => {
    const user = userEvent.setup()
    const { router } = renderApp('/goals/new')

    expect(await screen.findByRole('heading', { level: 1, name: '目標を作る' })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /^頻度/ })).toBeChecked()
    expect(screen.getByRole('radio', { name: '毎週' })).toBeChecked()
    expect(screen.getByLabelText('目標（日）')).toHaveValue('4')
    expect(screen.getByLabelText('名前')).toHaveValue('週4日トレーニング')
    expect(screen.getByRole('radio', { name: /自分のみ/ })).toBeChecked()

    await user.click(screen.getByRole('radio', { name: '毎月' }))
    await user.clear(screen.getByLabelText('目標（日）'))
    await user.type(screen.getByLabelText('目標（日）'), '12')
    expect(screen.getByLabelText('名前')).toHaveValue('月12日トレーニング')

    await user.click(screen.getByRole('button', { name: '保存する' }))

    await waitFor(() =>
      expect(api.createGoal).toHaveBeenCalledWith({
        goalType: 'frequency',
        name: '月12日トレーニング',
        period: 'month',
        metric: null,
        targetValue: 12,
        weightUnit: 'kg',
        distanceUnit: 'km',
        exerciseId: null,
        bodyPart: null,
        deadline: null,
        visibility: 'private',
      }),
    )
    expect(await screen.findByText('目標を保存しました')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/goals')
  })

  test('名前を自分で書き換えたら、それ以降は自動で変えない', async () => {
    const user = userEvent.setup()
    renderApp('/goals/new')

    const name = await screen.findByLabelText('名前')
    await user.clear(name)
    await user.type(name, '毎週がんばる')
    await user.clear(screen.getByLabelText('目標（日）'))
    await user.type(screen.getByLabelText('目標（日）'), '3')

    expect(name).toHaveValue('毎週がんばる')
  })

  test('入力の誤りは送らずに項目の下に出す', async () => {
    const user = userEvent.setup()
    renderApp('/goals/new')

    await user.clear(await screen.findByLabelText('目標（日）'))
    await user.type(screen.getByLabelText('目標（日）'), '8')
    await user.clear(screen.getByLabelText('名前'))
    await user.click(screen.getByRole('button', { name: '保存する' }))

    expect(screen.getByLabelText('目標（日）')).toHaveAccessibleDescription(
      '目標の日数は、毎週なら1〜7日、毎月なら1〜31日で入力してください',
    )
    expect(screen.getByLabelText('名前')).toHaveAccessibleDescription(
      '目標の名前は1〜30文字で入力してください',
    )
    expect(api.createGoal).not.toHaveBeenCalled()
  })

  test('進行中の目標が10件なら、サーバーの理由を出す', async () => {
    const user = userEvent.setup()
    vi.mocked(api.createGoal).mockRejectedValue(
      new api.ApiError(409, 'GOAL_LIMIT_EXCEEDED', '進行中の目標は10件までです'),
    )
    renderApp('/goals/new')

    await user.click(await screen.findByRole('button', { name: '保存する' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('進行中の目標は10件までです')
  })
})

describe('作成：量', () => {
  test('期間・何の合計か・絞り込みを選び、公開するときは書き添える', async () => {
    const user = userEvent.setup()
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^量/ }))
    await user.click(screen.getByRole('radio', { name: '毎月' }))
    // 何の合計か：時間・距離の種目の時間は「有酸素の時間」（記録の「トレーニング時間」とは別のもの）
    expect(screen.getByRole('radio', { name: '有酸素の時間' })).toBeInTheDocument()
    await user.click(screen.getByRole('radio', { name: '距離' }))
    await user.type(screen.getByLabelText('目標（km）'), '100')
    expect(screen.getByLabelText('名前')).toHaveValue('月間ランニング 100km')
    await user.click(screen.getByRole('radio', { name: '部位1つ' }))
    await user.selectOptions(screen.getByLabelText('部位'), 'cardio')
    expect(screen.getByLabelText('名前')).toHaveValue('月間有酸素の距離 100km')

    expect(screen.queryByText('達成率から合計がおおよそ分かります')).not.toBeInTheDocument()
    await user.click(screen.getByRole('radio', { name: /公開/ }))
    expect(screen.getByText('達成率から合計がおおよそ分かります')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '保存する' }))
    await waitFor(() =>
      expect(api.createGoal).toHaveBeenCalledWith(
        expect.objectContaining({
          goalType: 'volume',
          period: 'month',
          metric: 'distance',
          targetValue: 100,
          bodyPart: 'cardio',
          exerciseId: null,
          visibility: 'public',
        }),
      ),
    )
  })

  test('種目で絞るときは、どの記録方式の種目でも選べる', async () => {
    const user = userEvent.setup()
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^量/ }))
    await user.click(screen.getByRole('radio', { name: '種目1つ' }))
    await user.click(screen.getByRole('button', { name: '種目を選ぶ' }))

    expect(screen.getByRole('dialog', { name: '種目を選ぶ' })).toHaveTextContent('記録方式：すべて')
  })
})

describe('作成：重量', () => {
  test('重量 × 回数の種目から選び、今の自己ベストを出す。ポンドで送る', async () => {
    const user = userEvent.setup()
    startAs({ ...ME, weightUnit: 'lb' })
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^重量/ }))
    await user.click(screen.getByRole('button', { name: '種目を選ぶ' }))
    const picker = screen.getByRole('dialog', { name: '種目を選ぶ' })
    expect(picker).toHaveTextContent('記録方式：weight_reps')
    await user.click(within(picker).getByRole('button', { name: 'ベンチプレス' }))

    expect(screen.getByRole('button', { name: 'ベンチプレス' })).toBeInTheDocument()
    await waitFor(() => expect(api.fetchExerciseTrend).toHaveBeenCalledWith(1, '3m'))
    // 95kg ＝ 209.4…lb → 209.5lb
    expect(await screen.findByText('今の自己ベスト：209.5lb')).toBeInTheDocument()
    await user.type(screen.getByLabelText('目標（lb）'), '225.5')
    expect(screen.getByLabelText('名前')).toHaveValue('ベンチプレス 225.5lb')
    await user.type(screen.getByLabelText('期限（任意）'), '2026-12-31')

    await user.click(screen.getByRole('button', { name: '保存する' }))
    await waitFor(() =>
      expect(api.createGoal).toHaveBeenCalledWith(
        expect.objectContaining({
          goalType: 'weight',
          targetValue: 225.5,
          weightUnit: 'lb',
          exerciseId: 1,
          deadline: '2026-12-31',
          period: null,
        }),
      ),
    )
  })

  test('種目を選ばないと送らない。自己ベストがなければそう出す', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchExerciseTrend).mockResolvedValue({
      exercise: BENCH,
      personalBest: null,
      bestE1rm: null,
      points: [],
    })
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^重量/ }))
    await user.type(screen.getByLabelText('目標（kg）'), '100')
    await user.click(screen.getByRole('button', { name: '保存する' }))
    expect(screen.getByText('種目を選んでください')).toBeInTheDocument()
    expect(api.createGoal).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: '種目を選ぶ' }))
    await user.click(screen.getByRole('button', { name: 'ベンチプレス' }))
    expect(await screen.findByText('今の自己ベスト：まだ記録がありません')).toBeInTheDocument()
  })
})

describe('作成：体重', () => {
  test('開始時の体重を出し、公開範囲は出さずに自分のみで送る', async () => {
    const user = userEvent.setup()
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^体重/ }))

    expect(await screen.findByText('開始時の体重：75.0kg（11/14 の記録）')).toBeInTheDocument()
    expect(screen.getByText('🔒 体重の目標は自分だけが見られます')).toBeInTheDocument()
    expect(screen.queryByRole('radio', { name: /公開/ })).not.toBeInTheDocument()
    await user.type(screen.getByLabelText('目標（kg）'), '70.0')
    await user.click(screen.getByRole('button', { name: '保存する' }))

    await waitFor(() =>
      expect(api.createGoal).toHaveBeenCalledWith(
        expect.objectContaining({
          goalType: 'body_weight',
          targetValue: 70,
          visibility: 'private',
        }),
      ),
    )
  })

  test('体重の記録がなければ、先に記録するように案内して作れなくする', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchBodyRecords).mockResolvedValue({
      items: [],
      nextCursor: null,
      hasNext: false,
    })
    renderApp('/goals/new')

    await user.click(await screen.findByRole('radio', { name: /^体重/ }))

    expect(await screen.findByText('先に体重を記録してください')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '体重を記録する' })).toHaveAttribute('href', '/body')
    expect(screen.getByRole('button', { name: '保存する' })).toBeDisabled()
  })
})

describe('編集', () => {
  test('今の値を入れ、種類は変えられない。保存すると編集を送る', async () => {
    const user = userEvent.setup()
    const { router } = renderApp('/goals/7/edit')

    expect(await screen.findByRole('heading', { level: 1, name: '目標を編集' })).toBeInTheDocument()
    await waitFor(() => expect(api.fetchGoal).toHaveBeenCalledWith(7))
    expect(await screen.findByLabelText('目標（kg）')).toHaveValue('100')
    expect(screen.getByRole('radio', { name: /^重量/ })).toBeChecked()
    expect(screen.getByRole('radio', { name: /^頻度/ })).toBeDisabled()
    expect(screen.getByLabelText('期限（任意）')).toHaveValue('2026-12-31')
    expect(screen.getByLabelText('名前')).toHaveValue('ベンチプレス 100kg')
    expect(screen.getByRole('radio', { name: /フォロワー限定/ })).toBeChecked()

    await user.clear(screen.getByLabelText('目標（kg）'))
    await user.type(screen.getByLabelText('目標（kg）'), '110')
    // 名前は自分で決めたものなので、自動では変えない
    expect(screen.getByLabelText('名前')).toHaveValue('ベンチプレス 100kg')
    await user.click(screen.getByRole('button', { name: '保存する' }))

    await waitFor(() =>
      expect(api.updateGoal).toHaveBeenCalledWith(
        7,
        expect.objectContaining({ goalType: 'weight', targetValue: 110, exerciseId: 1 }),
      ),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe('/goals'))
  })

  test('期限が過ぎた目標も、期限をそのままにすれば名前などを変えて保存できる', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchGoal).mockResolvedValue({ ...SAVED, deadline: '2026-11-20', expired: true })
    renderApp('/goals/7/edit')

    const name = await screen.findByLabelText('名前')
    await user.clear(name)
    await user.type(name, 'ベンチ 100kg（延長前）')
    await user.click(screen.getByRole('button', { name: '保存する' }))

    await waitFor(() =>
      expect(api.updateGoal).toHaveBeenCalledWith(
        7,
        expect.objectContaining({ name: 'ベンチ 100kg（延長前）', deadline: '2026-11-20' }),
      ),
    )
  })

  test('見えない・ない目標は「この目標は見つかりません」', async () => {
    renderApp('/goals/99/edit')
    expect(await screen.findByText('この目標は見つかりません')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '目標の一覧へ' })).toHaveAttribute('href', '/goals')
  })

  test('目標一覧の「…」のメニューの「編集」から開く', async () => {
    const user = userEvent.setup()
    vi.mocked(api.fetchGoals).mockResolvedValue([SAVED])
    const { router } = renderApp('/goals')

    const card = await screen.findByRole('article', { name: 'ベンチプレス 100kg' })
    await user.click(within(card).getByRole('button', { name: 'ベンチプレス 100kgのメニュー' }))
    await user.click(screen.getByRole('menuitem', { name: '編集' }))

    expect(router.state.location.pathname).toBe('/goals/7/edit')
  })
})

describe('閉じる', () => {
  test('×で目標一覧へ戻る', async () => {
    const user = userEvent.setup()
    const { router } = renderApp('/goals/new')
    await user.click(await screen.findByRole('link', { name: '閉じる' }))
    expect(router.state.location.pathname).toBe('/goals')
  })
})
