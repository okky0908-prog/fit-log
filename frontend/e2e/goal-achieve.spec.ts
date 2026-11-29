import { expect, test } from '@playwright/test'
import {
  expectNoA11yViolations,
  expectNotification,
  login,
  newUser,
  signupByApi,
} from './support.ts'

// 段階 3 の E2E：目標を作り、記録で達成して通知が届く（docs/test-plan.md 8章、UC-41）。
// 目標の作成の画面（S-24）で重量の目標を作り、記録の作成の画面（S-13）から目標の重さを記録すると、保存の確定後に別のスレッドで
// 達成と判定され、通知（S-30）が届く。通知を押すと目標一覧（S-23）の「達成済み」のタブが開く。
// 他人の目標を応援する（UC-43）は goal-cheer.spec.ts、ホームの今週のひとことと記録の画面の目標の欄は goals.spec.ts で確かめる

test('重量の目標を作り、目標の重さを記録すると達成の通知が届き、押すと達成済みの目標が出る', async ({
  page,
  request,
}) => {
  const user = newUser('achiever')
  await signupByApi(request, user)
  await login(page, user)

  // 目標の作成の画面：ベンチプレス 60kg の重量の目標
  await page.getByRole('navigation', { name: 'メイン' }).getByRole('link', { name: '目標' }).click()
  await page.getByRole('link', { name: '＋ 目標を作る' }).first().click()
  await page.getByRole('radio', { name: /^重量/ }).check()
  await page.getByRole('button', { name: '種目を選ぶ' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await page.getByLabel('目標（kg）').fill('60')
  await expect(page.getByLabel('名前')).toHaveValue('ベンチプレス 60kg')
  await page.getByRole('button', { name: '保存する' }).click()
  await expect(page.getByRole('article', { name: 'ベンチプレス 60kg' })).toContainText('0/60kg')

  // 記録の作成の画面：ベンチプレス 60kg × 5回
  await page
    .getByRole('link', { name: /記録する/ })
    .first()
    .click()
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await page.getByLabel('1セット目の重量（kg）').fill('60')
  await page.getByLabel('1セット目の回数').fill('5')
  await page.getByRole('button', { name: '投稿する' }).click()
  await expect(page).toHaveURL(/\/workouts\/\d+$/)

  // 達成の通知が届き、押すと目標一覧の「達成済み」のタブが開く
  const message = '目標「ベンチプレス 60kg」を達成しました'
  await expectNotification(page, message)
  await expectNoA11yViolations(page)
  await page.getByText(message).click()
  await expect(page).toHaveURL(/\/goals\?tab=achieved$/)
  await expect(page.getByRole('tab', { name: '達成済み' })).toHaveAttribute('aria-selected', 'true')
  const achieved = page.getByRole('article', { name: 'ベンチプレス 60kg' })
  await expect(achieved).toContainText(/達成 \d{4}\/\d{2}\/\d{2}/)
  await expect(achieved).toContainText('100%')
  await expectNoA11yViolations(page)

  // 進行中のタブからは消えている
  await page.getByRole('tab', { name: '進行中' }).click()
  await expect(page.getByRole('article', { name: 'ベンチプレス 60kg' })).toHaveCount(0)
})
