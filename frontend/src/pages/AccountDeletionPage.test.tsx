import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-50 退会（/settings/delete-account。docs/screens.md、F-09・A-12）。
// 状態：入力中 → 送信中 → 退会した（ログイン画面へ）／パスワードの誤り（項目に出す）／通信の失敗（上に出す）

beforeEach(() => {
  startAs(ME)
  vi.mocked(api.deleteAccount).mockReset()
  vi.mocked(api.logout).mockReset()
})

async function openPage() {
  renderApp('/settings/delete-account')
  expect(await screen.findByRole('heading', { level: 1, name: '退会' })).toBeInTheDocument()
  return {
    password: screen.getByLabelText('パスワード'),
    submit: screen.getByRole('button', { name: '退会する' }),
  }
}

test('元に戻せないことを伝え、パスワードを入れて退会すると、ログイン画面へ移って「退会しました」と出す', async () => {
  vi.mocked(api.deleteAccount).mockResolvedValue(undefined)
  vi.mocked(api.logout).mockResolvedValue(undefined)
  const { password, submit } = await openPage()
  expect(
    screen.getByText('退会すると、記録・体重・目標などすべてのデータが削除され、元に戻せません'),
  ).toBeInTheDocument()

  await userEvent.type(password, 'password123')
  await userEvent.click(submit)

  expect(await screen.findByRole('heading', { level: 1, name: 'ログイン' })).toBeInTheDocument()
  expect(screen.getByText('退会しました')).toBeInTheDocument()
  expect(api.deleteAccount).toHaveBeenCalledWith('password123')
})

test('パスワードが空なら、エラーを出し、API を呼ばない', async () => {
  const { submit } = await openPage()

  await userEvent.click(submit)

  expect(screen.getByText('パスワードを入力してください')).toBeInTheDocument()
  expect(api.deleteAccount).not.toHaveBeenCalled()
})

test('パスワードが違えば、パスワードの欄に出し、退会しない', async () => {
  vi.mocked(api.deleteAccount).mockRejectedValue(
    new api.ApiError(400, 'INCORRECT_PASSWORD', 'パスワードが正しくありません'),
  )
  const { password, submit } = await openPage()
  await userEvent.type(password, 'wrong')
  await userEvent.click(submit)

  expect(await screen.findByText('パスワードが正しくありません')).toBeInTheDocument()
  expect(password).toHaveAttribute('aria-invalid', 'true')
  expect(screen.getByRole('heading', { level: 1, name: '退会' })).toBeInTheDocument()
  expect(api.logout).not.toHaveBeenCalled()
})

test('通信に失敗したら、理由を上に出し、もう一度押せる', async () => {
  vi.mocked(api.deleteAccount).mockRejectedValue(new TypeError('Failed to fetch'))
  const { password, submit } = await openPage()
  await userEvent.type(password, 'password123')
  await userEvent.click(submit)

  expect(await screen.findByRole('alert')).toHaveTextContent(api.NETWORK_ERROR_MESSAGE)
  expect(screen.getByRole('button', { name: '退会する' })).toBeEnabled()
})

test('送っている間はボタンを押せない', async () => {
  vi.mocked(api.deleteAccount).mockReturnValue(new Promise(() => {}))
  const { password, submit } = await openPage()
  await userEvent.type(password, 'password123')
  await userEvent.click(submit)

  expect(screen.getByRole('button', { name: '退会しています…' })).toBeDisabled()
})

test('キャンセルで設定に戻る', async () => {
  await openPage()

  await userEvent.click(screen.getByRole('link', { name: 'キャンセル' }))

  expect(await screen.findByRole('heading', { level: 1, name: '設定' })).toBeInTheDocument()
})
