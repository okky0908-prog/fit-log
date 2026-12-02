import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-50 設定（docs/screens.md、F-63・F-53・F-05〜F-07・F-09）。単位・プライバシー（鍵アカウント）・アカウント

const LOCKED_ME = { ...ME, isPrivate: true }

beforeEach(() => {
  vi.mocked(api.updateSettings).mockReset()
  vi.mocked(api.fetchMe).mockReset()
  startAs(ME)
})

describe('単位', () => {
  test('今の単位が選ばれていて、重量を lb にすると、すぐ保存して lb が選ばれる', async () => {
    const lbMe = { ...ME, weightUnit: 'lb' as const }
    vi.mocked(api.updateSettings).mockResolvedValue(lbMe)
    vi.mocked(api.fetchMe).mockResolvedValue(lbMe)
    renderApp('/settings')

    const weight = await screen.findByRole('radiogroup', { name: '重量' })
    const distance = screen.getByRole('radiogroup', { name: '距離' })
    expect(within(weight).getByRole('radio', { name: 'kg' })).toBeChecked()
    expect(within(weight).getByRole('radio', { name: 'lb' })).not.toBeChecked()
    expect(within(distance).getByRole('radio', { name: 'km' })).toBeChecked()
    expect(within(distance).getByRole('radio', { name: 'マイル' })).not.toBeChecked()

    await userEvent.click(within(weight).getByRole('radio', { name: 'lb' }))

    expect(api.updateSettings).toHaveBeenCalledWith({ weightUnit: 'lb' })
    expect(await screen.findByText('重量の単位を lb にしました')).toBeInTheDocument()
    expect(within(weight).getByRole('radio', { name: 'lb' })).toBeChecked()
    expect(within(distance).getByRole('radio', { name: 'km' })).toBeChecked()
    // ログイン中のユーザーの情報を取り直す（ほかの画面はそこから単位を読むので、すぐ切り替わる）
    expect(api.fetchMe).toHaveBeenCalled()
  })

  test('距離をマイルにすると、mi を送る', async () => {
    const miMe = { ...ME, distanceUnit: 'mi' as const }
    vi.mocked(api.updateSettings).mockResolvedValue(miMe)
    vi.mocked(api.fetchMe).mockResolvedValue(miMe)
    renderApp('/settings')

    const distance = await screen.findByRole('radiogroup', { name: '距離' })
    await userEvent.click(within(distance).getByRole('radio', { name: 'マイル' }))

    expect(api.updateSettings).toHaveBeenCalledWith({ distanceUnit: 'mi' })
    expect(await screen.findByText('距離の単位をマイルにしました')).toBeInTheDocument()
    expect(within(distance).getByRole('radio', { name: 'マイル' })).toBeChecked()
  })

  test('保存している間は、選んだ単位を出し、ほかの単位を選べない', async () => {
    let finish: (me: typeof ME) => void = () => {}
    vi.mocked(api.updateSettings).mockReturnValue(
      new Promise((resolve) => {
        finish = resolve
      }),
    )
    const lbMe = { ...ME, weightUnit: 'lb' as const }
    vi.mocked(api.fetchMe).mockResolvedValue(lbMe)
    renderApp('/settings')

    const weight = await screen.findByRole('radiogroup', { name: '重量' })
    await userEvent.click(within(weight).getByRole('radio', { name: 'lb' }))

    expect(within(weight).getByRole('radio', { name: 'lb' })).toBeChecked()
    for (const radio of screen.getAllByRole('radio')) {
      expect(radio).toBeDisabled()
    }
    finish(lbMe)
    await waitFor(() => expect(within(weight).getByRole('radio', { name: 'kg' })).toBeEnabled())
    expect(within(weight).getByRole('radio', { name: 'lb' })).toBeChecked()
  })

  test('保存できなければ、お知らせで理由を出し、元の単位に戻る', async () => {
    vi.mocked(api.updateSettings).mockRejectedValue(new TypeError('Failed to fetch'))
    renderApp('/settings')

    const weight = await screen.findByRole('radiogroup', { name: '重量' })
    await userEvent.click(within(weight).getByRole('radio', { name: 'lb' }))

    expect(await screen.findByText(api.NETWORK_ERROR_MESSAGE)).toBeInTheDocument()
    expect(within(weight).getByRole('radio', { name: 'kg' })).toBeChecked()
    expect(within(weight).getByRole('radio', { name: 'lb' })).not.toBeChecked()
    expect(api.fetchMe).not.toHaveBeenCalled()
  })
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

describe('アカウント', () => {
  test('メールアドレスと確認済みかを出し、変更・編集・退会の画面へのリンクを出す', async () => {
    renderApp('/settings')

    const account = await screen.findByRole('region', { name: 'アカウント' })
    expect(within(account).getByText(ME.email)).toBeInTheDocument()
    expect(within(account).getByText('（確認済み）')).toBeInTheDocument()
    expect(
      within(account).queryByRole('button', { name: '確認メールを再送' }),
    ).not.toBeInTheDocument()
    expect(within(account).getByRole('link', { name: 'メールアドレスを変更' })).toHaveAttribute(
      'href',
      '/settings/email',
    )
    expect(within(account).getByRole('link', { name: 'パスワードを変更' })).toHaveAttribute(
      'href',
      '/settings/password',
    )
    expect(within(account).getByRole('link', { name: 'プロフィールを編集' })).toHaveAttribute(
      'href',
      '/settings/profile',
    )
    expect(screen.getByRole('link', { name: '退会する' })).toHaveAttribute(
      'href',
      '/settings/delete-account',
    )
  })

  test('未確認なら「（未確認）」と「確認メールを再送」を出す', async () => {
    startAs({ ...ME, emailVerified: false })
    vi.mocked(api.resendVerificationEmail).mockResolvedValue(undefined)
    renderApp('/settings')

    const account = await screen.findByRole('region', { name: 'アカウント' })
    expect(within(account).getByText('（未確認）')).toBeInTheDocument()
    await userEvent.click(within(account).getByRole('button', { name: '確認メールを再送' }))

    expect(api.resendVerificationEmail).toHaveBeenCalled()
    expect(await screen.findByText('確認メールを送りました')).toBeInTheDocument()
  })

  test('ログアウトすると、ログイン画面へ移る', async () => {
    vi.mocked(api.logout).mockResolvedValue(undefined)
    renderApp('/settings')

    await userEvent.click(await screen.findByRole('button', { name: 'ログアウト' }))

    expect(await screen.findByRole('heading', { level: 1, name: 'ログイン' })).toBeInTheDocument()
    expect(api.logout).toHaveBeenCalled()
  })
})
