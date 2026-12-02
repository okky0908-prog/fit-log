import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-04 パスワードの再設定（docs/screens.md）。状態：入力中 → 送信中 → 変更した（ログイン画面へ）／使えないリンク／入力の誤り／通信の失敗

const UNUSABLE = 'このリンクは使えません。もう一度リセットを申請してください'

beforeEach(() => {
  startAs(null)
  vi.mocked(api.resetPassword).mockReset()
  vi.mocked(api.logout).mockReset()
})

afterEach(() => {
  document.head.querySelectorAll('meta[name="referrer"]').forEach((meta) => meta.remove())
})

async function openPage(path = '/password-reset/confirm?token=token-1') {
  renderApp(path)
  return {
    password: await screen.findByLabelText('新しいパスワード'),
    confirm: screen.getByLabelText('新しいパスワード（確認）'),
    submit: screen.getByRole('button', { name: 'パスワードを変更する' }),
  }
}

test('新しいパスワードを決めると、トークンと一緒に送り、ログイン画面へ移って案内を出す', async () => {
  vi.mocked(api.resetPassword).mockResolvedValue(undefined)
  const { password, confirm, submit } = await openPage()
  expect(
    screen.getByRole('heading', { level: 1, name: '新しいパスワードの設定' }),
  ).toBeInTheDocument()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(await screen.findByRole('heading', { level: 1, name: 'ログイン' })).toBeInTheDocument()
  expect(
    screen.getByText('パスワードを変更しました。新しいパスワードでログインしてください'),
  ).toBeInTheDocument()
  expect(api.resetPassword).toHaveBeenCalledWith('token-1', 'new-password-456')
})

test('ログインしたまま開いても、変更したらログアウトしてログイン画面へ移る', async () => {
  startAs(ME)
  vi.mocked(api.resetPassword).mockResolvedValue(undefined)
  vi.mocked(api.logout).mockResolvedValue(undefined)
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(await screen.findByRole('heading', { level: 1, name: 'ログイン' })).toBeInTheDocument()
  expect(api.logout).toHaveBeenCalled()
})

test('入力の誤りは項目ごとに出し、API を呼ばない', async () => {
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, '1234567')
  await userEvent.type(confirm, '7654321')
  await userEvent.click(submit)

  expect(screen.getByText('パスワードは8文字以上で入力してください')).toBeInTheDocument()
  expect(screen.getByText('パスワードが一致しません')).toBeInTheDocument()
  expect(password).toHaveAttribute('aria-invalid', 'true')
  expect(api.resetPassword).not.toHaveBeenCalled()
})

test('リンクが使えなければ（期限切れ・使用済み・不正）、申請し直す案内と S-03 へのリンクを出す', async () => {
  vi.mocked(api.resetPassword).mockRejectedValue(
    new api.ApiError(400, 'INVALID_TOKEN', 'このリンクは使えません'),
  )
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(await screen.findByText(UNUSABLE)).toBeInTheDocument()
  expect(screen.queryByLabelText('新しいパスワード')).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('link', { name: 'パスワードのリセットを申請する' }))
  expect(
    await screen.findByRole('heading', { level: 1, name: 'パスワードのリセット' }),
  ).toBeInTheDocument()
})

test('URL にトークンがなければ、入力欄を出さずに使えないと伝える', async () => {
  renderApp('/password-reset/confirm')

  expect(await screen.findByText(UNUSABLE)).toBeInTheDocument()
  expect(screen.queryByLabelText('新しいパスワード')).not.toBeInTheDocument()
  expect(screen.getByRole('link', { name: 'パスワードのリセットを申請する' })).toHaveAttribute(
    'href',
    '/password-reset',
  )
})

test('サーバーの入力チェックで止まったら、その文言を項目に出す（リンクはまだ使える）', async () => {
  vi.mocked(api.resetPassword).mockRejectedValue(
    new api.ApiError(400, 'VALIDATION_FAILED', '入力内容に誤りがあります', [
      { field: 'newPassword', message: 'パスワードは72文字以内で入力してください' },
    ]),
  )
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(await screen.findByText('パスワードは72文字以内で入力してください')).toBeInTheDocument()
  expect(password).toHaveAttribute('aria-invalid', 'true')
  expect(screen.getByRole('button', { name: 'パスワードを変更する' })).toBeEnabled()
})

test('通信に失敗したら理由を出し、入力は残す', async () => {
  vi.mocked(api.resetPassword).mockRejectedValue(new TypeError('Failed to fetch'))
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(await screen.findByRole('alert')).toHaveTextContent(api.NETWORK_ERROR_MESSAGE)
  expect(password).toHaveValue('new-password-456')
  expect(screen.getByRole('button', { name: 'パスワードを変更する' })).toBeEnabled()
})

test('送っている間はボタンを押せない（2回送らない）', async () => {
  vi.mocked(api.resetPassword).mockReturnValue(new Promise(() => {}))
  const { password, confirm, submit } = await openPage()

  await userEvent.type(password, 'new-password-456')
  await userEvent.type(confirm, 'new-password-456')
  await userEvent.click(submit)

  expect(screen.getByRole('button', { name: '変更中…' })).toBeDisabled()
})

test('開いている間は、トークンがほかのサイトに渡らないよう Referrer-Policy を no-referrer にする', async () => {
  await openPage()

  expect(document.head.querySelector('meta[name="referrer"]')).toHaveAttribute(
    'content',
    'no-referrer',
  )
})
