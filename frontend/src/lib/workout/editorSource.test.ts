import { describe, expect, it } from 'vitest'
import type { Workout, WorkoutExercise } from '../api/types'
import { savedMessage, sourceFromParams } from './editorSource'

describe('sourceFromParams（記録の作成を、テンプレート・記録を入れて開く）', () => {
  it('?template=ID はテンプレート', () => {
    expect(sourceFromParams(new URLSearchParams('template=12'))).toEqual({
      kind: 'template',
      id: 12,
    })
  })

  it('?copy=ID は記録（この記録を複製）', () => {
    expect(sourceFromParams(new URLSearchParams('copy=34'))).toEqual({ kind: 'workout', id: 34 })
  })

  it('両方あれば、テンプレートを先に見る', () => {
    expect(sourceFromParams(new URLSearchParams('copy=34&template=12'))).toEqual({
      kind: 'template',
      id: 12,
    })
  })

  it('数字でない ID は無視し、もう一方を見る', () => {
    expect(sourceFromParams(new URLSearchParams('template=abc&copy=34'))).toEqual({
      kind: 'workout',
      id: 34,
    })
  })

  it.each(['', 'template=', 'template=-1', 'template=1.5', 'copy=1e3', 'other=1'])(
    '入れる元がない（%s）なら null',
    (query) => {
      expect(sourceFromParams(new URLSearchParams(query))).toBeNull()
    },
  )
})

describe('savedMessage（保存したあとのお知らせ）', () => {
  function exercise(name: string, personalBest: boolean): WorkoutExercise {
    return {
      exerciseId: 1,
      name,
      bodyPart: 'chest',
      recordType: 'weight_reps',
      isRunning: false,
      personalBest,
      sets: [],
    }
  }

  function saved(exercises: WorkoutExercise[]): Workout {
    return {
      id: 1,
      author: { username: 'yamada', displayName: '山田太郎', iconUrl: null, isPrivate: false },
      performedOn: '2026-11-10',
      createdAt: '2026-11-10T19:00:00+09:00',
      editedAt: null,
      body: '',
      durationMin: null,
      visibility: 'public',
      exercises,
      images: [],
      likeCount: 0,
      likedByMe: false,
      commentCount: 0,
      mine: true,
    }
  }

  it('自己ベストを更新した種目がなければ、いつもの文言', () => {
    expect(savedMessage(saved([exercise('ベンチプレス', false)]), '記録を投稿しました')).toBe(
      '記録を投稿しました',
    )
  })

  it('自己ベストを更新した種目があれば、それを伝える（2つ以上なら先の種目）', () => {
    const workout = saved([
      exercise('スクワット', false),
      exercise('ベンチプレス', true),
      exercise('デッドリフト', true),
    ])
    expect(savedMessage(workout, '記録を投稿しました')).toBe(
      '🏆 ベンチプレスの自己ベストを更新しました！',
    )
  })
})
