import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi } from './support.ts'

// テンプレート（S-14・S-13 のテンプレートの編集）。段階 4 の 3-2・3-3。アイコンのメニューから一覧を開き、記録の作成と同じ部品で
// テンプレートを作り、「使う」で記録し、記録の「テンプレートとして保存」で増やし、編集し、確認のあとに削除できること、
// アクセシビリティの違反がないことを確かめる（UC-13・UC-15）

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

  // 使う：テンプレートの種目とセットが入った状態で記録の作成の画面を開き、そのまま投稿する
  await chest.getByRole('link', { name: '使う' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '新しい記録' })).toBeVisible()
  await expect(page.getByLabel('1セット目の重量（kg）')).toHaveValue('60')
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: '投稿する' }).click()
  await expect(page).toHaveURL(/\/workouts\/\d+$/)

  // 記録の … の「テンプレートとして保存」で、もう1つ作る
  await page.getByRole('button', { name: 'メニュー', exact: true }).click()
  await page.getByRole('menuitem', { name: 'テンプレートとして保存' }).click()
  const dialog = page.getByRole('dialog', { name: 'テンプレートとして保存' })
  await expect(dialog.getByLabel('名前')).toHaveValue('ベンチプレス')
  await expectNoA11yViolations(page)
  await dialog.getByLabel('名前').fill('胸の日（記録から）')
  await dialog.getByRole('button', { name: '保存する' }).click()
  await expect(page.getByText('テンプレートを保存しました')).toBeVisible()

  // 記録の作成の「テンプレートから」で選んで入れる
  await page
    .getByRole('link', { name: /記録する/ })
    .first()
    .click()
  await page.getByRole('button', { name: '📋 テンプレートから' }).click()
  await page
    .getByRole('dialog', { name: 'テンプレートから' })
    .getByRole('button', { name: /^胸の日（記録から）/ })
    .click()
  await expect(page.getByLabel('1セット目の回数')).toHaveValue('10')
  await page.getByRole('button', { name: '閉じる', exact: true }).click()
  await page.getByRole('button', { name: '閉じる（入力を捨てる）' }).click()

  // 一覧に戻る
  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await page.getByRole('menuitem', { name: 'テンプレート' }).click()
  await expect(page.getByRole('article', { name: '胸の日（記録から）' })).toBeVisible()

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
