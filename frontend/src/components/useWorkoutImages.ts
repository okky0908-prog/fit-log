import { useEffect, useRef, useState } from 'react'
import type { Workout } from '../lib/api/types'
import { shrinkImage, UNUSABLE_IMAGE_MESSAGE, UnusableImageError } from '../lib/image/shrink'
import { type ImageItem, MAX_IMAGES } from './WorkoutImagesField'

/**
 * 記録の作成・編集の、画像の欄（WorkoutImagesField）の状態。
 * 今の画像（編集）のあとに、新しく選んで縮小した画像を並べる（docs/api.md A-22 の keepImageIds・images）
 */
export function useWorkoutImages(workout?: Workout) {
  const [items, setItems] = useState<ImageItem[]>(() =>
    (workout?.images ?? []).map((image) => ({
      kind: 'existing',
      key: `existing-${image.id}`,
      id: image.id,
      url: image.url,
    })),
  )
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string | null>(null)
  const [changed, setChanged] = useState(false)
  const nextKey = useRef(0)
  // 画面を閉じたら、プレビューに使った仮の URL を捨てる（ブラウザのメモリを空ける）
  const itemsRef = useRef(items)
  useEffect(() => {
    itemsRef.current = items
  }, [items])
  useEffect(
    () => () => {
      for (const item of itemsRef.current) {
        if (item.kind === 'new') URL.revokeObjectURL(item.url)
      }
    },
    [],
  )

  async function add(files: File[]) {
    const room = MAX_IMAGES - items.length
    const messages = files.length > room ? ['画像は4枚まで選べます'] : []
    setBusy(true)
    const added: ImageItem[] = []
    for (const file of files.slice(0, room)) {
      try {
        const blob = await shrinkImage(file)
        nextKey.current += 1
        added.push({
          kind: 'new',
          key: `new-${nextKey.current}`,
          blob,
          url: URL.createObjectURL(blob),
        })
      } catch (err) {
        messages.unshift(err instanceof UnusableImageError ? err.message : UNUSABLE_IMAGE_MESSAGE)
      }
    }
    setItems((current) => [...current, ...added])
    setMessage(messages.length > 0 ? [...new Set(messages)].join(' ') : null)
    setChanged(true)
    setBusy(false)
  }

  function remove(index: number) {
    const item = items[index]
    if (item.kind === 'new') URL.revokeObjectURL(item.url)
    setItems(items.filter((_, i) => i !== index))
    setMessage(null)
    setChanged(true)
  }

  const kept = items.filter((item) => item.kind === 'existing')

  /** サーバーの画像のエラー。images[0] は新しい画像の何枚目かなので、並んでいる順の番号にする */
  function describeError(path: string, text: string): string {
    const match = /^images\.(\d+)$/.exec(path)
    return match ? `画像 ${kept.length + Number(match[1]) + 1}：${text}` : text
  }

  return {
    items,
    busy,
    message,
    changed,
    add,
    remove,
    setMessage,
    describeError,
    keptIds: () => kept.map((item) => item.id),
    newBlobs: () => items.flatMap((item) => (item.kind === 'new' ? [item.blob] : [])),
  }
}
