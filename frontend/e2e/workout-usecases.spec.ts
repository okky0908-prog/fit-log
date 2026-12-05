import { expect, type Page, test } from '@playwright/test'
import {
  expectNoA11yViolations,
  login,
  logout,
  newUser,
  signupByApi,
  workoutByApi,
} from './support.ts'

// 記録のユースケース（docs/screens.md のユースケース表。品質確認 1-5 で、E2E のなかった6件を足した）。
// UC-11 ランニング・UC-12 記録し忘れた日・UC-16 一覧にない種目・UC-17 書きかけの続き・UC-18 編集と削除・UC-19 自分のみの記録

/** 記録の作成の画面を開く */
async function openEditor(page: Page): Promise<void> {
  await page
    .getByRole('link', { name: /記録する/ })
    .first()
    .click()
  await expect(page.getByRole('heading', { level: 1, name: '新しい記録' })).toBeVisible()
}

/** 種目の選択を開いて、一覧の種目を選ぶ */
async function addExercise(page: Page, name: string): Promise<void> {
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name, exact: true })
    .click()
}

/** 日本時間の今日から days 日ずらした日（YYYY-MM-DD） */
function tokyoDate(days: number): string {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Tokyo' }).format(
    new Date(Date.now() + days * 24 * 60 * 60 * 1000),
  )
}

test('ランニングを時間と距離で記録すると、詳細にペースが出る（UC-11）', async ({
  page,
  request,
}) => {
  const user = newUser('run')
  await signupByApi(request, user)
  await login(page, user)

  await openEditor(page)
  await addExercise(page, 'ランニング')
  await page.getByLabel('1セット目の時間').fill('0:30:00')
  await page.getByLabel('1セット目の距離（km）').fill('5')
  await page.getByRole('button', { name: '投稿する' }).click()

  await expect(page.getByText('記録を投稿しました')).toBeVisible()
  const running = page.getByRole('region', { name: /^ランニング/ })
  await expect(running).toContainText('5.00km')
  await expect(running).toContainText('30:00')
  await expect(running).toContainText('6:00/km')
  await expectNoA11yViolations(page)
})

test('実施日を過去の日にして投稿すると、その日の記録になり、タイムラインには新しい投稿として出る（UC-12）', async ({
  page,
  request,
}) => {
  const user = newUser('pastday')
  await signupByApi(request, user)
  await login(page, user)
  const day = tokyoDate(-3)
  const [year, month, date] = day.split('-').map(Number)
  const weekday = '日月火水木金土'[new Date(Date.UTC(year, month - 1, date)).getUTCDay()]
  const monthDay = `${month}/${date}（${weekday}）`
  const expected = day.slice(0, 4) === tokyoDate(0).slice(0, 4) ? monthDay : `${year}/${monthDay}`

  await openEditor(page)
  await page.getByLabel('実施日').fill(day)
  await addExercise(page, '腕立て伏せ')
  await page.getByLabel('1セット目の回数').fill('20')
  await page.getByLabel('ひとこと').fill('3日前の分')
  await page.getByRole('button', { name: '投稿する' }).click()

  await expect(page.getByText('記録を投稿しました')).toBeVisible()
  await expect(page.getByText(expected, { exact: true })).toBeVisible()
  // 実施日が3日前でも、タイムラインには投稿した順で一番上に出る
  await page.getByRole('link', { name: 'ホーム' }).click()
  const card = page.getByRole('article', { name: `${user.displayName}の記録` })
  await expect(card.first()).toContainText('3日前の分')
  await expect(card.first()).toContainText(expected)
})

test('一覧にない種目は、自分専用の種目として作ってそのまま記録でき、次からは一覧に出る（UC-16）', async ({
  page,
  request,
}) => {
  const user = newUser('custom')
  await signupByApi(request, user)
  await login(page, user)

  await openEditor(page)
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await page
    .getByRole('dialog', { name: '種目を選ぶ' })
    .getByRole('button', { name: '＋ 自分専用の種目を追加' })
    .click()
  const form = page.getByRole('dialog', { name: '自分専用の種目を追加' })
  await form.getByLabel('種目の名前').fill('ブルガリアンスクワット')
  await form.getByLabel('部位').selectOption({ label: '脚' })
  await form.getByRole('radio', { name: '重量 × 回数' }).check()
  await expectNoA11yViolations(page)
  await form.getByRole('button', { name: '追加する' }).click()

  // 作った種目が、そのまま記録に入る
  const exercise = page.getByRole('region', { name: 'ブルガリアンスクワット（脚）' })
  await expect(exercise).toBeVisible()
  await page.getByLabel('1セット目の重量（kg）').fill('20')
  await page.getByLabel('1セット目の回数').fill('12')
  await page.getByRole('button', { name: '投稿する' }).click()
  await expect(page.getByText('記録を投稿しました')).toBeVisible()
  await expect(
    page.getByRole('region', { name: 'ブルガリアンスクワット（脚）' }).getByText('20kg × 12回'),
  ).toBeVisible()

  // 次からは、種目の選択の一覧に出る
  await openEditor(page)
  await page.getByRole('button', { name: '＋ 種目を追加' }).click()
  await expect(
    page
      .getByRole('dialog', { name: '種目を選ぶ' })
      .getByRole('button', { name: 'ブルガリアンスクワット ★自分専用' }),
  ).toBeVisible()
})

