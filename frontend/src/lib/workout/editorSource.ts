import type { Workout } from '../api/types'

// 記録の作成・編集の画面（pages/WorkoutEditorPage.tsx。docs/screens.md S-13）で使う、画面に依らない決まり

/** 種目とセットを入れる元（テンプレートか、自分の記録） */
export interface Source {
  kind: 'template' | 'workout'
  id: number
}

/** URL の `?template=ID`（テンプレート一覧の「使う」）・`?copy=ID`（「この記録を複製」）から、はじめに入れる元を読む。なければ null */
export function sourceFromParams(params: URLSearchParams): Source | null {
  for (const [key, kind] of [
    ['template', 'template'],
    ['copy', 'workout'],
  ] as const) {
    const value = params.get(key)
    if (value !== null && /^\d+$/.test(value)) {
      return { kind, id: Number(value) }
    }
  }
  return null
}

/** 保存したあとのお知らせ。自己ベストを更新した種目があれば、それを伝える（docs/screens.md S-13「投稿する」） */
export function savedMessage(saved: Workout, fallback: string): string {
  const best = saved.exercises.find((exercise) => exercise.personalBest)
  return best ? `🏆 ${best.name}の自己ベストを更新しました！` : fallback
}
