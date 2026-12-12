import { describe, expect, it } from 'vitest'
import { makeTrip } from '@/test/fixtures'
import type { SuggestionResponse } from '@/types/suggestionTypes'
import { describeChanges, indexWaiting, sentVersion } from './suggestionSummary'

const days = makeTrip().days

const suggestion = (extra: Partial<SuggestionResponse>): SuggestionResponse => ({
  id: 's-1',
  itineraryId: 'trip-1',
  authorId: 'editor-1',
  mine: false,
  kind: 'STOP_CHANGE',
  targetId: 'a',
  status: 'PENDING',
  content: { remove: true },
  hasUnsentChanges: false,
  createdAt: '2026-12-11T10:00:00Z',
  updatedAt: '2026-12-11T10:00:00Z',
  sentAt: null,
  resolvedAt: null,
  resolvedBy: null,
  ...extra,
})

describe('describeChanges', () => {
  it('names each changed field without printing the note', () => {
    const chips = describeChanges(
      suggestion({ content: { edit: { arrivalTime: '10:30:00', estimatedCost: 12, userNotes: 'private', stopType: 'RESTAURANT' } } }),
      days,
    )
    expect(chips).toEqual(['Arrives 10:30', 'Cost $12.00', 'Note edited', 'Type: restaurant'])
  })

  it('says when a value is cleared, and joins both times into one range', () => {
    expect(describeChanges(suggestion({ content: { edit: { estimatedCost: null, departureTime: null } } }), days)).toEqual([
      'Departure cleared',
      'Cost cleared',
    ])
    expect(describeChanges(suggestion({ content: { edit: { arrivalTime: '09:00', departureTime: '10:00' } } }), days)).toEqual(['09:00 → 10:00'])
  })

  it('describes moves, removals and replacements', () => {
    expect(describeChanges(suggestion({ content: { move: { dayId: 'day-2', position: 1 } } }), days)).toEqual(['Move to Day 2'])
    expect(describeChanges(suggestion({ content: { remove: true } }), days)).toEqual(['Remove stop'])
    expect(
      describeChanges(
        suggestion({ content: { remove: true, replaceWith: { googlePlaceId: 'p', stopType: 'LODGING', placeName: 'Inn' } } }),
        days,
      ),
    ).toEqual(['Replace with Inn'])
  })

  it('describes new stops, days and swaps', () => {
    expect(
      describeChanges(
        suggestion({ kind: 'NEW_STOP', targetId: 'day-1', content: { googlePlaceId: 'p', stopType: 'ATTRACTION', placeName: 'Museum', arrivalTime: '14:00' } }),
        days,
      ),
    ).toEqual(['Add Museum', 'Arrives 14:00'])
    expect(describeChanges(suggestion({ kind: 'NEW_DAY', targetId: null, content: { stops: [{ googlePlaceId: 'p', stopType: 'ATTRACTION' }] } }), days)).toEqual(['Add a day with 1 stop'])
    expect(describeChanges(suggestion({ kind: 'SWAP_DAYS', targetId: 'day-1', content: { otherDayId: 'day-2' } }), days)).toEqual(['Swap Day 1 and Day 2'])
  })

  it('reads what was sent, not the author\'s unsent edits', () => {
    const mine = suggestion({ mine: true, content: { remove: true }, sentContent: { edit: { arrivalTime: '08:00' } } })
    expect(sentVersion(mine)).toEqual({ edit: { arrivalTime: '08:00' } })
    expect(describeChanges(mine, days)).toEqual(['Arrives 08:00'])
  })
})

describe('indexWaiting', () => {
  it('lists only sent suggestions, by where they belong', () => {
    const all = [
      suggestion({ id: '1', targetId: 'a' }),
      suggestion({ id: '2', targetId: 'a', status: 'UNSENT' }),
      suggestion({ id: '3', targetId: 'b', status: 'OUTDATED' }),
      suggestion({ id: '4', kind: 'DAY_REMOVE', targetId: 'day-2' }),
      suggestion({ id: '5', kind: 'SWAP_DAYS', targetId: 'day-1', content: { otherDayId: 'day-2' } }),
      suggestion({ id: '6', kind: 'NEW_STOP', targetId: 'day-1', content: { googlePlaceId: 'p', stopType: 'LODGING' } }),
      suggestion({ id: '7', kind: 'NEW_DAY', targetId: null, content: {} }),
    ]
    const waiting = indexWaiting(all)
    expect(waiting.onStop('a').map((s) => s.id)).toEqual(['1'])
    expect(waiting.onStop('b')).toEqual([])
    expect(waiting.onDay('day-2').map((s) => s.id)).toEqual(['4', '5'])
    expect(waiting.onDay('day-1').map((s) => s.id)).toEqual(['5'])
    expect(waiting.newStopsOn('day-1').map((s) => s.id)).toEqual(['6'])
    expect(waiting.newDays.map((s) => s.id)).toEqual(['7'])
  })
})
