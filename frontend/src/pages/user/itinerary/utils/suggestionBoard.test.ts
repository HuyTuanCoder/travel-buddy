import { describe, expect, it } from 'vitest'
import { makeStop, makeTrip } from '@/test/fixtures'
import type { ItineraryDetailResponse } from '@/types/itineraryTypes'
import type { SuggestionResponse, SuggestionStatus } from '@/types/suggestionTypes'
import { applyDraftAction, type DraftAction } from './draftReducer'
import {
  boardMarks,
  countUnsent,
  deriveBoard,
  diffBoard,
  myLiveSuggestions,
  planSync,
  type PlannedSuggestion,
} from './suggestionBoard'

/** Day 1 has stops a, b and c; day 2 has d; day 3 is empty. */
const trip = (): ItineraryDetailResponse => {
  const base = makeTrip()
  base.days = [
    {
      id: 'day-1',
      dayNumber: 1,
      scheduledDate: null,
      stops: [
        makeStop('a', 1, { arrivalTime: '09:00:00', userNotes: 'Bring cash', estimatedCost: 20 }),
        makeStop('b', 2),
        makeStop('c', 3),
      ],
    },
    { id: 'day-2', dayNumber: 2, scheduledDate: null, stops: [makeStop('d', 1)] },
    { id: 'day-3', dayNumber: 3, scheduledDate: null, stops: [] },
  ]
  return base
}

let counter = 0
const saved = (item: PlannedSuggestion, extra: Partial<SuggestionResponse> = {}): SuggestionResponse => {
  counter += 1
  return {
    id: `s${counter}`,
    itineraryId: 'trip-1',
    authorId: 'me',
    mine: true,
    kind: item.kind,
    targetId: item.targetId,
    status: 'UNSENT' as SuggestionStatus,
    content: item.content,
    sentContent: null,
    hasUnsentChanges: false,
    createdAt: `2026-12-11T10:00:${String(counter).padStart(2, '0')}Z`,
    updatedAt: '2026-12-11T10:00:00Z',
    sentAt: null,
    resolvedAt: null,
    resolvedBy: null,
    ...extra,
  }
}

/** Edits a copy of the trip the way the page does, through the draft reducer. */
const edit = (itinerary: ItineraryDetailResponse, actions: DraftAction[], from = itinerary) => {
  const board = JSON.parse(JSON.stringify(from)) as ItineraryDetailResponse
  for (const action of actions) applyDraftAction(board, action, {})
  return board
}

const shape = (planned: PlannedSuggestion[]) => planned.map(({ kind, targetId, content }) => ({ kind, targetId, content }))

