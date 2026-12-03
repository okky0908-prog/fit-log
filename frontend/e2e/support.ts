// E2E テストで共通して使うもの（ユーザーを作る・API で下準備する・ログインする・メールを読む・通知を待つ・アクセシビリティの確認）
import AxeBuilder from '@axe-core/playwright'
import { type APIRequestContext, expect, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

export interface TestUser {
  username: string
  displayName: string
  email: string
  password: string
}

/**
 * 毎回違うユーザー（DB はテストの実行全体で共有しているので、名前が重ならないようにする）。
 * ユーザー名は半角英数字と _ で4〜15文字
 */
export function newUser(label: string): TestUser {
  const id = `${Date.now().toString(36).slice(-5)}${Math.floor(Math.random() * 1296)
    .toString(36)
    .padStart(2, '0')}`
  return {
    username: `${label.slice(0, 7)}_${id}`,
    displayName: `${label}さん`,
    email: `${label}_${id}@example.com`,
    password: 'password123',
  }
}

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

/** 画面を通さずに、API でユーザーを登録する（その流れの本題ではない下準備）。アクセストークンを返す */
export async function signupByApi(request: APIRequestContext, user: TestUser): Promise<string> {
  const res = await request.post('/api/auth/signup', {
    data: {
      username: user.username,
      displayName: user.displayName,
      email: user.email,
      password: user.password,
    },
  })
  expect(res.status(), await res.text()).toBe(201)
  return ((await res.json()) as { accessToken: string }).accessToken
}

/** 記録の種目とセット（API の形。重量は kg） */
export interface ExerciseInput {
  exerciseId: number
  sets: { weight?: number; reps?: number; durationSec?: number; distance?: number }[]
}

/** API で記録を作る（下準備）。種目を省略したら、腕立て伏せ（ID 8）20回 × 1セット。作った記録の ID を返す */
export async function workoutByApi(
  request: APIRequestContext,
  token: string,
  body: string,
  exercises: ExerciseInput[] = [{ exerciseId: 8, sets: [{ reps: 20 }] }],
): Promise<number> {
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Tokyo' }).format(new Date())
  const data = {
    performedOn: today,
    body,
    durationMin: null,
    visibility: 'public',
    weightUnit: 'kg',
    distanceUnit: 'km',
    exercises,
  }
  const res = await request.post('/api/workouts', {
    headers: auth(token),
    multipart: {
      data: {
        name: 'data.json',
        mimeType: 'application/json',
        buffer: Buffer.from(JSON.stringify(data)),
      },
    },
  })
  expect(res.status(), await res.text()).toBe(201)
  return ((await res.json()) as { id: number }).id
}

/**
 * ログイン画面からログインし、ログイン画面から移るのを待つ。移る先は、ホームか、ログアウトする前に開いていた画面
 * （アプリは、ログインのあとにもとの画面へ戻す）
 */
export async function login(page: Page, user: TestUser): Promise<void> {
  await page.goto('/login')
  await page.getByLabel('メールアドレス').fill(user.email)
  await page.getByLabel('パスワード').fill(user.password)
  await page.getByRole('button', { name: 'ログイン' }).click()
  await expect(page).not.toHaveURL(/\/login$/)
}

/** ログアウトする（アイコンのメニュー） */
export async function logout(page: Page): Promise<void> {
  await page.getByRole('button', { name: '自分のメニュー' }).click()
  await page.getByRole('menuitem', { name: 'ログアウト' }).click()
  await expect(page).toHaveURL(/\/login$/)
}

/**
 * 使い捨ての Mailpit の API の URL。バックエンド（TestFitLogApplication）が起動したときに書き出したファイルから読む
 * （ポートは起動のたびに変わる）
 */
function mailpitUrl(): string {
  const file = fileURLToPath(new URL('../../backend/build/e2e/mailpit-url.txt', import.meta.url))
  return readFileSync(file, 'utf8').trim()
}

/** その宛先に届いた一番新しいメールの本文から、確認の画面へのリンクを取り出す。届くまで待つ */
export async function verificationLinkFor(
  request: APIRequestContext,
  email: string,
): Promise<string> {
  return linkInMail(request, email, '/verify-email')
}

/**
 * その宛先に届いたメールのうち、画面のパス（例：`/password-reset/confirm`）へのリンクを含む一番新しいものから、リンクを取り出す。
 * 届くまで待つ（新規登録の確認メールなど、ほかのメールも届いているので、新しい順に見てリンクのあるものを使う）
 */
export async function linkInMail(
  request: APIRequestContext,
  email: string,
  path: string,
): Promise<string> {
  const pattern = new RegExp(
    `http://localhost:5173${path.replace(/[/.]/g, '\\$&')}\\?token=[\\w-]+`,
  )
  let link: string | undefined
  await expect
    .poll(
      async () => {
        const query = encodeURIComponent(`to:"${email}"`)
        const search = await request.get(`${mailpitUrl()}/api/v1/search?query=${query}`)
        const messages = ((await search.json()) as { messages: { ID: string }[] }).messages
        for (const { ID } of messages) {
          const message = await request.get(`${mailpitUrl()}/api/v1/message/${ID}`)
          const text = ((await message.json()) as { Text: string }).Text
          link = text.match(pattern)?.[0]
          if (link) return link
        }
        return undefined
      },
      { timeout: 10_000, message: `${email} に ${path} のリンクのメールが届くのを待つ` },
    )
    .toBeDefined()
  return link as string
}

/** API で体重を記録する（下準備）。date は YYYY-MM-DD、重さは kg */
export async function bodyRecordByApi(
  request: APIRequestContext,
  token: string,
  date: string,
  weightKg: number,
): Promise<void> {
  const res = await request.put(`/api/body-records/${date}`, {
    headers: auth(token),
    data: { weight: weightKg, weightUnit: 'kg' },
  })
  expect(res.ok(), await res.text()).toBe(true)
}

/** 日本時間の今日（YYYY-MM-DD） */
export function todayInTokyo(): string {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Tokyo' }).format(new Date())
}

/**
 * 画面にアクセシビリティの違反（axe。WCAG 2.1 AA）がないことを確かめる（docs/test-plan.md 8章：画面を作る段階から axe を入れる）。
 * 違反があれば、どの規則のどの要素かを失敗の内容に出す。画面の要素が出るのを待ってから呼ぶ
 */
export async function expectNoA11yViolations(page: Page): Promise<void> {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
    .analyze()
  const violations = results.violations.map((v) => ({
    id: v.id,
    help: v.help,
    targets: v.nodes.map((node) => node.target.join(' ')),
  }))
  expect(violations).toEqual([])
}

/**
 * 通知は保存の確定後に別のスレッドで作るので、操作の直後にあるとは限らない。通知一覧を開き直しながら、
 * 決まった時間（5秒）まで待つ（docs/test-plan.md 8章。固定の時間で止めて待たない）。
 *
 * 一覧を読み終えてから数える。読み込み中に数えて開き直すと、1回目に開いたときに既読になり、
 * 未読の見た目（背景の色）のまま確かめられなくなる
 */
export async function expectNotification(page: Page, text: string): Promise<void> {
  await expect
    .poll(
      async () => {
        await page.goto('/notifications')
        await expect(page.getByRole('heading', { level: 1, name: '通知' })).toBeVisible()
        await expect(
          page.getByRole('main').getByRole('list').or(page.getByText('通知はまだありません')),
        ).toBeVisible()
        return page.getByText(text).count()
      },
      { timeout: 5_000, message: `「${text}」の通知が届くのを待つ` },
    )
    .toBeGreaterThan(0)
}
