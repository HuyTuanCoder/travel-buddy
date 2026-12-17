import { describe, expect, it } from 'vitest'
import { makeTrip } from '@/test/fixtures'
import type { ItineraryDayResponse, ModifiedStops } from '@/types/itineraryTypes'
import { applyDraftAction, ensureDayExists, type DraftAction } from './draftReducer'

/** Applies actions to a fresh trip and returns what changed. */
function run(...actions: DraftAction[]) {
  const draft = makeTrip()
  const modified: ModifiedStops = {}
  actions.forEach((action) => applyDraftAction(draft, action, modified))
  return { draft, modified, day1: draft.days[0], day2: draft.days[1] }
}

const names = (day: ItineraryDayResponse) => day.stops.map((stop) => stop.id)

// What the AI service sends (ai-agent-fastapi/src/agent/tools/draft.py): snake_case, "" for "not given".
const aiAdd: DraftAction = {
  action: 'add',
  day_number: 1,
  google_place_id: 'place-new',
  name: 'Sensoji',
  stop_type: 'ATTRACTION',
  user_notes: 'Go early',
  arrival_time: '11:00',
  departure_time: '12:00',
  estimated_cost: '15.50',
}
const aiUpdate = (changes: Partial<DraftAction>): DraftAction => ({
  action: 'update',
  day_number: 1,
  google_place_id: 'place-a',
  user_notes: '',
  arrival_time: '',
  departure_time: '',
  estimated_cost: '',
  ...changes,
})

describe('ensureDayExists', () => {
  it('returns the existing day', () => {
    const draft = makeTrip()
    expect(ensureDayExists(draft, 2)?.id).toBe('day-2')
    expect(draft.days).toHaveLength(2)
  })

  it('creates every missing day up to the requested number', () => {
    const draft = makeTrip()
    expect(ensureDayExists(draft, 4)?.dayNumber).toBe(4)
    expect(draft.days.map((day) => day.dayNumber)).toEqual([1, 2, 3, 4])
  })

  it('starts at day 1 on a trip with no days', () => {
    const draft = makeTrip({ days: [] })
    ensureDayExists(draft, 1)
    expect(draft.days.map((day) => day.dayNumber)).toEqual([1])
  })
})

describe('AI actions', () => {
  it('add appends the stop and marks it as AI-made', () => {
    const { day1, modified } = run(aiAdd)
    const added = day1.stops[2]
    expect(added).toMatchObject({
      googlePlaceId: 'place-new',
      locationName: 'Sensoji',
      stopType: 'ATTRACTION',
      userNotes: 'Go early',
      arrivalTime: '11:00',
      departureTime: '12:00',
      estimatedCost: 15.5,
    })
    expect(modified[added.id].isAiModified).toBe(true)
  })

  it('add turns empty strings into empty fields and keeps a cost of "0"', () => {
    const { day1 } = run({ ...aiAdd, arrival_time: '', departure_time: '', estimated_cost: '' }, { ...aiAdd, estimated_cost: '0' })
    expect(day1.stops[2]).toMatchObject({ arrivalTime: null, departureTime: null, estimatedCost: null })
    expect(day1.stops[3].estimatedCost).toBe(0)
  })

  it('remove keeps the stop but marks it deleted', () => {
    const { day1, modified } = run({ action: 'remove', day_number: 1, google_place_id: 'place-a' })
    expect(day1.stops[0].isDraftDeleted).toBe(true)
    expect(day1.stops).toHaveLength(2)
    expect(modified.a.isAiModified).toBe(true)
  })

  it('restore_stop brings a removed stop back', () => {
    const { day1 } = run(
      { action: 'remove', day_number: 1, google_place_id: 'place-a' },
      { action: 'restore_stop', day_number: 1, google_place_id: 'place-a' },
    )
    expect(day1.stops[0].isDraftDeleted).toBe(false)
  })

  it('update changes notes and times', () => {
    const { day1 } = run(aiUpdate({ user_notes: 'New', arrival_time: '13:00', departure_time: '14:00' }))
    expect(day1.stops[0]).toMatchObject({ userNotes: 'New', arrivalTime: '13:00', departureTime: '14:00' })
  })

  it('move sends the stop to the end of another day', () => {
    const { day1, day2 } = run({ action: 'move', old_day_number: 1, new_day_number: 2, google_place_id: 'place-a' })
    expect(names(day1)).toEqual(['b'])
    expect(names(day2)).toEqual(['a'])
  })

  it('move honours a position, including within the same day', () => {
    const { day1 } = run({ action: 'move', old_day_number: 1, new_day_number: 1, google_place_id: 'place-b', new_visit_order: 0 })
    expect(names(day1)).toEqual(['b', 'a'])
  })

  it('move creates the target day if needed', () => {
    const { draft } = run({ action: 'move', old_day_number: 1, new_day_number: 3, google_place_id: 'place-a' })
    expect(names(draft.days[2])).toEqual(['a'])
  })

  it('add_day sets the date, remove_day and restore_day toggle the deleted mark', () => {
    const added = run({ action: 'add_day', day_number: 3, scheduled_date: '2026-12-22' })
    expect(added.draft.days[2].scheduledDate).toBe('2026-12-22')

    expect(run({ action: 'remove_day', day_number: 1 }).day1.isDraftDeleted).toBe(true)
    expect(run({ action: 'remove_day', day_number: 1 }, { action: 'restore_day', day_number: 1 }).day1.isDraftDeleted).toBe(false)
  })

  it('swap_days exchanges the day numbers', () => {
    const { day1, day2 } = run({ action: 'swap_days', day_a: 1, day_b: 2 })
    expect([day1.dayNumber, day2.dayNumber]).toEqual([2, 1])
  })

  it('hard_remove deletes the stop completely', () => {
    expect(names(run({ action: 'hard_remove', day_number: 1, id: 'a' }).day1)).toEqual(['b'])
  })

  it('[Bug #23] renumbers after a move or a permanent delete', () => {
    const moved = run({ action: 'move', old_day_number: 1, new_day_number: 2, google_place_id: 'place-a' })
    expect(moved.day1.stops[0].visitOrder).toBe(1)
    expect(moved.day2.stops[0].visitOrder).toBe(1)
    expect(run({ action: 'hard_remove', day_number: 1, id: 'a' }).day1.stops[0].visitOrder).toBe(1)
  })

  it('[Bug #27] stores a stop type the server accepts', () => {
    expect(run({ ...aiAdd, stop_type: 'UNKNOWN' }).day1.stops[2].stopType).toBe('ATTRACTION')
  })

  it('ignores a cost that is not a number', () => {
    expect(run(aiUpdate({ estimated_cost: 'free' })).day1.stops[0].estimatedCost).toBe(20)
  })

  it('ignores unknown actions and targets that do not exist', () => {
    const { draft, modified } = run(
      // Off the contract on purpose: the AI service may send an action this app does not know
      { action: 'explode' } as unknown as DraftAction,
      { action: 'remove', day_number: 9, google_place_id: 'place-a' },
      { action: 'remove', day_number: 1, google_place_id: 'nope' },
      { action: 'update', day_number: 1, google_place_id: 'nope', user_notes: 'x' },
      { action: 'move', old_day_number: 1, new_day_number: 2, google_place_id: 'nope' },
      { action: 'hard_remove', day_number: 9, id: 'a' },
      { action: 'restore_stop', day_number: 9, google_place_id: 'place-a' },
      { action: 'swap_days', day_a: 1, day_b: 9 },
    )
    expect(draft).toEqual(makeTrip())
    expect(modified).toEqual({})
  })

  it('[Bug #22] an update of one field leaves the other fields alone', () => {
    const { day1 } = run(aiUpdate({ arrival_time: '09:30' }))
    expect(day1.stops[0]).toMatchObject({ arrivalTime: '09:30', departureTime: '10:00', userNotes: 'Bring cash' })
  })

  it('[Bug #21] an update of the cost is applied', () => {
    expect(run(aiUpdate({ estimated_cost: '35' })).day1.stops[0].estimatedCost).toBe(35)
  })

  it('[Bug #23] an added stop gets the next visit number', () => {
    expect(run(aiAdd).day1.stops[2].visitOrder).toBe(3)
  })
})

