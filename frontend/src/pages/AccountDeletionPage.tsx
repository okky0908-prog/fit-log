import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { FormField } from '../components/FormField'
import { deleteAccount, errorMessage } from '../lib/api/client'
import { fieldErrorsOf } from '../lib/api/fieldErrors'
import { useAuth } from '../lib/auth/authContext'
import { useToast } from '../lib/toast'
import {
  type AccountDeletionForm,
  type FormErrors,
  validateAccountDeletion,
} from '../lib/validation/auth'
import styles from './AccountFormPage.module.css'

/**
 * S-50 の退会（/settings/delete-account。docs/screens.md、F-09・A-12）。元に戻せないことを伝え、パスワードを入力して退会する。
 * 退会したら、画面のログイン状態も終えて S-01 へ移り、「退会しました」と出す
 */
export function AccountDeletionPage() {
  const { logout } = useAuth()
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<AccountDeletionForm>({ password: '' })
  const [errors, setErrors] = useState<FormErrors<AccountDeletionForm>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const found = validateAccountDeletion(form)
    setErrors(found)
    if (Object.keys(found).length > 0) return
    setSubmitting(true)
    setFailure(null)
    try {
      await deleteAccount(form.password)
    } catch (err) {
      const serverErrors = fieldErrorsOf(err, [], { incorrectPassword: 'password' })
      if (Object.keys(serverErrors).length > 0) {
        setErrors(serverErrors)
      } else {
        setFailure(errorMessage(err))
      }
      setSubmitting(false)
      return
    }
    // サーバーではもうログアウトしている（行もリフレッシュトークンもない）。画面のログイン状態を終える
    await logout()
    toast('退会しました')
    navigate('/login', { replace: true })
  }

  return (
    <>
      <h1 className={styles.title}>退会</h1>
      <form className={styles.card} onSubmit={(e) => void handleSubmit(e)} noValidate>
        <p className={styles.warning}>
          退会すると、記録・体重・目標などすべてのデータが削除され、元に戻せません
        </p>
        {failure && (
          <p className={styles.alert} role="alert">
            {failure}
          </p>
        )}
        <FormField
          label="パスワード"
          type="password"
          autoComplete="current-password"
          value={form.password}
          onChange={(e) => setForm({ password: e.target.value })}
          error={errors.password}
        />
        <div className={styles.actions}>
          <Link to="/settings">キャンセル</Link>
          <button type="submit" className={styles.danger} disabled={submitting}>
            {submitting ? '退会しています…' : '退会する'}
          </button>
        </div>
      </form>
    </>
  )
}
