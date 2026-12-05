import { fetchGoals, fetchPublicGoals, fetchThisWeek } from './api/client'

/*
 * 画面と、その中の欄で同じものを読む問い合わせ（TanStack Query のキーと読み方）。画面は、あとから出る欄がそろうまで読み込み中にして、
 * 欄が割り込んで下の中身を押し下げないようにする（レイアウトのずれ。#202）。同じキーなので、欄は画面が読んだものをそのまま使う。
 *
 * どれも retryOnMount を false にする：失敗したとき、画面は「そろった」として欄を出す。欄が出たときに失敗したものを読み込み直すと、
 * また読み込み中になって欄が消え、失敗するとまた出る、をくり返してしまうため（読み込み直しは、画面を開き直したときに行う）
 */

/** 「今週のひとこと」（ホームの一覧の上） */
export const thisWeekQuery = {
  queryKey: ['stats', 'this-week'],
  queryFn: fetchThisWeek,
  retryOnMount: false,
} as const

/** 進行中の目標（記録の画面の目標の欄・目標一覧） */
export const activeGoalsQuery = {
  queryKey: ['goals', 'active'],
  queryFn: () => fetchGoals('active'),
  retryOnMount: false,
} as const

/** 公開している目標（プロフィール） */
export function publicGoalsKey(username: string) {
  return ['users', username, 'goals'] as const
}

export function publicGoalsQuery(username: string) {
  return {
    queryKey: publicGoalsKey(username),
    queryFn: () => fetchPublicGoals(username),
    retryOnMount: false,
  }
}

/**
 * あとから出る欄を、まだ待つか。1回目が終わるまで待つ（失敗したら、やり直しを待たずに進む。欄は出さず、ほかの中身はそのまま使える）
 */
export function stillWaiting(query: { isPending: boolean; failureCount: number }): boolean {
  return query.isPending && query.failureCount === 0
}
