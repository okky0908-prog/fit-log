import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-50 設定（docs/screens.md、F-53）。今はプライバシー（鍵アカウント）だけ。単位・アカウントは段階 5 で足す

const LOCKED_ME = { ...ME, isPrivate: true }

beforeEach(() => {
  vi.mocked(api.updateSettings).mockReset()
  vi.mocked(api.fetchMe).mockReset()
  startAs(ME)
})

describe('鍵アカウント', () => {
  test('オンにするときは確認し、保存するとスイッチがオンになる', async () => {
    vi.mocked(api.updateSettings).mockResolvedValue(LOCKED_ME)
    vi.mocked(api.fetchMe).mockResolvedValue(LOCKED_ME)
    renderApp('/settings')

    expect(await screen.findByRole('heading', { level: 1, name: '設定' })).toBeInTheDocument()
    const toggle = screen.getByRole('switch', { name: '鍵アカウント' })
    expect(toggle).not.toBeChecked()
    expect(screen.getByText('オンにすると、フォローを承認制にします。')).toBeInTheDocument()

    await userEvent.click(toggle)
    const dialog = screen.getByRole('dialog', { name: '鍵アカウントにしますか？' })
    expect(dialog).toHaveTextContent(
      '承認したフォロワーだけが、あなたの記録と目標を見られるようになります。今のフォロワーはそのままです',
    )
    await userEvent.click(within(dialog).getByRole('button', { name: '鍵アカウントにする' }))

    expect(api.updateSettings).toHaveBeenCalledWith({ isPrivate: true })
    await waitFor(() => expect(toggle).toBeChecked())
    expect(screen.getByText('鍵アカウントにしました')).toBeInTheDocument()
  })

  test('オフにするときは、承認待ちのリクエストの数を出して確認する', async () => {
    startAs(LOCKED_ME)
    vi.mocked(api.fetchUnreadCount).mockResolvedValue({ unreadCount: 0, followRequestCount: 2 })
    vi.mocked(api.updateSettings).mockResolvedValue(ME)
    vi.mocked(api.fetchMe).mockResolvedValue(ME)
    renderApp('/settings')

    const toggle = await screen.findByRole('switch', { name: '鍵アカウント' })
    expect(toggle).toBeChecked()
    await waitFor(() => expect(api.fetchUnreadCount).toHaveBeenCalled())
    await userEvent.click(toggle)
    const dialog = screen.getByRole('dialog', { name: '鍵アカウントをやめますか？' })
    expect(dialog).toHaveTextContent('承認待ちのリクエスト（2件）はすべて承認されます')
    await userEvent.click(within(dialog).getByRole('button', { name: '鍵アカウントをやめる' }))

    expect(api.updateSettings).toHaveBeenCalledWith({ isPrivate: false })
    await waitFor(() => expect(toggle).not.toBeChecked())
    expect(screen.getByText('鍵アカウントをやめました')).toBeInTheDocument()
  })

  test('キャンセルなら何も変えない', async () => {
    renderApp('/settings')

    const toggle = await screen.findByRole('switch', { name: '鍵アカウント' })
    await userEvent.click(toggle)
    await userEvent.click(screen.getByRole('button', { name: 'キャンセル' }))

    expect(api.updateSettings).not.toHaveBeenCalled()
    expect(toggle).not.toBeChecked()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  test('保存できなければ、お知らせで理由を出し、スイッチは元のまま', async () => {
    vi.mocked(api.updateSettings).mockRejectedValue(new TypeError('Failed to fetch'))
    renderApp('/settings')

    const toggle = await screen.findByRole('switch', { name: '鍵アカウント' })
    await userEvent.click(toggle)
    await userEvent.click(screen.getByRole('button', { name: '鍵アカウントにする' }))

    expect(await screen.findByText(api.NETWORK_ERROR_MESSAGE)).toBeInTheDocument()
    expect(toggle).not.toBeChecked()
    expect(api.fetchMe).not.toHaveBeenCalled()
  })
})
