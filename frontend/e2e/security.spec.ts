import { type APIRequestContext, expect, type Page, test } from '@playwright/test'
import { login, newUser, signupByApi, workoutByApi } from './support.ts'

// セキュリティ（段階 6 の 4。docs/test-plan.md 8.7）。部品のテストは画面の中だけ・サーバーのテストは API だけを見るので、
// 本物のブラウザとサーバーをつないで初めて分かることをここで確かめる（前回の SNS アプリと同じ観点に、このアプリで増えた入力欄を足した）

/** 動いたら印を残す HTML。どの入力欄で動いたかが分かるように、印に欄の名前を入れる */
function attack(field: string): string {
  return `<img src=x onerror="window.xss='${field}'"><script>window.xss='${field}'</script>`
}

/** 動いたスクリプトの印と、出たダイアログを集める */
function watchScripts(page: Page): string[] {
  const dialogs: string[] = []
  page.on('dialog', (dialog) => {
    dialogs.push(dialog.message())
    void dialog.dismiss()
  })
  return dialogs
}

async function expectNoScriptRan(page: Page, dialogs: string[]) {
  // 書いた要素は作られず、スクリプトも動いていない
  await expect(page.locator('main img[src="x"], main script')).toHaveCount(0)
  expect(await page.evaluate(() => (window as unknown as { xss?: string }).xss)).toBeUndefined()
  expect(dialogs).toEqual([])
}

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

async function postJson(request: APIRequestContext, token: string, path: string, data: object) {
  const res = await request.post(path, { headers: auth(token), data })
  expect(res.ok(), `${path}：${await res.text()}`).toBe(true)
  return (await res.json()) as { id: number; comment?: { id: number } }
}

test('利用者が書いた文字に HTML や script があっても、文字として表示され、動かない（XSS）', async ({
  page,
  request,
}) => {
  const me = newUser('xss')
  // 表示名（50文字まで）にも入れる
  me.displayName = '<img src=x onerror="window.xss=1">'
  const token = await signupByApi(request, me)
  // ひとこと（ハッシュタグをリンクにする所を通る）・コメント・テンプレートの名前・自分専用の種目の名前・自己紹介
  const exercise = await postJson(request, token, '/api/exercises', {
    name: '<img src=x onerror=alert(1)>',
    bodyPart: 'chest',
    recordType: 'weight_reps',
  })
  const workoutId = await workoutByApi(request, token, `${attack('body')} #タグ<b>太字</b>`, [
    { exerciseId: exercise.id, sets: [{ weight: 60, reps: 10 }] },
  ])
  await postJson(request, token, `/api/workouts/${workoutId}/comments`, { body: attack('comment') })
  await postJson(request, token, '/api/templates', {
    name: '<img src=x onerror=alert(1)>',
    weightUnit: 'kg',
    distanceUnit: 'km',
    exercises: [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }],
  })
  const profile = await request.put('/api/users/me', {
    headers: auth(token),
    multipart: {
      data: {
        name: 'data.json',
        mimeType: 'application/json',
        buffer: Buffer.from(JSON.stringify({ displayName: me.displayName, bio: attack('bio') })),
      },
    },
  })
  expect(profile.ok(), await profile.text()).toBe(true)
  const dialogs = watchScripts(page)
  await login(page, me)

  // 記録の詳細：ひとこと・種目の名前・コメント・表示名
  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText(/<script>window\.xss='body'<\/script>/)).toBeVisible()
  await expect(page.getByText(/<script>window\.xss='comment'<\/script>/)).toBeVisible()
  await expect(page.getByText('<img src=x onerror=alert(1)>').first()).toBeVisible()
  // ハッシュタグはリンクになるが、タグの後ろの HTML は文字のまま
  await expect(page.getByRole('link', { name: '#タグ' })).toBeVisible()
  await expect(page.locator('main b')).toHaveCount(0)
  await expectNoScriptRan(page, dialogs)

  // プロフィール：表示名・自己紹介
  await page.goto(`/users/${me.username}`)
  await expect(page.getByText(/<script>window\.xss='bio'<\/script>/)).toBeVisible()
  await expectNoScriptRan(page, dialogs)

  // タイムライン（投稿カード）・テンプレートの一覧
  await page.goto('/')
  await expect(page.getByText(/<script>window\.xss='body'<\/script>/).first()).toBeVisible()
  await expectNoScriptRan(page, dialogs)
  await page.goto('/templates')
  await expect(page.getByText('<img src=x onerror=alert(1)>').first()).toBeVisible()
  await expectNoScriptRan(page, dialogs)
})

