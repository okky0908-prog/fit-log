import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import { configureZod } from './zodConfig'

// Zod 4 は、起動のあと最初に入力をチェックするとき、`new Function` が使えるかを試す。本番の CSP（script-src 'self'）は
// これを止めるので、動きは変わらないが、ブラウザに CSP の違反が毎回記録される（docs/quality-check-before-aws.md 4-1）。
// jitless にすると、試さずに `new Function` を使わないやり方でチェックする
describe('configureZod', () => {
  it('new Function を使わない（jitless）設定にする', () => {
    configureZod()

    expect(z.config().jitless).toBe(true)
  })

  it('設定したあとも、ふつうに入力をチェックできる', () => {
    configureZod()

    const schema = z.object({ name: z.string().min(1) })
    expect(schema.safeParse({ name: '山田' }).success).toBe(true)
    expect(schema.safeParse({ name: '' }).success).toBe(false)
  })
})
