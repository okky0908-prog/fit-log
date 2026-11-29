import { Link } from 'react-router'
import { splitHashtags } from '../lib/search/hashtag'
import styles from './BodyText.module.css'

/**
 * 記録のひとこと（docs/screens.md「投稿カード」、F-26）。改行はそのまま出し、ハッシュタグは押すと検索（S-11 の `/search?tag=…`）へ移るリンクにする。
 * どれをハッシュタグにするかはサーバーと同じ決まり（lib/search/hashtag.ts）
 */
export function BodyText({ body, className }: { body: string; className?: string }) {
  return (
    <p className={className}>
      {splitHashtags(body).map((part, i) =>
        part.kind === 'tag' ? (
          <Link
            // 同じ並びのひとことの中で、位置で区別する（同じハッシュタグが何回も出ることがある）
            key={i}
            to={`/search?${new URLSearchParams({ tag: part.tag })}`}
            className={styles.tag}
          >
            {part.text}
          </Link>
        ) : (
          part.text
        ),
      )}
    </p>
  )
}
