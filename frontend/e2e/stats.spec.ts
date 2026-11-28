import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 段階 2 の E2E：記録して集計・自己ベストを見る（docs/test-plan.md 8章、UC-30・UC-31）。
// 記録の作成の画面から記録し、自己ベスト更新の印（詳細・タイムラインのカード）、記録の画面の集計とカレンダー、
// 種目ごとの推移の自己ベスト・推定 1RM までを、画面とサーバーをつないで通す。
// ランニング（UC-32）・体重のユースケースは running.spec.ts・body.spec.ts で確かめる

test('前より重い重量を記録すると自己ベスト更新の印が付き、集計と種目ごとの推移に出る', async ({
  page,
  request,
}) => {
  const user = newUser('stats')
  const token = await signupByApi(request, user)
  // 1回目：ベンチプレス（ID 1）60kg × 10回（推定 1RM は 60 ×（1 + 10 ÷ 30）＝ 80kg）
  await workoutByApi(request, token, '', [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }])
  await login(page, user)

  // 2回目は記録の作成の画面から：70kg × 5回（推定 1RM は 70 ×（1 + 5 ÷ 30）＝ 81.666…kg）
  await page
    .getByRole('link', { name: /記録する/ })
    .first()
    .click()
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await page.getByLabel('1セット目の重量（kg）').fill('70')
  await page.getByLabel('1セット目の回数').fill('5')
  await page.getByRole('button', { name: '投稿する' }).click()

  // 詳細：前の記録の 60kg を超えたので、自己ベスト更新の印が付く
  await expect(page).toHaveURL(/\/workouts\/\d+$/)
  await expect(
    page.getByRole('region', { name: /^ベンチプレス（胸）/ }).getByText('🏆自己ベスト更新'),
  ).toBeVisible()
  await expectNoA11yViolations(page)

  // タイムラインのカード：新しい記録にだけ印が付く
  await page.getByRole('link', { name: 'ホーム' }).click()
  const cards = page.getByRole('article', { name: `${user.displayName}の記録` })
  await expect(cards).toHaveCount(2)
  await expect(cards.nth(0).getByText('🏆自己ベスト更新')).toBeVisible()
  await expect(cards.nth(1).getByText('🏆自己ベスト更新')).toHaveCount(0)

  // 記録の画面：今週の集計（2件とも今日なので1日。総挙上量 60 × 10 ＋ 70 × 5 ＝ 950kg）
  await page
    .getByRole('navigation', { name: 'メイン' })
    .getByRole('link', { name: '記録', exact: true })
    .click()
  const summary = page.getByRole('region', { name: '集計' })
  await expect(summary.getByText('1日', { exact: true })).toBeVisible()
  await expect(summary.getByText('950kg', { exact: true })).toBeVisible()

  // カレンダー：今日を押すと、その日の2件の記録が出る
  await page
    .getByRole('region', { name: 'カレンダー' })
    .getByRole('link', { name: /記録あり$/ })
    .click()
  await expect(
    page
      .getByRole('region', { name: /の記録$/ })
      .getByRole('article', { name: `${user.displayName}の記録` }),
  ).toHaveCount(2)
  await expectNoA11yViolations(page)

  // 種目ごとの推移：自己ベストは 70kg、推定 1RM の最大は 81.666… を 0.25kg 単位に丸めた 81.75kg
  await page.getByRole('link', { name: '種目 ›' }).click()
  await page
    .getByRole('region', { name: '胸' })
    .getByRole('link', { name: /ベンチプレス/ })
    .click()
  const best = page.getByRole('region', { name: 'ベスト' })
  await expect(best.getByText(/^70kg（\d{4}\/\d{2}\/\d{2}）$/)).toBeVisible()
  await expect(best.getByText(/^81\.75kg（\d{4}\/\d{2}\/\d{2}）$/)).toBeVisible()
  // 同じ日の2件は1つの点にまとまり、一覧の行はその日の一番重い記録（自己ベストを出した記録）へ移る
  const rows = page.getByRole('region', { name: '記録の一覧' }).getByRole('link')
  await expect(rows).toHaveCount(1)
  await expect(rows).toContainText('最大 70kg × 5回・推定 1RM 81.75kg')
  await rows.click()
  await expect(
    page.getByRole('region', { name: /^ベンチプレス（胸）/ }).getByText('70kg × 5回'),
  ).toBeVisible()
  await expectNoA11yViolations(page)
})
