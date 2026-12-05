import { expect, type Page, test } from '@playwright/test'
import { login, seedUser } from './support.ts'

// レイアウトのずれ（段階 6 の 3。docs/test-plan.md 8.7）。読み込み中の表示から本物の画面に切り替わるときに、画面がずれない
// （layout-shift が起きない）ことを確かめる。ずれの量（CLS）はパフォーマンステストで測るが、ここではずれが「起きないこと」を CI でも
// 毎回確かめる（前回の SNS アプリと同じ）

/** ページを開く前に入れておく、レイアウトのずれ（layout-shift）の記録 */
function recordLayoutShifts() {
  const shifts: string[] = []
  const record = window as unknown as { layoutShifts: string[]; layoutShiftTotal: number }
  record.layoutShifts = shifts
  record.layoutShiftTotal = 0
  new PerformanceObserver((list) => {
    for (const entry of list.getEntries() as unknown as {
      value: number
      hadRecentInput: boolean
      sources: { node?: Node; previousRect: DOMRectReadOnly; currentRect: DOMRectReadOnly }[]
    }[]) {
      // 操作の直後のずれは、操作の結果として数えない（Web Vitals と同じ）
      if (entry.hadRecentInput) continue
      // 量が 0.0001 未満のずれは数えない（Web Vitals も小数第4位までで表す）。例：ボタンの文字が「記録する」から「上書きする」に
      // 変わると、中央にそろえた文字が横に少し動くが、ボタンの大きさは同じで、ほかの中身は動かない
      if (entry.value < 0.0001) continue
      record.layoutShiftTotal += entry.value
      for (const source of entry.sources) {
        const node = source.node
        const name =
          node instanceof Element
            ? `${node.tagName.toLowerCase()}${node.className ? `.${String(node.className).split(' ')[0]}` : ''}`
            : String(node?.nodeName)
        const text = (node?.textContent ?? '').replace(/\s+/g, ' ').trim().slice(0, 15)
        shifts.push(
          `${name}「${text}」: y ${Math.round(source.previousRect.y)} → ${Math.round(source.currentRect.y)}（${entry.value.toFixed(4)}）`,
        )
      }
    }
  }).observe({ type: 'layout-shift', buffered: true })
}

/** 通信が落ち着いてから、それまでのずれ（どの要素がどう動いたか）と、ずれの量の合計を返す */
async function layoutShifts(page: Page): Promise<{ shifts: string[]; total: number }> {
  await page.waitForLoadState('networkidle')
  return page.evaluate(() => {
    const record = window as unknown as { layoutShifts: string[]; layoutShiftTotal: number }
    return { shifts: record.layoutShifts, total: record.layoutShiftTotal }
  })
}

/**
 * 既知のずれ（Issue #202。中身の件数で高さが変わるので、段階 6 のあとに直す）。この画面は「ずれが1つもない」ではなく、
 * ずれの量の合計が上限（見つけたときの量に少し余裕を足したもの）を超えないことを確かめる（ずれが増えたら落ちる）。直したら消す
 */
const KNOWN: Record<string, number> = {
  '/': 0.03,
  '/all': 0.03,
  '/records': 0.15,
  '/records/month': 0.15,
  profile: 0.04,
}

test.beforeEach(async ({ page }) => {
  await page.addInitScript(recordLayoutShifts)
})

test('ログイン画面を開くとき（ログインの確認中 → ログイン画面）、ずれない', async ({ page }) => {
  await page.goto('/login')
  await expect(page.getByRole('button', { name: 'ログイン' })).toBeVisible()

  expect((await layoutShifts(page)).shifts).toEqual([])
})

test('ログインした状態で主な画面を開き直すとき（読み込み中 → 中身）、ずれない', async ({
  page,
  request,
}) => {
  const { me, workoutId } = await seedUser(request, 'shift')
  await login(page, me)
  const shifts: string[] = []
  const known: string[] = []
  for (const [path, ready] of [
    ['/', '胸の日'],
    ['/all', '相手の記録'],
    [`/workouts/${workoutId}`, 'ナイス！'],
    ['/records', '部位別のセット数'],
    ['/records/month', '部位別のセット数'],
    ['/body', '推移'],
    ['/goals', '週3日トレーニング'],
    [`/users/${me.username}`, '胸の日'],
    ['/notifications', 'ナイス！'],
  ] as const) {
    // 読み込み直して、ログインの確認から中身が出るまでを記録する
    await page.goto(path)
    await page.reload()
    await expect(page.getByText(ready).first()).toBeVisible()
    const result = await layoutShifts(page)
    const limit = KNOWN[path.startsWith('/users/') ? 'profile' : path]
    if (limit === undefined) {
      shifts.push(...result.shifts.map((s) => `${path}：${s}`))
    } else if (result.total > limit) {
      known.push(`${path}：既知のずれの量 ${result.total.toFixed(4)} が上限 ${limit} を超えた`)
    }
  }
  expect(shifts).toEqual([])
  expect(known).toEqual([])
})
