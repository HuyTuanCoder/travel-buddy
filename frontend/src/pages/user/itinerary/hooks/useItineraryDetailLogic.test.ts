import { act, renderHook, waitFor } from '@testing-library/react'
import { createElement, type ReactNode } from 'react'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError, serveTrip } from '@/test/apiMock'
import { makeMembers, makeTrip } from '@/test/fixtures'
import type { BatchUpdateDayRequest } from '@/types/itineraryTypes'
import type { SuggestionResponse, UpsertSuggestionRequest } from '@/types/suggestionTypes'
import { itWithJava, javaDto } from '@/test/javaContract'
import { CurrentUserContext } from '@/contexts/useCurrentUser'
import { useItineraryDetailLogic } from './useItineraryDetailLogic'

const navigate = vi.hoisted(() => vi.fn())

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))
vi.mock('react-router-dom', async (original) => ({ ...(await original<object>()), useNavigate: () => navigate }))

let mock: ReturnType<typeof serveTrip>

beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(console, 'error').mockImplementation(() => {})
  mock = serveTrip(api)
})

const wrapper = ({ children }: { children: ReactNode }) => createElement(MemoryRouter, null, children)

async function load() {
  const view = renderHook(() => useItineraryDetailLogic('trip-1'), { wrapper })
  await waitFor(() => expect(view.result.current.isLoading).toBe(false))
  return view.result
}

type Hook = Awaited<ReturnType<typeof load>>
const draftDays = (hook: Hook) => hook.current.draftItinerary!.days
const stopIds = (hook: Hook, day: number) => draftDays(hook)[day].stops.map((stop) => stop.id)
const writes = () => mock.post.mock.calls.length + mock.put.mock.calls.length + mock.delete.mock.calls.length
const addAiStop = (hook: Hook) =>
  act(() => hook.current.dispatchDraftActions([{ action: 'add', day_number: 2, google_place_id: 'place-ai', name: 'AI stop' }]))

describe('loading', () => {
  it('fetches the trip and its members, with Draft Mode off', async () => {
    const hook = await load()
    expect(hook.current.itinerary).toEqual(makeTrip())
    expect(hook.current.draftItinerary).toEqual(makeTrip())
    expect(hook.current.members).toEqual(makeMembers())
    expect(hook.current.isDraftMode).toBe(false)
  })

  it('reports why loading failed', async () => {
    mock.get.mockRejectedValue(apiError('Not a member'))
    expect((await load()).current.error).toBe('Not a member')
  })
})

