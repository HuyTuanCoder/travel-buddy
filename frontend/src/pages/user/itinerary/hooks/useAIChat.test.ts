import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { serveTrip } from '@/test/apiMock'
import { FakeEventSource, installFakeStream } from '@/test/fakeEventSource'
import { makeTrip } from '@/test/fixtures'
import { useAIChat } from './useAIChat'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

let mock: ReturnType<typeof serveTrip>
let frames: ReturnType<typeof installFakeStream>

beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(console, 'log').mockImplementation(() => {})
  vi.spyOn(console, 'error').mockImplementation(() => {})
  mock = serveTrip(api)
  frames = installFakeStream()
})

function start() {
  const onDraftReceived = vi.fn()
  const view = renderHook(() => useAIChat('trip-1', { onDraftReceived }))
  const emit = (...args: Parameters<FakeEventSource['emit']>) => act(() => FakeEventSource.latest.emit(...args))
  return { ...view, emit, onDraftReceived }
}

describe('opening the chat', () => {
  it('loads the saved history', async () => {
    mock.get.mockResolvedValue({ data: { messages: [{ id: '1', role: 'user', content: 'Hi' }] } })
    const { result } = start()
    await waitFor(() => expect(result.current.messages).toHaveLength(1))
    expect(mock.get).toHaveBeenCalledWith('/ai/chat/trip-1/history')
  })

  it('stays usable when history cannot be loaded', async () => {
    mock.get.mockRejectedValue(new Error('down'))
    const { result } = start()
    await waitFor(() => expect(console.error).toHaveBeenCalled())
    expect(result.current.messages).toEqual([])
  })

  it('opens the stream for this trip with the sign-in token, and closes it on leave', () => {
    localStorage.setItem('access_token', 'tok')
    const { unmount } = start()
    expect(FakeEventSource.latest.url).toBe('http://localhost:8000/api/v1/ai-stream/chat/trip-1/stream?token=tok')
    unmount()
    expect(FakeEventSource.latest.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('never writes the sign-in token to the console', () => {
    localStorage.setItem('access_token', 'secret-tok')
    const { emit } = start()
    FakeEventSource.latest.onopen?.()
    FakeEventSource.latest.onerror?.(new Error('blip'))
    emit('token', 'Hi')
    emit('done')
    const logged = [...vi.mocked(console.log).mock.calls, ...vi.mocked(console.error).mock.calls]
    expect(JSON.stringify(logged.map((args) => args.map(String)))).not.toContain('secret-tok')
  })
})

describe('stream events', () => {
  it('joins text pieces into one reply and finishes it on done', () => {
    const { result, emit } = start()
    emit('token', 'Hel')
    emit('token', 'lo')
    expect(result.current.messages).toMatchObject([{ role: 'agent', content: 'Hello', isStreaming: true }])
    expect(result.current.isThinking).toBe(true)
    emit('done')
    expect(result.current.messages[0].isStreaming).toBe(false)
    expect(result.current.isThinking).toBe(false)
    expect(FakeEventSource.latest.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('collects thoughts and tool calls until done', () => {
    const { result, emit } = start()
    emit('thought', 'Looking')
    emit('tool_call', 'search')
    expect(result.current.currentThought).toContain('Looking')
    expect(result.current.currentThought).toContain('Calling Tool: search')
    emit('done')
    expect(result.current.currentThought).toBe('')
  })

  it('hands over all draft changes of one frame together', () => {
    const { emit, onDraftReceived } = start()
    emit('draft_update', JSON.stringify([{ action: 'add' }]))
    emit('draft_update', JSON.stringify({ action: 'remove' }))
    expect(onDraftReceived).not.toHaveBeenCalled()
    act(() => frames.flushFrames())
    expect(onDraftReceived).toHaveBeenCalledExactlyOnceWith([{ action: 'add' }, { action: 'remove' }])
  })

  it('shows an error as a reply and stops thinking', () => {
    const { result, emit } = start()
    emit('thought', 'x')
    emit('error', 'Model failed')
    expect(result.current.messages.at(-1)!.content).toBe('**Error:** Model failed')
    expect(result.current.isThinking).toBe(false)
  })

  it('finishes the current reply on new_run', () => {
    const { result, emit } = start()
    emit('token', 'a')
    emit('new_run')
    expect(result.current.messages[0].isStreaming).toBe(false)
  })

  it('ignores data it cannot read', () => {
    const { result, emit, onDraftReceived } = start()
    act(() => FakeEventSource.latest.emitRaw('not json'))
    emit('draft_update', 'not json')
    act(() => frames.flushFrames())
    expect(result.current.messages).toEqual([])
    expect(onDraftReceived).not.toHaveBeenCalled()
  })

  it('[Bug #33] thoughts from a failed reply do not carry into the next one', async () => {
    const { result, emit } = start()
    emit('thought', 'old thought')
    emit('error', 'Model failed')
    await act(() => result.current.sendMessage('again'))
    emit('thought', 'new thought')
    expect(result.current.currentThought).not.toContain('old thought')
  })
})

describe('sending', () => {
  /** Starts the chat and lets the history request finish, as it has by the time a person types. */
  async function ready() {
    const view = start()
    await act(async () => {})
    return view
  }

  it('[Bug #34] puts the history before a message sent while it was loading', async () => {
    let deliver: (value: unknown) => void = () => {}
    mock.get.mockReturnValue(new Promise((resolve) => { deliver = resolve }))
    const { result } = start()
    await act(() => result.current.sendMessage('new'))
    await act(async () => deliver({ data: { messages: [{ id: '1', role: 'user', content: 'old' }] } }))
    expect(result.current.messages.map((message) => message.content)).toEqual(['old', 'new'])
  })

  it('[Bug #34] a message sent before history arrives stays on screen', async () => {
    let deliver: (value: unknown) => void = () => {}
    mock.get.mockReturnValue(new Promise((resolve) => { deliver = resolve }))
    const { result } = start()
    await act(() => result.current.sendMessage('quick'))
    await act(async () => deliver({ data: { messages: [] } }))
    expect(result.current.messages).toHaveLength(1)
  })

  it('shows the message and sends no draft with Draft Mode off', async () => {
    const { result } = await ready()
    await act(() => result.current.sendMessage('Plan day 1', makeTrip(), {}, false))
    expect(result.current.messages).toMatchObject([{ role: 'user', content: 'Plan day 1' }])
    expect(mock.post).toHaveBeenCalledWith('/ai/chat', { trip_id: 'trip-1', message: 'Plan day 1', itinerary_draft: null })
  })

  it('sends the draft and its change marks with Draft Mode on', async () => {
    const { result } = await ready()
    const draft = makeTrip()
    await act(() => result.current.sendMessage('Hi', draft, { a: { isAiModified: true } }, true))
    expect(mock.post.mock.calls[0][1].itinerary_draft).toEqual({ itinerary: draft, metadata: { a: { isAiModified: true } } })
  })

  it('says so when the AI service cannot be reached', async () => {
    mock.post.mockRejectedValue(new Error('down'))
    const { result } = await ready()
    await act(() => result.current.sendMessage('Hi'))
    expect(result.current.messages.at(-1)!.content).toBe('**System Error:** Could not reach AI backend.')
  })

  it('opens a new stream after the previous reply finished, and reuses an open one', async () => {
    const { result, emit } = await ready()
    await act(() => result.current.sendMessage('one'))
    expect(FakeEventSource.instances).toHaveLength(1)
    emit('done')
    await act(() => result.current.sendMessage('two'))
    expect(FakeEventSource.instances).toHaveLength(2)
  })
})
