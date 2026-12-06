import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { act } from 'react'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import { LoadMore } from './LoadMore'

// 続きの読み込み（docs/screens.md「無限スクロール」）。ボタンと、下までスクロールしたとき（IntersectionObserver）

/** テストの環境（jsdom）にない IntersectionObserver の偽物。見えた・見えなくなったを、テストから起こす */
class FakeObserver {
  static instances: FakeObserver[] = []
  readonly targets: Element[] = []
  disconnected = false
  private readonly callback: IntersectionObserverCallback

  constructor(callback: IntersectionObserverCallback) {
    this.callback = callback
    FakeObserver.instances.push(this)
  }

  observe(target: Element) {
    this.targets.push(target)
  }

  disconnect() {
    this.disconnected = true
  }

  /** 見張っている要素が、画面に入った（isIntersecting = true）・出た（false） */
  fire(isIntersecting: boolean) {
    const entries = this.targets.map((target) => ({ target, isIntersecting }))
    act(() => {
      this.callback(entries as IntersectionObserverEntry[], this as unknown as IntersectionObserver)
    })
  }
}

/** いま見張っている（作り直されて、外されていない）偽物 */
function current(): FakeObserver {
  const active = FakeObserver.instances.filter((o) => !o.disconnected)
  expect(active).toHaveLength(1)
  return active[0]
}

const onLoad = vi.fn<() => void>()

beforeEach(() => {
  onLoad.mockReset()
  FakeObserver.instances = []
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('ボタン', () => {
  test('「さらに表示」を押すと読み込む', async () => {
    render(<LoadMore loading={false} onLoad={onLoad} />)
    await userEvent.click(screen.getByRole('button', { name: 'さらに表示' }))
    expect(onLoad).toHaveBeenCalledTimes(1)
  })

  test('読み込み中は「読み込み中…」と出し、押せない', () => {
    render(<LoadMore loading onLoad={onLoad} />)
    expect(screen.getByRole('button', { name: '読み込み中…' })).toBeDisabled()
  })
})

describe('下までスクロールしたとき', () => {
  beforeEach(() => {
    vi.stubGlobal('IntersectionObserver', FakeObserver)
  })

  test('ボタンが画面に入ったら読み込む', () => {
    render(<LoadMore loading={false} onLoad={onLoad} />)
    expect(current().targets).toEqual([screen.getByRole('button')])

    current().fire(true)
    expect(onLoad).toHaveBeenCalledTimes(1)
  })

  test('画面から出たときは読み込まない', () => {
    render(<LoadMore loading={false} onLoad={onLoad} />)
    current().fire(false)
    expect(onLoad).not.toHaveBeenCalled()
  })

  test('読み込み中に画面に入っても、重ねて読み込まない', () => {
    render(<LoadMore loading onLoad={onLoad} />)
    current().fire(true)
    expect(onLoad).not.toHaveBeenCalled()
  })

  test('読み込みが終わると見張り直し、画面から外したら見張りをやめる', () => {
    const { rerender, unmount } = render(<LoadMore loading onLoad={onLoad} />)
    const first = current()

    rerender(<LoadMore loading={false} onLoad={onLoad} />)
    expect(first.disconnected).toBe(true)
    current().fire(true)
    expect(onLoad).toHaveBeenCalledTimes(1)

    const second = current()
    unmount()
    expect(second.disconnected).toBe(true)
  })
})

test('IntersectionObserver のないブラウザでは、ボタンだけで読み込める', async () => {
  vi.stubGlobal('IntersectionObserver', undefined)
  render(<LoadMore loading={false} onLoad={onLoad} />)
  await userEvent.click(screen.getByRole('button', { name: 'さらに表示' }))
  expect(onLoad).toHaveBeenCalledTimes(1)
})