describe('with Draft Mode off, each action is saved at once', () => {
  it('renames the trip, then reloads it', async () => {
    const hook = await load()
    mock.get.mockClear()
    await act(() => hook.current.handleUpdateItinerary({ title: 'Kyoto' }))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1', { title: 'Kyoto' })
    expect(mock.get).toHaveBeenCalledWith('/itineraries/trip-1')
  })

  it('deletes the trip and goes back to the list', async () => {
    const hook = await load()
    await act(() => hook.current.handleDeleteItinerary())
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/trip-1')
    expect(navigate).toHaveBeenCalledWith('/trips')
  })

  it('adds and removes days and stops', async () => {
    const hook = await load()
    await act(() => hook.current.handleAddDay({ scheduledDate: null }))
    await act(() => hook.current.handleRemoveDay('day-2'))
    await act(() => hook.current.handleAddStop('day-1', { googlePlaceId: 'p', stopType: 'TRANSIT' }))
    await act(() => hook.current.handleUpdateStop('a', { userNotes: 'x' }))
    await act(() => hook.current.handleRemoveStop('b'))

    expect(mock.post).toHaveBeenCalledWith('/itineraries/trip-1/days', { scheduledDate: null })
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/days/day-2')
    expect(mock.post).toHaveBeenCalledWith('/itineraries/days/day-1/stops', { googlePlaceId: 'p', stopType: 'TRANSIT' })
    expect(mock.put).toHaveBeenCalledWith('/itineraries/stops/a', { userNotes: 'x' })
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/stops/b')
  })

  it('closes the add-stop form after a successful add', async () => {
    const hook = await load()
    act(() => hook.current.setAddStopDayId('day-1'))
    await act(() => hook.current.handleAddStop('day-1', { googlePlaceId: 'p', stopType: 'TRANSIT' }))
    expect(hook.current.addStopDayId).toBeNull()
  })

  it('shows the server message when an action fails', async () => {
    const hook = await load()
    mock.post.mockRejectedValue(apiError('Time overlaps'))
    await act(() => hook.current.handleAddStop('day-1', { googlePlaceId: 'p', stopType: 'TRANSIT' }))
    expect(hook.current.error).toBe('Time overlaps')

    mock.put.mockRejectedValue(apiError('Viewers cannot edit'))
    await act(() => hook.current.handleUpdateStop('a', { userNotes: 'x' }))
    expect(hook.current.error).toBe('Viewers cannot edit')

    mock.delete.mockRejectedValue(apiError('Gone'))
    await act(() => hook.current.handleRemoveStop('a'))
    expect(hook.current.error).toBe('Gone')
    await act(() => hook.current.handleRemoveDay('day-1'))
    await act(() => hook.current.handleDeleteItinerary())
    expect(navigate).not.toHaveBeenCalled()
  })

  it('shows a drag at once and sends the new order', async () => {
    const hook = await load()
    await act(async () => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    expect(stopIds(hook, 0)).toEqual(['b', 'a'])
    expect(mock.put).toHaveBeenCalledWith('/itineraries/days/day-1/stops/reorder', { stopIds: ['b', 'a'] })
  })

  it('[Bug #29] sends drag writes one at a time, in order', async () => {
    const hook = await load()
    let finishFirst: () => void = () => {}
    mock.put.mockReturnValueOnce(new Promise((resolve) => { finishFirst = () => resolve({ data: {} }) }))
    await act(async () => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    await act(async () => hook.current.handleSwapDays(1, 2))
    expect(mock.put).toHaveBeenCalledTimes(1)
    await act(async () => finishFirst())
    expect(mock.put.mock.calls.map(([url]) => url)).toEqual([
      '/itineraries/days/day-1/stops/reorder',
      '/itineraries/trip-1/days/swap',
    ])
  })

  it('drops the writes waiting behind a failed one, and reloads', async () => {
    const hook = await load()
    mock.put.mockRejectedValueOnce(apiError('Conflict'))
    await act(async () => {
      hook.current.handleSwapDays(1, 2)
      hook.current.handleSwapDays(2, 1)
    })
    expect(mock.put).toHaveBeenCalledTimes(1)
    expect(draftDays(hook).map((day) => day.id)).toEqual(['day-1', 'day-2'])

    await act(async () => hook.current.handleSwapDays(1, 2))
    expect(mock.put).toHaveBeenCalledTimes(2)
  })

  it('ignores a drag from or to a day that does not exist', async () => {
    const hook = await load()
    await act(async () => hook.current.handleOptimisticDragDrop('a', 'day-1', 'gone', 0, 0))
    expect(stopIds(hook, 0)).toEqual(['a', 'b'])
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('sends a move when a stop is dragged to another day', async () => {
    const hook = await load()
    vi.useFakeTimers()
    act(() => hook.current.handleOptimisticDragDrop('a', 'day-1', 'day-2', 0, 0))
    await act(() => vi.advanceTimersByTimeAsync(0))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/stops/a/move', { targetDayId: 'day-2', targetVisitOrder: 1 })
  })

  it('swaps two days', async () => {
    const hook = await load()
    vi.useFakeTimers()
    act(() => hook.current.handleSwapDays(1, 2))
    expect(draftDays(hook).map((day) => day.id)).toEqual(['day-2', 'day-1'])
    await act(() => vi.advanceTimersByTimeAsync(500))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/days/swap', { dayA: 1, dayB: 2 })
  })

  it('reloads the saved trip when a drag cannot be saved', async () => {
    const hook = await load()
    mock.put.mockRejectedValue(apiError('Conflict'))
    mock.get.mockClear()
    vi.useFakeTimers()
    act(() => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    await act(() => vi.advanceTimersByTimeAsync(500))
    expect(mock.get).toHaveBeenCalledWith('/itineraries/trip-1')
  })

  it('[Bug #29] two changes made within half a second are both saved', async () => {
    const hook = await load()
    vi.useFakeTimers()
    act(() => hook.current.handleOptimisticDragDrop('a', 'day-1', 'day-2', 0, 0))
    act(() => hook.current.handleSwapDays(1, 2))
    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/stops/a/move', expect.anything())
  })

  it('[Bug #23] the visit numbers follow the new order after a drag', async () => {
    const hook = await load()
    vi.useFakeTimers()
    act(() => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    expect(draftDays(hook)[0].stops.map((stop) => stop.visitOrder)).toEqual([1, 2])
  })
})

describe('a failure without a server message', () => {
  const actions: [string, (hook: Hook) => unknown][] = [
    ['Failed to update trip.', (hook) => hook.current.handleUpdateItinerary({ title: 'x' })],
    ['Failed to delete trip.', (hook) => hook.current.handleDeleteItinerary()],
    ['Failed to add day.', (hook) => hook.current.handleAddDay({})],
    ['Failed to remove day.', (hook) => hook.current.handleRemoveDay('day-1')],
    ['Failed to add stop.', (hook) => hook.current.handleAddStop('day-1', { googlePlaceId: 'p', stopType: 'TRANSIT' })],
    ['Failed to update stop.', (hook) => hook.current.handleUpdateStop('a', {})],
    ['Failed to remove stop.', (hook) => hook.current.handleRemoveStop('a')],
    ['Failed to invite member.', (hook) => hook.current.handleInvite('u', 'VIEWER')],
    ['Failed to remove member.', (hook) => hook.current.handleRemoveMember('u')],
    ['Failed to update member role.', (hook) => hook.current.handleUpdateMemberRole('u', 'VIEWER')],
    ['Failed to transfer ownership.', (hook) => hook.current.handleTransferOwnership('u')],
    ['Failed to save drafts.', (hook) => hook.current.handleDraftSave()],
  ]

  it.each(actions)('shows "%s"', async (message, run) => {
    const hook = await load()
    mock.post.mockRejectedValue({ response: { data: {} } })
    mock.put.mockRejectedValue({ response: { data: {} } })
    mock.delete.mockRejectedValue({ response: { data: {} } })
    await act(async () => { await run(hook) })
    expect(hook.current.error).toBe(message)
  })

  it('shows a loading message too', async () => {
    mock.get.mockRejectedValue({ response: { data: {} } })
    expect((await load()).current.error).toBe('Failed to load trip details.')
  })

  it('does nothing before the trip has loaded', () => {
    mock.get.mockReturnValue(new Promise(() => {}))
    const { result } = renderHook(() => useItineraryDetailLogic('trip-1'), { wrapper })
    act(() => {
      result.current.dispatchDraftActions([{ action: 'add_day', day_number: 1 }])
      result.current.handleDraftUpdate(() => {}, [], 'USER')
      result.current.handleSwapDays(1, 2)
      result.current.handleOptimisticDragDrop('a', 'day-1', 'day-1', 0, 1)
      result.current.handleDraftDiscard()
    })
    act(() => { void result.current.handleDraftSave() })
    expect(result.current.draftItinerary).toBeNull()
    expect(mock.post).not.toHaveBeenCalled()
  })
})

describe('with Draft Mode on, nothing is sent until Save', () => {
  async function loadInDraftMode() {
    const hook = await load()
    act(() => hook.current.toggleDraftMode())
    return hook
  }

  it('keeps day, drag, swap and AI changes local', async () => {
    const hook = await loadInDraftMode()
    vi.useFakeTimers()
    await act(() => hook.current.handleAddDay({ scheduledDate: null }))
    await act(() => hook.current.handleRemoveDay('day-2'))
    act(() => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    act(() => hook.current.handleSwapDays(1, 3))
    act(() => hook.current.dispatchDraftActions([{ action: 'remove', day_number: 1, id: 'a' }]))
    await act(() => vi.advanceTimersByTimeAsync(1000))

    expect(writes()).toBe(0)
    expect(hook.current.itinerary).toEqual(makeTrip())
  })

  it('marks dragged stops as changed by the user', async () => {
    const hook = await loadInDraftMode()
    act(() => hook.current.handleOptimisticDragDrop('b', 'day-1', 'day-1', 1, 0))
    expect(hook.current.modifiedStops.b).toEqual({ isUserModified: true })
  })

  it('turns Draft Mode on when an AI change arrives, and keeps days sorted', async () => {
    const hook = await load()
    act(() => hook.current.dispatchDraftActions([{ action: 'swap_days', day_a: 1, day_b: 2 }]))
    expect(hook.current.isDraftMode).toBe(true)
    expect(draftDays(hook).map((day) => day.id)).toEqual(['day-2', 'day-1'])
  })

  it('records who made a direct draft edit', async () => {
    const hook = await load()
    act(() => hook.current.handleDraftUpdate((draft) => { draft.title = 'New' }, ['a'], 'USER'))
    expect(hook.current.draftItinerary!.title).toBe('New')
    expect(hook.current.modifiedStops.a).toEqual({ isUserModified: true })
    act(() => hook.current.handleDraftUpdate(() => {}, ['a'], 'AI'))
    expect(hook.current.modifiedStops.a).toEqual({ isUserModified: true, isAiModified: true })
  })

  it('discard returns to the saved trip', async () => {
    const hook = await load()
    addAiStop(hook)
    act(() => hook.current.handleDraftDiscard())
    expect(hook.current.draftItinerary).toEqual(makeTrip())
    expect(hook.current.modifiedStops).toEqual({})
    expect(hook.current.isDraftMode).toBe(false)
  })

  it('save sends the whole trip without deleted items and renumbers the rest', async () => {
    const hook = await load()
    act(() => hook.current.dispatchDraftActions([
      { action: 'remove', day_number: 1, id: 'a' },
      { action: 'add_day', day_number: 3 },
      { action: 'remove_day', day_number: 2 },
    ]))
    await act(() => hook.current.handleDraftSave())

    const [url, body] = mock.post.mock.calls[0]
    expect(url).toBe('/itineraries/trip-1/batch-update')
    expect(body.days.map((day: BatchUpdateDayRequest) => day.dayNumber)).toEqual([1, 2])
    expect(body.days[0].stops).toMatchObject([{ id: 'b', visitOrder: 1 }])
    expect(hook.current.isDraftMode).toBe(false)
    expect(hook.current.modifiedStops).toEqual({})
  })

  it('keeps the draft and shows the error when save fails', async () => {
    const hook = await load()
    addAiStop(hook)
    mock.post.mockRejectedValue(apiError('Bad request'))
    await act(() => hook.current.handleDraftSave())
    expect(hook.current.error).toBe('Bad request')
    expect(draftDays(hook)[1].stops).toHaveLength(1)
    expect(hook.current.isDraftMode).toBe(true)
  })

  it('[Bug #28] renaming the trip keeps unsaved changes', async () => {
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleUpdateItinerary({ title: 'Kyoto' }))
    expect(draftDays(hook)[1].stops).toHaveLength(1)
  })

  it('[Bug #28] cannot leave Draft Mode while there are unsaved changes', async () => {
    const hook = await load()
    addAiStop(hook)
    act(() => hook.current.toggleDraftMode())
    act(() => hook.current.toggleDraftMode(false))
    expect(hook.current.isDraftMode).toBe(true)

    act(() => hook.current.handleDraftDiscard())
    act(() => hook.current.toggleDraftMode())
    act(() => hook.current.toggleDraftMode())
    expect(hook.current.isDraftMode).toBe(false)
  })

  it('knows when there is something to save', async () => {
    const hook = await loadInDraftMode()
    expect(hook.current.hasUnsavedChanges).toBe(false)
    await act(() => hook.current.handleAddDay({ scheduledDate: null }))
    expect(hook.current.hasUnsavedChanges).toBe(true)
  })

  it('[Bug #28] takes the new title while keeping the draft', async () => {
    const hook = await load()
    addAiStop(hook)
    mock.get.mockImplementation((url: string) =>
      Promise.resolve({
        data: url.endsWith('/members') ? makeMembers() : url.endsWith('/suggestions') ? [] : { ...makeTrip(), title: 'Kyoto' },
      }))
    await act(() => hook.current.handleUpdateItinerary({ title: 'Kyoto' }))
    expect(hook.current.draftItinerary!.title).toBe('Kyoto')
    expect(draftDays(hook)[1].stops).toHaveLength(1)
    expect(hook.current.isDraftMode).toBe(true)
  })

  itWithJava('[Bug #24] save sends each day id and date under the names the server reads', async () => {
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleDraftSave())
    const { days } = mock.post.mock.calls[0][1]
    expect(days.map((day: BatchUpdateDayRequest) => [day.id, day.scheduledDate])).toEqual([['day-1', '2026-12-20'], ['day-2', null]])
    expect(javaDto('BatchUpdateDayRequest').fields).toEqual(expect.arrayContaining(Object.keys(days[0])))
  })

  it('[Bug #31] removing a day and adding one does not repeat a day number', async () => {
    const hook = await loadInDraftMode()
    await act(() => hook.current.handleRemoveDay('day-1'))
    await act(() => hook.current.handleAddDay({ scheduledDate: null }))
    const numbers = draftDays(hook).map((day) => day.dayNumber)
    expect(new Set(numbers).size).toBe(numbers.length)
  })
})

describe('members', () => {
  it('invites, removes, changes roles and transfers, then reloads the list', async () => {
    const hook = await load()
    mock.get.mockClear()
    await act(() => hook.current.handleInvite('new@example.com', 'EDITOR'))
    await act(() => hook.current.handleRemoveMember('editor-1'))
    await act(() => hook.current.handleUpdateMemberRole('editor-1', 'VIEWER'))
    await act(() => hook.current.handleTransferOwnership('editor-1'))

    expect(mock.post).toHaveBeenCalledWith('/itineraries/trip-1/invitations', { inviteeEmail: 'new@example.com', role: 'EDITOR' })
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/trip-1/members/editor-1')
    expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/members/editor-1/role', { role: 'VIEWER' })
    expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/members/editor-1/transfer-ownership')
    expect(mock.get).toHaveBeenCalledTimes(4)
  })

  it('leaves the trip for the list instead of reloading a page the person can no longer open', async () => {
    const asEditor = ({ children }: { children: ReactNode }) =>
      createElement(
        CurrentUserContext.Provider,
        { value: { profile: { id: 'editor-1', displayName: 'Alex', email: 'alex@example.com' } } },
        createElement(MemoryRouter, null, children),
      )
    const view = renderHook(() => useItineraryDetailLogic('trip-1'), { wrapper: asEditor })
    await waitFor(() => expect(view.result.current.isLoading).toBe(false))
    mock.get.mockClear()

    expect(view.result.current.currentUserId).toBe('editor-1')
    await act(() => view.result.current.handleRemoveMember('editor-1'))

    expect(mock.delete).toHaveBeenCalledWith('/itineraries/trip-1/members/editor-1')
    expect(navigate).toHaveBeenCalledWith('/trips')
    expect(mock.get).not.toHaveBeenCalled()
  })

  it('shows the server message when a member action fails', async () => {
    const hook = await load()
    const failure = apiError('Owner only')
    mock.post.mockRejectedValue(failure)
    mock.put.mockRejectedValue(failure)
    mock.delete.mockRejectedValue(failure)
    for (const action of [
      () => hook.current.handleInvite('u', 'VIEWER'),
      () => hook.current.handleRemoveMember('u'),
      () => hook.current.handleUpdateMemberRole('u', 'VIEWER'),
      () => hook.current.handleTransferOwnership('u'),
    ]) {
      await act(action)
      expect(hook.current.error).toBe('Owner only')
    }
  })
})

// ==================== Suggesting ====================

/** A saved suggestion as the server returns it. */
const savedSuggestion = (id: string, extra: Partial<SuggestionResponse>): SuggestionResponse => ({
  id,
  itineraryId: 'trip-1',
  authorId: 'me',
  mine: true,
  kind: 'STOP_CHANGE',
  targetId: 'a',
  status: 'UNSENT',
  content: { edit: { userNotes: 'Saved note' } },
  sentContent: null,
  hasUnsentChanges: false,
  createdAt: '2026-12-11T10:00:00Z',
  updatedAt: '2026-12-11T10:00:00Z',
  sentAt: null,
  resolvedAt: null,
  resolvedBy: null,
  ...extra,
})

/** The server as the suggesting calls see it: each saved suggestion gets an id and is echoed back. */
function serveSuggesting(trip = makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }), existing: SuggestionResponse[] = []) {
  let counter = 0
  serveTrip(api, trip, makeMembers(), existing)
  mock.post.mockImplementation((url: string, body?: UpsertSuggestionRequest) => {
    if (url.endsWith('/suggestions') && body?.kind) {
      return Promise.resolve({
        data: savedSuggestion(body.id ?? `new-${++counter}`, { kind: body.kind, targetId: body.targetId ?? null, content: body.content }),
      })
    }
    return Promise.resolve({ data: url.endsWith('/suggestions/send') ? [] : trip })
  })
}
const upserts = () => mock.post.mock.calls.filter(([url, body]) => url.endsWith('/suggestions') && body?.kind).map(([, body]) => body)
const waitForSave = () => waitFor(() => expect(upserts().length).toBeGreaterThan(0))

describe('while the owner reviews changes, an editor can only suggest', () => {
  it('starts on Suggesting with the trip as it is', async () => {
    serveSuggesting()
    const hook = await load()
    expect(hook.current.isSuggesting).toBe(true)
    expect(hook.current.editMode).toBe('SUGGESTING')
    expect(hook.current.isDraftMode).toBe(false)
    expect(hook.current.draftItinerary).toEqual(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }))
  })

  it('saves an AI change as an unsent suggestion, and never writes to the trip', async () => {
    serveSuggesting()
    const hook = await load()
    addAiStop(hook)
    expect(stopIds(hook, 1)).toHaveLength(1) // shown at once, in place
    expect(hook.current.isDraftMode).toBe(false) // it is not a Draft
    await waitForSave()
    expect(upserts()).toEqual([
      {
        id: undefined,
        kind: 'NEW_STOP',
        targetId: 'day-2',
        content: { googlePlaceId: 'place-ai', stopType: 'ATTRACTION', placeName: 'AI stop' },
      },
    ])
    expect(mock.post.mock.calls.every(([url]) => url.endsWith('/suggestions'))).toBe(true)
    expect(mock.put).not.toHaveBeenCalled()
    await waitFor(() => expect(hook.current.saveStatus).toBe('saved'))
    expect(hook.current.unsentCount).toBe(1)
  })

  it('saves an edit once, and updates that suggestion when the stop is edited again', async () => {
    serveSuggesting()
    const hook = await load()
    act(() => hook.current.dispatchDraftActions([{ action: 'update', id: 'a', day_number: 1, userNotes: 'one' }]))
    await waitFor(() => expect(upserts()).toHaveLength(1))
    await waitFor(() => expect(hook.current.saveStatus).toBe('saved'))
    act(() => hook.current.dispatchDraftActions([{ action: 'update', id: 'a', day_number: 1, userNotes: 'two' }]))
    await waitFor(() => expect(upserts()).toHaveLength(2))
    expect(upserts()[1].id).toBe('new-1')
    expect(upserts()[1].content).toEqual({ edit: { userNotes: 'two' } })
  })

  it('does not save a new stop twice when something else changes later', async () => {
    serveSuggesting()
    const hook = await load()
    addAiStop(hook)
    await waitForSave()
    await waitFor(() => expect(hook.current.saveStatus).toBe('saved'))
    act(() => hook.current.dispatchDraftActions([{ action: 'update', id: 'a', day_number: 1, userNotes: 'x' }]))
    await waitFor(() => expect(upserts()).toHaveLength(2))
    expect(upserts().filter((body) => body.kind === 'NEW_STOP')).toHaveLength(1)
  })

  it('deletes the suggestion when the change is undone', async () => {
    serveSuggesting()
    const hook = await load()
    act(() => hook.current.dispatchDraftActions([{ action: 'remove', id: 'b', day_number: 1 }]))
    await waitForSave()
    await waitFor(() => expect(hook.current.saveStatus).toBe('saved'))
    act(() => hook.current.dispatchDraftActions([{ action: 'restore_stop', id: 'b', day_number: 1 }]))
    await waitFor(() => expect(mock.delete).toHaveBeenCalledWith('/itineraries/suggestions/new-1'))
  })

  it('withdraws a sent suggestion before deleting it', async () => {
    const sent = savedSuggestion('s-1', { targetId: 'b', content: { remove: true }, status: 'PENDING', sentContent: { remove: true } })
    serveSuggesting(undefined, [sent])
    const hook = await load()
    expect(draftDays(hook)[0].stops.find((stop) => stop.id === 'b')!.isDraftDeleted).toBe(true)
    act(() => hook.current.dispatchDraftActions([{ action: 'restore_stop', id: 'b', day_number: 1 }]))
    await waitFor(() => expect(mock.delete).toHaveBeenCalledWith('/itineraries/suggestions/s-1'))
    expect(mock.post.mock.calls.map(([url]) => url)).toContain('/itineraries/suggestions/s-1/withdraw')
  })

  it('shows suggestions saved earlier on the board, without saving them again', async () => {
    serveSuggesting(undefined, [savedSuggestion('s-1', {})])
    const hook = await load()
    expect(draftDays(hook)[0].stops[0].userNotes).toBe('Saved note')
    await new Promise((resolve) => setTimeout(resolve, 500))
    expect(upserts()).toEqual([])
    expect(hook.current.unsentCount).toBe(1)
  })

  it('removes a day as a suggestion, keeping it on the board to restore', async () => {
    serveSuggesting()
    const hook = await load()
    await act(() => hook.current.handleRemoveDay('day-2'))
    expect(draftDays(hook)[1].isDraftDeleted).toBe(true)
    await waitFor(() => expect(upserts()).toEqual([{ id: undefined, kind: 'DAY_REMOVE', targetId: 'day-2', content: { remove: true } }]))
  })

  it('saves a drag as a move suggestion', async () => {
    serveSuggesting()
    const hook = await load()
    act(() => hook.current.handleOptimisticDragDrop('a', 'day-1', 'day-2', 0, 0))
    await waitFor(() => expect(upserts()).toHaveLength(1))
    expect(upserts()[0]).toMatchObject({ kind: 'STOP_CHANGE', targetId: 'a', content: { move: { dayId: 'day-2', position: 1 } } })
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('sends, then shows what the server now holds', async () => {
    serveSuggesting()
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleSendSuggestions())
    expect(mock.post.mock.calls.map(([url]) => url)).toContain('/itineraries/trip-1/suggestions/send')
    expect(mock.post.mock.calls.map(([url]) => url).indexOf('/itineraries/trip-1/suggestions/send'))
      .toBeGreaterThan(mock.post.mock.calls.findIndex(([url, body]) => url.endsWith('/suggestions') && body?.kind))
  })

  it('discards all, and goes back to the trip as it is', async () => {
    serveSuggesting()
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleDiscardSuggestions())
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/trip-1/suggestions/unsent')
    expect(stopIds(hook, 1)).toHaveLength(0)
  })

  it('reports a failed save and keeps the change on the board', async () => {
    serveSuggesting()
    const hook = await load()
    mock.post.mockRejectedValue(apiError('Stop not found in this trip'))
    addAiStop(hook)
    await waitFor(() => expect(hook.current.saveStatus).toBe('error'))
    expect(hook.current.error).toBe('Stop not found in this trip')
    expect(stopIds(hook, 1)).toHaveLength(1)
  })

  it('does not open Draft Mode', async () => {
    serveSuggesting()
    const hook = await load()
    act(() => hook.current.toggleDraftMode())
    expect(hook.current.isDraftMode).toBe(false)
  })
})

describe('an owner chooses between Editing and Suggesting', () => {
  it('starts on Editing, and remembers the choice for this trip', async () => {
    serveSuggesting(makeTrip())
    const hook = await load()
    expect(hook.current.isSuggesting).toBe(false)
    await act(() => hook.current.handleSetEditMode('SUGGESTING'))
    expect(hook.current.isSuggesting).toBe(true)
    expect(localStorage.getItem('travel-buddy:edit-mode:trip-1')).toBe('SUGGESTING')

    const again = await load()
    expect(again.current.isSuggesting).toBe(true)
  })

  it('suggests instead of writing while Suggesting, and writes again after switching back', async () => {
    serveSuggesting(makeTrip())
    const hook = await load()
    await act(() => hook.current.handleSetEditMode('SUGGESTING'))
    await act(() => hook.current.handleUpdateStop('a', { userNotes: 'x' }))
    await act(() => hook.current.handleSetEditMode('EDITING'))
    expect(hook.current.isSuggesting).toBe(false)
    expect(hook.current.draftItinerary).toEqual(makeTrip())
  })

  it('saves pending suggestions before going back to Editing, and counts them', async () => {
    serveSuggesting(makeTrip())
    const hook = await load()
    await act(() => hook.current.handleSetEditMode('SUGGESTING'))
    addAiStop(hook)
    await act(() => hook.current.handleSetEditMode('EDITING'))
    expect(upserts()).toHaveLength(1)
    expect(hook.current.myOpenSuggestionCount).toBe(1)
    expect(stopIds(hook, 1)).toHaveLength(0)
  })

  it('cannot switch to Suggesting while the Draft has changes', async () => {
    serveSuggesting(makeTrip())
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleSetEditMode('SUGGESTING'))
    expect(hook.current.isSuggesting).toBe(false)
    expect(hook.current.isDraftMode).toBe(true)
  })

  it('moves the Draft into unsent suggestions with Suggest instead, leaving the trip alone', async () => {
    serveSuggesting(makeTrip())
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleSuggestInstead())
    expect(hook.current.isSuggesting).toBe(true)
    expect(hook.current.isDraftMode).toBe(false)
    expect(upserts()).toHaveLength(1)
    expect(upserts()[0]).toMatchObject({ kind: 'NEW_STOP', targetId: 'day-2' })
    expect(stopIds(hook, 1)).toHaveLength(1)
    expect(hook.current.itinerary!.days[1].stops).toHaveLength(0)
    expect(mock.post.mock.calls.some(([url]) => url.endsWith('/batch-update'))).toBe(false)
  })

  it('keeps my earlier suggestions when the Draft is suggested', async () => {
    serveSuggesting(makeTrip(), [savedSuggestion('s-1', {})])
    const hook = await load()
    addAiStop(hook)
    await act(() => hook.current.handleSuggestInstead())
    expect(mock.delete).not.toHaveBeenCalled()
    expect(draftDays(hook)[0].stops[0].userNotes).toBe('Saved note')
  })

  it('never offers Suggesting to a viewer', async () => {
    serveSuggesting(makeTrip({ role: 'VIEWER' }))
    const hook = await load()
    await act(() => hook.current.handleSetEditMode('SUGGESTING'))
    expect(hook.current.isSuggesting).toBe(false)
  })
})
