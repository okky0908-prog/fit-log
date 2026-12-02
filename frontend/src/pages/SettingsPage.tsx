import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Link } from 'react-router'
import { ConfirmDialog } from '../components/ConfirmDialog'
import {
  errorMessage,
  fetchUnreadCount,
  type SettingsInput,
  updateSettings,
} from '../lib/api/client'
import type { Me } from '../lib/api/types'
import { useAuth } from '../lib/auth/authContext'
import { useResendVerification } from '../lib/auth/useResendVerification'
import { useToast } from '../lib/toast'
import styles from './SettingsPage.module.css'

/** 単位の選択肢。値は API の値、名前は画面に出す文言 */
const WEIGHT_UNITS: { value: Me['weightUnit']; label: string }[] = [
  { value: 'kg', label: 'kg' },
  { value: 'lb', label: 'lb' },
]
const DISTANCE_UNITS: { value: Me['distanceUnit']; label: string }[] = [
  { value: 'km', label: 'km' },
  { value: 'mi', label: 'マイル' },
]

/** 単位を変えたときのお知らせ。変えた項目の名前と、選んだ単位の名前を出す */
function unitChangedMessage(input: SettingsInput): string {
  if (input.weightUnit) {
    return `重量の単位を ${input.weightUnit} にしました`
  }
  return `距離の単位を${DISTANCE_UNITS.find((u) => u.value === input.distanceUnit)?.label}にしました`
}

/**
 * S-50 設定（/settings。docs/screens.md）。単位（F-63）・プライバシー（鍵アカウントの切り替え。F-53）・アカウント
 * （メールアドレスの変更・パスワードの変更・プロフィールの編集・ログアウト・退会。F-05〜F-07・F-09）。
 * メールアドレスの変更・パスワードの変更・退会は、設定の下の画面（/settings/email など）で行う。
 *
 * 単位は、選んだらすぐ保存する。保存したらログイン中のユーザーの情報を取り直す（ほかの画面はそこから単位を読むので、すぐ切り替わる）。
 * 保存している間は、選んだ単位を出し、ほかの単位を選べないようにする。
 *
 * 鍵アカウントは、オン・オフのどちらも確認してから保存する。オフにするときは、承認待ちのリクエストがすべて承認されることと、その数を出す
 */
export function SettingsPage() {
  const { user, reloadUser } = useAuth()
  const toast = useToast()
  const queryClient = useQueryClient()
  const switchId = useId()
  const descriptionId = useId()
  const [confirming, setConfirming] = useState(false)
  const isPrivate = user?.isPrivate ?? false
  // メニューと同じ問い合わせ（A-121）。オフにするときの確認に、承認待ちのリクエストの数を出す
  const counts = useQuery({
    queryKey: ['notifications', 'unread-count'],
    queryFn: fetchUnreadCount,
  })
  const requestCount = counts.data?.followRequestCount ?? 0

  const unitMutation = useMutation({
    mutationFn: (input: SettingsInput) => updateSettings(input),
    onSuccess: async (_me, input) => {
      await reloadUser()
      toast(unitChangedMessage(input))
    },
    onError: (err) => toast(errorMessage(err)),
  })
  // 保存している間は選んだ単位、それ以外は今の設定の単位を選んだ状態にする
  const pendingUnits = unitMutation.isPending ? unitMutation.variables : undefined
  const weightUnit = pendingUnits?.weightUnit ?? user?.weightUnit ?? 'kg'
  const distanceUnit = pendingUnits?.distanceUnit ?? user?.distanceUnit ?? 'km'
  const unitsDisabled = unitMutation.isPending || !user

  const mutation = useMutation({
    mutationFn: (next: boolean) => updateSettings({ isPrivate: next }),
    onSuccess: async (me) => {
      setConfirming(false)
      await reloadUser()
      // 鍵アカウントをやめたら、リクエストがすべて承認されるので、数とフォロワーを取り直す
      void queryClient.invalidateQueries({ queryKey: ['notifications', 'unread-count'] })
      void queryClient.invalidateQueries({ queryKey: ['follow-requests'] })
      void queryClient.invalidateQueries({ queryKey: ['users'] })
      toast(me.isPrivate ? '鍵アカウントにしました' : '鍵アカウントをやめました')
    },
    onError: (err) => {
      setConfirming(false)
      toast(errorMessage(err))
    },
  })

  return (
    <>
      <h1 className={styles.title}>設定</h1>
      <section aria-labelledby={`${switchId}-units`} className={styles.card}>
        <h2 id={`${switchId}-units`} className={styles.cardTitle}>
          単位
        </h2>
        <UnitChoices
          name="重量"
          choices={WEIGHT_UNITS}
          value={weightUnit}
          disabled={unitsDisabled}
          onChange={(value) => unitMutation.mutate({ weightUnit: value })}
        />
        <UnitChoices
          name="距離"
          choices={DISTANCE_UNITS}
          value={distanceUnit}
          disabled={unitsDisabled}
          onChange={(value) => unitMutation.mutate({ distanceUnit: value })}
        />
      </section>
      <section aria-labelledby={`${switchId}-heading`} className={styles.card}>
        <h2 id={`${switchId}-heading`} className={styles.cardTitle}>
          プライバシー
        </h2>
        <div className={styles.row}>
          <label htmlFor={switchId} className={styles.label}>
            鍵アカウント
          </label>
          <input
            id={switchId}
            type="checkbox"
            role="switch"
            className={styles.switch}
            checked={isPrivate}
            aria-checked={isPrivate}
            aria-describedby={descriptionId}
            disabled={mutation.isPending || !user}
            // 確認してから保存するので、押しただけでは切り替えない
            onChange={() => setConfirming(true)}
          />
        </div>
        <p id={descriptionId} className={styles.description}>
          オンにすると、フォローを承認制にします。
        </p>
      </section>
      <AccountSection />
      {confirming &&
        (isPrivate ? (
          <ConfirmDialog
            title="鍵アカウントをやめますか？"
            description={`承認待ちのリクエスト（${requestCount}件）はすべて承認されます`}
            confirmLabel="鍵アカウントをやめる"
            tone="primary"
            busy={mutation.isPending}
            onConfirm={() => mutation.mutate(false)}
            onCancel={() => setConfirming(false)}
          />
        ) : (
          <ConfirmDialog
            title="鍵アカウントにしますか？"
            description="承認したフォロワーだけが、あなたの記録と目標を見られるようになります。今のフォロワーはそのままです"
            confirmLabel="鍵アカウントにする"
            tone="primary"
            busy={mutation.isPending}
            onConfirm={() => mutation.mutate(true)}
            onCancel={() => setConfirming(false)}
          />
        ))}
    </>
  )
}

