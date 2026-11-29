import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import {
  ApiError,
  approveFollowRequest,
  errorMessage,
  rejectFollowRequest,
} from '../lib/api/client'
import { useToast } from '../lib/toast'
import { ConfirmDialog } from './ConfirmDialog'
import styles from './FollowRequestActions.module.css'

/** 押したあとの結果。gone はもうリクエストがなかった（取り消された・ほかの画面で承認した） */
export type FollowRequestResult = 'approved' | 'rejected' | 'gone'

interface Props {
  username: string
  displayName: string
  /** 承認・拒否が終わったあと（行を消す・文言に変える） */
  onDone: (result: FollowRequestResult) => void
}

/**
 * フォローのリクエストの「承認」「拒否」（docs/screens.md S-43・S-30、F-55・F-56）。拒否は確認ダイアログのあとに行う。
 * 元に戻す操作は用意しない。もうリクエストがなければ（404 FOLLOW_REQUEST_NOT_FOUND）、理由をお知らせで出して終わったことにする。
 * 送信中はどちらも押せない
 */
export function FollowRequestActions({ username, displayName, onDone }: Props) {
  const queryClient = useQueryClient()
  const toast = useToast()
  const [confirming, setConfirming] = useState(false)
  const mutation = useMutation({
    mutationFn: (action: 'approve' | 'reject') =>
      action === 'approve' ? approveFollowRequest(username) : rejectFollowRequest(username),
    onSuccess: (_data, action) => finish(action === 'approve' ? 'approved' : 'rejected'),
    onError: (err) => {
      toast(errorMessage(err))
      if (err instanceof ApiError && err.code === 'FOLLOW_REQUEST_NOT_FOUND') {
        finish('gone')
      }
    },
  })

  function finish(result: FollowRequestResult) {
    setConfirming(false)
    // リクエストの数（メニュー）・リクエスト一覧・フォロワーの数を取り直す
    void queryClient.invalidateQueries({ queryKey: ['notifications', 'unread-count'] })
    void queryClient.invalidateQueries({ queryKey: ['follow-requests'] })
    void queryClient.invalidateQueries({ queryKey: ['users'] })
    onDone(result)
  }

  return (
    <div className={styles.actions}>
      <button
        type="button"
        className="button-primary"
        aria-label={`${displayName}さんを承認`}
        disabled={mutation.isPending}
        onClick={() => mutation.mutate('approve')}
      >
        承認
      </button>
      <button
        type="button"
        className="button-secondary"
        aria-label={`${displayName}さんを拒否`}
        disabled={mutation.isPending}
        onClick={() => setConfirming(true)}
      >
        拒否
      </button>
      {confirming && (
        <ConfirmDialog
          title={`${displayName}さんのリクエストを拒否しますか？`}
          description="相手には知らせません。相手はもう一度リクエストを送れます"
          confirmLabel="拒否する"
          busy={mutation.isPending}
          onConfirm={() => mutation.mutate('reject')}
          onCancel={() => setConfirming(false)}
        />
      )}
    </div>
  )
}