describe('manual actions (the page sends camelCase)', () => {
  const manualAdd: DraftAction = {
    action: 'add',
    day_number: 1,
    googlePlaceId: 'place-manual',
    stopType: 'RESTAURANT',
    arrivalTime: '18:00',
    departureTime: '19:00',
    estimatedCost: 40,
    userNotes: 'Dinner',
  }

  it('remove by id marks that stop deleted', () => {
    expect(run({ action: 'remove', day_number: 1, id: 'b' }).day1.stops[1].isDraftDeleted).toBe(true)
  })

  it('[Bug #21] add keeps the place, type, times, cost and notes', () => {
    const { googlePlaceId, stopType, arrivalTime, departureTime, estimatedCost, userNotes } = manualAdd
    expect(run(manualAdd).day1.stops[2]).toMatchObject({ googlePlaceId, stopType, arrivalTime, departureTime, estimatedCost, userNotes })
  })

  it('[Bug #21] clearing a field in the edit dialog empties it', () => {
    const { day1 } = run({ action: 'update', id: 'a', day_number: 1, arrivalTime: null, userNotes: null, estimatedCost: null })
    expect(day1.stops[0]).toMatchObject({ arrivalTime: null, userNotes: null, estimatedCost: null, departureTime: '10:00' })
  })

  it('does nothing when the action names no stop at all', () => {
    expect(run({ action: 'remove', day_number: 1 }).draft).toEqual(makeTrip())
  })

  it('[Bug #21] edit changes the stop', () => {
    const { day1 } = run({ action: 'update', id: 'a', day_number: 1, arrivalTime: '15:00', userNotes: 'Changed', stopType: 'LODGING' })
    expect(day1.stops[0]).toMatchObject({ arrivalTime: '15:00', userNotes: 'Changed', stopType: 'LODGING' })
  })

  it('[Bug #21] removing the second of two added stops removes that one', () => {
    const { day1 } = run(
      { ...manualAdd, id: 'first' },
      { ...manualAdd, id: 'second', googlePlaceId: 'place-other' },
      { action: 'remove', day_number: 1, id: 'second' },
    )
    expect(day1.stops.find((stop) => stop.id === 'second')?.isDraftDeleted).toBe(true)
  })
})