/** 単位の選択肢（ラジオボタンの組）。選んだらすぐ onChange を呼ぶ */
function UnitChoices<T extends string>({
  name,
  choices,
  value,
  disabled,
  onChange,
}: {
  name: string
  choices: { value: T; label: string }[]
  value: T
  disabled: boolean
  onChange: (value: T) => void
}) {
  const id = useId()
  return (
    <div className={styles.row}>
      <span id={id} className={styles.label}>
        {name}
      </span>
      <div role="radiogroup" aria-labelledby={id} className={styles.choices}>
        {choices.map((choice) => (
          <label key={choice.value} className={styles.choice}>
            <input
              type="radio"
              name={id}
              value={choice.value}
              checked={choice.value === value}
              disabled={disabled}
              onChange={() => onChange(choice.value)}
            />
            {choice.label}
          </label>
        ))}
      </div>
    </div>
  )
}

/** 設定の「アカウント」。メールアドレス（確認済みか）・パスワード・プロフィールの各画面へのリンクと、ログアウト・退会 */
function AccountSection() {
  const { user, logout } = useAuth()
  const resend = useResendVerification()
  const headingId = useId()
  return (
    <>
      <section aria-labelledby={headingId} className={styles.card}>
        <h2 id={headingId} className={styles.cardTitle}>
          アカウント
        </h2>
        <div className={styles.row}>
          <div className={styles.item}>
            <span className={styles.label}>メールアドレス</span>
            <span className={styles.value}>{user?.email}</span>
            <span>{user?.emailVerified ? '（確認済み）' : '（未確認）'}</span>
            {user && !user.emailVerified && (
              <button
                type="button"
                className={`button-secondary ${styles.small}`}
                disabled={resend.isPending}
                onClick={() => resend.mutate()}
              >
                確認メールを再送
              </button>
            )}
          </div>
          <Link to="/settings/email" aria-label="メールアドレスを変更">
            変更
          </Link>
        </div>
        <div className={styles.row}>
          <span className={styles.label}>パスワード</span>
          <Link to="/settings/password" aria-label="パスワードを変更">
            変更
          </Link>
        </div>
        <div className={styles.row}>
          <span className={styles.label}>プロフィール</span>
          <Link to="/settings/profile" aria-label="プロフィールを編集">
            編集 ›
          </Link>
        </div>
      </section>
      <div className={styles.accountActions}>
        <button type="button" className="button-secondary" onClick={() => void logout()}>
          ログアウト
        </button>
        <Link to="/settings/delete-account" className={styles.deleteLink}>
          退会する
        </Link>
      </div>
    </>
  )
}
