import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { TemplateSummary } from '../lib/api/types'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-14 テンプレート一覧（docs/screens.md、F-18・F-19）

function summary(id: number, name: string, exerciseNames: string[]): TemplateSummary {
  return {
    id,
    name,
    updatedAt: '2026-11-30T09:00:00+09:00',
    exerciseNames,
    exerciseCount: exerciseNames.length,
  }
}

const LEGS = summary(1, '脚の日', ['スクワット', 'レッグプレス', 'カーフレイズ'])
const CHEST = summary(2, '胸の日', ['ベンチプレス'])

beforeEach(() => {
  vi.mocked(api.fetchTemplates).mockReset()
  vi.mocked(api.deleteTemplate).mockReset()
  startAs(ME)
})

describe('一覧', () => {
  test('名前と種目の名前・種目の数を出し、「＋ 新しく作る」で作成の画面へ', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([LEGS, CHEST])
    const { router } = renderApp('/templates')

    expect(await screen.findByRole('button', { name: 'テンプレート（戻る）' })).toBeInTheDocument()
    const legs = await screen.findByRole('article', { name: '脚の日' })
    expect(legs).toHaveTextContent('スクワット・レッグプレス・カーフレイズ（3種目）')
    expect(screen.getByRole('article', { name: '胸の日' })).toHaveTextContent(
      'ベンチプレス（1種目）',
    )

    await userEvent.click(screen.getByRole('link', { name: '＋ 新しく作る' }))
    expect(router.state.location.pathname).toBe('/templates/new')
  })

  test('種目がないテンプレートは「種目がありません」', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([summary(3, '空', [])])
    renderApp('/templates')

    expect(await screen.findByRole('article', { name: '空' })).toHaveTextContent('種目がありません')
  })

  test('0件なら案内を出す', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([])
    renderApp('/templates')

    expect(
      await screen.findByText('よく行うメニューを保存しておくと、記録するときに呼び出せます'),
    ).toBeInTheDocument()
  })

  test('20件あれば「＋ 新しく作る」を押せなくし、理由を出す', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue(
      Array.from({ length: 20 }, (_, i) => summary(i + 1, `t${i + 1}`, ['腕立て伏せ'])),
    )
    renderApp('/templates')

    expect(await screen.findByRole('button', { name: '＋ 新しく作る' })).toBeDisabled()
    expect(screen.getByText('テンプレートは20件までです')).toBeInTheDocument()
  })

  test('読み込めなければ、理由と「もう一度読み込む」を出す', async () => {
    vi.mocked(api.fetchTemplates).mockRejectedValue(new TypeError('Failed to fetch'))
    renderApp('/templates')

    expect(await screen.findByText(api.NETWORK_ERROR_MESSAGE)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'もう一度読み込む' })).toBeInTheDocument()
  })
})

describe('メニュー', () => {
  test('「編集」で編集の画面へ', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([LEGS])
    const { router } = renderApp('/templates')

    await userEvent.click(await screen.findByRole('button', { name: '脚の日のメニュー' }))
    await userEvent.click(screen.getByRole('menuitem', { name: '編集' }))

    expect(router.state.location.pathname).toBe('/templates/1/edit')
  })

  test('「削除」は確認してから消し、一覧から外す', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValueOnce([LEGS, CHEST]).mockResolvedValue([CHEST])
    vi.mocked(api.deleteTemplate).mockResolvedValue(undefined)
    renderApp('/templates')

    await userEvent.click(await screen.findByRole('button', { name: '脚の日のメニュー' }))
    await userEvent.click(screen.getByRole('menuitem', { name: '削除' }))
    const dialog = screen.getByRole('dialog', { name: '「脚の日」を削除しますか？' })
    await userEvent.click(within(dialog).getByRole('button', { name: '削除する' }))

    await waitFor(() => expect(api.deleteTemplate).toHaveBeenCalledWith(1))
    expect(await screen.findByText('テンプレートを削除しました')).toBeInTheDocument()
    await waitFor(() =>
      expect(screen.queryByRole('article', { name: '脚の日' })).not.toBeInTheDocument(),
    )
  })
})

describe('使う', () => {
  test('「使う」で、そのテンプレートを入れた状態の記録の作成の画面へ。種目がなければ使えない', async () => {
    vi.mocked(api.fetchTemplates).mockResolvedValue([LEGS, summary(3, '空', [])])
    renderApp('/templates')

    const legs = await screen.findByRole('article', { name: '脚の日' })
    expect(within(legs).getByRole('link', { name: '使う' })).toHaveAttribute(
      'href',
      '/workouts/new?template=1',
    )
    const empty = screen.getByRole('article', { name: '空' })
    expect(within(empty).queryByRole('link', { name: '使う' })).not.toBeInTheDocument()
    expect(within(empty).getByRole('button', { name: '使う' })).toBeDisabled()
  })
})
