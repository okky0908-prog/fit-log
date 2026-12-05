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
/**
 * 画面のアクセシビリティの問題を、止めずにまとめて返す（たくさんの画面を順に開いて、最後にまとめて確かめるため）。
 *
 * - axe（WCAG 2.1 A・AA）の違反
 * - 読み上げから外した文字（`aria-hidden`）のコントラスト：axe は読み上げから外した要素の色を調べないので、文字の色と、後ろの背景の色から
 *   計算する（4.5:1 以上。大きな文字は 3:1 以上）。絵文字は色を持たないので除く。押せない状態の部品は WCAG の対象外なので除く
 */
export async function a11yProblems(page: Page): Promise<string[]> {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'])
    .analyze()
  const violations = results.violations.map(
    (v) => `axe ${v.id}：${v.help}（${v.nodes.map((node) => node.target.join(' ')).join('、')}）`,
  )
  const hidden = await page.evaluate(() => {
    type Rgba = { r: number; g: number; b: number; a: number }
    const parse = (color: string): Rgba | null => {
      const m = /rgba?\(([^)]+)\)/.exec(color)
      if (!m) return null
      const [r, g, b, a = 1] = m[1].split(',').map((v) => parseFloat(v))
      return { r, g, b, a }
    }
    const channel = (v: number) => {
      const c = v / 255
      return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
    }
    const luminance = (c: Rgba) =>
      0.2126 * channel(c.r) + 0.7152 * channel(c.g) + 0.0722 * channel(c.b)
    const backgroundOf = (element: Element | null): Rgba => {
      for (let e = element; e; e = e.parentElement) {
        const color = parse(getComputedStyle(e).backgroundColor)
        if (color && color.a > 0) return color
      }
      return { r: 255, g: 255, b: 255, a: 1 }
    }
    const problems: string[] = []
    for (const root of document.querySelectorAll('[aria-hidden="true"]')) {
      const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const text = (node.textContent ?? '').replace(
          /[\p{Extended_Pictographic}\uFE0F\u200D\s]/gu,
          '',
        )
        const element = node.parentElement
        if (!text || !element || element.getClientRects().length === 0) continue
        if (element.closest('[disabled], [aria-disabled="true"]')) continue
        const style = getComputedStyle(element)
        if (style.visibility === 'hidden') continue
        const fg = parse(style.color)
        if (!fg) continue
        const bg = backgroundOf(element)
        const mixed = {
          r: fg.r * fg.a + bg.r * (1 - fg.a),
          g: fg.g * fg.a + bg.g * (1 - fg.a),
          b: fg.b * fg.a + bg.b * (1 - fg.a),
          a: 1,
        }
        const [light, dark] = [luminance(mixed), luminance(bg)].sort((x, y) => y - x)
        const ratio = (light + 0.05) / (dark + 0.05)
        const size = parseFloat(style.fontSize)
        const large = size >= 24 || (size >= 18.66 && parseInt(style.fontWeight, 10) >= 700)
        const needed = large ? 3 : 4.5
        if (ratio < needed) {
          problems.push(
            `読み上げから外した文字「${text.slice(0, 20)}」のコントラストが ${ratio.toFixed(2)}:1（${needed}:1 以上が必要）`,
          )
        }
      }
    }
    return problems
  })
  return [...violations, ...hidden]
}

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

async function postByApi(request: APIRequestContext, token: string, path: string, data?: object) {
  const res = await request.post(path, { headers: auth(token), data })
  expect(res.ok(), `${path}：${await res.text()}`).toBe(true)
  return res.status() === 204 ? null : ((await res.json()) as { id?: number })
}

/** {@link seedUser} で作ったもの */
export interface SeededUser {
  me: TestUser
  other: TestUser
  workoutId: number
  templateId: number
  goalId: number
}

/**
 * データの入ったユーザーを API で作る（画面を一通り開くテストの下準備）。記録（筋トレとランニング）・体重・テンプレート・目標・
 * もう1人との相互のフォロー・もう1人のナイストレーニングとコメント（通知になる）・もう1人の記録
 */
export async function seedUser(request: APIRequestContext, label: string): Promise<SeededUser> {
  const me = newUser(label)
  const other = newUser(`${label}x`)
  const token = await signupByApi(request, me)
  const otherToken = await signupByApi(request, other)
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
  const template = await postByApi(request, token, '/api/templates', {
    name: '胸の日',
    weightUnit: 'kg',
    distanceUnit: 'km',
    exercises: [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }],
  })
  const goal = await postByApi(request, token, '/api/goals', {
    goalType: 'frequency',
    name: '週3日トレーニング',
    period: 'week',
    targetValue: 3,
    visibility: 'public',
  })
  await postByApi(request, token, `/api/users/${other.username}/follow`)
  await postByApi(request, otherToken, `/api/users/${me.username}/follow`)
  await postByApi(request, otherToken, `/api/workouts/${workoutId}/likes`)
  await postByApi(request, otherToken, `/api/workouts/${workoutId}/comments`, { body: 'ナイス！' })
  await workoutByApi(request, otherToken, '相手の記録')
  return {
    me,
    other,
    workoutId,
    templateId: template?.id as number,
    goalId: goal?.id as number,
  }
}
