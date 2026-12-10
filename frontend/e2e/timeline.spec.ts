import { expect, test } from '@playwright/test'
import { expectNoA11yViolations, login, newUser, signupByApi, workoutByApi } from './support.ts'

// 仲間の記録を読む（UC-50。S-10・F-20・F-21）。フォローした人の記録が新しい順に20件ずつ出て、
// 下までスクロールすると、続きが自動で読み込まれることを確かめる（ボタンを押さずに、スクロールだけで読み込む）

test('フォロー中のタイムラインを下までスクロールすると、続きが自動で読み込まれる（UC-50）', async ({
  page,
  request,
}) => {
  const me = newUser('reader')
  const author = newUser('author')
  const myToken = await signupByApi(request, me)
  const authorToken = await signupByApi(request, author)
  // 1ページ（20件）より1件多く作る。あとに作ったものほど新しい
  for (let i = 1; i <= 21; i++) {
    await workoutByApi(request, authorToken, `タイムラインの記録 ${i}`)
  }
  const follow = await request.post(`/api/users/${author.username}/follow`, {
    headers: { Authorization: `Bearer ${myToken}` },
  })
  expect(follow.status(), await follow.text()).toBe(200)

  await login(page, me)
  const cards = page.getByRole('article', { name: `${author.displayName}の記録` })
  // 新しい順に、まず20件
  await expect(cards).toHaveCount(20)
  await expect(cards.first()).toContainText('タイムラインの記録 21')
  await expect(cards.last()).toContainText('タイムラインの記録 2')
  await expectNoA11yViolations(page)

  // 下までスクロールすると、押さなくても続き（1件）が読み込まれ、最後まで読んだと出る
  await page.mouse.wheel(0, 100_000)
  await expect(cards).toHaveCount(21)
  await expect(cards.last()).toContainText('タイムラインの記録 1')
  await expect(page.getByText('これ以上の投稿はありません')).toBeVisible()
})
