import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { ConfirmDialog } from '../components/ConfirmDialog'
import { errorMessage, fetchUnreadCount, updateSettings } from '../lib/api/client'
import { useAuth } from '../lib/auth/authContext'
import { useToast } from '../lib/toast'
import styles from './SettingsPage.module.css'

/**
 * S-50 設定（/settings。docs/screens.md）。今はプライバシー（鍵アカウントの切り替え。F-53）だけ。
 * 単位（F-63）・メールアドレスとパスワードの変更・退会は段階 5 で足す。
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
