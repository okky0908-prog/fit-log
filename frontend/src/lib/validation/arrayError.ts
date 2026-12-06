/**
 * 一覧そのもののエラー（「種目は1〜20件」など）の文言。React Hook Form は、一覧の欄にもエラーがあるときは一覧のエラーを root に入れる。
 * 一覧のエラーがなければ undefined（欄のエラーは、それぞれの欄の下に出す）
 */
export function arrayError(error: unknown): string | undefined {
  const value = error as { message?: string; root?: { message?: string } } | undefined
  return value?.message ?? value?.root?.message
}
