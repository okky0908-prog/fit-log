import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 記録の複製と前回の記録（F-19）。段階 4 の 3-4。自分の記録の「この記録を複製」で同じ種目とセットの記録を投稿でき、
// 記録の作成の画面の「⧉ 前回の記録」で直近の記録の種目とセットを入れられること、アクセシビリティの違反がないことを確かめる（UC-14）

test('この記録を複製して投稿し、前回の記録から種目とセットを入れられる', async ({
  page,
  request,
}) => {
  const user = newUser('copier')
  const token = await signupByApi(request, user)
  const id = await workoutByApi(request, token, '元の記録', [
    {
      exerciseId: 1,
      sets: [
        { weight: 60, reps: 10 },
        { weight: 70, reps: 5 },
      ],
    },
  ])
  await login(page, user)

  // 複製：種目とセットだけを入れ、ひとことは空
  await page.goto(`/workouts/${id}`)
  await page.getByRole('button', { name: 'メニュー', exact: true }).click()
  await page.getByRole('menuitem', { name: 'この記録を複製' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '新しい記録' })).toBeVisible()
  await expect(page.getByLabel('2セット目の重量（kg）')).toHaveValue('70')
  await expect(page.getByLabel('ひとこと')).toHaveValue('')
  await page.getByLabel('ひとこと').fill('複製した記録')
  await page.getByRole('button', { name: '投稿する' }).click()
  await expect(page.getByText('複製した記録')).toBeVisible()

  // 前回の記録：直近の記録から選ぶ
  await page
    .getByRole('link', { name: /記録する/ })
    .first()
    .click()
  await page.getByRole('button', { name: '⧉ 前回の記録' }).click()
  const picker = page.getByRole('dialog', { name: '前回の記録' })
  await expect(picker.getByRole('button', { name: /ベンチプレス/ })).toHaveCount(2)
  await expectNoA11yViolations(page)
  await picker
    .getByRole('button', { name: /ベンチプレス/ })
    .first()
    .click()
  await expect(page.getByLabel('1セット目の重量（kg）')).toHaveValue('60')
  await expectNoA11yViolations(page)
})
