import { expect, test } from '@playwright/test'
import {
  bodyRecordByApi,
  expectNoA11yViolations,
  login,
  newUser,
  signupByApi,
  todayInTokyo,
  workoutByApi,
} from './support.ts'

// 消費カロリーの目安（UC-34。F-86）。自分の記録の詳細と、記録（ダッシュボード）の週間に出て、他人には出ないこと

test('体重を記録すると、自分の記録の詳細と週間の集計に消費カロリーの目安が出て、他人には出ない（UC-34）', async ({
  page,
  request,
}) => {
  const me = newUser('kcal')
  const other = newUser('kcalx')
  const token = await signupByApi(request, me)
  await signupByApi(request, other)
  // ランニング（ID 48）8km を 1時間：8.0km/時 → METs 8.3。70kg なら 8.3 × 70 × 1 × 1.05 ＝ 610.05 → 610
  const workoutId = await workoutByApi(request, token, '朝ラン', [
    { exerciseId: 48, sets: [{ durationSec: 3600, distance: 8 }] },
  ])
  await login(page, me)

  // 体重の記録がなければ、記録するよう案内する
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText('体重を記録すると消費カロリーの目安が表示されます')).toBeVisible()
  await expect(page.getByRole('link', { name: '体重を記録する' })).toHaveAttribute('href', '/body')

  await bodyRecordByApi(request, token, todayInTokyo(), 70)
  await page.reload()
  await expect(page.getByText('🔥 消費カロリーの目安 約 610kcal')).toBeVisible()
  await expect(
    page.getByText('有酸素の分だけの目安です。トレーニング時間を入れると筋トレの分も計算します'),
  ).toBeVisible()
  await expectNoA11yViolations(page)

  await page.goto('/records')
  const stats = page.getByRole('region', { name: '集計' })
  await expect(stats.getByText('約 610kcal')).toBeVisible()
  await expectNoA11yViolations(page)

  // 他人には、公開の記録でも出さない
  await page.context().clearCookies()
  await login(page, other)
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText('朝ラン')).toBeVisible()
  await expect(page.getByText(/消費カロリー/)).toHaveCount(0)
})
