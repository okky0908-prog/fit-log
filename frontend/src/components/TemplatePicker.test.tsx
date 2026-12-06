import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { TemplateSummary } from '../lib/api/types'
import { createQueryClient } from '../lib/queryClient'
import { TemplatePicker } from './TemplatePicker'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// 記録の作成の「📋 テンプレートから」（docs/screens.md S-13、F-19）。
// 選んで記録に入れる流れは WorkoutEditorPage.test.tsx で確かめる。ここでは一覧の出し分けと閉じ方を見る

const CHEST: TemplateSummary = {
  id: 1,
  name: '胸の日',
  updatedAt: '2026-11-10T19:00:00+09:00',
  exerciseNames: ['ベンチプレス', 'ダンベルフライ'],
  exerciseCount: 2,
}
const EMPTY: TemplateSummary = {
  ...CHEST,
  id: 2,
  name: '作りかけ',
  exerciseNames: [],
  exerciseCount: 0,
}

const onSelect = vi.fn<(template: TemplateSummary) => void>()
const onClose = vi.fn<() => void>()

function renderPicker() {
  // 「テンプレートを作る」のリンクがあるので、画面の移動の部品の中に描く
  const router = createMemoryRouter([
    { path: '/', element: <TemplatePicker onSelect={onSelect} onClose={onClose} /> },
    { path: '/templates/new', element: <p>テンプレートの作成</p> },
  ])
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

beforeEach(() => {
  onSelect.mockReset()
  onClose.mockReset()
  vi.mocked(api.fetchTemplates).mockReset()
})

describe('一覧', () => {
  test('名前と種目を出し、選ぶと渡す。種目のないテンプレートは選べない', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([CHEST, EMPTY])
    renderPicker()

    const chest = await screen.findByRole('button', { name: /胸の日/ })
    expect(chest).toHaveTextContent('ベンチプレス・ダンベルフライ（2種目）')
    const empty = screen.getByRole('button', { name: /作りかけ/ })
    expect(empty).toHaveTextContent('種目がありません')
    expect(empty).toBeDisabled()

    await userEvent.click(chest)
    expect(onSelect).toHaveBeenCalledWith(CHEST)
  })

  test('読み込み中は、そう出す', () => {
    vi.mocked(api.fetchTemplates).mockReturnValue(new Promise(() => {}))
    renderPicker()
    expect(screen.getByText('読み込み中…')).toBeInTheDocument()
  })

  test('テンプレートがなければ、作る画面へのリンクを出す', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([])
    const router = renderPicker()

    expect(await screen.findByText('テンプレートはまだありません')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('link', { name: 'テンプレートを作る' }))
    expect(router.state.location.pathname).toBe('/templates/new')
  })

  test('読み込みに失敗したら、文言を出す', async () => {
    vi.mocked(api.fetchTemplates).mockRejectedValue(
      new api.ApiError(403, 'FORBIDDEN', 'この操作はできません'),
    )
    renderPicker()
    expect(await screen.findByText('この操作はできません')).toBeInTheDocument()
  })
})

describe('閉じ方', () => {
  beforeEach(() => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([CHEST])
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
