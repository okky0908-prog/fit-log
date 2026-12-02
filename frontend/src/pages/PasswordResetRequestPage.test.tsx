import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-03 パスワードのリセット（申請）（docs/screens.md）。状態：入力中 → 送信中 → 送った（同じ案内）／失敗（文言を出し、入力は残す）

const SENT =
  '入力したメールアドレスが登録されていれば、再設定のリンクを送りました。30分以内に開いてください'

beforeEach(() => {
  startAs(null)
  vi.mocked(api.requestPasswordReset).mockReset()
})

async function openPage() {
  renderApp('/password-reset')
  return {
    email: await screen.findByLabelText('メールアドレス'),
    submit: screen.getByRole('button', { name: 'メールを送る' }),
  }
}

test('ログイン画面の「パスワードを忘れた方」から開ける', async () => {
  renderApp('/login')

  await userEvent.click(await screen.findByRole('link', { name: 'パスワードを忘れた方' }))

  expect(
    await screen.findByRole('heading', { level: 1, name: 'パスワードのリセット' }),
  ).toBeInTheDocument()
  expect(
    screen.getByText(
      '登録したメールアドレスを入力すると、パスワードを再設定するためのリンクをお送りします。',
    ),
  ).toBeInTheDocument()
})

test('空のまま送ると、エラーを出し、API を呼ばない', async () => {
  const { email, submit } = await openPage()

  await userEvent.click(submit)

  expect(screen.getByText('メールアドレスを入力してください')).toBeInTheDocument()
  expect(email).toHaveAttribute('aria-invalid', 'true')
  expect(api.requestPasswordReset).not.toHaveBeenCalled()
})

test('前後の空白を除いて送り、送ったら登録されているかどうかに関係なく同じ案内を出す', async () => {
  vi.mocked(api.requestPasswordReset).mockResolvedValue(undefined)
  const { email, submit } = await openPage()

  await userEvent.type(email, ` ${ME.email} `)
  await userEvent.click(submit)

  expect(await screen.findByText(SENT)).toBeInTheDocument()
  expect(api.requestPasswordReset).toHaveBeenCalledWith(ME.email)
  expect(screen.queryByLabelText('メールアドレス')).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('link', { name: 'ログインに戻る' }))
  expect(await screen.findByRole('heading', { level: 1, name: 'ログイン' })).toBeInTheDocument()
})

test('送っている間はボタンを押せない（2回送らない）', async () => {
  vi.mocked(api.requestPasswordReset).mockReturnValue(new Promise(() => {}))
  const { email, submit } = await openPage()

  await userEvent.type(email, ME.email)
  await userEvent.click(submit)

  expect(screen.getByRole('button', { name: '送信中…' })).toBeDisabled()
})

test('通信に失敗したら理由を出し、入力は残す', async () => {
  vi.mocked(api.requestPasswordReset).mockRejectedValue(new TypeError('Failed to fetch'))
  const { email, submit } = await openPage()

  await userEvent.type(email, ME.email)
  await userEvent.click(submit)

  expect(await screen.findByRole('alert')).toHaveTextContent(api.NETWORK_ERROR_MESSAGE)
  expect(email).toHaveValue(ME.email)
  expect(screen.getByRole('button', { name: 'メールを送る' })).toBeEnabled()
  expect(screen.queryByText(SENT)).not.toBeInTheDocument()
})

test('ログイン済みならホームへ移る', async () => {
  startAs(ME)
  renderApp('/password-reset')

  expect(await screen.findByRole('heading', { level: 1, name: 'ホーム' })).toBeInTheDocument()
})