test('入力の途中で画面を閉じても、もう一度開いて「続ける」を押すと、書きかけが戻る（UC-17）', async ({
  page,
  request,
}) => {
  const user = newUser('draft')
  await signupByApi(request, user)
  await login(page, user)

  await openEditor(page)
  await page.getByLabel('実施日').fill(tokyoDate(-1))
  await addExercise(page, 'ベンチプレス')
  await page.getByLabel('1セット目の重量（kg）').fill('60')
  await page.getByLabel('1セット目の回数').fill('10')
  await page.getByLabel('ひとこと').fill('書きかけの胸の日')
  await page.getByRole('radio', { name: '👥 フォロワー限定' }).check()

  // 画面を開き直す（読み込み直しても、ログインしたまま）
  await page.reload()
  await expect(page.getByText('書きかけの記録があります。続きから入力しますか？')).toBeVisible()
  await expectNoA11yViolations(page)
  await page.getByRole('button', { name: '続ける' }).click()

  await expect(page.getByLabel('実施日')).toHaveValue(tokyoDate(-1))
  await expect(page.getByRole('region', { name: 'ベンチプレス（胸）' })).toBeVisible()
  await expect(page.getByLabel('1セット目の重量（kg）')).toHaveValue('60')
  await expect(page.getByLabel('1セット目の回数')).toHaveValue('10')
  await expect(page.getByLabel('ひとこと')).toHaveValue('書きかけの胸の日')
  await expect(page.getByRole('radio', { name: '👥 フォロワー限定' })).toBeChecked()
})

test('自分の記録を編集すると「編集済み」が付き、削除するとホームに戻って開けなくなる（UC-18）', async ({
  page,
  request,
}) => {
  const user = newUser('editdel')
  const token = await signupByApi(request, user)
  // ベンチプレス（ID 1）60kg × 10回
  const id = await workoutByApi(request, token, '編集する記録', [
    { exerciseId: 1, sets: [{ weight: 60, reps: 10 }] },
  ])
  await login(page, user)

  // 編集：重量を変えて保存する
  await page.goto(`/workouts/${id}`)
  await page.getByRole('button', { name: 'メニュー', exact: true }).click()
  await page.getByRole('menuitem', { name: '編集' }).click()
  await expect(page.getByRole('heading', { level: 1, name: '記録を編集' })).toBeVisible()
  await expect(page.getByLabel('1セット目の重量（kg）')).toHaveValue('60')
  await page.getByLabel('1セット目の重量（kg）').fill('70')
  await page.getByRole('button', { name: '保存する' }).click()

  await expect(page.getByText('記録を保存しました')).toBeVisible()
  await expect(page).toHaveURL(new RegExp(`/workouts/${id}$`))
  await expect(
    page.getByRole('region', { name: 'ベンチプレス（胸）' }).getByText('70kg × 10回'),
  ).toBeVisible()
  await expect(page.getByText('編集済み')).toBeVisible()

  // 削除：確認してから消し、ホームに戻る
  await page.getByRole('button', { name: 'メニュー', exact: true }).click()
  await page.getByRole('menuitem', { name: '削除' }).click()
  const confirm = page.getByRole('dialog', { name: 'この記録を削除しますか？' })
  await expectNoA11yViolations(page)
  await confirm.getByRole('button', { name: '削除する' }).click()

  await expect(page.getByText('記録を削除しました')).toBeVisible()
  await expect(page).toHaveURL(/\/$/)
  await page.goto(`/workouts/${id}`)
  await expect(page.getByText('この記録は見つかりません')).toBeVisible()
})

test('「自分のみ」の記録は自分だけに見え、ほかの人には詳細・全体のタイムライン・プロフィール・検索のどこにも出ない（UC-19）', async ({
  page,
  request,
}) => {
  const author = newUser('private')
  const viewer = newUser('viewer')
  const authorToken = await signupByApi(request, author)
  const viewerToken = await signupByApi(request, viewer)
  // ほかの人もフォローしている（フォロワー限定でもない「自分のみ」は、フォロワーにも見えない）
  const follow = await request.post(`/api/users/${author.username}/follow`, {
    headers: { Authorization: `Bearer ${viewerToken}` },
  })
  expect(follow.ok()).toBe(true)
  // ほかのテストの記録と混ざらない語。公開の記録も1件置き、一覧を読み込んだことの目印にする
  const word = `非公開${Date.now().toString(36)}`
  await workoutByApi(request, authorToken, `${word} 公開の日`)

  // 自分のみで投稿する
  await login(page, author)
  await openEditor(page)
  await addExercise(page, '腕立て伏せ')
  await page.getByLabel('1セット目の回数').fill('30')
  await page.getByLabel('ひとこと').fill(`${word} 見せない日`)
  await page.getByRole('radio', { name: '🔒 自分のみ' }).check()
  await page.getByRole('button', { name: '投稿する' }).click()
  await expect(page.getByText('記録を投稿しました')).toBeVisible()
  const url = page.url()
  // 自分には見える（自分のプロフィールの記録にも出る）
  await expect(page.getByText(`${word} 見せない日`)).toBeVisible()
  await page.goto(`/users/${author.username}`)
  await expect(page.getByText(`${word} 見せない日`)).toBeVisible()
  await logout(page)

  // ほかの人：詳細は見つからない
  await login(page, viewer)
  await page.goto(url)
  await expect(page.getByText('この記録は見つかりません')).toBeVisible()
  // 一覧には、公開の記録だけが出る
  for (const path of ['/', `/users/${author.username}`, `/search?q=${word}`]) {
    await page.goto(path)
    await expect(page.getByText(`${word} 公開の日`), path).toBeVisible()
    await expect(page.getByText(`${word} 見せない日`), path).toHaveCount(0)
  }
  // 全体のタイムラインは、ほかのテストの投稿が並行して増えると、目印の記録が1ページ目の外に出ることがある。
  // 読み込んだこと（カードが出たこと）を確かめてから、自分のみの記録がないことを見る
  await page.goto('/all')
  await expect(page.getByRole('article').first()).toBeVisible()
  await expect(page.getByText(`${word} 見せない日`)).toHaveCount(0)
})
