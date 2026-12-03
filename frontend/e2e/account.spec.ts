import { expect, test } from '@playwright/test'
import {
  expectNoA11yViolations,
  linkInMail,
  login,
  logout,
  newUser,
  signupByApi,
} from './support.ts'

// アカウント管理（段階 5）。パスワードのリセット（UC-04）・パスワードとメールアドレスの変更（UC-05）・退会（UC-06）を、
// Mailpit に届いたメールのリンクと、2 つの端末（ブラウザのコンテキスト）で確かめる

test('パスワードを忘れたら、メールのリンクから再設定し、新しいパスワードでログインできる。ほかの端末はログアウトされる（UC-04）', async ({
  page,
  browser,
  request,
}) => {
  const user = newUser('reset')
  await signupByApi(request, user)
  // ほかの端末でログインしておく
  const other = await browser.newContext()
  const otherPage = await other.newPage()
  await login(otherPage, user)

  await page.goto('/login')
  await page.getByRole('link', { name: 'パスワードを忘れた方' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'パスワードのリセット' })).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByLabel('メールアドレス').fill(user.email)
  await page.getByRole('button', { name: 'メールを送る' }).click()
  await expect(page.getByText(/再設定のリンクを送りました。30分以内に開いてください/)).toBeVisible()

  await page.goto(await linkInMail(request, user.email, '/password-reset/confirm'))
  await expect(
    page.getByRole('heading', { level: 1, name: '新しいパスワードの設定' }),
  ).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByLabel('新しいパスワード', { exact: true }).fill('new-password-456')
  await page.getByLabel('新しいパスワード（確認）').fill('new-password-456')
  await page.getByRole('button', { name: 'パスワードを変更する' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'ログイン' })).toBeVisible()
  await expect(
    page.getByText('パスワードを変更しました。新しいパスワードでログインしてください'),
  ).toBeVisible()

  await login(page, { ...user, password: 'new-password-456' })
  await expect(page.getByRole('heading', { level: 1, name: 'ホーム' })).toBeVisible()
  // ほかの端末は、読み込み直すとログイン画面へ移る（リフレッシュトークンが使えない）
  await otherPage.reload()
  await expect(otherPage).toHaveURL(/\/login$/)
  await other.close()
})

test('パスワードを変えると、ほかの端末はログアウトされ、変えた端末はログインしたまま（UC-05）', async ({
  page,
  browser,
  request,
}) => {
  const user = newUser('chpass')
  await signupByApi(request, user)
  const other = await browser.newContext()
  const otherPage = await other.newPage()
  await login(otherPage, user)
  await login(page, user)

  await page.goto('/settings')
  await page.getByRole('link', { name: 'パスワードを変更' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'パスワードの変更' })).toBeVisible()
  await expectNoA11yViolations(page)
  // 今のパスワードが違えば、その欄に出る
  await page.getByLabel('今のパスワード').fill('wrong-password')
  await page.getByLabel('新しいパスワード', { exact: true }).fill('new-password-456')
  await page.getByLabel('新しいパスワード（確認）').fill('new-password-456')
  await page.getByRole('button', { name: '変更する' }).click()
  await expect(page.getByText('パスワードが正しくありません')).toBeVisible()
  await page.getByLabel('今のパスワード').fill(user.password)
  await page.getByRole('button', { name: '変更する' }).click()

  await expect(page.getByRole('heading', { level: 1, name: '設定' })).toBeVisible()
  await expect(
    page.getByText('パスワードを変更しました。ほかの端末ではログアウトされます'),
  ).toBeVisible()
  // 変えた端末は、読み込み直してもログインしたまま（新しいリフレッシュトークンの Cookie を受け取っている）
  await page.reload()
  await expect(page.getByRole('heading', { level: 1, name: '設定' })).toBeVisible()
  await otherPage.reload()
  await expect(otherPage).toHaveURL(/\/login$/)
  await other.close()

  // 設定の画面でログアウトしたので、ログインし直すと設定の画面に戻る
  await logout(page)
  await login(page, { ...user, password: 'new-password-456' })
  await expect(page.getByRole('heading', { level: 1, name: '設定' })).toBeVisible()
})

test('メールアドレスの変更は、新しいアドレスに届いたリンクを開いたときに変わる（UC-05）', async ({
  page,
  request,
}) => {
  const user = newUser('chmail')
  const next = newUser('chmail2').email
  await signupByApi(request, user)
  await login(page, user)

  await page.goto('/settings')
  const account = page.getByRole('region', { name: 'アカウント' })
  await expect(account.getByText(user.email)).toBeVisible()
  await expectNoA11yViolations(page)
  await account.getByRole('link', { name: 'メールアドレスを変更' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'メールアドレスの変更' })).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByLabel('新しいメールアドレス').fill(next)
  await page.getByLabel('今のパスワード').fill(user.password)
  await page.getByRole('button', { name: '確認のメールを送る' }).click()
  await expect(
    page.getByText('新しいメールアドレスに確認のメールを送りました。リンクを開くと変更されます'),
  ).toBeVisible()

  // リンクを開くまでは、今のアドレスのまま
  await page.goto('/settings')
  await expect(page.getByRole('region', { name: 'アカウント' }).getByText(user.email)).toBeVisible()

  await page.goto(await linkInMail(request, next, '/verify-email'))
  await expect(page.getByText('メールアドレスを変更しました')).toBeVisible()
  await page.goto('/settings')
  const changed = page.getByRole('region', { name: 'アカウント' })
  await expect(changed.getByText(next)).toBeVisible()
  await expect(changed.getByText('（確認済み）')).toBeVisible()

  // 新しいアドレスでログインできる（設定の画面でログアウトしたので、設定の画面に戻る）
  await logout(page)
  await login(page, { ...user, email: next })
  await expect(page.getByRole('region', { name: 'アカウント' }).getByText(next)).toBeVisible()
})

test('退会すると、ログイン画面に戻り、同じメールアドレスとパスワードではログインできない（UC-06）', async ({
  page,
  request,
}) => {
  const user = newUser('leave')
  await signupByApi(request, user)
  await login(page, user)

  await page.goto('/settings')
  await page.getByRole('link', { name: '退会する' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '退会' })).toBeVisible()
  await expect(
    page.getByText('退会すると、記録・体重・目標などすべてのデータが削除され、元に戻せません'),
  ).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByLabel('パスワード').fill(user.password)
  await page.getByRole('button', { name: '退会する' }).click()

  await expect(page.getByRole('heading', { level: 1, name: 'ログイン' })).toBeVisible()
  await expect(page.getByText('退会しました')).toBeVisible()
  await page.getByLabel('メールアドレス').fill(user.email)
  await page.getByLabel('パスワード').fill(user.password)
  await page.getByRole('button', { name: 'ログイン' }).click()
  await expect(page.getByRole('alert')).toHaveText(
    'メールアドレスまたはパスワードが正しくありません',
  )
})