describe('diffBoard', () => {
  it('finds nothing in an untouched board', () => {
    expect(diffBoard(trip(), trip())).toEqual([])
  })

  it('reports only the fields that changed, and null for a cleared one', () => {
    const itinerary = trip()
    const board = edit(itinerary, [
      { action: 'update', id: 'a', day_number: 1, arrivalTime: '10:30', userNotes: null, estimatedCost: 25 },
    ])
    expect(shape(diffBoard(itinerary, board))).toEqual([
      {
        kind: 'STOP_CHANGE',
        targetId: 'a',
        content: { edit: { arrivalTime: '10:30', estimatedCost: 25, userNotes: null } },
      },
    ])
  })

  it('treats 09:00 and 09:00:00 as the same time', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'update', id: 'a', day_number: 1, arrivalTime: '09:00' }])
    expect(diffBoard(itinerary, board)).toEqual([])
  })

  it('reports a removed stop, and nothing once it is restored', () => {
    const itinerary = trip()
    const removed = edit(itinerary, [{ action: 'remove', id: 'b', day_number: 1 }])
    expect(shape(diffBoard(itinerary, removed))).toEqual([
      { kind: 'STOP_CHANGE', targetId: 'b', content: { remove: true } },
    ])
    const restored = edit(itinerary, [{ action: 'restore_stop', id: 'b', day_number: 1 }], removed)
    expect(diffBoard(itinerary, restored)).toEqual([])
  })

  it('reports a stop taken off the board the same as a removed one', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'hard_remove', id: 'b', day_number: 1 }])
    expect(shape(diffBoard(itinerary, board))).toEqual([
      { kind: 'STOP_CHANGE', targetId: 'b', content: { remove: true } },
    ])
  })

  it('reports a new stop on a day, with its place and fields', () => {
    const itinerary = trip()
    const board = edit(itinerary, [
      { action: 'add', day_number: 3, name: 'Museum', googlePlaceId: 'p-1', stopType: 'RESTAURANT', arrivalTime: '12:00', estimatedCost: 15 },
    ])
    expect(shape(diffBoard(itinerary, board))).toEqual([
      {
        kind: 'NEW_STOP',
        targetId: 'day-3',
        content: { googlePlaceId: 'p-1', stopType: 'RESTAURANT', arrivalTime: '12:00', estimatedCost: 15, placeName: 'Museum' },
      },
    ])
  })

  it('reports no suggestion for a new stop that was removed again', () => {
    const itinerary = trip()
    const added = edit(itinerary, [{ action: 'add', id: 'new-1', day_number: 3, name: 'X', googlePlaceId: 'p' }])
    const removed = edit(itinerary, [{ action: 'remove', id: 'new-1', day_number: 3 }], added)
    expect(diffBoard(itinerary, removed)).toEqual([])
  })

  it('reports a move to another day with its position among that day\'s stops', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'move', id: 'a', old_day_number: 1, new_day_number: 2, new_visit_order: 0 }])
    expect(shape(diffBoard(itinerary, board))).toEqual([
      { kind: 'STOP_CHANGE', targetId: 'a', content: { move: { dayId: 'day-2', position: 1 } } },
    ])
  })

  it('reports a reorder inside a day for each stop that changed place', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'move', id: 'c', old_day_number: 1, new_day_number: 1, new_visit_order: 0 }])
    const moves = shape(diffBoard(itinerary, board))
    expect(moves.map((m) => m.targetId).sort()).toEqual(['a', 'b', 'c'])
    expect(moves.find((m) => m.targetId === 'c')!.content).toEqual({ move: { dayId: 'day-1', position: 1 } })
  })

  it('does not call the stops after a taken-off stop moved', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'hard_remove', id: 'a', day_number: 1 }])
    expect(shape(diffBoard(itinerary, board)).map((m) => m.targetId)).toEqual(['a'])
  })

  it('reports a removed day once, not its stops', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'remove_day', day_number: 1 }])
    expect(shape(diffBoard(itinerary, board))).toEqual([{ kind: 'DAY_REMOVE', targetId: 'day-1', content: { remove: true } }])
  })

  it('reports a swap of two days', () => {
    const itinerary = trip()
    const board = edit(itinerary, [{ action: 'swap_days', day_a: 1, day_b: 3 }])
    board.days.sort((x, y) => x.dayNumber - y.dayNumber)
    expect(shape(diffBoard(itinerary, board))).toEqual([
      { kind: 'SWAP_DAYS', targetId: 'day-1', content: { otherDayId: 'day-3' } },
    ])
  })

  it('reports a new day with its stops, and a real stop dropped into it as a removal plus a new stop', () => {
    const itinerary = trip()
    const board = edit(itinerary, [
      { action: 'add_day', day_number: 4 },
      { action: 'add', day_number: 4, name: 'Cafe', googlePlaceId: 'p-cafe' },
      { action: 'move', id: 'd', old_day_number: 2, new_day_number: 4 },
    ])
    expect(shape(diffBoard(itinerary, board))).toEqual([
      {
        kind: 'NEW_DAY',
        targetId: null,
        content: {
          scheduledDate: null,
          stops: [
            { googlePlaceId: 'p-cafe', stopType: 'ATTRACTION', placeName: 'Cafe' },
            { googlePlaceId: 'place-d', stopType: 'ATTRACTION', placeName: 'Name d' },
          ],
        },
      },
      { kind: 'STOP_CHANGE', targetId: 'd', content: { remove: true } },
    ])
  })
})

