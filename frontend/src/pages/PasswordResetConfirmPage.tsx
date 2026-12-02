import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { FormField } from '../components/FormField'
import { ApiError, errorMessage, resetPassword } from '../lib/api/client'
import { useAuth } from '../lib/auth/authContext'
import { useToast } from '../lib/toast'
import { useNoReferrer } from '../lib/useNoReferrer'
import {
  type FormErrors,
  type PasswordResetForm,
  validatePasswordReset,
} from '../lib/validation/auth'
import styles from './AuthPage.module.css'

const EMPTY: PasswordResetForm = { newPassword: '', newPasswordConfirm: '' }

/** 変更したあとにログイン画面で出す案内（docs/screens.md S-04） */
export const PASSWORD_RESET_NOTICE =
  'パスワードを変更しました。新しいパスワードでログインしてください'

/**
 * S-04 パスワードの再設定（/password-reset/confirm?token=…。docs/screens.md）。ログインしていてもしていなくても開ける。
 *
 * - 変更したら、ログイン画面（S-01）へ移って案内を出す。ログインしたまま開いていたらログアウトする（A-09 はほかの端末のログインも無効にし、
 *   ログイン状態にはしない）
 * - リンクが使えない（URL にトークンがない・期限切れ・使用済み・不正）ときは、入力欄を出さずに申請し直す案内を出す
 * - サーバーの入力チェックで止まったときは、リンクはまだ使えるので、文言を項目に出してもう一度入力できるようにする
 */
export function PasswordResetConfirmPage() {
  useNoReferrer()
  const token = useSearchParams()[0].get('token')
  const { user, logout } = useAuth()
  const toast = useToast()
  const navigate = useNavigate()
  const [form, setForm] = useState<PasswordResetForm>(EMPTY)
  const [errors, setErrors] = useState<FormErrors<PasswordResetForm>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [invalid, setInvalid] = useState(!token)

  function field(name: keyof PasswordResetForm) {
    return {
      value: form[name],
      onChange: (e: { target: { value: string } }) => setForm({ ...form, [name]: e.target.value }),
      error: errors[name],
    }
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const found = validatePasswordReset(form)
    setErrors(found)
    if (Object.keys(found).length > 0) return
    setSubmitting(true)
    setFailure(null)
    try {
      await resetPassword(token ?? '', form.newPassword)
    } catch (err) {
      showFailure(err)
      setSubmitting(false)
      return
    }
    if (user) {
      await logout()
    }
    toast(PASSWORD_RESET_NOTICE)
    navigate('/login', { replace: true })
  }

  function showFailure(err: unknown) {
    if (err instanceof ApiError && err.code === 'INVALID_TOKEN') {
      setInvalid(true)
      return
    }
    const passwordError =
      err instanceof ApiError ? err.fieldErrors.find((e) => e.field === 'newPassword') : undefined
    if (passwordError) {
      setErrors({ newPassword: passwordError.message })
      return
    }
    setFailure(errorMessage(err))
  }

  return (
    <main className={styles.page}>
      <div className={styles.card}>
        <p className={styles.brand}>FIT LOG</p>
        <h1 className={styles.title}>新しいパスワードの設定</h1>
        {invalid ? (
          <>
            <p className={styles.message}>
              このリンクは使えません。もう一度リセットを申請してください
            </p>
            <div className={styles.links}>
              <Link to="/password-reset">パスワードのリセットを申請する</Link>
            </div>
          </>
        ) : (
          <form className={styles.form} onSubmit={handleSubmit} noValidate>
            {failure && (
              <p className={styles.alert} role="alert">
                {failure}
              </p>
            )}
            <FormField
              label="新しいパスワード"
              type="password"
              autoComplete="new-password"
              {...field('newPassword')}
            />
            <FormField
              label="新しいパスワード（確認）"
              type="password"
              autoComplete="new-password"
              {...field('newPasswordConfirm')}
            />
            <button type="submit" className="button-primary" disabled={submitting}>
              {submitting ? '変更中…' : 'パスワードを変更する'}
            </button>
          </form>
        )}
      </div>
    </main>
  )
}
