import { mkdirSync, writeFileSync } from 'node:fs'
import { expect, test, type Browser, type Page } from '@playwright/test'
import {
  applyCondition,
  CONDITIONS,
  installLoadObserver,
  loadMetrics,
  median,
  pageCls,
  readyTime,
  timeAction,
  toMarkdown,
  waitForStable,
  type Condition,
  type Row,
} from './measure.ts'

// ブラウザのパフォーマンステスト（docs/performance-test-plan.md「10. ブラウザのパフォーマンステスト」）。
// 本番用にビルドした画面を、性能テストの DB（fitlog_perf・基準の規模）につないだバックエンドで開いて測る。
// 合否の目安：操作から画面反映まで 1 秒以内（非機能要件「性能」）、LCP 2.5 秒以内・CLS 0.1 以下（Web Vitals の「良い」）

const BASE_URL = 'http://localhost:5173'
/** 全員をフォローし、記録が3年分ある人（perf/data/seed.sql。タイムライン・集計・推移が一番重い） */
const USER = { email: 'perf00001@example.com', password: 'password123' }
/** 1 つの値を何回測るか（最初の 1 回は温めるために捨てる） */
const SAMPLES = Number(process.env.SAMPLES ?? 5)
const BUDGET_MS = { interaction: 1000, home: 1000, lcp: 2500 }
const BUDGET_CLS = 0.1

/** ホームのタイムラインの記録のカード（タブの中身） */
const HOME_CARD = '[role="tabpanel"] article'
/** グラフの棒・線（Recharts。描き始めのフレームで DOM に入る） */
const CHART_BAR = '.recharts-bar-rectangle'
const CHART_LINE = '.recharts-line-curve'

test.beforeAll(async ({ playwright }) => {
  // 性能テストの DB につないだバックエンドが動いているか（手順は計画書の「10」）
  const api = await playwright.request.newContext({ baseURL: BASE_URL })
  const res = await api.post('/api/auth/login', { data: USER }).catch(() => null)
  expect(
    res?.status(),
    'perf00001 でログインできません。perf/setup-db.sh base のあと、バックエンドを POSTGRES_DB=fitlog_perf で 8080 番に起動してください',
  ).toBe(200)
  await api.dispose()
})

/** 結果を表にして、画面・レポート・ファイル（browser-perf-results/。Git には入れない）に出す。目安を超えたら落とす */
async function report(condition: Condition, title: string, rows: Row[]) {
  const markdown = `### ${title}\n\n${toMarkdown(condition, rows)}\n`
  console.log(`\n${markdown}`)
  await test
    .info()
    .attach(`${title}（${condition.name}）`, { body: markdown, contentType: 'text/markdown' })
  mkdirSync('browser-perf-results', { recursive: true })
  writeFileSync(`browser-perf-results/${title}-${condition.name}.md`, markdown)
  if (!condition.judge) return
  for (const row of rows) {
    if (row.budget !== undefined)
      expect.soft(median(row.samples), row.name).toBeLessThanOrEqual(row.budget)
  }
}

/** 新しいブラウザの状態（キャッシュ・Cookie なし）でページを開く。readySelector は、読み込み直したときに中身が出た印 */
async function newPage(browser: Browser, condition: Condition, readySelector = HOME_CARD) {
  const context = await browser.newContext({
    baseURL: BASE_URL,
    locale: 'ja-JP',
    timezoneId: 'Asia/Tokyo',
  })
  const page = await context.newPage()
  await page.addInitScript(installLoadObserver, readySelector)
  await applyCondition(page, condition)
  return page
}

async function fillLogin(page: Page) {
  await page.getByLabel('メールアドレス').fill(USER.email)
  await page.getByLabel('パスワード').fill(USER.password)
}

/** 画面を開き、中身が出そろって落ち着くまで待つ（測る前の準備。ここは測らない） */
async function open(page: Page, path: string, ready: string) {
  await page.goto(path)
  await expect(page.locator(ready).first()).toBeVisible({ timeout: 30_000 })
  await waitForStable(page, ready)
}

