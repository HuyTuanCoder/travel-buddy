import { vi } from 'vitest'
import type { StreamEvent } from '@/types/chat'

/** Stands in for the browser's EventSource (jsdom has none) so a test can push server events. */
export class FakeEventSource {
  static CONNECTING = 0
  static OPEN = 1
  static CLOSED = 2
  static instances: FakeEventSource[] = []

  static get latest() {
    return FakeEventSource.instances[FakeEventSource.instances.length - 1]
  }

  readyState = FakeEventSource.OPEN
  url: string
  onopen: (() => void) | null = null
  onerror: ((error: unknown) => void) | null = null
  onmessage: ((event: { data: string }) => void) | null = null

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
  }

  close() {
    this.readyState = FakeEventSource.CLOSED
  }

  /** Delivers one server event. A closed stream delivers nothing, like the real one. */
  emit(type: StreamEvent['type'], content = '') {
    this.emitRaw(JSON.stringify({ type, content }))
  }

  emitRaw(data: string) {
    if (this.readyState !== FakeEventSource.CLOSED) this.onmessage?.({ data })
  }
}

/** Installs the fake and makes animation frames run only when the test calls flushFrames(). */
export function installFakeStream() {
  FakeEventSource.instances = []
  vi.stubGlobal('EventSource', FakeEventSource)

  let frames: FrameRequestCallback[] = []
  vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => frames.push(callback))
  vi.stubGlobal('cancelAnimationFrame', () => {})

  return {
    flushFrames: () => {
      const pending = frames
      frames = []
      pending.forEach((callback) => callback(0))
    },
  }
}
