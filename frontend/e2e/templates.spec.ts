import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi } from './support.ts'

// テンプレート（S-14・S-13 のテンプレートの編集）。段階 4 の 3-2。アイコンのメニューから一覧を開き、記録の作成と同じ部品で
// テンプレートを作り、編集し、確認のあとに削除できること、アクセシビリティの違反がないことを確かめる（UC-15 の一部）

test('テンプレートを作り、一覧から編集・削除できる', async ({ page, request }) => {
  const user = newUser('templater')
  await signupByApi(request, user)
  await login(page, user)

  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await page.getByRole('menuitem', { name: 'テンプレート' }).click()
  await expect(
    page.getByText('よく行うメニューを保存しておくと、記録するときに呼び出せます'),
  ).toBeVisible()
  await expectNoA11yViolations(page)

  // 作成：名前・種目・セットだけ
  await page.getByRole('link', { name: '＋ 新しく作る' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '新しいテンプレート' })).toBeVisible()
  await expect(page.getByLabel('実施日')).toHaveCount(0)
  await page.getByLabel('名前').fill('胸の日')
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await page.getByLabel('1セット目の重量（kg）').fill('60')
  await page.getByLabel('1セット目の回数').fill('10')
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: 'テンプレートを保存' }).click()

  await expect(page.getByText('テンプレートを保存しました')).toBeVisible()
  const chest = page.getByRole('article', { name: '胸の日' })
  await expect(chest).toContainText('ベンチプレス（1種目）')
  await expectNoA11yViolations(page)

  // 編集：名前を変える（今の種目とセットが入った状態で開く）
  await chest.getByRole('button', { name: '胸の日のメニュー' }).click()
  await page.getByRole('menuitem', { name: '編集' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'テンプレートを編集' })).toBeVisible()
  await expect(page.getByLabel('1セット目の重量（kg）')).toHaveValue('60')
  await page.getByLabel('名前').fill('胸の日（重め）')
  await page.getByRole('button', { name: 'テンプレートを保存' }).click()
  const renamed = page.getByRole('article', { name: '胸の日（重め）' })
  await expect(renamed).toBeVisible()

  // 削除：確認のあとに消す
  await renamed.getByRole('button', { name: '胸の日（重め）のメニュー' }).click()
  await page.getByRole('menuitem', { name: '削除' }).click()
  await page.getByRole('dialog').getByRole('button', { name: '削除する' }).click()
  await expect(page.getByText('テンプレートを削除しました')).toBeVisible()
  await expect(renamed).toHaveCount(0)
})
