import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-50 パスワードの変更（/settings/password。docs/screens.md、F-07・A-11）。
// 状態：入力中 → 送信中 → 変更した（設定へ戻り案内）／入力の誤り・今のパスワードの誤り（項目に出す）／通信の失敗（上に出す）

beforeEach(() => {
  startAs(ME)
  vi.mocked(api.changePassword).mockReset()
})

async function openPage() {
  renderApp('/settings/password')
  expect(
    await screen.findByRole('heading', { level: 1, name: 'パスワードの変更' }),
  ).toBeInTheDocument()
  return {
    current: screen.getByLabelText('今のパスワード'),
    next: screen.getByLabelText('新しいパスワード'),
    confirm: screen.getByLabelText('新しいパスワード（確認）'),
    submit: screen.getByRole('button', { name: '変更する' }),
  }
}

async function fillAndSend() {
  const fields = await openPage()
  await userEvent.type(fields.current, 'password123')
  await userEvent.type(fields.next, 'new-password-456')
  await userEvent.type(fields.confirm, 'new-password-456')
  await userEvent.click(fields.submit)
  return fields
}

test('変更したら、設定に戻り、ほかの端末ではログアウトされると伝える', async () => {
  vi.mocked(api.changePassword).mockResolvedValue({ accessToken: 'changed', user: ME })
  await fillAndSend()

  expect(await screen.findByRole('heading', { level: 1, name: '設定' })).toBeInTheDocument()
  expect(
    screen.getByText('パスワードを変更しました。ほかの端末ではログアウトされます'),
  ).toBeInTheDocument()
  expect(api.changePassword).toHaveBeenCalledWith('password123', 'new-password-456')
})

test('入力の誤りは項目ごとに出し、API を呼ばない', async () => {
  const { next, confirm, submit } = await openPage()
  await userEvent.type(next, '1234567')
  await userEvent.type(confirm, '7654321')
  await userEvent.click(submit)

  expect(screen.getByText('今のパスワードを入力してください')).toBeInTheDocument()
  expect(screen.getByText('パスワードは8文字以上で入力してください')).toBeInTheDocument()
  expect(screen.getByText('パスワードが一致しません')).toBeInTheDocument()
  expect(api.changePassword).not.toHaveBeenCalled()
})

test('今のパスワードが違えば、今のパスワードの欄に出し、入力は残す', async () => {
  vi.mocked(api.changePassword).mockRejectedValue(
    new api.ApiError(400, 'INCORRECT_PASSWORD', 'パスワードが正しくありません'),
  )
  const { current, next } = await fillAndSend()

  expect(await screen.findByText('パスワードが正しくありません')).toBeInTheDocument()
  expect(current).toHaveAttribute('aria-invalid', 'true')
  expect(next).toHaveValue('new-password-456')
  expect(screen.getByRole('button', { name: '変更する' })).toBeEnabled()
})

test('サーバーの入力チェックで止まったら、その文言を新しいパスワードの欄に出す', async () => {
  vi.mocked(api.changePassword).mockRejectedValue(
    new api.ApiError(400, 'VALIDATION_FAILED', '入力内容に誤りがあります', [
      { field: 'newPassword', message: 'パスワードは72文字以内で入力してください' },
    ]),
  )
  const { next } = await fillAndSend()

  expect(await screen.findByText('パスワードは72文字以内で入力してください')).toBeInTheDocument()
  expect(next).toHaveAttribute('aria-invalid', 'true')
})

test('通信に失敗したら、理由を上に出す', async () => {
  vi.mocked(api.changePassword).mockRejectedValue(new TypeError('Failed to fetch'))
  await fillAndSend()

  expect(await screen.findByRole('alert')).toHaveTextContent(api.NETWORK_ERROR_MESSAGE)
})

test('送っている間はボタンを押せない', async () => {
  vi.mocked(api.changePassword).mockReturnValue(new Promise(() => {}))
  await fillAndSend()

  expect(screen.getByRole('button', { name: '変更中…' })).toBeDisabled()
})