test('アクセストークンはブラウザの保存領域に置かず、リフレッシュトークンの Cookie は JavaScript から読めない', async ({
  page,
  request,
  context,
}) => {
  const me = newUser('token')
  await signupByApi(request, me)
  await login(page, me)
  // 書きかけの記録の一時保存（localStorage）を使う画面も開いておく
  await page.goto('/workouts/new')
  await page.getByLabel('ひとこと').fill('書きかけ')
  await page.reload()
  await expect(page.getByRole('heading', { level: 1, name: '新しい記録' })).toBeVisible()

  // JWT は「eyJ」で始まる。localStorage・sessionStorage のどこにも入っていない
  const stored = await page.evaluate(() =>
    [localStorage, sessionStorage].flatMap((storage) =>
      Array.from({ length: storage.length }, (_, i) => storage.getItem(storage.key(i) ?? '') ?? ''),
    ),
  )
  expect(stored.length).toBeGreaterThan(0)
  expect(stored.filter((value) => value.includes('eyJ'))).toEqual([])

  const cookie = (await context.cookies()).find((c) => c.name === 'refresh_token')
  expect(cookie).toMatchObject({ httpOnly: true, sameSite: 'Strict', path: '/api/auth' })
  expect(await page.evaluate(() => document.cookie)).not.toContain('refresh_token')
})

test('トークンを URL に含む画面（再設定・確認）は、ほかのサイトにトークンを渡さない（Referrer-Policy: no-referrer）', async ({
  page,
}) => {
  for (const path of ['/password-reset/confirm?token=abc', '/verify-email?token=abc']) {
    await page.goto(path)
    await expect(page.locator('meta[name="referrer"]')).toHaveAttribute('content', 'no-referrer')
    // ほかのサイトへのリンクを置かない
    const external = await page
      .locator('a[href]')
      .evaluateAll((links) =>
        links
          .map((a) => a.getAttribute('href') ?? '')
          .filter((href) => /^(https?:)?\/\//.test(href)),
      )
    expect(external).toEqual([])
  }
  // ほかの画面に移ったら、外す（ほかの画面の参照元を消さない）
  await page.goto('/login')
  await expect(page.getByRole('heading', { level: 1, name: 'ログイン' })).toBeVisible()
  await expect(page.locator('meta[name="referrer"]')).toHaveCount(0)
})

test('他人の記録・コメントは、画面に編集・削除の操作が出ず、API を直接呼んでも 403 で変わらない', async ({
  page,
  request,
}) => {
  const owner = newUser('owner')
  const ownerToken = await signupByApi(request, owner)
  const workoutId = await workoutByApi(
    request,
    ownerToken,
    `他人に消されない記録 ${owner.username}`,
  )
  const posted = await postJson(request, ownerToken, `/api/workouts/${workoutId}/comments`, {
    body: `他人に消されないコメント ${owner.username}`,
  })
  const me = newUser('other')
  const myToken = await signupByApi(request, me)
  await login(page, me)

  await page.goto(`/workouts/${workoutId}`)
  await expect(page.getByText(`他人に消されない記録 ${owner.username}`)).toBeVisible()
  await expect(page.getByRole('button', { name: 'メニュー', exact: true })).toHaveCount(0)
  await expect(
    page.getByRole('region', { name: 'コメント' }).getByRole('button', { name: '削除' }),
  ).toHaveCount(0)

  // 画面でボタンを隠すだけでなく、サーバーでも本人のものかを確かめている
  const headers = auth(myToken)
  const edit = await request.put(`/api/workouts/${workoutId}`, {
    headers,
    multipart: {
      data: {
        name: 'data.json',
        mimeType: 'application/json',
        buffer: Buffer.from(
          JSON.stringify({
            performedOn: '2026-11-30',
            body: '書き換え',
            durationMin: null,
            visibility: 'public',
            weightUnit: 'kg',
            distanceUnit: 'km',
            exercises: [{ exerciseId: 8, sets: [{ reps: 20 }] }],
            keepImageIds: [],
          }),
        ),
      },
    },
  })
  expect(edit.status()).toBe(403)
  expect((await request.delete(`/api/workouts/${workoutId}`, { headers })).status()).toBe(403)
  expect((await request.delete(`/api/comments/${posted.comment?.id}`, { headers })).status()).toBe(
    403,
  )
  // 他人の記録の消費カロリーは、見てよい記録でも「ない」として扱う
  expect((await request.get(`/api/workouts/${workoutId}/calories`, { headers })).status()).toBe(404)

  await page.reload()
  await expect(page.getByText(`他人に消されない記録 ${owner.username}`)).toBeVisible()
  await expect(page.getByText(`他人に消されないコメント ${owner.username}`)).toBeVisible()
})
