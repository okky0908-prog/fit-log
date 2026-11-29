import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { UserListItem } from '../lib/api/types'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-43 フォローのリクエスト一覧（docs/screens.md、F-54〜F-56）

function requester(username: string, displayName: string): UserListItem {
  return {
    username,
    displayName,
    iconUrl: null,
    isPrivate: false,
    bio: 'ランニング好きです',
    followStatus: 'none',
    me: false,
  }
}

const SUZUKI = requester('suzuki', '鈴木一郎')
const SATO = requester('sato', '佐藤花子')
const LOCKED_ME = { ...ME, isPrivate: true }

beforeEach(() => {
  vi.mocked(api.fetchFollowRequests).mockReset()
  vi.mocked(api.approveFollowRequest).mockReset()
  vi.mocked(api.rejectFollowRequest).mockReset()
  startAs(LOCKED_ME)
})

describe('一覧', () => {
  test('自分へのリクエストを出し、続きを読み込める', async () => {
    vi.mocked(api.fetchFollowRequests)
      .mockResolvedValueOnce({ items: [SUZUKI], nextCursor: 'next', hasNext: true })
      .mockResolvedValueOnce({ items: [SATO], nextCursor: null, hasNext: false })
    renderApp('/follow-requests')

    expect(
      await screen.findByRole('button', { name: 'フォローのリクエスト（戻る）' }),
    ).toBeInTheDocument()
    const row = (await screen.findByText('鈴木一郎')).closest('li') as HTMLElement
    expect(row).toHaveTextContent('@suzuki')
    expect(row).toHaveTextContent('ランニング好きです')
    expect(within(row).getByRole('button', { name: '鈴木一郎さんを承認' })).toBeInTheDocument()
    expect(within(row).getByRole('button', { name: '鈴木一郎さんを拒否' })).toBeInTheDocument()
    // フォローボタンの代わりに承認・拒否を出す
    expect(within(row).queryByRole('button', { name: /フォロー/ })).not.toBeInTheDocument()
    expect(api.fetchFollowRequests).toHaveBeenCalledWith(undefined)

    await userEvent.click(screen.getByRole('button', { name: 'さらに表示' }))
    expect(await screen.findByText('佐藤花子')).toBeInTheDocument()
    expect(api.fetchFollowRequests).toHaveBeenLastCalledWith('next')
  })

  test('0件なら「フォローのリクエストはありません」', async () => {
    vi.mocked(api.fetchFollowRequests).mockResolvedValue({
      items: [],
      nextCursor: null,
      hasNext: false,
    })
    renderApp('/follow-requests')

    expect(await screen.findByText('フォローのリクエストはありません')).toBeInTheDocument()
  })

  test('鍵アカウントでなければ、設定へ案内する', async () => {
    startAs(ME)
    vi.mocked(api.fetchFollowRequests).mockResolvedValue({
      items: [],
      nextCursor: null,
      hasNext: false,
    })
    const { router } = renderApp('/follow-requests')

    expect(
      await screen.findByText('鍵アカウントにすると、フォローを承認制にできます'),
    ).toBeInTheDocument()
    expect(screen.queryByText('フォローのリクエストはありません')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('link', { name: '設定へ' }))
    expect(router.state.location.pathname).toBe('/settings')
  })
})

describe('承認・拒否', () => {
  beforeEach(() => {
    vi.mocked(api.fetchFollowRequests).mockResolvedValue({
      items: [SUZUKI, SATO],
      nextCursor: null,
      hasNext: false,
    })
  })

  test('承認すると行を消す', async () => {
    vi.mocked(api.approveFollowRequest).mockResolvedValue(undefined)
    renderApp('/follow-requests')

    await userEvent.click(await screen.findByRole('button', { name: '鈴木一郎さんを承認' }))

    expect(api.approveFollowRequest).toHaveBeenCalledWith('suzuki')
    await waitFor(() => expect(screen.queryByText('鈴木一郎')).not.toBeInTheDocument())
    expect(screen.getByText('佐藤花子')).toBeInTheDocument()
  })

  test('拒否は確認してから行を消す。キャンセルなら何もしない', async () => {
    vi.mocked(api.rejectFollowRequest).mockResolvedValue(undefined)
    renderApp('/follow-requests')

    await userEvent.click(await screen.findByRole('button', { name: '鈴木一郎さんを拒否' }))
    let dialog = screen.getByRole('dialog', { name: '鈴木一郎さんのリクエストを拒否しますか？' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'キャンセル' }))
    expect(api.rejectFollowRequest).not.toHaveBeenCalled()
    expect(screen.getByText('鈴木一郎')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: '鈴木一郎さんを拒否' }))
    dialog = screen.getByRole('dialog', { name: '鈴木一郎さんのリクエストを拒否しますか？' })
    await userEvent.click(within(dialog).getByRole('button', { name: '拒否する' }))

    expect(api.rejectFollowRequest).toHaveBeenCalledWith('suzuki')
    await waitFor(() => expect(screen.queryByText('鈴木一郎')).not.toBeInTheDocument())
  })

  test('取り消されたあとなら、お知らせを出して行を消す', async () => {
    vi.mocked(api.approveFollowRequest).mockRejectedValue(
      new api.ApiError(404, 'FOLLOW_REQUEST_NOT_FOUND', 'フォローのリクエストが見つかりません'),
    )
    renderApp('/follow-requests')

    await userEvent.click(await screen.findByRole('button', { name: '鈴木一郎さんを承認' }))

    expect(await screen.findByText('フォローのリクエストが見つかりません')).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByText('鈴木一郎')).not.toBeInTheDocument())
  })

  test('通信に失敗したら、お知らせを出し、行は残す。送信中は押せない', async () => {
    let fail: (error: Error) => void = () => {}
    vi.mocked(api.approveFollowRequest).mockReturnValue(
      new Promise((_resolve, reject) => (fail = reject)),
    )
    renderApp('/follow-requests')

    const approve = await screen.findByRole('button', { name: '鈴木一郎さんを承認' })
    await userEvent.click(approve)
    expect(approve).toBeDisabled()
    expect(screen.getByRole('button', { name: '鈴木一郎さんを拒否' })).toBeDisabled()
    fail(new TypeError('Failed to fetch'))

    expect(await screen.findByText(api.NETWORK_ERROR_MESSAGE)).toBeInTheDocument()
    expect(screen.getByText('鈴木一郎')).toBeInTheDocument()
    await waitFor(() => expect(approve).toBeEnabled())
  })
})
