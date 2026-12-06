import { describe, expect, it } from 'vitest'
import { ApiError } from './client'
import { fieldErrorsOf } from './fieldErrors'

const FIELDS = ['name', 'bodyPart'] as const

function validationError(...errors: { field: string; message: string }[]): ApiError {
  return new ApiError(400, 'VALIDATION_ERROR', '入力の内容を確認してください', errors)
}

describe('fieldErrorsOf', () => {
  it('画面の欄の項目エラーを、欄の名前ごとの文言にする', () => {
    const err = validationError(
      { field: 'name', message: '同じ名前の種目があります' },
      { field: 'bodyPart', message: '部位を選んでください' },
    )
    expect(fieldErrorsOf(err, FIELDS)).toEqual({
      name: '同じ名前の種目があります',
      bodyPart: '部位を選んでください',
    })
  })

  it('画面にない欄の項目エラーは入れない（上にまとめて出す側に回す）', () => {
    const err = validationError(
      { field: 'name', message: '同じ名前の種目があります' },
      { field: 'unknown', message: '画面にない欄' },
    )
    expect(fieldErrorsOf(err, FIELDS)).toEqual({ name: '同じ名前の種目があります' })
  })

  it('画面の欄の項目エラーが1件もなければ空', () => {
    const err = validationError({ field: 'unknown', message: '画面にない欄' })
    expect(fieldErrorsOf(err, FIELDS)).toEqual({})
  })

  it('同じ欄に2件あれば、先の1件を出す', () => {
    const err = validationError(
      { field: 'name', message: '1件目' },
      { field: 'name', message: '2件目' },
    )
    expect(fieldErrorsOf(err, FIELDS)).toEqual({ name: '1件目' })
  })

  it('項目エラーのない API のエラー（上限・権限など）は空', () => {
    const err = new ApiError(409, 'LIMIT_EXCEEDED', '自分専用の種目は100件までです')
    expect(fieldErrorsOf(err, FIELDS)).toEqual({})
  })

  it('API のエラーでないもの（想定外の例外）は空', () => {
    expect(fieldErrorsOf(new Error('想定外'), FIELDS)).toEqual({})
    expect(fieldErrorsOf(undefined, FIELDS)).toEqual({})
  })

  describe('パスワードが違う（INCORRECT_PASSWORD）', () => {
    const incorrect = new ApiError(400, 'INCORRECT_PASSWORD', 'パスワードが正しくありません')

    it('指定した欄に、エラーの文言を出す', () => {
      expect(
        fieldErrorsOf(incorrect, ['newPassword', 'currentPassword'], {
          incorrectPassword: 'currentPassword',
        }),
      ).toEqual({ currentPassword: 'パスワードが正しくありません' })
    })

    it('欄を指定しなければ、空（上にまとめて出す）', () => {
      expect(fieldErrorsOf(incorrect, ['newPassword'])).toEqual({})
    })

    it('ほかのコードのエラーは、パスワードの欄に出さない', () => {
      const err = new ApiError(401, 'UNAUTHENTICATED', 'ログインしてください')
      expect(fieldErrorsOf(err, [], { incorrectPassword: 'password' })).toEqual({})
    })
  })
})
