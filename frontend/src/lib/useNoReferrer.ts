import { useEffect } from 'react'

/**
 * トークンを含む URL が、リンク先などのほかのサイトに渡らないようにする（docs/screens.md「画面一覧」の下の決まり。S-04・S-05）。
 * この画面を開いている間だけ、ページの Referrer-Policy を no-referrer にする
 */
export function useNoReferrer() {
  useEffect(() => {
    const meta = document.createElement('meta')
    meta.name = 'referrer'
    meta.content = 'no-referrer'
    document.head.append(meta)
    return () => meta.remove()
  }, [])
}
