import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi } from './support.ts'

// E2E の1本目（docs/test-plan.md 8.1：E2E の起動と Playwright は「ログイン画面が開く」1本から）

test('ログインしていなければ、ログイン画面が開き、アクセシビリティの違反がない', async ({
  page,
}) => {
  await page.goto('/')

  await expect(page).toHaveURL(/\/login$/)
  await expect(page.getByRole('heading', { level: 1, name: 'ログイン' })).toBeVisible()
  await expect(page.getByLabel('メールアドレス')).toBeVisible()
  await expect(page.getByLabel('パスワード')).toBeVisible()
  await expectNoA11yViolations(page)
})

test('一度ログインすれば、同じブラウザで開き直してもログインしたまま（UC-07）', async ({
  page,
  context,
  request,
}) => {
  const user = newUser('revisit')
  await signupByApi(request, user)
  await login(page, user)
  await page.close()

  // 新しいタブで開き直す。アクセストークンは画面のメモリーにしかないので、リフレッシュトークンの Cookie で取り直す
  const reopened = await context.newPage()
  await reopened.goto('/settings')
  await expect(reopened.getByRole('heading', { level: 1, name: '設定' })).toBeVisible()
  await expect(reopened).toHaveURL(/\/settings$/)
})
