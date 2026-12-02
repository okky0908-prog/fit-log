import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-50 メールアドレスの変更（/settings/email。docs/screens.md、F-06・A-10）。
// 状態：入力中 → 送信中 → 送った（案内）／入力の誤り・パスワードの誤り・使われている（項目に出す）／送れない（上に出す）

const SENT = '新しいメールアドレスに確認のメールを送りました。リンクを開くと変更されます'

beforeEach(() => {
  startAs(ME)
  vi.mocked(api.changeEmail).mockReset()
})

async function openPage() {
  renderApp('/settings/email')
  expect(
    await screen.findByRole('heading', { level: 1, name: 'メールアドレスの変更' }),
  ).toBeInTheDocument()
  return {
    email: screen.getByLabelText('新しいメールアドレス'),
    password: screen.getByLabelText('今のパスワード'),
    submit: screen.getByRole('button', { name: '確認のメールを送る' }),
  }
}

async function fillAndSend(newEmail = ' new@example.com ', password = 'password123') {
  const fields = await openPage()
  await userEvent.type(fields.email, newEmail)
  await userEvent.type(fields.password, password)
  await userEvent.click(fields.submit)
  return fields
}

test('今のアドレスを出し、送ったら確認のメールを送った案内を出す（開くまで今のアドレスのまま）', async () => {
  vi.mocked(api.changeEmail).mockResolvedValue(undefined)
  await openPage()
  expect(screen.getByText(`今のメールアドレス：${ME.email}`)).toBeInTheDocument()

  await userEvent.type(screen.getByLabelText('新しいメールアドレス'), 'new@example.com')
  await userEvent.type(screen.getByLabelText('今のパスワード'), 'password123')
  await userEvent.click(screen.getByRole('button', { name: '確認のメールを送る' }))

  expect(await screen.findByText(SENT)).toBeInTheDocument()
  expect(api.changeEmail).toHaveBeenCalledWith('new@example.com', 'password123')
  expect(screen.queryByLabelText('新しいメールアドレス')).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('link', { name: '設定に戻る' }))
  expect(await screen.findByRole('heading', { level: 1, name: '設定' })).toBeInTheDocument()
})

test('入力の誤りは項目ごとに出し、API を呼ばない', async () => {
  const { email, password, submit } = await openPage()
  await userEvent.type(email, 'yamada')
  await userEvent.click(submit)

  expect(screen.getByText('メールアドレスの形式が正しくありません')).toBeInTheDocument()
  expect(screen.getByText('パスワードを入力してください')).toBeInTheDocument()
  expect(password).toHaveAttribute('aria-invalid', 'true')
  expect(api.changeEmail).not.toHaveBeenCalled()
})

test('今のパスワードが違えば、パスワードの欄に出し、入力は残す', async () => {
  vi.mocked(api.changeEmail).mockRejectedValue(
    new api.ApiError(400, 'INCORRECT_PASSWORD', 'パスワードが正しくありません'),
  )
  const { email, password } = await fillAndSend()

  expect(await screen.findByText('パスワードが正しくありません')).toBeInTheDocument()
  expect(password).toHaveAttribute('aria-invalid', 'true')
  // type="email" の入力欄は、前後の空白を値から除く
  expect(email).toHaveValue('new@example.com')
  expect(screen.getByRole('button', { name: '確認のメールを送る' })).toBeEnabled()
})

test.each([
  ['使われている', 409, 'ALREADY_REGISTERED', 'このメールアドレスはすでに登録されています'],
  ['今と同じ', 400, 'VALIDATION_FAILED', '今のメールアドレスと同じです'],
])('%sアドレスなら、新しいメールアドレスの欄に出す', async (_, status, code, message) => {
  vi.mocked(api.changeEmail).mockRejectedValue(
    new api.ApiError(status, code, 'エラー', [{ field: 'newEmail', message }]),
  )
  const { email } = await fillAndSend()

  expect(await screen.findByText(message)).toBeInTheDocument()
  expect(email).toHaveAttribute('aria-invalid', 'true')
})

test('送信の上限を超えたら、理由を上に出す', async () => {
  vi.mocked(api.changeEmail).mockRejectedValue(
    new api.ApiError(429, 'TOO_MANY_EMAILS', 'しばらく送れません'),
  )
  await fillAndSend()

  expect(await screen.findByRole('alert')).toHaveTextContent('しばらく送れません')
})

test('送っている間はボタンを押せない', async () => {
  vi.mocked(api.changeEmail).mockReturnValue(new Promise(() => {}))
  await fillAndSend()

  expect(screen.getByRole('button', { name: '送信中…' })).toBeDisabled()
})

test('キャンセルで設定に戻る', async () => {
  await openPage()

  await userEvent.click(screen.getByRole('link', { name: 'キャンセル' }))

  expect(await screen.findByRole('heading', { level: 1, name: '設定' })).toBeInTheDocument()
})