describe('deriveBoard', () => {
  it('shows my open suggestions on the itinerary, and ignores finished ones and other people\'s', () => {
    const itinerary = trip()
    const mine = saved({ kind: 'STOP_CHANGE', key: '', targetId: 'a', content: { edit: { userNotes: 'New note' } } })
    const rejected = saved({ kind: 'STOP_CHANGE', key: '', targetId: 'b', content: { remove: true } }, { status: 'REJECTED' })
    const theirs = saved({ kind: 'STOP_CHANGE', key: '', targetId: 'c', content: { remove: true } }, { mine: false })
    const board = deriveBoard(itinerary, [mine, rejected, theirs])
    expect(board.days[0].stops.find((s) => s.id === 'a')!.userNotes).toBe('New note')
    expect(board.days[0].stops.find((s) => s.id === 'b')!.isDraftDeleted).toBeFalsy()
    expect(board.days[0].stops.find((s) => s.id === 'c')!.isDraftDeleted).toBeFalsy()
    expect(myLiveSuggestions([mine, rejected, theirs])).toEqual([mine])
  })

  it('leaves the itinerary it was given alone', () => {
    const itinerary = trip()
    const before = JSON.stringify(itinerary)
    deriveBoard(itinerary, [saved({ kind: 'STOP_CHANGE', key: '', targetId: 'a', content: { remove: true } })])
    expect(JSON.stringify(itinerary)).toBe(before)
  })

  it('places a moved stop at its position and puts new stops at the end of the day', () => {
    const itinerary = trip()
    const board = deriveBoard(itinerary, [
      saved({ kind: 'STOP_CHANGE', key: '', targetId: 'd', content: { move: { dayId: 'day-1', position: 2 } } }),
      saved({ kind: 'NEW_STOP', key: '', targetId: 'day-1', content: { googlePlaceId: 'p', stopType: 'LODGING', placeName: 'Inn' } }),
    ])
    expect(board.days[0].stops.map((s) => s.id.startsWith('sg:') ? 'new' : s.id)).toEqual(['a', 'd', 'b', 'c', 'new'])
    expect(board.days[0].stops.map((s) => s.visitOrder)).toEqual([1, 2, 3, 4, 5])
    expect(board.days[1].stops).toEqual([])
  })

  it('swaps day numbers and orders the days', () => {
    const board = deriveBoard(trip(), [
      saved({ kind: 'SWAP_DAYS', key: '', targetId: 'day-1', content: { otherDayId: 'day-3' } }),
    ])
    expect(board.days.map((d) => [d.id, d.dayNumber])).toEqual([['day-3', 1], ['day-2', 2], ['day-1', 3]])
  })
})

describe('the board and its suggestions agree', () => {
  // Whatever the person does, saving it and loading it back must give the same suggestions
  const roundTrips = (actions: DraftAction[]) => {
    const itinerary = trip()
    const planned = diffBoard(itinerary, edit(itinerary, actions))
    expect(planned.length).toBeGreaterThan(0)
    const reloaded = diffBoard(itinerary, deriveBoard(itinerary, planned.map((item) => saved(item))))
    expect(shape(reloaded)).toEqual(shape(planned))
  }

  it('for an edit', () => roundTrips([{ action: 'update', id: 'a', day_number: 1, arrivalTime: '10:30', userNotes: null, stopType: 'RESTAURANT' }]))
  it('for a removal', () => roundTrips([{ action: 'remove', id: 'b', day_number: 1 }]))
  it('for a move across days', () => roundTrips([{ action: 'move', id: 'a', old_day_number: 1, new_day_number: 2, new_visit_order: 1 }]))
  it('for a reorder', () => roundTrips([{ action: 'move', id: 'c', old_day_number: 1, new_day_number: 1, new_visit_order: 0 }]))
  it('for a new stop', () => roundTrips([{ action: 'add', day_number: 2, name: 'Cafe', googlePlaceId: 'p', userNotes: 'Early', estimatedCost: 9 }]))
  it('for a removed day', () => roundTrips([{ action: 'remove_day', day_number: 3 }]))
  it('for a swapped day', () => roundTrips([{ action: 'swap_days', day_a: 2, day_b: 3 }]))
  it('for a new day with stops', () => roundTrips([{ action: 'add_day', day_number: 4 }, { action: 'add', day_number: 4, name: 'Cafe', googlePlaceId: 'p' }]))
  it('for several changes at once', () =>
    roundTrips([
      { action: 'update', id: 'd', day_number: 2, userNotes: 'Late' },
      { action: 'remove', id: 'c', day_number: 1 },
      { action: 'add', day_number: 3, name: 'Hotel', googlePlaceId: 'p', stopType: 'LODGING' },
    ]))
})

