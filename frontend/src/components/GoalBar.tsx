import styles from './GoalBar.module.css'

/**
 * 目標の達成率のバー（<progress>。読み上げでは「〇〇の達成率」と値を伝える）。
 * プロフィールの公開している目標・ホームの今週のひとこと・記録の画面の目標の欄で使う
 */
export function GoalBar({ name, rate }: { name: string; rate: number }) {
  return <progress aria-label={`${name}の達成率`} max={100} value={rate} className={styles.bar} />
}
