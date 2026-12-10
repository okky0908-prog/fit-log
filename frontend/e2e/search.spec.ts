import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 検索（S-11・S-44）。段階 4 の 2-3。ナビゲーションの「検索」からキーワードで記録を探し、カードのハッシュタグを押してその
// ハッシュタグで探し、種目で絞り込み、「ユーザー」タブで投稿者を探してフォローできること、アクセシビリティの違反がないことを確かめる（UC-53・UC-54）

test('キーワード・ハッシュタグ・種目で記録を探し、ユーザーを探してフォローできる', async ({
  page,
  request,
}) => {
  const author = newUser('searched')
  const viewer = newUser('searcher')
  const authorToken = await signupByApi(request, author)
  await signupByApi(request, viewer)
  // ほかのテストの記録と混ざらない語とハッシュタグ
  const word = `検索語${Date.now().toString(36)}`
  const tag = `e2e${Date.now().toString(36)}`
  await workoutByApi(request, authorToken, `${word}の脚の日 #${tag}`, [
    { exerciseId: 16, sets: [{ weight: 100, reps: 5 }] },
  ])
  await workoutByApi(request, authorToken, `${word}の胸の日 #${tag}`, [
    { exerciseId: 1, sets: [{ weight: 60, reps: 10 }] },
  ])

  await login(page, viewer)
  await page.getByRole('navigation', { name: 'メイン' }).getByRole('link', { name: '検索' }).click()
  await expect(page.getByText('キーワード・ハッシュタグ・種目で記録を探せます')).toBeVisible()
  await expectNoA11yViolations(page)

  // キーワード：入力が止まってから検索し、2件とも出る
  await page.getByRole('searchbox', { name: 'キーワード' }).fill(word)
  const cards = page.getByRole('article', { name: `${author.displayName}の記録` })
  await expect(cards).toHaveCount(2)
  await expect(page).toHaveURL(new RegExp(`[?&]q=${encodeURIComponent(word)}`))
  await expectNoA11yViolations(page)

  // カードのハッシュタグを押すと、そのハッシュタグで探す
  await cards
    .first()
    .getByRole('link', { name: `#${tag}` })
    .click()
  await expect(page.getByRole('heading', { name: `「#${tag}」の投稿` })).toBeVisible()
  await expect(cards).toHaveCount(2)

  // 種目で絞り込む（ハッシュタグとの組み合わせ）
  await page.getByRole('button', { name: '種目：すべて' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: 'ベンチプレス', exact: true })
    .click()
  await expect(page.getByRole('button', { name: '種目：ベンチプレス' })).toBeVisible()
  await expect(cards).toHaveCount(1)
  await expect(cards).toContainText('胸の日')
  await expectNoA11yViolations(page)

  // ユーザー：投稿者を探してフォローする
  await page.getByRole('tab', { name: 'ユーザー' }).click()
  // タブで画面が切り替わってから入力する（切り替わる前の入力欄に入れない）
  await expect(page.getByRole('heading', { name: '最近参加したユーザー' })).toBeVisible()
  await page.getByRole('searchbox', { name: 'キーワード' }).fill(`@${author.username}`)
  await expect(
    page.getByRole('heading', { name: `「@${author.username}」の検索結果` }),
  ).toBeVisible()
  await expect(page.getByText(`@${author.username}`, { exact: true })).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: 'フォローする' }).click()
  await expect(page.getByRole('button', { name: 'フォロー中' })).toBeVisible()

  // フォローした人の記録が、フォロー中のタイムラインに出る（UC-54）
  await page.getByRole('link', { name: 'ホーム' }).click()
  await expect(page.getByRole('tab', { name: 'フォロー中', selected: true })).toBeVisible()
  await expect(cards.first()).toContainText('胸の日')
})
