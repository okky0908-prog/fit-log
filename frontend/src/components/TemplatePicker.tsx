import { useQuery } from '@tanstack/react-query'
import { useEffect, useId, useRef } from 'react'
import { Link } from 'react-router'
import { errorMessage, fetchTemplates } from '../lib/api/client'
import type { TemplateSummary } from '../lib/api/types'
import dialogStyles from './ConfirmDialog.module.css'
import styles from './TemplatePicker.module.css'

interface Props {
  onSelect: (template: TemplateSummary) => void
  onClose: () => void
}

/**
 * 記録の作成の「📋 テンプレートから」で開く、自分のテンプレートの一覧（docs/screens.md S-13、F-19）。種目がないテンプレートは選べない。
 * Esc・「閉じる」・外側のクリックで閉じる
 */
export function TemplatePicker({ onSelect, onClose }: Props) {
  const titleId = useId()
  const closeRef = useRef<HTMLButtonElement>(null)
  const query = useQuery({ queryKey: ['templates', 'list'], queryFn: fetchTemplates })

  useEffect(() => {
    closeRef.current?.focus()
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') onClose()
    }
    document.addEventListener('keydown', onKeyDown)
    return () => document.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  return (
    <div className={dialogStyles.backdrop}>
      <button
        type="button"
        className={dialogStyles.outside}
        aria-label="ダイアログを閉じる"
        tabIndex={-1}
        onClick={onClose}
      />
      <dialog open className={dialogStyles.dialog} aria-modal="true" aria-labelledby={titleId}>
        <h2 id={titleId} className={dialogStyles.title}>
          テンプレートから
        </h2>
        {query.error ? (
          <p className={styles.message}>{errorMessage(query.error)}</p>
        ) : !query.data ? (
          <p className={styles.message}>読み込み中…</p>
        ) : query.data.length === 0 ? (
          <div className={styles.message}>
            <p>テンプレートはまだありません</p>
            <Link to="/templates/new">テンプレートを作る</Link>
          </div>
        ) : (
          <ul className={styles.list}>
            {query.data.map((template) => (
              <li key={template.id}>
                <button
                  type="button"
                  className={styles.item}
                  disabled={template.exerciseCount === 0}
                  onClick={() => onSelect(template)}
                >
                  <span className={styles.name}>{template.name}</span>
                  <span className={styles.exercises}>
                    {template.exerciseCount === 0
                      ? '種目がありません'
                      : `${template.exerciseNames.join('・')}（${template.exerciseCount}種目）`}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
        <div className={dialogStyles.actions}>
          <button ref={closeRef} type="button" className="button-secondary" onClick={onClose}>
            閉じる
          </button>
        </div>
      </dialog>
    </div>
  )
}
