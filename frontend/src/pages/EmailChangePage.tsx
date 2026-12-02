import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { FormField } from '../components/FormField'
import { ApiError, changeEmail, errorMessage } from '../lib/api/client'
import { useAuth } from '../lib/auth/authContext'
import { type EmailChangeForm, type FormErrors, validateEmailChange } from '../lib/validation/auth'
import styles from './AccountFormPage.module.css'

/**
 * S-50 のメールアドレスの変更（/settings/email。docs/screens.md、F-06・A-10）。新しいアドレスと今のパスワードを入力する。
 * 送ったら、新しいアドレスに確認のメールを送った案内を出す（リンクを開くまでは今のアドレスのまま）。
 *
 * 今のパスワードが違う・新しいアドレスが使われている／今と同じ、はその項目に、送信の上限などはフォームの上に出す
 */
export function EmailChangePage() {
  const { user } = useAuth()
  const [form, setForm] = useState<EmailChangeForm>({ newEmail: '', password: '' })
  const [errors, setErrors] = useState<FormErrors<EmailChangeForm>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [sent, setSent] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const found = validateEmailChange(form)
    setErrors(found)
    if (Object.keys(found).length > 0) return
    setSubmitting(true)
    setFailure(null)
    try {
      await changeEmail(form.newEmail.trim(), form.password)
      setSent(true)
    } catch (err) {
      showFailure(err)
      setSubmitting(false)
    }
  }

  function showFailure(err: unknown) {
    if (err instanceof ApiError && err.code === 'INCORRECT_PASSWORD') {
      setErrors({ password: err.message })
      return
    }
    const emailError =
      err instanceof ApiError ? err.fieldErrors.find((e) => e.field === 'newEmail') : undefined
    if (emailError) {
      setErrors({ newEmail: emailError.message })
      return
    }
    setFailure(errorMessage(err))
  }

  return (
    <>
      <h1 className={styles.title}>メールアドレスの変更</h1>
      {sent ? (
        <div className={styles.card}>
          <p className={styles.message}>
            新しいメールアドレスに確認のメールを送りました。リンクを開くと変更されます
          </p>
          <div className={styles.actions}>
            <Link to="/settings">設定に戻る</Link>
          </div>
        </div>
      ) : (
        <form className={styles.card} onSubmit={(e) => void handleSubmit(e)} noValidate>
          <p className={styles.lead}>今のメールアドレス：{user?.email}</p>
          {failure && (
            <p className={styles.alert} role="alert">
              {failure}
            </p>
          )}
          <FormField
            label="新しいメールアドレス"
            type="email"
            autoComplete="email"
            value={form.newEmail}
            onChange={(e) => setForm({ ...form, newEmail: e.target.value })}
            error={errors.newEmail}
          />
          <FormField
            label="今のパスワード"
            type="password"
            autoComplete="current-password"
            value={form.password}
            onChange={(e) => setForm({ ...form, password: e.target.value })}
            error={errors.password}
          />
          <div className={styles.actions}>
            <Link to="/settings">キャンセル</Link>
            <button type="submit" className="button-primary" disabled={submitting}>
              {submitting ? '送信中…' : '確認のメールを送る'}
            </button>
          </div>
        </form>
      )}
    </>
  )
}
