import { ApiError } from './client'

/**
 * サーバーのエラーから、画面の欄に出す文言を取り出す（欄の名前 → 文言）。
 *
 * - 項目エラーのうち、fields にある欄のものだけを入れる。同じ欄に2件あれば先の1件
 * - パスワードが違う（INCORRECT_PASSWORD）ときは、options.incorrectPassword の欄にエラーの文言を入れる
 *
 * 空のときは、欄に結び付かないエラー（上限・通信の失敗など）なので、画面の上かお知らせにまとめて出す
 */
export function fieldErrorsOf<F extends string>(
  err: unknown,
  fields: readonly F[],
  options: { incorrectPassword?: F } = {},
): Partial<Record<F, string>> {
  const found: Partial<Record<F, string>> = {}
  if (!(err instanceof ApiError)) return found
  if (err.code === 'INCORRECT_PASSWORD' && options.incorrectPassword !== undefined) {
    found[options.incorrectPassword] = err.message
    return found
  }
  for (const { field, message } of err.fieldErrors) {
    if (isField(fields, field) && found[field] === undefined) {
      found[field] = message
    }
  }
  return found
}

function isField<F extends string>(fields: readonly F[], field: string): field is F {
  return (fields as readonly string[]).includes(field)
}
