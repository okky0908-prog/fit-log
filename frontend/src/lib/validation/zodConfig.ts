import { z } from 'zod'

/**
 * 入力チェック（Zod）の全体の設定。アプリの起動のとき（main.tsx）に、ほかの処理より先に1回呼ぶ。
 *
 * jitless：Zod 4 は、最初の入力チェックのときに `new Function` が使えるかを試し、使えれば速いチェックの関数を作る。
 * 本番の CSP（script-src 'self'。infra/security_headers.tf）はこれを止めるので、動きは変わらないが、
 * ブラウザに CSP の違反が毎回記録され、本物の違反と見分けにくくなる（docs/quality-check-before-aws.md 4-1）。
 * このアプリのフォームは小さいので、速いチェックの関数がなくても差は出ない
 */
export function configureZod(): void {
  z.config({ jitless: true })
}
