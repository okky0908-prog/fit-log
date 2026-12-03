import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 単位の切り替え（UC-58。F-63、docs/test-plan.md 4.3）。設定で lb・マイルを選ぶと、表示がすぐ切り替わり、入力も lb でできる。
// lb で入力 → 保存 → 表示し直し → kg に切り替え、の流れで値がずれないこと

test('lb・マイルに切り替えると表示が切り替わり、lb で入れた体重は kg に戻しても値がずれない（UC-58）', async ({
  page,
  request,
}) => {
  const user = newUser('units')
  const token = await signupByApi(request, user)
  // ベンチプレス（ID 1）60kg × 10回、ランニング（ID 48）5km 30分
  const workoutId = await workoutByApi(request, token, '単位の確認', [
    { exerciseId: 1, sets: [{ weight: 60, reps: 10 }] },
    { exerciseId: 48, sets: [{ durationSec: 1800, distance: 5 }] },
  ])
  await login(page, user)
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText('60kg × 10回')).toBeVisible()

  await page.goto('/settings')
  const units = page.getByRole('region', { name: '単位' })
  // 選んだ単位は、保存を始めた次の描画で選ばれた状態になるので、check() ではなく click() で押して待つ
  const lb = units.getByRole('radiogroup', { name: '重量' }).getByRole('radio', { name: 'lb' })
  await lb.click()
  await expect(page.getByText('重量の単位を lb にしました')).toBeVisible()
  await expect(lb).toBeChecked()
  const mile = units
    .getByRole('radiogroup', { name: '距離' })
    .getByRole('radio', { name: 'マイル' })
  await mile.click()
  await expect(page.getByText('距離の単位をマイルにしました')).toBeVisible()
  await expect(mile).toBeChecked()
  await expectNoA11yViolations(page)

  // 60kg ＝ 132.27…lb → 0.5 単位に丸めて 132.5lb、5km ＝ 3.11 マイル
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText('132.5lb × 10回')).toBeVisible()
  await expect(page.getByText(/3\.11mi/)).toBeVisible()

  // 体重を lb で入れる：135.0lb → 保存は 61.235kg → 表示し直すと 135.0lb
  await page.goto('/body')
  await page.getByLabel('体重（lb）').fill('135.0')
  await page.getByRole('button', { name: '記録する' }).click()
  const list = page.getByRole('region', { name: '記録の一覧' })
  await expect(list.getByText('135.0lb')).toBeVisible()
  await page.reload()
  await expect(page.getByRole('region', { name: '記録の一覧' }).getByText('135.0lb')).toBeVisible()

  // kg に戻すと 61.2kg、記録の詳細も 60kg に戻る
  await page.goto('/settings')
  await page
    .getByRole('region', { name: '単位' })
    .getByRole('radiogroup', { name: '重量' })
    .getByRole('radio', { name: 'kg' })
    .click()
  await expect(page.getByText('重量の単位を kg にしました')).toBeVisible()
  await page.goto('/body')
  await expect(page.getByRole('region', { name: '記録の一覧' }).getByText('61.2kg')).toBeVisible()
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText('60kg × 10回')).toBeVisible()
})