describe('planSync', () => {
  const itinerary = trip()

  it('creates what is new, and leaves what is already saved alone', () => {
    const planned = diffBoard(itinerary, edit(itinerary, [{ action: 'remove', id: 'b', day_number: 1 }]))
    const first = planSync(planned, [])
    expect(first.upserts.map((u) => [u.kind, u.targetId, u.id])).toEqual([['STOP_CHANGE', 'b', undefined]])
    const again = planSync(planned, [saved(planned[0])])
    expect(again).toEqual({ upserts: [], deletes: [] })
  })

  it('updates the saved suggestion for a stop when it changes, rather than adding a second', () => {
    const before = diffBoard(itinerary, edit(itinerary, [{ action: 'update', id: 'a', day_number: 1, userNotes: 'one' }]))
    const existing = saved(before[0])
    const after = diffBoard(itinerary, edit(itinerary, [{ action: 'update', id: 'a', day_number: 1, userNotes: 'two' }]))
    const plan = planSync(after, [existing])
    expect(plan.upserts).toHaveLength(1)
    expect(plan.upserts[0].id).toBe(existing.id)
    expect(plan.deletes).toEqual([])
  })

  it('deletes saved suggestions the board no longer stands for', () => {
    const planned = diffBoard(itinerary, edit(itinerary, [{ action: 'remove', id: 'b', day_number: 1 }]))
    const existing = saved(planned[0])
    expect(planSync([], [existing]).deletes).toEqual([existing])
  })

  it('never touches other people\'s suggestions or finished ones', () => {
    const planned = diffBoard(itinerary, edit(itinerary, [{ action: 'remove', id: 'b', day_number: 1 }]))
    const others = [saved(planned[0], { mine: false }), saved(planned[0], { status: 'ACCEPTED' })]
    const plan = planSync([], others)
    expect(plan.deletes).toEqual([])
  })

  it('finds a new stop saved earlier in this session by the id the server gave it', () => {
    const board = edit(itinerary, [{ action: 'add', id: 'temp-1', day_number: 3, name: 'Cafe', googlePlaceId: 'p' }])
    const planned = diffBoard(itinerary, board)
    const existing = saved(planned[0])
    expect(planSync(planned, [existing], { 'newstop:temp-1': existing.id })).toEqual({ upserts: [], deletes: [] })
    // Without the id it would be created a second time
    expect(planSync(planned, [existing]).upserts).toHaveLength(1)
  })

  it('finds a swap whichever way round it was saved', () => {
    const board = edit(itinerary, [{ action: 'swap_days', day_a: 1, day_b: 3 }])
    board.days.sort((x, y) => x.dayNumber - y.dayNumber)
    const planned = diffBoard(itinerary, board)
    const reversed = saved({ ...planned[0], targetId: 'day-3', content: { otherDayId: 'day-1' } })
    expect(planSync(planned, [reversed])).toEqual({ upserts: [], deletes: [] })
  })
})

describe('countUnsent', () => {
  const itinerary = trip()
  const planned = diffBoard(itinerary, edit(itinerary, [
    { action: 'remove', id: 'b', day_number: 1 },
    { action: 'update', id: 'a', day_number: 1, userNotes: 'x' },
  ]))

  it('counts every suggestion that has not been sent', () => {
    expect(countUnsent(planned, [])).toBe(2)
  })

  it('does not count one that was sent and not changed since', () => {
    const sent = saved(planned[0], { status: 'PENDING', sentContent: planned[0].content })
    const stillUnsent = saved(planned[1])
    expect(countUnsent(planned, [sent, stillUnsent])).toBe(1)
  })

  it('counts a sent one that was changed since', () => {
    const changed = saved(planned[0], { status: 'PENDING', sentContent: { remove: false }, hasUnsentChanges: true })
    expect(countUnsent([planned[0]], [changed])).toBe(1)
  })
})

describe('boardMarks', () => {
  it('sorts the board\'s changes into what to colour', () => {
    const itinerary = trip()
    const board = edit(itinerary, [
      { action: 'update', id: 'a', day_number: 1, userNotes: 'x' },
      { action: 'remove', id: 'b', day_number: 1 },
      { action: 'add', id: 'new-1', day_number: 3, name: 'X', googlePlaceId: 'p' },
      { action: 'remove_day', day_number: 2 },
    ])
    const marks = boardMarks(diffBoard(itinerary, board))
    expect([...marks.changedStops]).toEqual(['a'])
    expect([...marks.removedStops]).toEqual(['b'])
    expect([...marks.newStops]).toEqual(['new-1'])
    expect([...marks.changedDays]).toEqual(['day-2'])
    expect(marks.newDays.size).toBe(0)
  })
})
