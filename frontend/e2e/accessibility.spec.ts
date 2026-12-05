import { type APIRequestContext, expect, type Page, test } from '@playwright/test'
import {
  a11yProblems,
  bodyRecordByApi,
  login,
  newUser,
  signupByApi,
  todayInTokyo,
  workoutByApi,
} from './support.ts'

// アクセシビリティ（段階 6 の 1。docs/test-plan.md 8.7）。主な画面・ダイアログ・メニュー・選ぶ一覧を、データの入った状態で一通り開き、
// axe（WCAG 2.1 A・AA）の違反と、読み上げから外した文字のコントラストの不足がないことを確かめる。
// 画面ごとの流れの E2E でも axe を通しているが、流れの中で開かない画面・状態（他人のプロフィール・フォロー一覧・空の一覧・
// 開いたメニューやダイアログ・使えないリンクの画面）もここで見る。問題は1つ目で止めず、最後にまとめて出す

/** 各画面の問題を集める。label はどの画面か */
class Checker {
  private readonly problems: string[] = []
  private readonly page: Page

  constructor(page: Page) {
    this.page = page
  }

  async check(label: string): Promise<void> {
    for (const problem of await a11yProblems(this.page)) {
      this.problems.push(`${label}：${problem}`)
    }
  }

  /** URL を開き、見出しが出るのを待ってから確かめる */
  async open(path: string, heading: string | RegExp): Promise<void> {
    await this.page.goto(path)
    await expect(this.page.getByRole('heading', { level: 1, name: heading })).toBeVisible()
    await this.check(path)
  }

  expectNone(): void {
    expect(this.problems).toEqual([])
  }
}

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

async function post(request: APIRequestContext, token: string, path: string, data?: object) {
  const res = await request.post(path, { headers: auth(token), data })
  expect(res.ok(), `${path}：${await res.text()}`).toBe(true)
  return res.status() === 204 ? null : ((await res.json()) as Record<string, unknown>)
}

test('ログインしていないときの画面（ログイン・新規登録・リセット・使えないリンク）', async ({
  page,
}) => {
  const checker = new Checker(page)

  await checker.open('/login', 'ログイン')
  // 入力の誤りを出した状態
  await page.getByRole('button', { name: 'ログイン' }).click()
  await expect(page.getByText('メールアドレスを入力してください')).toBeVisible()
  await checker.check('/login（入力の誤り）')
  await checker.open('/signup', '新規登録')
  await checker.open('/password-reset', 'パスワードのリセット')
  await checker.open('/password-reset/confirm', '新しいパスワードの設定')
  await expect(page.getByText(/このリンクは使えません/)).toBeVisible()
  await checker.check('/password-reset/confirm（トークンなし）')
  await checker.open('/verify-email', 'メールアドレスの確認')

  checker.expectNone()
})

