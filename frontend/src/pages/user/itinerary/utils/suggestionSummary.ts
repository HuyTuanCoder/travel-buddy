import type { ItineraryDayResponse } from '@/types/itineraryTypes'
import type {
  NewDayContent,
  NewStopContent,
  StopChangeContent,
  SuggestionResponse,
  SwapDaysContent,
} from '@/types/suggestionTypes'

/** The version a reviewer would accept: the author sees their own latest, everyone sees what was sent. */
export const sentVersion = (suggestion: SuggestionResponse) => suggestion.sentContent ?? suggestion.content

/** Sent suggestions waiting for a decision, from everyone. */
export const waitingSuggestions = (all: SuggestionResponse[]) => all.filter((s) => s.status === 'PENDING')

/** Mine that went outdated or were refused, kept for the list in the side panel. */
export const finishedSuggestions = (all: SuggestionResponse[]) =>
  all.filter((s) => s.status !== 'PENDING' && s.status !== 'UNSENT')

const clock = (time?: string | null) => (time ? time.slice(0, 5) : null)

const dayLabel = (days: ItineraryDayResponse[], dayId: string) => {
  const day = days.find((candidate) => candidate.id === dayId)
  return day ? `Day ${day.dayNumber}` : 'another day'
}

/**
 * What a suggestion changes, as short chips ("Arrives 10:00", "Note edited"). Note text is never printed:
 * it is long and may not be meant for everyone, so the chip only says it was edited.
 */
export function describeChanges(suggestion: SuggestionResponse, days: ItineraryDayResponse[]): string[] {
  const content = sentVersion(suggestion)
  switch (suggestion.kind) {
    case 'STOP_CHANGE': {
      const change = content as StopChangeContent
      if (change.remove) {
        return [change.replaceWith ? `Replace with ${change.replaceWith.placeName ?? 'another place'}` : 'Remove stop']
      }
      const chips: string[] = []
      const edit = change.edit ?? {}
      const arrival = 'arrivalTime' in edit
      const departure = 'departureTime' in edit
      if (arrival && departure) chips.push(`${clock(edit.arrivalTime) ?? '—'} → ${clock(edit.departureTime) ?? '—'}`)
      else if (arrival) chips.push(edit.arrivalTime ? `Arrives ${clock(edit.arrivalTime)}` : 'Arrival cleared')
      else if (departure) chips.push(edit.departureTime ? `Departs ${clock(edit.departureTime)}` : 'Departure cleared')
      if ('estimatedCost' in edit) {
        chips.push(edit.estimatedCost == null ? 'Cost cleared' : `Cost $${Number(edit.estimatedCost).toFixed(2)}`)
      }
      if ('userNotes' in edit) chips.push('Note edited')
      if (edit.stopType) chips.push(`Type: ${edit.stopType.toLowerCase()}`)
      if (change.move) chips.push(`Move to ${dayLabel(days, change.move.dayId)}`)
      return chips
    }
    case 'NEW_STOP': {
      const stop = content as NewStopContent
      const chips = [`Add ${stop.placeName ?? 'a stop'}`]
      if (stop.arrivalTime) chips.push(`Arrives ${clock(stop.arrivalTime)}`)
      return chips
    }
    case 'DAY_REMOVE':
      return ['Remove day']
    case 'NEW_DAY': {
      const stops = (content as NewDayContent).stops?.length ?? 0
      return [stops > 0 ? `Add a day with ${stops} stop${stops === 1 ? '' : 's'}` : 'Add a day']
    }
    case 'SWAP_DAYS': {
      const other = (content as SwapDaysContent).otherDayId
      return [`Swap ${dayLabel(days, suggestion.targetId ?? '')} and ${dayLabel(days, other)}`]
    }
  }
}

/** Waiting suggestions on one stop, one day, or one new thing, ready for the cards. */
export interface WaitingIndex {
  onStop: (stopId: string) => SuggestionResponse[]
  onDay: (dayId: string) => SuggestionResponse[]
  newStopsOn: (dayId: string) => SuggestionResponse[]
  newDays: SuggestionResponse[]
}

export function indexWaiting(all: SuggestionResponse[]): WaitingIndex {
  const waiting = waitingSuggestions(all)
  const byKind = (kind: SuggestionResponse['kind']) => waiting.filter((s) => s.kind === kind)
  return {
    onStop: (stopId) => byKind('STOP_CHANGE').filter((s) => s.targetId === stopId),
    // A swap shows on both of its days
    onDay: (dayId) => [
      ...byKind('DAY_REMOVE').filter((s) => s.targetId === dayId),
      ...byKind('SWAP_DAYS').filter(
        (s) => s.targetId === dayId || (sentVersion(s) as SwapDaysContent).otherDayId === dayId,
      ),
    ],
    newStopsOn: (dayId) => byKind('NEW_STOP').filter((s) => s.targetId === dayId),
    newDays: byKind('NEW_DAY'),
  }
}
