import { expect, type Page, test } from '@playwright/test'
import { expectNoA11yViolations, login, logout, newUser, signupByApi } from './support.ts'

// 目標の公開と応援（S-40・S-30）。段階 3 の 4-2。公開した目標が相手のプロフィールに出て、応援すると持ち主に通知が届き、
// 通知を押すと目標一覧が開くこと、アクセシビリティの違反がないことを確かめる（UC-42・UC-43）。2人のユーザーを、ログインし直して切り替える

/** 通知は保存の確定後に別のスレッドで作るので、通知一覧を開き直しながら、決まった時間（5秒）まで待つ（social.spec.ts と同じ） */
async function expectNotification(page: Page, text: string): Promise<void> {
  await expect
    .poll(
      async () => {
        await page.goto('/notifications')
        await expect(page.getByRole('heading', { level: 1, name: '通知' })).toBeVisible()
        return page.getByText(text).count()
      },
      { timeout: 5_000, message: `「${text}」の通知が届くのを待つ` },
    )
    .toBeGreaterThan(0)
}

test('公開した目標を相手のプロフィールで応援すると、持ち主に通知が届き、押すと目標一覧が開く', async ({
  page,
  request,
}) => {
  const owner = newUser('goalowner')
  const fan = newUser('cheerfan')
  const ownerToken = await signupByApi(request, owner)
  await signupByApi(request, fan)
  const res = await request.post('/api/goals', {
    headers: { Authorization: `Bearer ${ownerToken}` },
    data: {
      goalType: 'frequency',
      name: '週4日トレーニング',
      period: 'week',
      targetValue: 4,
      visibility: 'public',
    },
  })
  expect(res.status(), await res.text()).toBe(201)

  // 相手のプロフィールで応援する
  await login(page, fan)
  await page.goto(`/users/${owner.username}`)
  const goals = page.getByRole('region', { name: '公開している目標' })
  await expect(goals.getByText('週4日トレーニング')).toBeVisible()
  const cheer = goals.getByRole('button', { name: /応援する/ })
  await expect(cheer).toHaveAttribute('aria-pressed', 'false')
  await cheer.click()
  await expect(cheer).toHaveAttribute('aria-pressed', 'true')
  await expect(cheer).toHaveText(/1$/)
  await expectNoA11yViolations(page)

  // 持ち主には通知が届き、押すと目標一覧が開く。自分のプロフィールでは数だけ
  await logout(page)
  await login(page, owner)
  const message = `${fan.displayName}さんがあなたの目標「週4日トレーニング」を応援しています`
  await expectNotification(page, message)
  await expectNoA11yViolations(page)
  await page.getByText(message).click()
  await expect(page.getByRole('heading', { level: 1, name: '目標' })).toBeVisible()
  await expect(page.getByRole('article', { name: '週4日トレーニング' })).toContainText('📣 応援 1')

  await page.goto(`/users/${owner.username}`)
  await expect(
    page.getByRole('region', { name: '公開している目標' }).getByText('📣 応援 1'),
  ).toBeVisible()
  await expect(page.getByRole('button', { name: /応援する/ })).toHaveCount(0)
})
