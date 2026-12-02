import { useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { FormField } from '../components/FormField'
import { errorMessage, requestPasswordReset } from '../lib/api/client'
import {
  type FormErrors,
  type PasswordResetRequestForm,
  validatePasswordResetRequest,
} from '../lib/validation/auth'
import styles from './AuthPage.module.css'

/**
 * S-03 パスワードのリセット（申請）（docs/screens.md）。ログインしていない人の画面（ログイン済みならホームへ）。
 *
 * 送ったあとは、入力したアドレスが登録されているかどうかに関係なく同じ案内を出す（A-08 も、どの場合も同じ 202 を返す）
 */
export function PasswordResetRequestPage() {
  const [form, setForm] = useState<PasswordResetRequestForm>({ email: '' })
  const [errors, setErrors] = useState<FormErrors<PasswordResetRequestForm>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [sent, setSent] = useState(false)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const found = validatePasswordResetRequest(form)
    setErrors(found)
    if (Object.keys(found).length > 0) return
    setSubmitting(true)
    setFailure(null)
    try {
      await requestPasswordReset(form.email.trim())
      setSent(true)
    } catch (err) {
      // 入力した内容は消さない
      setFailure(errorMessage(err))
      setSubmitting(false)
    }
  }

  return (
    <main className={styles.page}>
      <div className={styles.card}>
        <p className={styles.brand}>FIT LOG</p>
        <h1 className={styles.title}>パスワードのリセット</h1>
        {sent ? (
          <p className={styles.message}>
            入力したメールアドレスが登録されていれば、再設定のリンクを送りました。30分以内に開いてください
          </p>
        ) : (
          <form className={styles.form} onSubmit={handleSubmit} noValidate>
            <p className={styles.lead}>
              登録したメールアドレスを入力すると、パスワードを再設定するためのリンクをお送りします。
            </p>
            {failure && (
              <p className={styles.alert} role="alert">
                {failure}
              </p>
            )}
            <FormField
              label="メールアドレス"
              type="email"
              autoComplete="email"
              value={form.email}
              onChange={(e) => setForm({ email: e.target.value })}
              error={errors.email}
            />
            <button type="submit" className="button-primary" disabled={submitting}>
              {submitting ? '送信中…' : 'メールを送る'}
            </button>
          </form>
        )}
        <div className={styles.links}>
          <Link to="/login">ログインに戻る</Link>
        </div>
      </div>
    </main>
  )
}
