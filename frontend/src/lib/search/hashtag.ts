/*
 * ひとことの中のハッシュタグ（docs/features.md「ハッシュタグの形」「ハッシュタグの同一視」）。決まりはサーバー（HashtagRules）と同じ：
 * - `#`（全角の `＃` も）の後に、文字（日本語・英字。`ー` を含む）・数字・`_` が1〜30文字続くもの。31文字以上続く語はリンクにしない
 * - `#` の直前が文字・数字・`_` ならハッシュタグにしない（`abc#tag`）。絵文字・記号は区切りになる
 * - 同じものかは、NFKC で正規化して英字を小文字にそろえた名前で決める。出てきた順に10個の名前まで（同じ名前は何回出てもリンクにする）
 *
 * サーバーはひとこと全体を NFKC にしてから取り出すが、画面は見た目を変えないよう、元の文字のまま分け、リンク先の名前だけをそろえる
 */

/** ひとことを分けた1つ。text はそのまま出す文字、tag はリンク先のハッシュタグの名前（そろえたもの。# なし） */
export type BodyPart = { kind: 'text'; text: string } | { kind: 'tag'; text: string; tag: string }

/** 1投稿のハッシュタグの数の上限 */
const MAX_PER_WORKOUT = 10

/** ハッシュタグの名前の長さの上限（そろえたあとの文字の数） */
const MAX_LENGTH = 30

/** ハッシュタグに使える文字（文字・結合文字・数字・_。全角の ＿ は NFKC で _ になる） */
const WORD = '[\\p{L}\\p{M}\\p{Nd}_＿]'

/** 直前が使える文字でない #（＃）と、その後に続く使える文字（できるだけ長く取る） */
const HASHTAG = new RegExp(`(?<!${WORD})[#＃](${WORD}+)`, 'gu')

/** ひとことを、ふつうの文字とハッシュタグに分ける。つなぐと元のひとことに戻る */
export function splitHashtags(body: string): BodyPart[] {
  const parts: BodyPart[] = []
  const names = new Set<string>()
  let last = 0
  for (const match of body.matchAll(HASHTAG)) {
    const tag = normalizeTag(match[1])
    if ([...tag].length > MAX_LENGTH) {
      continue
    }
    if (!names.has(tag)) {
      if (names.size >= MAX_PER_WORKOUT) {
        continue
      }
      names.add(tag)
    }
    if (match.index > last) {
      parts.push({ kind: 'text', text: body.slice(last, match.index) })
    }
    parts.push({ kind: 'tag', text: match[0], tag })
    last = match.index + match[0].length
  }
  if (last < body.length) {
    parts.push({ kind: 'text', text: body.slice(last) })
  }
  return parts
}

/** ハッシュタグの名前を、同じものとみなす形にそろえる（NFKC・英字は小文字）。検索の条件にも使う */
export function normalizeTag(name: string): string {
  return name.normalize('NFKC').toLowerCase()
}