test('ログインしているときの主な画面・メニュー・ダイアログ・選ぶ一覧', async ({
  page,
  request,
}) => {
  const me = newUser('a11y')
  const other = newUser('a11yx')
  const token = await signupByApi(request, me)
  const otherToken = await signupByApi(request, other)
  // 下準備：記録（筋トレとランニング）・体重・テンプレート・目標・フォロー（両方向）・他人のナイストレーニングとコメント（通知になる）
  const workoutId = await workoutByApi(request, token, '胸の日 #胸トレ', [
    {
      exerciseId: 1,
      sets: [
        { weight: 60, reps: 10 },
        { weight: 70, reps: 5 },
      ],
    },
    { exerciseId: 48, sets: [{ durationSec: 1800, distance: 5 }] },
  ])
  await bodyRecordByApi(request, token, todayInTokyo(), 70)
  const template = await post(request, token, '/api/templates', {
    name: '胸の日',
    weightUnit: 'kg',
    distanceUnit: 'km',
    exercises: [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }],
  })
  const goal = await post(request, token, '/api/goals', {
    goalType: 'frequency',
    name: '週3日トレーニング',
    period: 'week',
    targetValue: 3,
    visibility: 'public',
  })
  await post(request, token, `/api/users/${other.username}/follow`)
  await post(request, otherToken, `/api/users/${me.username}/follow`)
  await post(request, otherToken, `/api/workouts/${workoutId}/likes`)
  await post(request, otherToken, `/api/workouts/${workoutId}/comments`, { body: 'ナイス！' })
  await workoutByApi(request, otherToken, '相手の記録')
  await login(page, me)
  const checker = new Checker(page)

  // タイムライン・検索
  await checker.open('/', 'ホーム')
  await checker.open('/all', 'ホーム')
  await checker.open('/search?q=胸', '検索')
  await checker.open('/search/users?q=a11y', '検索')

  // 自分の記録の詳細と、… のメニュー・削除の確認
  await checker.open(`/workouts/${workoutId}`, '記録の詳細')
  await expect(page.getByText(/消費カロリーの目安/)).toBeVisible()
  await checker.check('記録の詳細（コメント・消費カロリーあり）')
  await page.getByRole('button', { name: 'メニュー', exact: true }).click()
  await checker.check('記録の詳細（… のメニュー）')
  await page.getByRole('menuitem', { name: '削除' }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await checker.check('記録の削除の確認')
  await page.getByRole('dialog').getByRole('button', { name: 'キャンセル' }).click()

  // 記録の作成：種目の選択・テンプレートから・前回の記録・閉じるときの確認
  await checker.open('/workouts/new', '新しい記録')
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await checker.check('種目の選択')
  await page
    .getByRole('dialog')
    .getByRole('button', { name: /ベンチプレス/ })
    .first()
    .click()
  await checker.check('記録の作成（種目あり）')
  await page.getByRole('button', { name: /テンプレートから/ }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await checker.check('テンプレートから選ぶ')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: /前回の記録/ }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await checker.check('前回の記録から選ぶ')
  await page.keyboard.press('Escape')
  await checker.open(`/workouts/${workoutId}/edit`, '記録を編集')

  // テンプレート
  await checker.open('/templates', 'テンプレート')
  await checker.open('/templates/new', /テンプレート/)
  await checker.open(`/templates/${template?.id}/edit`, /テンプレート/)

  // 記録（ダッシュボード）・体重・目標
  await checker.open('/records', '記録')
  await checker.open('/records/month', '記録')
  await checker.open('/records/running', /ランニング/)
  await checker.open('/records/exercises', /種目/)
  await checker.open('/records/exercises/1', /ベンチプレス/)
  await checker.open('/body', '体重の記録')
  await checker.open('/goals', '目標')
  await checker.open('/goals/new', /目標/)
  await checker.open(`/goals/${goal?.id}/edit`, /目標/)

  // 通知・プロフィール・フォロー一覧・アイコンのメニュー
  await checker.open('/notifications', '通知')
  await checker.open(`/users/${me.username}`, me.displayName)
  await checker.open(`/users/${other.username}`, other.displayName)
  await checker.open(`/users/${me.username}/followers`, `@${me.username} のフォロワー`)
  await checker.open(`/users/${me.username}/following`, `@${me.username} のフォロー中`)
  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await checker.check('アイコンのメニュー')
  await page.keyboard.press('Escape')

  // 設定
  await checker.open('/follow-requests', /フォローのリクエスト/)
  await checker.open('/settings', '設定')
  await checker.open('/settings/profile', 'プロフィールを編集')
  await checker.open('/settings/email', 'メールアドレスの変更')
  await checker.open('/settings/password', 'パスワードの変更')
  await checker.open('/settings/delete-account', '退会')

  // 見つからない記録
  await page.goto('/workouts/999999999')
  await expect(page.getByText('この記録は見つかりません')).toBeVisible()
  await checker.check('見つからない記録')

  checker.expectNone()
})
