import { describe, expect, test } from 'vitest'
import { normalizeTag, splitHashtags } from './hashtag'

// ひとことのハッシュタグ（docs/features.md「ハッシュタグの形」）。サーバーの HashtagRulesTest と同じケースで、同じ結果になること

/** リンクにしたハッシュタグの名前（正規化したもの） */
function tags(body: string): string[] {
  return splitHashtags(body).flatMap((part) => (part.kind === 'tag' ? [part.tag] : []))
}

describe('分け方', () => {
  test('ふつうの文字とハッシュタグに分け、つなぐと元のひとことに戻る', () => {
    const body = '今日は #脚トレ！ 明日も'
    const parts = splitHashtags(body)

    expect(parts).toEqual([
      { kind: 'text', text: '今日は ' },
      { kind: 'tag', text: '#脚トレ', tag: '脚トレ' },
      { kind: 'text', text: '！ 明日も' },
    ])
    expect(parts.map((part) => part.text).join('')).toBe(body)
  })

  test('ハッシュタグがなければ、全体を1つの文字にする。空なら何もない', () => {
    expect(splitHashtags('ただの記録')).toEqual([{ kind: 'text', text: 'ただの記録' }])
    expect(splitHashtags('')).toEqual([])
  })

  test('全角の＃と英数字・半角カナは、見た目はそのままで、リンク先はそろえた名前', () => {
    expect(splitHashtags('＃ＡＢＣ')).toEqual([{ kind: 'tag', text: '＃ＡＢＣ', tag: 'abc' }])
    expect(tags('#ﾍﾞﾝﾁ #Leg_Day')).toEqual(['ベンチ', 'leg_day'])
  })
})

describe('サーバーと同じ決まり', () => {
  test('文字・数字・アンダーバー・長音を取り出し、空白や記号で区切る', () => {
    expect(tags('今日は #脚トレ と #ベンチ_100kg、#ランニングー！ #2026年')).toEqual([
      '脚トレ',
      'ベンチ_100kg',
      'ランニングー',
      '2026年',
    ])
    expect(tags('#朝トレ\n#胸の日')).toEqual(['朝トレ', '胸の日'])
  })

  test('30文字まではリンクにし、31文字以上続く語はリンクにしない', () => {
    expect(tags(`#${'あ'.repeat(30)}`)).toEqual(['あ'.repeat(30)])
    expect(tags(`#${'い'.repeat(31)} #次`)).toEqual(['次'])
  })

  test.each(['abc#tag', '日本#語', '1#2', '_#x', '#', '# 空白', '#！', '#💪'])(
    '%s はハッシュタグにならない',
    (body) => {
      expect(tags(body)).toEqual([])
    },
  )

  test('記号や絵文字の直後のシャープからは取り出し、続く絵文字で区切る', () => {
    expect(tags('💪#筋トレ💪 「#脚」 ##二重')).toEqual(['筋トレ', '脚', '二重'])
  })

  test('同じハッシュタグは1つと数え、11個目の名前からはリンクにしない（同じ名前は何回でもリンク）', () => {
    const body = ['#T1 #t1', ...Array.from({ length: 11 }, (_, i) => `#t${i + 1}`)].join(' ')

    const linked = tags(body)
    expect(new Set(linked).size).toBe(10)
    expect(linked).not.toContain('t11')
    expect(linked.filter((tag) => tag === 't1')).toHaveLength(3)
  })
})

test.each([
  ['脚トレ', '脚トレ'],
  ['ＬｅｇＤａｙ', 'legday'],
  ['ﾍﾞﾝﾁ', 'ベンチ'],
])('検索の条件のハッシュタグも同じ形にそろえる：%s → %s', (name, expected) => {
  expect(normalizeTag(name)).toBe(expected)
})
