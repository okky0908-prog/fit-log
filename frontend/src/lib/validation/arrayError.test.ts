import { describe, expect, it } from 'vitest'
import { arrayError } from './arrayError'

describe('arrayError（一覧そのもののエラーの文言）', () => {
  it('一覧のエラーに文言があれば、それを返す', () => {
    expect(arrayError({ message: '種目を1つ以上追加してください' })).toBe(
      '種目を1つ以上追加してください',
    )
  })

  it('一覧の欄のエラーと一緒のときは、root に入った文言を返す', () => {
    expect(
      arrayError({ 0: { reps: { message: '欄' } }, root: { message: '種目は20件までです' } }),
    ).toBe('種目は20件までです')
  })

  it('両方あれば、一覧のエラーの文言を先に見る', () => {
    expect(arrayError({ message: '一覧', root: { message: 'root' } })).toBe('一覧')
  })

  it('一覧のエラーがない・欄のエラーだけなら undefined', () => {
    expect(arrayError(undefined)).toBeUndefined()
    expect(arrayError({ 0: { reps: { message: '欄' } } })).toBeUndefined()
    expect(arrayError({ root: {} })).toBeUndefined()
  })
})