for (const condition of CONDITIONS) {
  test.describe(condition.name, () => {
    test('最初の表示', async ({ browser }) => {
      const rows: Record<string, Row> = {
        html: { name: 'ログイン画面：HTML が届き終わるまで', samples: [], unit: 'ms' },
        fcp: { name: 'ログイン画面：最初に描かれるまで（FCP）', samples: [], unit: 'ms' },
        lcp: {
          name: 'ログイン画面：一番大きな要素まで（LCP）',
          samples: [],
          unit: 'ms',
          budget: BUDGET_MS.lcp,
        },
        dcl: { name: 'ログイン画面：DOMContentLoaded', samples: [], unit: 'ms' },
        clsLogin: {
          name: 'ログイン画面：レイアウトのずれ（CLS）',
          samples: [],
          unit: 'score',
          budget: BUDGET_CLS,
        },
        login: {
          name: '「ログイン」を押してからホームの記録が出るまで',
          samples: [],
          unit: 'ms',
          budget: BUDGET_MS.home,
        },
        reload: {
          name: '読み込み直してからホームの記録が出るまで（Cookie でトークンを再発行）',
          samples: [],
          unit: 'ms',
          budget: BUDGET_MS.home,
        },
        scriptTransfer: { name: 'JavaScript の量（送られた量。圧縮後）', samples: [], unit: 'KB' },
        scriptDecoded: { name: 'JavaScript の量（展開後）', samples: [], unit: 'KB' },
        styleTransfer: { name: 'CSS の量（送られた量。圧縮後）', samples: [], unit: 'KB' },
      }
      for (let i = 0; i <= SAMPLES; i++) {
        const page = await newPage(browser, condition)
        await page.goto('/login', { waitUntil: 'load' })
        await expect(page.getByRole('button', { name: 'ログイン' })).toBeVisible()
        const load = await loadMetrics(page)
        const clsLogin = await pageCls(page)

        await fillLogin(page)
        const login = await timeAction(page.getByRole('button', { name: 'ログイン' }), 'click', {
          selectors: [HOME_CARD],
        })

        await page.reload()
        const reload = await readyTime(page)
        await page.context().close()

        if (i === 0) continue // 1 回目は、サーバー・ブラウザを温めるために捨てる
        rows.html.samples.push(load.documentEnd)
        rows.fcp.samples.push(load.fcp)
        rows.lcp.samples.push(load.lcp)
        rows.dcl.samples.push(load.domContentLoaded)
        rows.clsLogin.samples.push(clsLogin)
        rows.login.samples.push(login)
        rows.reload.samples.push(reload)
        rows.scriptTransfer.samples.push(load.scriptTransfer)
        rows.scriptDecoded.samples.push(load.scriptDecoded)
        rows.styleTransfer.samples.push(load.styleTransfer)
      }
      await report(condition, '最初の表示', Object.values(rows))
    })

    // ログインのボタンを押した直後のずれは「操作の結果」として数えないので（Web Vitals）、ログインしたあと読み込み直したときで測る。
    // 段階 6 で直したずれ（#202。ホーム・記録・プロフィール）が戻っていないことも、ここで確かめる
    test('レイアウトのずれ（読み込み直したとき）', async ({ browser }) => {
      const screens = [
        { name: 'ホーム', path: '/', ready: HOME_CARD },
        { name: '記録（週間）', path: '/records', ready: CHART_BAR },
        { name: 'プロフィール', path: '/users/perf00001', ready: 'main article' },
      ]
      const rows: Row[] = screens.map((s) => ({
        name: `${s.name}：レイアウトのずれ（CLS。画像・グラフが出そろうまで）`,
        samples: [],
        unit: 'score',
        budget: BUDGET_CLS,
      }))
      for (let i = 0; i <= SAMPLES; i++) {
        for (const [index, screen] of screens.entries()) {
          const page = await newPage(browser, condition, screen.ready)
          await page.goto('/login')
          await fillLogin(page)
          await page.getByRole('button', { name: 'ログイン' }).click()
          await expect(page.locator(HOME_CARD).first()).toBeVisible({ timeout: 30_000 })
          await page.goto(screen.path)
          await page.reload()
          await readyTime(page)
          const cls = await pageCls(page)
          await page.context().close()
          if (i > 0) rows[index].samples.push(cls)
        }
      }
      await report(condition, 'レイアウトのずれ', rows)
    })

    test('操作から画面反映まで', async ({ browser }) => {
      test.setTimeout(15 * 60_000)
      const page = await newPage(browser, condition)
      await page.goto('/login')
      await fillLogin(page)
      await page.getByRole('button', { name: 'ログイン' }).click()
      await expect(page.locator(HOME_CARD).first()).toBeVisible({ timeout: 30_000 })

      const actions: { name: string; run: () => Promise<number> }[] = [
        {
          name: 'タブの切り替え（フォロー中 → 全体）',
          run: async () => {
            await open(page, '/', HOME_CARD)
            return timeAction(page.getByRole('tab', { name: '全体' }), 'click', {
              selectors: ['[role="tabpanel"][aria-label="全体"] article'],
              fresh: true,
            })
          },
        },
        {
          name: '続きの読み込み（下までスクロール → 次の20件）',
          run: async () => {
            await open(page, '/', HOME_CARD)
            return timeAction(page.getByRole('button', { name: 'さらに表示' }), 'scroll', {
              selectors: [HOME_CARD],
              fresh: true,
            })
          },
        },
        {
          name: '記録の詳細を開く（種目とコメントが出るまで）',
          run: async () => {
            await open(page, '/', HOME_CARD)
            const dateLink = page.locator(HOME_CARD).first().locator('a[href^="/workouts/"]')
            return timeAction(dateLink.first(), 'click', {
              selectors: [
                'article section[aria-label]',
                'section[aria-labelledby="comments-title"] ul',
              ],
              fresh: true,
            })
          },
        },
        {
          name: '記録の作成の画面を開く（入力欄が出るまで）',
          run: async () => {
            await open(page, '/', HOME_CARD)
            const link = page.getByRole('navigation', { name: 'メイン' }).getByRole('link', {
              name: /記録する/,
            })
            return timeAction(link, 'click', { selectors: ['main form'], fresh: true })
          },
        },
        {
          name: '投稿する（「投稿する」を押してから記録の詳細が出るまで）',
          run: async () => {
            await open(page, '/workouts/new', 'main form')
            await page.getByRole('button', { name: '＋ 種目を追加' }).click()
            const picker = page.getByRole('dialog', { name: '種目を選ぶ' })
            await picker.getByRole('button', { name: 'ベンチプレス', exact: true }).click()
            await page.getByLabel('1セット目の重量（kg）').fill('60')
            await page.getByLabel('1セット目の回数').fill('10')
            await page.getByLabel('ひとこと').fill('ブラウザの性能を測る記録')
            return timeAction(page.getByRole('button', { name: '投稿する' }), 'click', {
              selectors: ['article section[aria-label="ベンチプレス（胸）"]'],
              fresh: true,
            })
          },
        },
        {
          name: '集計の期間の切り替え（前の週。グラフが描かれるまで）',
          run: async () => {
            await open(page, '/records', CHART_BAR)
            return timeAction(page.getByRole('link', { name: '前の週' }), 'click', {
              selectors: [CHART_BAR],
              fresh: true,
            })
          },
        },
        {
          name: '種目の推移を開く（一覧から。グラフが描かれるまで）',
          run: async () => {
            await open(page, '/records/exercises', 'main section a')
            return timeAction(page.locator('main section a').first(), 'click', {
              selectors: [CHART_LINE],
              fresh: true,
            })
          },
        },
        {
          name: 'ナイストレーニング（押してから表示が変わるまで）',
          run: async () => {
            await open(page, '/', HOME_CARD)
            const card = page.locator(HOME_CARD).first()
            await card.evaluate((e) => e.setAttribute('data-perf-target', ''))
            const button = card.getByRole('button', { name: 'ナイストレーニング' })
            const next = (await button.getAttribute('aria-pressed')) === 'true' ? 'false' : 'true'
            const saved = page.waitForResponse((r) => r.url().includes('/likes'))
            const ms = await timeAction(button, 'click', {
              selectors: [`article[data-perf-target] button[aria-pressed="${next}"]`],
            })
            await saved // 次の操作の前に、API の結果まで待つ（途中で画面を移ると、取り消されることがある）
            return ms
          },
        },
      ]

      const rows: Row[] = actions.map((a) => ({
        name: a.name,
        samples: [],
        unit: 'ms',
        budget: BUDGET_MS.interaction,
      }))
      for (let i = 0; i <= SAMPLES; i++) {
        for (const [index, action] of actions.entries()) {
          const ms = await action.run()
          if (i > 0) rows[index].samples.push(ms) // 1 回目は温めるために捨てる
        }
      }
      await report(condition, '操作から画面反映まで', rows)
    })
  })
}
