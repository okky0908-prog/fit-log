import { type APIRequestContext, expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 目標一覧（S-23）。段階 3 の 3-1。ホームの今週のひとこと（S-10）から記録の画面の目標の欄（S-20）を見て（5 で足した）、ナビゲーションから開き、進行中・達成済みの目標と達成率・これまでの達成が出ること、
// 記録の保存の確定後の判定で達成済みになること、確認のあとに削除できること、アクセシビリティの違反がないことを確かめる（UC-40 の達成率のバー）

async function goalByApi(request: APIRequestContext, token: string, body: object) {
  const res = await request.post('/api/goals', {
    headers: { Authorization: `Bearer ${token}` },
    data: body,
  })
  expect(res.status(), await res.text()).toBe(201)
}

test('目標の一覧で達成率を見て、達成済みに移った目標を見て、削除できる', async ({
  page,
  request,
}) => {
  const user = newUser('goals')
  const token = await signupByApi(request, user)
  await goalByApi(request, token, {
    goalType: 'frequency',
    name: '週1日トレーニング',
    period: 'week',
    targetValue: 1,
    visibility: 'followers',
  })
  await goalByApi(request, token, {
    goalType: 'weight',
    name: 'ベンチプレス 60kg',
    targetValue: 60,
    weightUnit: 'kg',
    exerciseId: 1,
    visibility: 'private',
  })
  await goalByApi(request, token, {
    goalType: 'weight',
    name: 'ベンチプレス 100kg',
    targetValue: 100,
    weightUnit: 'kg',
    exerciseId: 1,
    deadline: '2099-12-31',
    visibility: 'private',
  })
  // ベンチプレス 60kg × 10回：週1日の目標と 60kg の目標を達成し、100kg の目標は 60%
  await workoutByApi(request, token, '', [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }])
  await login(page, user)

  // ホームの今週のひとこと（A-97）：今週 1日で、週1日の目標は 100%。押すと記録の画面の目標の欄（S-20）
  const thisWeek = page.getByRole('link', { name: /今週 1日 \/ 目標 1日/ })
  await expect(thisWeek).toContainText('100%')
  await expectNoA11yViolations(page)
  await thisWeek.click()
  const summary = page.getByRole('region', { name: '目標' })
  await expect(summary.getByRole('link', { name: /ベンチプレス 100kg/ })).toContainText('60%')
  await expectNoA11yViolations(page)

  await page.getByRole('navigation', { name: 'メイン' }).getByRole('link', { name: '目標' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '目標' })).toBeVisible()
  const bench100 = page.getByRole('article', { name: 'ベンチプレス 100kg' })
  await expect(bench100).toContainText('〜2099/12/31')
  await expect(bench100).toContainText('60/100kg')
  await expect(bench100).toContainText('60%')

  // 判定は記録の保存の確定後に別のスレッドで動くので、開き直しながら待つ
  const weekly = page.getByRole('article', { name: '週1日トレーニング' })
  await expect(async () => {
    await page.reload()
    await expect(weekly).toContainText('これまで：達成 1週 / 1週', { timeout: 1000 })
  }).toPass({ timeout: 5000 })
  await weekly.getByRole('button', { name: '履歴' }).click()
  await expect(weekly.getByRole('listitem')).toHaveCount(1)
  await expectNoA11yViolations(page)

  // 60kg の目標は達成済みに移る
  await expect(page.getByRole('article', { name: 'ベンチプレス 60kg' })).toHaveCount(0)
  await page.getByRole('tab', { name: '達成済み' }).click()
  await expect(page.getByRole('article', { name: 'ベンチプレス 60kg' })).toContainText(
    /達成 \d{4}\/\d{2}\/\d{2}/,
  )
  await expectNoA11yViolations(page)

  await page.getByRole('tab', { name: '進行中' }).click()
  await bench100.getByRole('button', { name: 'ベンチプレス 100kgのメニュー' }).click()
  await page.getByRole('menuitem', { name: '削除' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '削除する' }).click()
  await expect(page.getByText('目標を削除しました')).toBeVisible()
  await expect(bench100).toHaveCount(0)
})
