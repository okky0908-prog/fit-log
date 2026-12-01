import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, test, vi } from 'vitest'
import * as api from '../lib/api/client'
import type { Exercise, Template } from '../lib/api/types'
import { loadDraft } from '../lib/draft/workoutDraft'
import { ME, renderApp, startAs } from '../test/helpers'

vi.mock('../lib/api/client', (original) =>
  import('../test/apiMock').then((m) => m.mockApiClient(original)),
)

// S-13 のテンプレートの編集（/templates/new・/templates/:templateId/edit。docs/screens.md）。
// 記録の作成と同じ部品で、名前・種目・セットだけを入力する（実施日・ひとこと・画像・公開範囲・一時保存はない）

const BENCH: Exercise = {
  id: 1,
  name: 'ベンチプレス',
  bodyPart: 'chest',
  recordType: 'weight_reps',
  isRunning: false,
  custom: false,
}
const PUSH_UP: Exercise = { ...BENCH, id: 8, name: '腕立て伏せ', recordType: 'reps' }

const SAVED: Template = {
  id: 3,
  name: '胸の日',
  createdAt: '2026-11-30T09:00:00+09:00',
  updatedAt: '2026-11-30T09:00:00+09:00',
  exercises: [
    {
      exerciseId: 1,
      name: 'ベンチプレス',
      bodyPart: 'chest',
      recordType: 'weight_reps',
      isRunning: false,
      sets: [{ weightKg: 60, reps: 10, durationSec: null, distanceKm: null }],
    },
  ],
}

beforeEach(() => {
  for (const fn of [api.createTemplate, api.updateTemplate, api.fetchTemplate]) {
    vi.mocked(fn).mockReset()
  }
  vi.mocked(api.fetchTemplates).mockResolvedValue([])
  vi.mocked(api.fetchRecentExercises).mockResolvedValue([])
  vi.mocked(api.searchExercises).mockResolvedValue([BENCH, PUSH_UP])
  startAs(ME)
})

async function addExercise(name: string) {
  await userEvent.click(screen.getByRole('button', { name: '＋ 種目を追加' }))
  const picker = await screen.findByRole('dialog', { name: '種目を選ぶ' })
  await userEvent.click(await within(picker).findByRole('button', { name }))
}

async function fill(label: string, value: string) {
  const input = screen.getByLabelText(label)
  await userEvent.clear(input)
  await userEvent.type(input, value)
}

