import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { ExerciseSummary, WorkoutCard } from '../lib/api/types'
import { createQueryClient } from '../lib/queryClient'
import { RecentWorkoutPicker } from './RecentWorkoutPicker'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// 記録の作成の「⧉ 前回の記録」（docs/screens.md S-13、F-19）。
// 選んで記録に入れる流れは WorkoutEditorPage.test.tsx で確かめる。ここでは一覧の出し分けと閉じ方を見る

/** 日本時間 2026-11-12（木） */
const NOW = new Date('2026-11-12T10:00:00+09:00')

function summary(name: string): ExerciseSummary {
  return {
    exerciseId: 1,
    name,
    recordType: 'weight_reps',
    personalBest: false,
    setCount: 3,
    uniform: true,
    weightKg: 60,
    reps: 10,
    totalReps: null,
    durationSec: null,
    distanceKm: null,
    paceSecPerKm: null,
  }
}

function card(id: number, values: Partial<WorkoutCard> = {}): WorkoutCard {
  return {
    id,
    author: { username: 'yamada', displayName: '山田太郎', iconUrl: null, isPrivate: false },
    performedOn: '2026-11-10',
    createdAt: '2026-11-10T19:00:00+09:00',
    editedAt: null,
    body: '',
    visibility: 'public',
    exerciseSummaries: [summary('ベンチプレス')],
    otherExerciseCount: 0,
    images: [],
    likeCount: 0,
    likedByMe: false,
    commentCount: 0,
    mine: true,
    ...values,
  }
}

const onSelect = vi.fn<(workout: WorkoutCard) => void>()
const onClose = vi.fn<() => void>()

function renderPicker() {
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RecentWorkoutPicker username="yamada" onSelect={onSelect} onClose={onClose} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  onSelect.mockReset()
  onClose.mockReset()
  vi.mocked(api.fetchUserWorkouts).mockReset()
})

afterEach(() => {
  vi.useRealTimers()
})

describe('一覧', () => {
  test('実施日と種目の名前を出し、選ぶと渡す。6種目目からは「ほか N 種目」', async () => {
    const many = card(2, {
      performedOn: '2026-11-08',
      exerciseSummaries: [summary('スクワット'), summary('ランニング')],
      otherExerciseCount: 2,
    })
    vi.mocked(api.fetchUserWorkouts).mockResolvedValue({
      items: [card(1), many],
      nextCursor: null,
      hasNext: false,
    })
    renderPicker()

    const rows = await screen.findAllByRole('listitem')
    const items = rows.map((row) => within(row).getByRole('button'))
    expect(items.map((b) => b.textContent)).toEqual([
      '11/10（火）ベンチプレス',
      '11/8（日）スクワット・ランニング ほか 2 種目',
    ])
    expect(api.fetchUserWorkouts).toHaveBeenCalledWith('yamada')

    await userEvent.click(items[1])
    expect(onSelect).toHaveBeenCalledWith(many)
  })

  test('1ページ目のうち、新しい10件だけを出す', async () => {
    const items = Array.from({ length: 12 }, (_, i) =>
      card(i + 1, { exerciseSummaries: [summary(`種目${i + 1}`)] }),
    )
    vi.mocked(api.fetchUserWorkouts).mockResolvedValue({
      items,
      nextCursor: 'next',
      hasNext: true,
    })
    renderPicker()

    expect(await screen.findByText('種目10')).toBeInTheDocument()
    expect(screen.queryByText('種目11')).not.toBeInTheDocument()
    expect(screen.getAllByRole('listitem')).toHaveLength(10)
  })

  test('読み込み中は、そう出す', () => {
    vi.mocked(api.fetchUserWorkouts).mockReturnValue(new Promise(() => {}))
    renderPicker()
    expect(screen.getByText('読み込み中…')).toBeInTheDocument()
  })

  test('記録がなければ、そう出す', async () => {
    vi.mocked(api.fetchUserWorkouts).mockResolvedValue({
      items: [],
      nextCursor: null,
      hasNext: false,
    })
    renderPicker()
    expect(await screen.findByText('まだ記録がありません')).toBeInTheDocument()
  })

  test('読み込みに失敗したら、文言を出す', async () => {
    vi.mocked(api.fetchUserWorkouts).mockRejectedValue(
      new api.ApiError(403, 'FORBIDDEN', 'この操作はできません'),
    )
    renderPicker()
    expect(await screen.findByText('この操作はできません')).toBeInTheDocument()
  })
})

describe('閉じ方', () => {
  beforeEach(() => {
    vi.mocked(api.fetchUserWorkouts).mockResolvedValue({
      items: [card(1)],
      nextCursor: null,
      hasNext: false,
    })
  })

  test('開いたら「閉じる」にフォーカスし、押すと閉じる', async () => {
    renderPicker()
    const close = screen.getByRole('button', { name: '閉じる' })
    expect(close).toHaveFocus()
    await userEvent.click(close)
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  test('Esc で閉じる。ほかのキーでは閉じない', async () => {
    renderPicker()
    await userEvent.keyboard('a')
    expect(onClose).not.toHaveBeenCalled()
    await userEvent.keyboard('{Escape}')
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  test('外側を押すと閉じる', async () => {
    renderPicker()
    await userEvent.click(screen.getByRole('button', { name: 'ダイアログを閉じる' }))
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})
