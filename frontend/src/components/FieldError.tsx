import styles from './FieldError.module.css'

/** 入力の欄の下に出すエラー。文言がなければ何も出さない（記録の作成・編集の画面で使う） */
export function FieldError({ id, message }: { id?: string; message?: string }) {
  return message ? (
    <p id={id} className={styles.error}>
      {message}
    </p>
  ) : null
}
