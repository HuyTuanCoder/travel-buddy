import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError, serveTrip } from '@/test/apiMock'
import { FakeEventSource, installFakeStream } from '@/test/fakeEventSource'
import { makeMembers, makeTrip } from '@/test/fixtures'
import type { SuggestionResponse, UpsertSuggestionRequest } from '@/types/suggestionTypes'
import { itWithJava, javaEnum } from '@/test/javaContract'
import ItineraryDetailPage from './ItineraryDetailPage'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))
// Google Maps and resizable panels need a real browser layout.
vi.mock('@vis.gl/react-google-maps', () => ({
  APIProvider: ({ children }: { children: ReactNode }) => children,
  useMapsLibrary: () => null,
}))
// Dragging does not work in jsdom, so keep the page's drop handler and call it with a made-up result.
const drag = vi.hoisted(() => ({ end: (_result: unknown) => {} }))
vi.mock('@hello-pangea/dnd', async (original) => {
  const real = await original<typeof import('@hello-pangea/dnd')>()
  return {
    ...real,
    DragDropContext: (props: Parameters<typeof real.DragDropContext>[0]) => {
      drag.end = props.onDragEnd as (result: unknown) => void
      return <real.DragDropContext {...props} />
    },
  }
})
vi.mock('@/components/ui/LocationSearchInput', () => ({
  default: ({ onPlaceSelected }: { onPlaceSelected: (id: string, name: string) => void }) => (
    <button type="button" onClick={() => onPlaceSelected('place-x', 'Place X')}>pick place</button>
  ),
}))
vi.mock('./components/TripMapVisualizer', () => ({ default: () => <div>map</div> }))
vi.mock('@/components/ui/resizable', () => ({
  ResizablePanelGroup: ({ children }: { children: ReactNode }) => <div>{children}</div>,
  ResizablePanel: ({ children }: { children: ReactNode }) => <div>{children}</div>,
  ResizableHandle: () => null,
}))

let mock: ReturnType<typeof serveTrip>
let frames: ReturnType<typeof installFakeStream>

beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(console, 'log').mockImplementation(() => {})
  Element.prototype.scrollIntoView = vi.fn()
  mock = serveTrip(api)
  frames = installFakeStream()
})

async function open(trip?: ReturnType<typeof makeTrip>, suggestions?: SuggestionResponse[]) {
  if (trip || suggestions) serveTrip(api, trip ?? makeTrip(), makeMembers(), suggestions)
  render(
    <MemoryRouter initialEntries={['/trips/trip-1']}>
      <Routes>
        <Route path="/trips/:id" element={<ItineraryDetailPage />} />
      </Routes>
    </MemoryRouter>,
  )
  await screen.findByRole('heading', { name: 'Tokyo' })
  return userEvent.setup()
}

type User = Awaited<ReturnType<typeof open>>
const turnDraftModeOn = (user: User) => user.click(screen.getByRole('button', { name: /Draft Mode: OFF/ }))
const saveButton = () => screen.queryByRole('button', { name: 'Apply to trip' })
const aiSends = (action: object) => {
  act(() => FakeEventSource.latest.emit('draft_update', JSON.stringify([action])))
  act(() => frames.flushFrames())
}
async function addStopToDayOne(user: User) {
  await user.click(screen.getAllByRole('button', { name: '+ Stop' })[0])
  await user.click(screen.getByText('pick place'))
  await user.click(screen.getByRole('button', { name: 'Add' }))
}
const aiAdd = { action: 'add', day_number: 2, google_place_id: 'p', name: 'AI Museum', stop_type: 'ATTRACTION' }

