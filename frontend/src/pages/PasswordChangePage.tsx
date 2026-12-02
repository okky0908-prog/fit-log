import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { FormField } from '../components/FormField'
import { ApiError, changePassword, errorMessage } from '../lib/api/client'
import { useToast } from '../lib/toast'
import {
  type FormErrors,
  type PasswordChangeForm,
  validatePasswordChange,
} from '../lib/validation/auth'
import styles from './AccountFormPage.module.css'

const EMPTY: PasswordChangeForm = { currentPassword: '', newPassword: '', newPasswordConfirm: '' }

/**
 * S-50 のパスワードの変更（/settings/password。docs/screens.md、F-07・A-11）。
 * 変更したら設定に戻り、ほかの端末ではログアウトされると伝える（この端末は A-11 が返した新しいトークンでログインしたまま）
 */
export function PasswordChangePage() {
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<PasswordChangeForm>(EMPTY)
  const [errors, setErrors] = useState<FormErrors<PasswordChangeForm>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  function field(name: keyof PasswordChangeForm) {
    return {
      value: form[name],
      onChange: (e: { target: { value: string } }) => setForm({ ...form, [name]: e.target.value }),
      error: errors[name],
    }
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const found = validatePasswordChange(form)
    setErrors(found)
    if (Object.keys(found).length > 0) return
    setSubmitting(true)
    setFailure(null)
    try {
      await changePassword(form.currentPassword, form.newPassword)
    } catch (err) {
      showFailure(err)
      setSubmitting(false)
      return
    }
    toast('パスワードを変更しました。ほかの端末ではログアウトされます')
    navigate('/settings')
  }

  function showFailure(err: unknown) {
    if (err instanceof ApiError && err.code === 'INCORRECT_PASSWORD') {
      setErrors({ currentPassword: err.message })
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
    <>
      <h1 className={styles.title}>パスワードの変更</h1>
      <form className={styles.card} onSubmit={(e) => void handleSubmit(e)} noValidate>
        {failure && (
          <p className={styles.alert} role="alert">
            {failure}
          </p>
        )}
        <FormField
          label="今のパスワード"
          type="password"
          autoComplete="current-password"
          {...field('currentPassword')}
        />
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
        <div className={styles.actions}>
          <Link to="/settings">キャンセル</Link>
          <button type="submit" className="button-primary" disabled={submitting}>
            {submitting ? '変更中…' : '変更する'}
          </button>
        </div>
      </form>
    </>
  )
}