describe('作成', () => {
  test('名前・種目・セットだけを入れ、「テンプレートを保存」で保存して一覧へ', async () => {
    vi.mocked(api.createTemplate).mockResolvedValue(SAVED)
    const { router } = renderApp('/templates/new')

    expect(
      await screen.findByRole('heading', { level: 1, name: '新しいテンプレート' }),
    ).toBeInTheDocument()
    // 記録だけの欄は出さない
    for (const label of ['実施日', 'トレーニング時間（分）', 'ひとこと']) {
      expect(screen.queryByLabelText(label)).not.toBeInTheDocument()
    }
    expect(screen.queryByRole('group', { name: '公開範囲' })).not.toBeInTheDocument()
    expect(screen.queryByText(/画像/)).not.toBeInTheDocument()
    const save = screen.getByRole('button', { name: 'テンプレートを保存' })
    expect(save).toBeDisabled()

    await fill('名前', ' 胸の日 ')
    await addExercise('ベンチプレス')
    await fill('1セット目の重量（kg）', '60')
    await fill('1セット目の回数', '10')
    await userEvent.click(save)

    await waitFor(() =>
      expect(api.createTemplate).toHaveBeenCalledWith({
        name: '胸の日',
        weightUnit: 'kg',
        distanceUnit: 'km',
        exercises: [{ exerciseId: 1, sets: [{ weight: 60, reps: 10 }] }],
      }),
    )
    expect(await screen.findByText('テンプレートを保存しました')).toBeInTheDocument()
    await waitFor(() => expect(router.state.location.pathname).toBe('/templates'))
  })

  test('名前は1〜30文字。31文字なら理由を出して保存できない', async () => {
    renderApp('/templates/new')

    await screen.findByLabelText('名前')
    await fill('名前', 'あ'.repeat(31))
    await addExercise('腕立て伏せ')
    await fill('1セット目の回数', '20')
    await userEvent.tab()

    expect(screen.getByText('テンプレートの名前は1〜30文字で入力してください')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'テンプレートを保存' })).toBeDisabled()
  })

  test('20件あるときのサーバーの 409 は、お知らせで理由を出し、入力は残す', async () => {
    vi.mocked(api.createTemplate).mockRejectedValue(
      new api.ApiError(409, 'TEMPLATE_LIMIT_EXCEEDED', 'テンプレートは20件までです'),
    )
    renderApp('/templates/new')

    await screen.findByLabelText('名前')
    await fill('名前', '21件目')
    await addExercise('腕立て伏せ')
    await fill('1セット目の回数', '20')
    await userEvent.click(screen.getByRole('button', { name: 'テンプレートを保存' }))

    expect(await screen.findByText('テンプレートは20件までです')).toBeInTheDocument()
    expect(screen.getByLabelText('名前')).toHaveValue('21件目')
  })

  test('入力しても、記録の書きかけとしては保存しない（記録の作成の画面に出てこない）', async () => {
    renderApp('/templates/new')

    await screen.findByLabelText('名前')
    await fill('名前', '脚の日')
    await addExercise('腕立て伏せ')
    await fill('1セット目の回数', '20')

    expect(loadDraft(ME.username)).toBeNull()
  })

  test('入力の途中で閉じるときは確かめる', async () => {
    renderApp('/templates/new')

    await screen.findByLabelText('名前')
    await fill('名前', '脚の日')
    await userEvent.click(screen.getByRole('button', { name: '閉じる' }))

    expect(
      screen.getByRole('dialog', { name: '入力中のテンプレートは保存されません。閉じますか？' }),
    ).toBeInTheDocument()
  })
})

describe('編集', () => {
  test('今の名前・種目・セットが入った状態で開き、保存すると変更を送る', async () => {
    vi.mocked(api.fetchTemplate).mockResolvedValue(SAVED)
    vi.mocked(api.updateTemplate).mockResolvedValue({ ...SAVED, name: '胸の日（重め）' })
    renderApp('/templates/3/edit')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'テンプレートを編集' }),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('名前')).toHaveValue('胸の日')
    expect(screen.getByLabelText('1セット目の重量（kg）')).toHaveValue('60')

    await fill('名前', '胸の日（重め）')
    await fill('1セット目の重量（kg）', '65')
    await userEvent.click(screen.getByRole('button', { name: 'テンプレートを保存' }))

    await waitFor(() =>
      expect(api.updateTemplate).toHaveBeenCalledWith(3, {
        name: '胸の日（重め）',
        weightUnit: 'kg',
        distanceUnit: 'km',
        exercises: [{ exerciseId: 1, sets: [{ weight: 65, reps: 10 }] }],
      }),
    )
    expect(await screen.findByText('テンプレートを保存しました')).toBeInTheDocument()
    expect(api.fetchTemplate).toHaveBeenCalledWith(3)
  })

  test('他人のテンプレート・ないテンプレートは「このテンプレートは見つかりません」', async () => {
    vi.mocked(api.fetchTemplate).mockRejectedValue(
      new api.ApiError(404, 'TEMPLATE_NOT_FOUND', 'テンプレートが見つかりません'),
    )
    renderApp('/templates/99/edit')

    expect(await screen.findByText('このテンプレートは見つかりません')).toBeInTheDocument()
  })

  test('ID が数でなければ、API を呼ばずに「このテンプレートは見つかりません」', async () => {
    renderApp('/templates/abc/edit')

    expect(await screen.findByText('このテンプレートは見つかりません')).toBeInTheDocument()
    expect(api.fetchTemplate).not.toHaveBeenCalled()
  })
})