describe('trip page', () => {
  it('shows the trip, its days and stops', async () => {
    await open()
    expect(screen.getByText('Asia/Tokyo · 2 days')).toBeTruthy()
    expect(screen.getByText('draft')).toBeTruthy()
    expect(screen.getByText('Name a')).toBeTruthy()
    expect(saveButton()).toBeNull()
  })

  it('cannot add a trip without dates to a calendar', async () => {
    await open()
    const button = screen.getByRole('button', { name: 'Add to calendar' }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
    expect(button.parentElement?.getAttribute('title')).toBe('Add trip dates first')
  })

  it('downloads the trip as a calendar file, even for a viewer', async () => {
    const createUrl = vi.fn((_blob: Blob) => 'blob:trip')
    URL.createObjectURL = createUrl
    URL.revokeObjectURL = vi.fn()
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const user = await open(makeTrip({ role: 'VIEWER', startDate: '2026-12-20', endDate: '2026-12-21' }))

    await user.click(screen.getByRole('button', { name: 'Add to calendar' }))

    expect(click).toHaveBeenCalledOnce()
    expect((click.mock.contexts[0] as HTMLAnchorElement).download).toBe('tokyo.ics')
    const file = await createUrl.mock.calls[0][0].text()
    expect(file).toContain('SUMMARY:Tokyo')
    expect(file).toContain('DTSTART;VALUE=DATE:20261220')
  })

  it('shows the error when the trip cannot be loaded', async () => {
    mock.get.mockRejectedValue(apiError('Trip not found for you'))
    render(
      <MemoryRouter initialEntries={['/trips/trip-1']}>
        <Routes>
          <Route path="/trips/:id" element={<ItineraryDetailPage />} />
        </Routes>
      </MemoryRouter>,
    )
    expect(await screen.findByText('Trip not found for you')).toBeTruthy()
  })

  it('opens and closes panels from the side bar', async () => {
    const user = await open()
    expect(screen.queryByText('Send invite')).toBeNull()
    await user.click(screen.getByTitle('Members'))
    expect(screen.getByText('Send invite')).toBeTruthy()
    for (const panel of ['Members', 'Timeline', 'Map View', 'AI Assistant']) await user.click(screen.getByTitle(panel))
    expect(screen.getByText('No panels open')).toBeTruthy()
  })

  it('shows AI changes with Save and Discard, and Discard removes them', async () => {
    const user = await open()
    aiSends(aiAdd)
    expect(screen.getByText('AI Museum')).toBeTruthy()
    expect(screen.getByRole('button', { name: /Draft Mode: ON/ })).toBeTruthy()
    expect(saveButton()).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Discard' }))
    expect(screen.queryByText('AI Museum')).toBeNull()
  })

  it('saves the draft', async () => {
    const user = await open()
    aiSends(aiAdd)
    await user.click(saveButton()!)
    await waitFor(() => expect(mock.post).toHaveBeenCalledWith('/itineraries/trip-1/batch-update', expect.anything()))
  })

  it('adds a stop through the form and closes it when Draft Mode is off', async () => {
    const user = await open()
    await addStopToDayOne(user)
    await waitFor(() => expect(screen.queryByText('Add a stop')).toBeNull())
    expect(mock.post.mock.calls[0][0]).toBe('/itineraries/days/day-1/stops')
  })

  it('adds a stop to the draft without saving when Draft Mode is on', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    await addStopToDayOne(user)
    expect(mock.post).not.toHaveBeenCalled()
    expect(saveButton()).toBeTruthy()
  })

  it('deletes the trip', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: 'Delete' }))
    await waitFor(() => expect(mock.delete).toHaveBeenCalledWith('/itineraries/trip-1'))
  })

  const drop = (type: string, draggableId: string, from: [string, number], to: [string, number] | null) =>
    act(() =>
      drag.end({
        type,
        draggableId,
        source: { droppableId: from[0], index: from[1] },
        destination: to && { droppableId: to[0], index: to[1] },
      }),
    )
  const dayBadges = () => screen.getAllByText(/^Day \d$/, { selector: '[data-slot="badge"]' }).map((badge) => badge.textContent)
  const firstStop = () => screen.getAllByText(/^Name /)[0].textContent

  it('ignores a drop outside the list or onto the same spot', async () => {
    await open()
    drop('DEFAULT', 'a', ['day-1', 0], null)
    drop('DEFAULT', 'a', ['day-1', 0], ['day-1', 0])
    expect(firstStop()).toBe('Name a')
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('reorders stops on drop and saves it', async () => {
    await open()
    drop('DEFAULT', 'b', ['day-1', 1], ['day-1', 0])
    expect(firstStop()).toBe('Name b')
    await waitFor(() => expect(mock.put).toHaveBeenCalledWith('/itineraries/days/day-1/stops/reorder', { stopIds: ['b', 'a'] }))
  })

  it('swaps days on drop and saves it', async () => {
    await open()
    drop('DAY', 'day-1', ['board', 0], ['board', 1])
    expect(dayBadges()).toEqual(['Day 1', 'Day 2'])
    expect(screen.getAllByText(/No stops yet|Name a/)[0].textContent).toMatch(/No stops yet/)
    await waitFor(() => expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/days/swap', { dayA: 1, dayB: 2 }))
  })

  it('swaps days only in the draft when Draft Mode is on', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    drop('DAY', 'day-1', ['board', 0], ['board', 1])
    expect(screen.getAllByText(/No stops yet|Name a/)[0].textContent).toMatch(/No stops yet/)
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('removes, restores and deletes a stop within the draft', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    const trash = () => document.querySelector('svg.lucide-trash-2')!.closest('button')!
    await user.click(trash())
    await user.click(screen.getByRole('button', { name: 'Restore' }))
    expect(screen.queryByRole('button', { name: 'Restore' })).toBeNull()
    await user.click(trash())
    // The page header also has a Delete button (for the trip), so pick the one next to Restore.
    const restore = screen.getByRole('button', { name: 'Restore' })
    await user.click(within(restore.parentElement!).getByRole('button', { name: 'Delete' }))
    expect(screen.queryByText('Name a')).toBeNull()
    expect(mock.delete).not.toHaveBeenCalled()
  })

  it('[Bug #24] Save names each day id the way the server expects', async () => {
    const user = await open()
    aiSends(aiAdd)
    await user.click(saveButton()!)
    await waitFor(() => expect(mock.post).toHaveBeenCalled())
    expect(mock.post.mock.calls[0][1].days[0]).toHaveProperty('id', 'day-1')
  })

  itWithJava('[Bug #25] Activate sends a status the server accepts', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: 'Activate' }))
    await waitFor(() => expect(mock.put).toHaveBeenCalled())
    expect(javaEnum('ItineraryStatus')).toContain(mock.put.mock.calls[0][1].status)
  })

  it.each([
    ['DRAFT', 'Activate', 'UPCOMING'],
    ['UPCOMING', 'Mark completed', 'COMPLETED'],
    ['ONGOING', 'Mark completed', 'COMPLETED'],
    ['COMPLETED', 'Reopen', 'UPCOMING'],
    ['CANCELLED', 'Reopen', 'UPCOMING'],
  ] as const)('[Bug #25] a %s trip offers %s', async (status, label, next) => {
    serveTrip(api, { ...makeTrip(), status })
    const user = await open()
    expect(screen.getByText(status.toLowerCase())).toBeTruthy()
    await user.click(screen.getByRole('button', { name: label }))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1', { status: next })
  })

  it('cannot turn Draft Mode off until the changes are saved or discarded', async () => {
    const user = await open()
    aiSends(aiAdd)
    const toggle = () => screen.getByRole<HTMLButtonElement>('button', { name: /Draft Mode/ })
    expect(toggle().disabled).toBe(true)
    await user.click(screen.getByRole('button', { name: 'Discard' }))
    expect(toggle().disabled).toBe(false)
  })

  it('[Bug #21] names a stop added in Draft Mode', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    await addStopToDayOne(user)
    expect(screen.getByText('Place X')).toBeTruthy()
  })

  it('[Bug #30] adding a day in Draft Mode offers Save', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    await user.click(screen.getByRole('button', { name: '+ Add Day' }))
    expect(screen.getByText('Asia/Tokyo · 3 days')).toBeTruthy()
    expect(saveButton()).toBeTruthy()
  })

  it('[Bug #30] removing a day in Draft Mode offers Save', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    await user.click(screen.getAllByRole('button', { name: 'Remove' })[1])
    expect(screen.getByText('Asia/Tokyo · 1 day')).toBeTruthy()
    expect(saveButton()).toBeTruthy()
  })

  it('[Bug #32] AI changes arrive even when the chat panel is closed', async () => {
    const user = await open()
    await user.click(screen.getByTitle('AI Assistant'))
    aiSends(aiAdd)
    expect(screen.getByText('AI Museum')).toBeTruthy()
  })

  it('[Bug #36] the add-stop form closes after adding in Draft Mode', async () => {
    const user = await open()
    await turnDraftModeOn(user)
    await addStopToDayOne(user)
    expect(screen.queryByText('Add a stop')).toBeNull()
  })

  describe('trip dates', () => {
    const dated = (extra: object = {}) =>
      makeTrip({ destinationName: 'Tokyo', destinationPlaceId: 'place-tokyo', startDate: '2026-12-20', endDate: '2026-12-21', ...extra })

    it('shows the destination and range in the header', async () => {
      await open(dated())
      expect(screen.getByText('Tokyo ·')).toBeTruthy()
      expect(screen.getByText('20–21 Dec 2026 ·')).toBeTruthy()
    })

    it('changes the dates, sending only what changed, and reloads the days', async () => {
      const user = await open(dated())
      await user.click(screen.getByRole('button', { name: 'Edit dates' }))
      fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-12-23' } })
      await user.click(screen.getByRole('button', { name: 'Save' }))
      expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1', { startDate: '2026-12-20', endDate: '2026-12-23' })
      await waitFor(() => expect(screen.queryByRole('button', { name: 'Save' })).toBeNull())
    })

    it('adds dates to a trip that has none', async () => {
      const user = await open()
      await user.click(screen.getByRole('button', { name: 'Add dates' }))
      expect((screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement).disabled).toBe(true)
      fireEvent.change(screen.getByLabelText('Start date'), { target: { value: '2026-12-20' } })
      await user.click(screen.getByRole('button', { name: 'Save' }))
      expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1', { startDate: '2026-12-20', endDate: '2026-12-20' })
    })

    it('names the days with stops before shortening, and only then removes them', async () => {
      mock.put.mockRejectedValueOnce({ response: { data: { message: 'Has stops', daysWithStops: [2] } } })
      const user = await open(dated())
      await user.click(screen.getByRole('button', { name: 'Edit dates' }))
      fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-12-20' } })
      await user.click(screen.getByRole('button', { name: 'Save' }))

      expect(await screen.findByRole('heading', { name: 'Remove Day 2?' })).toBeTruthy()
      expect(mock.put).toHaveBeenLastCalledWith('/itineraries/trip-1', { startDate: '2026-12-20', endDate: '2026-12-20' })

      await user.click(screen.getByRole('button', { name: 'Remove days and save' }))
      expect(mock.put).toHaveBeenLastCalledWith('/itineraries/trip-1', {
        startDate: '2026-12-20',
        endDate: '2026-12-20',
        confirmRemoveDays: true,
      })
      await waitFor(() => expect(screen.queryByRole('heading', { name: 'Remove Day 2?' })).toBeNull())
    })

    it('goes back from the confirmation without changing anything', async () => {
      mock.put.mockRejectedValueOnce({ response: { data: { message: 'Has stops', daysWithStops: [1, 2] } } })
      const user = await open(dated())
      await user.click(screen.getByRole('button', { name: 'Edit dates' }))
      fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-12-20' } })
      await user.click(screen.getByRole('button', { name: 'Save' }))
      expect(await screen.findByRole('heading', { name: 'Remove Day 1 and Day 2?' })).toBeTruthy()
      await user.click(screen.getByRole('button', { name: 'Back' }))
      expect(screen.getByLabelText('End date')).toBeTruthy()
      expect(mock.put).toHaveBeenCalledTimes(1)
    })

    it('shows why the dates could not be changed, and keeps the form open', async () => {
      mock.put.mockRejectedValueOnce(apiError('A trip can be at most 60 days long'))
      const user = await open(dated())
      await user.click(screen.getByRole('button', { name: 'Edit dates' }))
      fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-12-22' } })
      await user.click(screen.getByRole('button', { name: 'Save' }))
      expect(await screen.findByText('A trip can be at most 60 days long')).toBeTruthy()
      expect(screen.getByLabelText('End date')).toBeTruthy()
    })

    it('is owner only, and says so', async () => {
      await open(dated({ role: 'EDITOR' }))
      const button = screen.getByRole('button', { name: 'Edit dates' }) as HTMLButtonElement
      expect(button.disabled).toBe(true)
      expect(button.closest('[title]')?.getAttribute('title')).toBe('Only the owner can do this')
    })
  })

  describe('editing and suggesting', () => {
    /** The server saves each suggestion as sent and gives it an id. */
    const acceptSuggestions = () =>
      mock.post.mockImplementation((url: string, body?: UpsertSuggestionRequest) =>
        Promise.resolve({
          data: url.endsWith('/suggestions') && body?.kind
            ? { id: 'sg-1', mine: true, status: 'UNSENT', hasUnsentChanges: false, sentContent: null, ...body }
            : makeTrip(),
        }))
    const segment = (name: RegExp) => screen.getByRole('button', { name }) as HTMLButtonElement

    it('offers the owner both, starting on Editing with no bar', async () => {
      await open()
      expect(segment(/^Editing/).disabled).toBe(false)
      expect(segment(/^Suggesting/).disabled).toBe(false)
      expect(segment(/^Editing/).getAttribute('aria-pressed')).toBe('true')
      expect(screen.queryByText(/unsent suggestion/)).toBeNull()
    })

    it('locks an editor on Suggesting while the owner reviews changes, and says why', async () => {
      await open(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }))
      expect(segment(/^Editing/).disabled).toBe(true)
      expect(segment(/^Suggesting/).getAttribute('aria-pressed')).toBe('true')
      expect(screen.getAllByTitle('The owner reviews changes').length).toBeGreaterThan(0)
      expect(screen.getByText(/0 unsent suggestions · saved/)).toBeTruthy()
      expect(segment(/Draft Mode/).disabled).toBe(true)
    })

    it('greys out the whole switch for a viewer', async () => {
      await open(makeTrip({ role: 'VIEWER' }))
      expect(segment(/^Editing/).disabled).toBe(true)
      expect(segment(/^Suggesting/).disabled).toBe(true)
      expect(screen.queryByText(/unsent suggestion/)).toBeNull()
    })

    it('shows an AI change as an unsent suggestion with Send and Discard all, and saves it', async () => {
      const user = await open(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }))
      acceptSuggestions()
      aiSends(aiAdd)
      expect(screen.getByText('AI Museum')).toBeTruthy()
      expect(screen.getByText('Suggested stop')).toBeTruthy()
      expect(screen.queryByRole('button', { name: 'Apply to trip' })).toBeNull()
      expect((screen.getByRole('button', { name: 'Send 1' }) as HTMLButtonElement).disabled).toBe(false)
      await waitFor(() =>
        expect(mock.post).toHaveBeenCalledWith('/itineraries/trip-1/suggestions', expect.objectContaining({ kind: 'NEW_STOP', targetId: 'day-2' })))
      await screen.findByText(/1 unsent suggestion · saved/)

      await user.click(screen.getByRole('button', { name: 'Send 1' }))
      expect(mock.post).toHaveBeenCalledWith('/itineraries/trip-1/suggestions/send')
    })

    it('lets the owner turn a Draft into suggestions with Suggest instead', async () => {
      const user = await open()
      acceptSuggestions()
      await turnDraftModeOn(user)
      aiSends(aiAdd)
      expect(screen.getByText(/1 change only you can see/)).toBeTruthy()
      expect(segment(/^Suggesting/).disabled).toBe(true) // not while the Draft has changes
      expect(screen.getAllByTitle('Apply, discard or suggest your draft first').length).toBeGreaterThan(0)

      await user.click(screen.getByRole('button', { name: 'Suggest instead' }))
      await screen.findByText(/1 unsent suggestion/)
      expect(saveButton()).toBeNull()
      expect(screen.getByText('AI Museum')).toBeTruthy()
      expect(mock.post.mock.calls.some(([url]) => url.endsWith('/batch-update'))).toBe(false)
      expect(segment(/Draft Mode/).disabled).toBe(true)
    })

    it('keeps Apply to trip in the Draft bar, no longer in the tab row', async () => {
      const user = await open()
      await turnDraftModeOn(user)
      aiSends(aiAdd)
      expect(screen.getByText('Only you see these until you apply them or suggest them.')).toBeTruthy()
      expect(saveButton()).toBeTruthy()
      await user.click(screen.getByRole('button', { name: 'Discard' }))
      expect(screen.queryByText(/only you can see/)).toBeNull()
    })
  })

  describe('suggestions waiting for a decision', () => {
    const theirs = (id: string, extra: Partial<SuggestionResponse>): SuggestionResponse => ({
      id,
      itineraryId: 'trip-1',
      authorId: 'editor-1',
      mine: false,
      kind: 'STOP_CHANGE',
      targetId: 'a',
      status: 'PENDING',
      content: { edit: { arrivalTime: '10:30', userNotes: 'Secret note', estimatedCost: 30 } },
      hasUnsentChanges: false,
      createdAt: '2026-12-11T10:00:00Z',
      updatedAt: '2026-12-11T10:00:00Z',
      sentAt: '2026-12-11T10:05:00Z',
      resolvedAt: null,
      resolvedBy: null,
      ...extra,
    })
    const decide = (name: 'Accept suggestion' | 'Reject suggestion') => screen.getByRole('button', { name }) as HTMLButtonElement

    it('shows a count on the stop, and opens it to what changes', async () => {
      const user = await open(undefined, [theirs('s-1', {})])
      expect(screen.getAllByText('1 suggestion')).toHaveLength(1)
      expect(screen.queryByText('editor-1 · sent · waiting')).toBeNull()
      await user.click(screen.getByText('1 suggestion'))
      expect(screen.getByText('editor-1 · sent · waiting')).toBeTruthy()
      expect(screen.getByText('Arrives 10:30')).toBeTruthy()
      expect(screen.getByText('Cost $30.00')).toBeTruthy()
      // Notes are never printed in the tray
      expect(screen.getByText('+1 more')).toBeTruthy()
      expect(screen.queryByText('Secret note')).toBeNull()
    })

    it('applies it with the check mark, after showing the hidden changes first', async () => {
      const user = await open(undefined, [theirs('s-1', {})])
      await user.click(screen.getByText('1 suggestion'))
      await user.click(decide('Accept suggestion'))
      expect(screen.getByText('Note edited')).toBeTruthy()
      expect(mock.post).not.toHaveBeenCalledWith('/itineraries/suggestions/s-1/accept')
      await user.click(decide('Accept suggestion'))
      await waitFor(() => expect(mock.post).toHaveBeenCalledWith('/itineraries/suggestions/s-1/accept'))
    })

    it('rejects with the cross', async () => {
      const user = await open(undefined, [theirs('s-1', { content: { remove: true } })])
      await user.click(screen.getByText('1 suggestion'))
      expect(screen.getByText('Remove stop')).toBeTruthy()
      await user.click(decide('Reject suggestion'))
      await waitFor(() => expect(mock.post).toHaveBeenCalledWith('/itineraries/suggestions/s-1/reject'))
    })

    it('turns the check mark and the cross off while a Draft is open', async () => {
      const user = await open(undefined, [theirs('s-1', { content: { remove: true } })])
      await user.click(screen.getByText('1 suggestion'))
      await turnDraftModeOn(user)
      expect(decide('Accept suggestion').disabled).toBe(true)
      expect(decide('Reject suggestion').disabled).toBe(true)
      expect(screen.getAllByTitle('Apply or discard your draft first').length).toBeGreaterThan(0)
    })

    it('turns them off for someone who may only suggest, with the reason', async () => {
      const user = await open(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }), [theirs('s-1', { content: { remove: true } })])
      await user.click(screen.getByText('1 suggestion'))
      expect(decide('Accept suggestion').disabled).toBe(true)
      expect(screen.getAllByTitle('The owner reviews changes').length).toBeGreaterThan(0)
    })

    it('lists a suggested new stop on its day, and a suggested day below the days', async () => {
      await open(undefined, [
        theirs('s-1', {
          kind: 'NEW_STOP',
          targetId: 'day-2',
          content: { googlePlaceId: 'p', stopType: 'RESTAURANT', placeName: 'Ramen Bar' },
        }),
        theirs('s-2', { kind: 'NEW_DAY', targetId: null, content: { scheduledDate: null, stops: [] } }),
      ])
      expect(screen.getByText('Add Ramen Bar')).toBeTruthy()
      expect(screen.getByText('Suggested days')).toBeTruthy()
      expect(screen.getByText('Add a day')).toBeTruthy()
    })

    it('counts a removed day on its header, and an unsent suggestion of someone else not at all', async () => {
      const user = await open(undefined, [
        theirs('s-1', { kind: 'DAY_REMOVE', targetId: 'day-2', content: { remove: true } }),
        theirs('s-2', { status: 'UNSENT' }),
      ])
      expect(screen.getAllByText('1 suggestion')).toHaveLength(1)
      await user.click(screen.getByText('1 suggestion'))
      expect(screen.getByText('Remove day')).toBeTruthy()
    })

    it('lists everything in the Suggestions panel, grouped by day, with the count on its icon', async () => {
      const user = await open(undefined, [
        theirs('s-1', { content: { remove: true } }),
        theirs('s-2', { kind: 'DAY_REMOVE', targetId: 'day-2', content: { remove: true } }),
        theirs('s-3', { status: 'OUTDATED', mine: true, authorId: 'owner-1', content: { remove: true } }),
        theirs('s-4', { status: 'ACCEPTED', targetId: 'b', resolvedBy: 'owner-1', content: { remove: true } }),
      ])
      expect(screen.queryByText('Waiting for a decision')).toBeNull()
      expect(within(screen.getByTitle('Suggestions')).getByText('2')).toBeTruthy()
      await user.click(screen.getByTitle('Suggestions'))
      expect(screen.getByText('Waiting for a decision')).toBeTruthy()
      expect(screen.getAllByText('Day 1').length).toBeGreaterThan(0)
      expect(screen.getByText('Outdated')).toBeTruthy()
      expect(screen.getByText(/outdated: what it changes was changed first/)).toBeTruthy()
      expect(screen.getByText(/accepted · by owner-1/)).toBeTruthy()
    })

    it('decides from the Suggestions panel too', async () => {
      const user = await open(undefined, [theirs('s-1', { content: { remove: true } })])
      await user.click(screen.getByTitle('Suggestions'))
      await user.click(screen.getByRole('button', { name: 'Accept suggestion' }))
      await waitFor(() => expect(mock.post).toHaveBeenCalledWith('/itineraries/suggestions/s-1/accept'))
    })

    it('says so when there are none', async () => {
      const user = await open()
      await user.click(screen.getByTitle('Suggestions'))
      expect(screen.getByText(/No suggestions yet/)).toBeTruthy()
    })

    it('lets me withdraw my own sent suggestion', async () => {
      const user = await open(undefined, [theirs('s-1', { mine: true, authorId: 'owner-1', content: { remove: true } })])
      await user.click(screen.getByText('1 suggestion'))
      expect(screen.getByText('You · sent · waiting')).toBeTruthy()
      await user.click(screen.getByRole('button', { name: 'Withdraw' }))
      await waitFor(() => expect(mock.post).toHaveBeenCalledWith('/itineraries/suggestions/s-1/withdraw'))
    })

    it('tells the person when it went out of date, and reloads the trip', async () => {
      const user = await open(undefined, [theirs('s-1', { content: { remove: true } })])
      mock.post.mockRejectedValue(apiError('This suggestion is out of date'))
      await user.click(screen.getByText('1 suggestion'))
      mock.get.mockClear()
      await user.click(decide('Accept suggestion'))
      expect(await screen.findByText('This suggestion is out of date')).toBeTruthy()
      expect(mock.get).toHaveBeenCalledWith('/itineraries/trip-1')
    })
  })

  describe('what each role may do', () => {
    const disabled = (name: string | RegExp) => (screen.getByRole('button', { name }) as HTMLButtonElement).disabled

    it('greys out every editing control for a viewer, with the reason on hover', async () => {
      await open(makeTrip({ role: 'VIEWER' }))
      expect(disabled(/Draft Mode/)).toBe(true)
      expect(disabled(/Mark completed|Activate|Reopen/)).toBe(true)
      expect(disabled('+ Add Day')).toBe(true)
      for (const button of screen.getAllByRole('button', { name: '+ Stop' })) expect((button as HTMLButtonElement).disabled).toBe(true)
      for (const button of screen.getAllByRole('button', { name: 'Remove' })) expect((button as HTMLButtonElement).disabled).toBe(true)
      for (const button of screen.getAllByRole('button', { name: 'Edit stop' })) expect((button as HTMLButtonElement).disabled).toBe(true)
      expect(screen.getAllByTitle("Viewers can't edit").length).toBeGreaterThan(3)
      expect(screen.getByTitle("Viewers can't use the AI assistant")).toBeTruthy()
      expect(disabled('Delete')).toBe(true)
      expect(screen.getAllByTitle('Only the owner can do this').length).toBeGreaterThan(0)
    })

    it('keeps an editor out of direct changes while the owner reviews them', async () => {
      await open(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }))
      expect(disabled(/Draft Mode/)).toBe(true)
      expect(disabled('+ Add Day')).toBe(true)
      expect(screen.getAllByTitle('The owner reviews changes').length).toBeGreaterThan(3)
      // The AI assistant stays available: its changes become suggestions
      expect(screen.queryByTitle("Viewers can't use the AI assistant")).toBeNull()
    })

    it('lets an editor change the trip directly in Open mode, but not delete it', async () => {
      await open(makeTrip({ role: 'EDITOR', collaborationMode: 'OPEN' }))
      expect(disabled(/Draft Mode/)).toBe(false)
      expect(disabled('+ Add Day')).toBe(false)
      expect(disabled('Delete')).toBe(true)
    })

    it('leaves everything on for the owner, in either mode', async () => {
      await open(makeTrip({ role: 'OWNER', collaborationMode: 'REVIEW' }))
      expect(disabled(/Draft Mode/)).toBe(false)
      expect(disabled('Delete')).toBe(false)
      expect(screen.queryByTitle('Only the owner can do this')).toBeNull()
    })

    it('lets the owner choose how editors work, and sends it', async () => {
      const user = await open()
      await user.click(screen.getByTitle('Members'))
      const choose = screen.getByLabelText('How editors work on this trip') as HTMLSelectElement
      expect(choose.value).toBe('OPEN')
      await user.selectOptions(choose, 'REVIEW')
      await waitFor(() => expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1', { collaborationMode: 'REVIEW' }))
    })

    it('shows an editor the mode, but will not let them change it', async () => {
      const user = await open(makeTrip({ role: 'EDITOR', collaborationMode: 'REVIEW' }))
      await user.click(screen.getByTitle('Members'))
      const choose = screen.getByLabelText('How editors work on this trip') as HTMLSelectElement
      expect(choose.value).toBe('REVIEW')
      expect(choose.disabled).toBe(true)
    })

    it('does not let a viewer drag a stop, and the server is never asked', async () => {
      await open(makeTrip({ role: 'VIEWER' }))
      expect(screen.getAllByTitle("Viewers can't edit").length).toBeGreaterThan(0)
      expect(mock.post).not.toHaveBeenCalled()
      expect(mock.put).not.toHaveBeenCalled()
    })
  })

  describe('archiving a trip for yourself', () => {
    it('lets a viewer archive and asks the server for it', async () => {
      const user = await open(makeTrip({ role: 'VIEWER' }))
      const button = screen.getByRole<HTMLButtonElement>('button', { name: 'Archive' })
      expect(button.disabled).toBe(false)
      await user.click(button)
      expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/archive', { archived: true })
    })

    it('tells an archived trip apart and restores it from the banner', async () => {
      const user = await open(makeTrip({ archived: true }))
      expect(screen.getByText(/hidden from your trips list/)).toBeTruthy()
      // The banner and the header button both offer it; either restores
      await user.click(screen.getAllByRole('button', { name: 'Restore' })[0])
      expect(mock.put).toHaveBeenCalledWith('/itineraries/trip-1/archive', { archived: false })
    })
  })

  describe('the trip\'s expenses', () => {
    const charge = {
      id: 'e1', tripId: 'trip-1', description: 'Ramen', amount: '2400', currency: 'JPY', category: 'FOOD',
      spentOn: null, paidBy: 'owner-1', createdBy: 'owner-1', createdAt: '2026-04-05T10:00:00Z', updatedAt: '2026-04-05T10:00:00Z',
    }
    const withExpenses = () => {
      const base = mock.get.getMockImplementation()!
      mock.get.mockImplementation((url: string) =>
        url.startsWith('/expenses/')
          ? Promise.resolve({ data: { items: [charge], totals: [{ currency: 'JPY', amount: '2400' }], count: 1 } })
          : base(url),
      )
    }

    it('shows what the trip has cost in the header and opens the panel from it', async () => {
      withExpenses()
      const user = await open()
      const chip = await screen.findByRole('button', { name: /Spent ¥2,400/ })
      await user.click(chip)
      expect(screen.getByTestId('total-JPY').textContent).toBe('¥2,400')
      expect(screen.getByText('Ramen')).toBeTruthy()
    })

    it('shows no chip while nothing has been spent, but the tab still opens', async () => {
      const user = await open()
      await waitFor(() => expect(mock.get).toHaveBeenCalledWith('/expenses/trips/trip-1'))
      expect(screen.queryByRole('button', { name: /Spent/ })).toBeNull()
      await user.click(screen.getByTitle('Expenses'))
      expect(screen.getByText('No expenses yet')).toBeTruthy()
    })

    it('adds a charge through the gateway and reloads the totals', async () => {
      const user = await open()
      await user.click(screen.getByTitle('Expenses'))
      mock.post.mockResolvedValue({ data: charge })
      withExpenses()
      await user.click(screen.getByRole('button', { name: '+ Add expense' }))
      await user.type(screen.getByLabelText('Description'), 'Ramen')
      await user.type(screen.getByLabelText('Amount'), '2400')
      await user.selectOptions(screen.getByLabelText('Currency'), 'JPY')
      await user.click(screen.getByRole('button', { name: 'Add expense' }))
      await waitFor(() => expect(mock.post).toHaveBeenCalledWith(
        '/expenses/trips/trip-1/items',
        expect.objectContaining({ description: 'Ramen', amount: '2400', currency: 'JPY' }),
      ))
      expect(await screen.findByTestId('total-JPY')).toBeTruthy()
    })

    it('keeps the rest of the trip usable when expenses fail to load', async () => {
      const base = mock.get.getMockImplementation()!
      mock.get.mockImplementation((url: string) =>
        url.startsWith('/expenses/') ? Promise.reject({ response: { data: { message: 'down' } } }) : base(url),
      )
      const user = await open()
      await user.click(screen.getByTitle('Expenses'))
      expect(await screen.findByText(/unavailable right now/)).toBeTruthy()
      expect(screen.getByRole('heading', { name: 'Tokyo' })).toBeTruthy()
    })
  })
})
