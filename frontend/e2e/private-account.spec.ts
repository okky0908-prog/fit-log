import { expect, test } from '@playwright/test'
import {
  expectNoA11yViolations,
  expectNotification,
  login,
  logout,
  newUser,
  signupByApi,
  workoutByApi,
} from './support.ts'

// 鍵アカウント（S-50・S-43・S-30）。段階 4 の 1-2。設定で鍵アカウントにし、届いたフォローのリクエストを一覧で承認・拒否すると、
// 承認した人には通知が届き、記録と目標が見えるようになることを確かめる（UC-55・UC-56）。3人のユーザーを、ログインし直して切り替える

test('鍵アカウントにして、届いたリクエストを承認・拒否すると、承認した人だけが記録を見られる', async ({
  page,
  request,
}) => {
  const owner = newUser('locked')
  const fan = newUser('requester')
  const stranger = newUser('rejected')
  const ownerToken = await signupByApi(request, owner)
  await signupByApi(request, fan)
  const strangerToken = await signupByApi(request, stranger)
  await workoutByApi(request, ownerToken, '鍵アカウントの記録')
  const goal = await request.post('/api/goals', {
    headers: { Authorization: `Bearer ${ownerToken}` },
    data: {
      goalType: 'frequency',
      name: '鍵アカウントの目標',
      period: 'week',
      targetValue: 4,
      visibility: 'public',
    },
  })
  expect(goal.status(), await goal.text()).toBe(201)

  // 設定の画面で鍵アカウントにする
  await login(page, owner)
  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await page.getByRole('menuitem', { name: '設定' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '設定' })).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByRole('switch', { name: '鍵アカウント' }).click()
  await page.getByRole('dialog', { name: '鍵アカウントにしますか？' }).waitFor()
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: '鍵アカウントにする' }).click()
  await expect(page.getByText('鍵アカウントにしました')).toBeVisible()
  await expect(page.getByRole('switch', { name: '鍵アカウント' })).toBeChecked()

  // 2人がリクエストを送る（1人は画面から、もう1人は API で）
  await logout(page)
  await login(page, fan)
  await page.goto(`/users/${owner.username}`)
  await expect(
    page.getByText('このアカウントの記録は、承認されたフォロワーだけが見られます'),
  ).toBeVisible()
  await page.getByRole('button', { name: 'フォローをリクエスト' }).click()
  await expect(page.getByRole('button', { name: 'リクエスト中' })).toBeVisible()
  const res = await request.post(`/api/users/${owner.username}/follow`, {
    headers: { Authorization: `Bearer ${strangerToken}` },
  })
  expect(res.status(), await res.text()).toBe(200)

  // 持ち主：メニューのリクエストの数から一覧を開き、1人を承認し、もう1人は確認のあとに拒否する
  await logout(page)
  await login(page, owner)
  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await page.getByRole('menuitem', { name: 'フォローのリクエスト 2' }).click()
  const fanRow = page.getByRole('link', { name: fan.displayName, exact: true })
  await expect(fanRow).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: `${fan.displayName}さんを承認` }).click()
  await expect(fanRow).toHaveCount(0)
  await page.getByRole('button', { name: `${stranger.displayName}さんを拒否` }).click()
  await page.getByRole('button', { name: '拒否する' }).click()
  await expect(page.getByText('フォローのリクエストはありません')).toBeVisible()

  // 承認された人には通知が届き、記録が見える
  await logout(page)
  await login(page, fan)
  await expectNotification(page, `${owner.displayName}さんがフォローのリクエストを承認しました`)
  await page.goto(`/users/${owner.username}`)
  await expect(page.getByText('鍵アカウントの記録')).toBeVisible()
  await expect(page.getByText('鍵アカウントの目標')).toBeVisible()
  await expect(page.getByRole('button', { name: 'フォロー中' })).toBeVisible()

  // 拒否された人は、リクエストしていない状態に戻り、記録は見えない
  await logout(page)
  await login(page, stranger)
  await page.goto(`/users/${owner.username}`)
  await expect(page.getByRole('button', { name: 'フォローをリクエスト' })).toBeVisible()
  await expect(page.getByText('鍵アカウントの記録')).toHaveCount(0)
  await expect(page.getByText('鍵アカウントの目標')).toHaveCount(0)
})
