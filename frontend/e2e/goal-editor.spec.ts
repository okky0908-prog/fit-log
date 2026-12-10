import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi } from './support.ts'

// 目標の作成・編集（S-24）。段階 3 の 3-2。目標一覧から作成の画面を開き、頻度・重量の目標を作り、
// 一覧のメニューから編集できること、種類ごとの入力欄でアクセシビリティの違反がないことを確かめる（UC-40）

test('目標を作り、一覧のメニューから編集できる', async ({ page, request }) => {
  const user = newUser('goaled')
  await signupByApi(request, user)
  await login(page, user)

  await page.goto('/goals')
  // 目標が0件のときは、見出しの横と案内の2か所に出る
  await page.getByRole('link', { name: '＋ 目標を作る' }).first().click()
  await expect(page.getByRole('heading', { level: 1, name: '目標を作る' })).toBeVisible()
  await expect(page.getByLabel('名前')).toHaveValue('週4日トレーニング')
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: '保存する' }).click()
  await expect(page.getByText('目標を保存しました')).toBeVisible()
  await expect(page.getByRole('article', { name: '週4日トレーニング' })).toBeVisible()

  // 重量の目標：種目の選択で「重量 × 回数」の種目を選ぶ
  await page.getByRole('link', { name: '＋ 目標を作る' }).click()
  await page.getByRole('radio', { name: /^重量/ }).check()
  await page.getByRole('button', { name: '種目を選ぶ' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await expect(page.getByText('今の自己ベスト：まだ記録がありません')).toBeVisible()
  await page.getByLabel('目標（kg）').fill('100')
  await expect(page.getByLabel('名前')).toHaveValue('ベンチプレス 100kg')
  await page.getByRole('radio', { name: /フォロワー限定/ }).check()
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: '保存する' }).click()
  const bench = page.getByRole('article', { name: 'ベンチプレス 100kg' })
  await expect(bench).toContainText('0/100kg')

  // 編集：目標値を変える（名前は自分で決めたものとして変えない）
  await bench.getByRole('button', { name: 'ベンチプレス 100kgのメニュー' }).click()
  await page.getByRole('menuitem', { name: '編集' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '目標を編集' })).toBeVisible()
  await expect(page.getByRole('radio', { name: /^頻度/ })).toBeDisabled()
  await page.getByLabel('目標（kg）').fill('110')
  await page.getByRole('button', { name: '保存する' }).click()
  await expect(bench).toContainText('0/110kg')

  // 体重の目標：体重の記録がないと作れない
  await page.getByRole('link', { name: '＋ 目標を作る' }).click()
  await page.getByRole('radio', { name: /^体重/ }).check()
  await expect(page.getByText('先に体重を記録してください')).toBeVisible()
  await expect(page.getByRole('button', { name: '保存する' })).toBeDisabled()
  await expectNoA11yViolations(page)
})
