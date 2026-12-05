import { expect, type Page, test } from '@playwright/test'
import { login, seedUser } from './support.ts'

// スマートフォン幅（段階 6 の 2。docs/test-plan.md 8.7、docs/screens.md「ナビゲーション」）。
// 375px で、主な画面が横にはみ出さない・上のヘッダーが1行に収まる・ナビゲーションが下のタブバーになり中身を隠さない。
// 数字の入力欄は数字のキーボードが出る（inputmode）。640px を超えると、ナビゲーションは上のヘッダーに戻る。
// 見た目の比較（スクリーンショットの差分）はしない（Mac と CI で文字の描き方が違うため。8.7）

const PHONE = { width: 375, height: 667 }

/**
 * レイアウトの問題を返す。
 * - 横にはみ出す：ページが横にスクロールする、または画面の右端を越える要素がある（横にスクロールする入れ物の中は除く。
 *   `overflow-x: hidden` で隠れたはみ出しも見つけるため、要素ごとに見る）
 * - 上のヘッダーが1行に収まらない（高さが 64px を超える）
 * - 下のタブバー（幅 640px 以下）：画面の下の端にない、または一番下まで送っても中身の終わりがタブバーに隠れる
 */
async function layoutProblems(page: Page): Promise<string[]> {
  // コメント欄・カレンダーなど、あとから読み込む中身で高さが変わるので、通信が落ち着いてから測る
  await page.waitForLoadState('networkidle')
  return page.evaluate(async () => {
    const problems: string[] = []
    const width = document.documentElement.clientWidth
    if (document.documentElement.scrollWidth > width) {
      problems.push(`ページが横にスクロールする（${document.documentElement.scrollWidth}px）`)
    }
    const scrollsSideways = (element: Element) =>
      ['auto', 'scroll'].includes(getComputedStyle(element).overflowX)
    for (const element of document.body.querySelectorAll('*')) {
      const rect = element.getBoundingClientRect()
      if (rect.width === 0 || rect.right <= width + 1) continue
      let inside = false
      for (let e = element.parentElement; e; e = e.parentElement) {
        if (scrollsSideways(e)) inside = true
      }
      if (!inside && !element.closest('.visually-hidden')) {
        const name = `${element.tagName.toLowerCase()}${element.className ? `.${String(element.className).split(' ')[0]}` : ''}`
        problems.push(`右端を越える要素：${name}（右端 ${Math.round(rect.right)}px）`)
        if (problems.length > 5) break
      }
    }
    const header = document.querySelector('header:has(nav[aria-label="メイン"])')
    if (header && header.getBoundingClientRect().height > 64) {
      problems.push(
        `ヘッダーが1行に収まらない（高さ ${Math.round(header.getBoundingClientRect().height)}px）`,
      )
    }
    // 下のタブバーになるのは、幅が 640px 以下のとき
    const nav = width <= 640 ? document.querySelector('nav[aria-label="メイン"]') : null
    if (nav) {
      const bar = nav.getBoundingClientRect()
      if (Math.abs(bar.bottom - window.innerHeight) > 1) {
        problems.push(`タブバーが画面の下の端にない（下端 ${Math.round(bar.bottom)}px）`)
      }
      // なめらかなスクロールの指定があっても、すぐに一番下まで送る
      window.scrollTo({ top: document.documentElement.scrollHeight, behavior: 'instant' })
      await new Promise((resolve) => requestAnimationFrame(() => resolve(null)))
      const main = document.querySelector('main')
      const last = main?.lastElementChild
      if (last) {
        const bottom = last.getBoundingClientRect().bottom
        if (bottom > nav.getBoundingClientRect().top + 1) {
          problems.push(`一番下の中身がタブバーに隠れる（中身の下端 ${Math.round(bottom)}px）`)
        }
      }
      window.scrollTo({ top: 0, behavior: 'instant' })
    }
    return problems
  })
}

