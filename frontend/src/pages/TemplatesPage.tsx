import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { BackButton } from '../components/BackButton'
import { ConfirmDialog } from '../components/ConfirmDialog'
import menuStyles from '../components/WorkoutOwnerMenu.module.css'
import { deleteTemplate, errorMessage, fetchTemplates } from '../lib/api/client'
import type { TemplateSummary } from '../lib/api/types'
import { useToast } from '../lib/toast'
import styles from './TemplatesPage.module.css'

/** テンプレートの数の上限（サーバーと同じ） */
const MAX_TEMPLATES = 20

/**
 * S-14 テンプレート一覧（/templates。docs/screens.md、F-18）。更新日時の新しい順に、名前と種目の名前（N種目）を出す。
 * `…` で「編集」（S-13 のテンプレートの編集）・「削除」（確認ダイアログ）。20件あるときは「＋ 新しく作る」を押せなくする。
 * 「使う」で、そのテンプレートを入れた状態の記録の作成の画面（S-13）を開く。種目がないテンプレートは使えない
 */
export function TemplatesPage() {
  const query = useQuery({ queryKey: ['templates', 'list'], queryFn: fetchTemplates })
  const full = (query.data?.length ?? 0) >= MAX_TEMPLATES

  return (
    <>
      <div className={styles.head}>
        <BackButton fallback="/">テンプレート</BackButton>
        {full ? (
          <button type="button" className="button-primary" disabled>
            ＋ 新しく作る
          </button>
        ) : (
          <Link to="/templates/new" className="button-primary">
            ＋ 新しく作る
          </Link>
        )}
      </div>
      <h1 className="visually-hidden">テンプレート</h1>
      {full && <p className={styles.note}>テンプレートは20件までです</p>}
      {query.error ? (
        <div className={styles.message}>
          <p>{errorMessage(query.error)}</p>
          <button type="button" className="button-secondary" onClick={() => void query.refetch()}>
            もう一度読み込む
          </button>
        </div>
      ) : !query.data ? (
        <p className={styles.message}>読み込み中…</p>
      ) : query.data.length === 0 ? (
        <p className={styles.message}>
          よく行うメニューを保存しておくと、記録するときに呼び出せます
        </p>
      ) : (
        <ul className={styles.list}>
          {query.data.map((template) => (
            <li key={template.id}>
              <TemplateRow template={template} />
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

/** テンプレート1件：名前・種目の名前（N種目）と `…` のメニュー */
function TemplateRow({ template }: { template: TemplateSummary }) {
  const nameId = useId()
  return (
    <article aria-labelledby={nameId} className={styles.card}>
      <div className={styles.cardHead}>
        <h2 id={nameId} className={styles.name}>
          {template.name}
        </h2>
        <div className={styles.actions}>
          {template.exerciseCount === 0 ? (
            <button type="button" className={styles.use} disabled>
              使う
            </button>
          ) : (
            <Link to={`/workouts/new?template=${template.id}`} className={styles.use}>
              使う
            </Link>
          )}
          <TemplateMenu template={template} />
        </div>
      </div>
      <p className={styles.exercises}>
        {template.exerciseCount === 0
          ? '種目がありません'
          : `${template.exerciseNames.join('・')}（${template.exerciseCount}種目）`}
      </p>
    </article>
  )
}

function TemplateMenu({ template }: { template: TemplateSummary }) {
  const [open, setOpen] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const navigate = useNavigate()
  const toast = useToast()
  const queryClient = useQueryClient()
  const removal = useMutation({
    mutationFn: () => deleteTemplate(template.id),
    onSuccess: () => {
      setConfirming(false)
      toast('テンプレートを削除しました')
      void queryClient.invalidateQueries({ queryKey: ['templates', 'list'] })
    },
    onError: (err) => {
      setConfirming(false)
      toast(errorMessage(err))
    },
  })
  return (
    <div className={menuStyles.menu}>
      <button
        type="button"
        className={menuStyles.menuButton}
        aria-label={`${template.name}のメニュー`}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
      >
        …
      </button>
      {open && (
        <ul role="menu" className={menuStyles.menuList}>
          <li role="none">
            <button
              type="button"
              role="menuitem"
              className={menuStyles.menuItemPlain}
              onClick={() => void navigate(`/templates/${template.id}/edit`)}
            >
              編集
            </button>
          </li>
          <li role="none">
            <button
              type="button"
              role="menuitem"
              className={menuStyles.menuItem}
              onClick={() => {
                setOpen(false)
                setConfirming(true)
              }}
            >
              削除
            </button>
          </li>
        </ul>
      )}
      {confirming && (
        <ConfirmDialog
          title={`「${template.name}」を削除しますか？`}
          description="元に戻せません。これまでの記録は消えません"
          confirmLabel="削除する"
          busy={removal.isPending}
          onConfirm={() => removal.mutate()}
          onCancel={() => setConfirming(false)}
        />
      )}
    </div>
  )
}