test.describe('375px', () => {
  test.use({ viewport: PHONE })

  test('ログインしていない画面は、横にはみ出さない', async ({ page }) => {
    const problems: string[] = []
    for (const [path, heading] of [
      ['/login', 'ログイン'],
      ['/signup', '新規登録'],
      ['/password-reset', 'パスワードのリセット'],
    ] as const) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible()
      problems.push(...(await layoutProblems(page)).map((p) => `${path}：${p}`))
    }
    expect(problems).toEqual([])
  })

  test('主な画面は、横にはみ出さず、ヘッダーは1行で、ナビゲーションは下のタブバーになり中身を隠さない', async ({
    page,
    request,
  }) => {
    const { me, other, workoutId, templateId, goalId } = await seedUser(request, 'mobile')
    await login(page, me)
    const problems: string[] = []
    for (const [path, heading] of [
      ['/', 'ホーム'],
      ['/all', 'ホーム'],
      ['/search?q=胸', '検索'],
      ['/search/users?q=mobile', '検索'],
      [`/workouts/${workoutId}`, '記録の詳細'],
      ['/workouts/new', '新しい記録'],
      [`/workouts/${workoutId}/edit`, '記録を編集'],
      ['/templates', 'テンプレート'],
      [`/templates/${templateId}/edit`, /テンプレート/],
      ['/records', '記録'],
      ['/records/month', '記録'],
      ['/records/running', /ランニング/],
      ['/records/exercises', /種目/],
      ['/records/exercises/1', /ベンチプレス/],
      ['/body', '体重の記録'],
      ['/goals', '目標'],
      ['/goals/new', /目標/],
      [`/goals/${goalId}/edit`, /目標/],
      ['/notifications', '通知'],
      [`/users/${me.username}`, me.displayName],
      [`/users/${other.username}`, other.displayName],
      [`/users/${me.username}/followers`, `@${me.username} のフォロワー`],
      ['/follow-requests', /フォローのリクエスト/],
      ['/settings', '設定'],
      ['/settings/profile', 'プロフィールを編集'],
      ['/settings/email', 'メールアドレスの変更'],
      ['/settings/delete-account', '退会'],
    ] as const) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible()
      problems.push(...(await layoutProblems(page)).map((p) => `${path}：${p}`))
    }
    expect(problems).toEqual([])
  })

  test('記録の作成で種目を入れた状態も、はみ出さず、数字の欄で数字のキーボードが出る', async ({
    page,
    request,
  }) => {
    const { me } = await seedUser(request, 'mobilein')
    await login(page, me)
    await page.goto('/workouts/new')
    await page.getByRole('button', { name: '＋ 種目を追加' }).click()
    await page
      .getByRole('dialog')
      .getByRole('button', { name: /ベンチプレス/ })
      .first()
      .click()
    await page.getByRole('button', { name: '＋ 種目を追加' }).click()
    await page
      .getByRole('dialog')
      .getByRole('button', { name: /ランニング/ })
      .first()
      .click()

    expect(await layoutProblems(page)).toEqual([])
    await expect(page.getByLabel('1セット目の重量（kg）')).toHaveAttribute('inputmode', 'decimal')
    await expect(page.getByLabel('1セット目の回数')).toHaveAttribute('inputmode', 'decimal')
    await expect(page.getByLabel('1セット目の距離（km）')).toHaveAttribute('inputmode', 'decimal')
    await expect(page.getByLabel('トレーニング時間（分）')).toHaveAttribute('inputmode', 'numeric')
    // 時間は「30:00」のようにコロンを入れるので、数字だけのキーボードにはしない
    await expect(page.getByLabel('1セット目の時間')).toHaveAttribute('inputmode', 'text')

    await page.goto('/body')
    await expect(page.getByLabel('体重（kg）')).toHaveAttribute('inputmode', 'decimal')
    await page.goto('/goals/new')
    await expect(page.getByRole('heading', { level: 1, name: /目標/ })).toBeVisible()
    await expect(page.getByLabel(/目標（/)).toHaveAttribute('inputmode', 'decimal')
  })
})

test('640px を超えると、ナビゲーションは上のヘッダーの中に戻る', async ({ page, request }) => {
  const { me } = await seedUser(request, 'desktop')
  await page.setViewportSize({ width: 1024, height: 768 })
  await login(page, me)

  const nav = page.getByRole('navigation', { name: 'メイン' })
  const header = page.locator('header', { has: nav })
  const navBox = await nav.boundingBox()
  const headerBox = await header.boundingBox()
  expect(
    navBox &&
      headerBox &&
      navBox.y >= headerBox.y &&
      navBox.y + navBox.height <= headerBox.y + headerBox.height + 1,
  ).toBe(true)
  expect(await layoutProblems(page)).toEqual([])

  // 641px でも上、640px で下に移る（境界）
  await page.setViewportSize({ width: 641, height: 768 })
  expect(((await nav.boundingBox())?.y ?? 999) < 100).toBe(true)
  await page.setViewportSize({ width: 640, height: 768 })
  await expect.poll(async () => (await nav.boundingBox())?.y ?? 0).toBeGreaterThan(600)
})
