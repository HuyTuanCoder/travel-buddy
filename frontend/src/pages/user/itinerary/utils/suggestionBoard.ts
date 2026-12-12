import type {
  ItineraryDayResponse,
  ItineraryDetailResponse,
  TripStopResponse,
} from '@/types/itineraryTypes'
import type {
  DayRemoveContent,
  NewDayContent,
  NewStopContent,
  StopChangeContent,
  StopEdit,
  SuggestionContent,
  SuggestionKind,
  SuggestionResponse,
  SwapDaysContent,
} from '@/types/suggestionTypes'
import { renumberStops } from './draftReducer'

/*
 * The board a person sees while Suggesting is the real itinerary with their own suggestions laid on top.
 *   deriveBoard: itinerary + my suggestions  -> the board (on load, and after Send or Discard all)
 *   diffBoard:   itinerary + the edited board -> the suggestions that board stands for
 *   planSync:    those suggestions + what is saved -> the calls that make the server match
 * The board uses the same shape as a Draft (removed things stay as ghosts that can be restored), so the page's
 * existing editing code works on it unchanged.
 */

/** A suggestion as the board describes it, before it is saved. */
export interface PlannedSuggestion {
  /** Names the thing it is about, so the same edit finds the same saved suggestion */
  key: string
  kind: SuggestionKind
  targetId: string | null
  content: SuggestionContent
}

/** Ids of things that exist only as suggestions start with this, then the suggestion's id. */
const SUGGESTED_PREFIX = 'sg:'

const isLive = (suggestion: SuggestionResponse) =>
  suggestion.status === 'UNSENT' || suggestion.status === 'PENDING'

/** My suggestions that are still open: unsent or sent and waiting. */
export const myLiveSuggestions = (all: SuggestionResponse[]) =>
  all.filter((suggestion) => suggestion.mine && isLive(suggestion))

const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value))

/** The server sends 09:00:00 where the edit form sends 09:00; they are the same time. */
const clockTime = (time: string | null | undefined) => (time ? time.slice(0, 5) : null)

const costOf = (cost: unknown): number | null => (cost == null || cost === '' ? null : Number(cost))

const stableJson = (value: unknown): string =>
  JSON.stringify(value, (_key, inner) =>
    inner && typeof inner === 'object' && !Array.isArray(inner)
      ? Object.fromEntries(Object.entries(inner).sort(([a], [b]) => a.localeCompare(b)))
      : inner,
  )

const sameContent = (a: unknown, b: unknown) => stableJson(a) === stableJson(b)

// ==================== Suggestions -> board ====================

const stopFromContent = (content: NewStopContent, id: string, visitOrder: number): TripStopResponse => ({
  id,
  googlePlaceId: content.googlePlaceId,
  visitOrder,
  arrivalTime: content.arrivalTime ?? null,
  departureTime: content.departureTime ?? null,
  stopType: content.stopType,
  estimatedCost: costOf(content.estimatedCost),
  userNotes: content.userNotes ?? null,
  locationName: content.placeName,
})

const isSuggestedId = (id: string) => id.startsWith(SUGGESTED_PREFIX)

/** Puts a stop in a day so that it is the position-th of the day's stops that already exist (1-based). */
const insertAmongExisting = (day: ItineraryDayResponse, stop: TripStopResponse, position?: number) => {
  const existing = day.stops.filter((candidate) => !isSuggestedId(candidate.id))
  const before = position != null ? existing[position - 1] : undefined
  const at = before ? day.stops.indexOf(before) : day.stops.findIndex((candidate) => isSuggestedId(candidate.id))
  day.stops.splice(at === -1 ? day.stops.length : at, 0, stop)
}

/** The itinerary with my open suggestions applied, as a board that can be edited. */
export function deriveBoard(
  itinerary: ItineraryDetailResponse,
  mine: SuggestionResponse[],
): ItineraryDetailResponse {
  const board = clone(itinerary)
  const open = myLiveSuggestions(mine).sort((a, b) => a.createdAt.localeCompare(b.createdAt))
  const dayById = (id: string | null | undefined) => board.days.find((day) => day.id === id)

  for (const suggestion of open.filter((s) => s.kind === 'NEW_DAY')) {
    const content = suggestion.content as NewDayContent
    const id = `${SUGGESTED_PREFIX}${suggestion.id}`
    board.days.push({
      id,
      dayNumber: Math.max(0, ...board.days.map((day) => day.dayNumber)) + 1,
      scheduledDate: content.scheduledDate ?? null,
      stops: (content.stops ?? []).map((stop, index) => stopFromContent(stop, `${id}:${index}`, index + 1)),
      isDraftDeleted: false,
    })
  }

  for (const suggestion of open.filter((s) => s.kind === 'DAY_REMOVE')) {
    const day = dayById(suggestion.targetId)
    if (day) day.isDraftDeleted = true
  }

  for (const suggestion of open.filter((s) => s.kind === 'SWAP_DAYS')) {
    const first = dayById(suggestion.targetId)
    const second = dayById((suggestion.content as SwapDaysContent).otherDayId)
    if (first && second) [first.dayNumber, second.dayNumber] = [second.dayNumber, first.dayNumber]
  }
  board.days.sort((a, b) => a.dayNumber - b.dayNumber)

  for (const suggestion of open.filter((s) => s.kind === 'STOP_CHANGE')) {
    const content = suggestion.content as StopChangeContent
    const holder = board.days.find((day) => day.stops.some((stop) => stop.id === suggestion.targetId))
    const stop = holder?.stops.find((candidate) => candidate.id === suggestion.targetId)
    if (!holder || !stop) continue

    if (content.remove) {
      stop.isDraftDeleted = true
      continue
    }
    if (content.edit) {
      const { estimatedCost, ...rest } = content.edit
      Object.assign(stop, rest)
      if ('estimatedCost' in content.edit) stop.estimatedCost = costOf(estimatedCost)
    }
    const destination = content.move ? dayById(content.move.dayId) : undefined
    if (content.move && destination) {
      holder.stops.splice(holder.stops.indexOf(stop), 1)
      insertAmongExisting(destination, stop, content.move.position)
    }
  }

  for (const suggestion of open.filter((s) => s.kind === 'NEW_STOP')) {
    const day = dayById(suggestion.targetId)
    if (day) day.stops.push(stopFromContent(suggestion.content as NewStopContent, `${SUGGESTED_PREFIX}${suggestion.id}`, 0))
  }

  board.days.forEach(renumberStops)
  return board
}

// ==================== Board -> suggestions ====================

const newStopContent = (stop: TripStopResponse): NewStopContent => {
  const content: NewStopContent = { googlePlaceId: stop.googlePlaceId, stopType: stop.stopType }
  if (stop.arrivalTime) content.arrivalTime = stop.arrivalTime
  if (stop.departureTime) content.departureTime = stop.departureTime
  if (stop.estimatedCost != null) content.estimatedCost = Number(stop.estimatedCost)
  if (stop.userNotes) content.userNotes = stop.userNotes
  if (stop.locationName) content.placeName = stop.locationName
  return content
}

/** Only the fields that differ, each with its new value (null clears it). */
const changedFields = (before: TripStopResponse, after: TripStopResponse): StopEdit | null => {
  const edit: StopEdit = {}
  if (clockTime(before.arrivalTime) !== clockTime(after.arrivalTime)) edit.arrivalTime = after.arrivalTime || null
  if (clockTime(before.departureTime) !== clockTime(after.departureTime)) edit.departureTime = after.departureTime || null
  if (costOf(before.estimatedCost) !== costOf(after.estimatedCost)) edit.estimatedCost = costOf(after.estimatedCost)
  if ((before.userNotes ?? '') !== (after.userNotes ?? '')) edit.userNotes = after.userNotes || null
  if (before.stopType !== after.stopType) edit.stopType = after.stopType
  return Object.keys(edit).length > 0 ? edit : null
}

/** Pairs of days to swap so that the real days end up in the board's order. */
const daySwaps = (original: string[], wanted: string[]): [string, string][] => {
  const current = [...original]
  const swaps: [string, string][] = []
  for (let i = 0; i < wanted.length; i++) {
    if (current[i] === wanted[i]) continue
    const j = current.indexOf(wanted[i])
    swaps.push([current[i], current[j]])
    ;[current[i], current[j]] = [current[j], current[i]]
  }
  return swaps
}

/** The suggestions that the edited board stands for, compared with the real itinerary. */
export function diffBoard(
  itinerary: ItineraryDetailResponse,
  board: ItineraryDetailResponse,
): PlannedSuggestion[] {
  const planned: PlannedSuggestion[] = []
  const originalStops = new Map<string, { stop: TripStopResponse; dayId: string }>()
  for (const day of itinerary.days) for (const stop of day.stops) originalStops.set(stop.id, { stop, dayId: day.id })
  const realDayIds = new Set(itinerary.days.map((day) => day.id))
  const boardDayOfStop = new Map<string, ItineraryDayResponse>()
  for (const day of board.days) for (const stop of day.stops) boardDayOfStop.set(stop.id, day)

  // A day is being removed when it is marked as removed or has been taken off the board altogether
  const dayIsGone = (dayId: string) => {
    const day = board.days.find((candidate) => candidate.id === dayId)
    return !day || !!day.isDraftDeleted
  }
  for (const day of itinerary.days) {
    if (dayIsGone(day.id)) {
      const content: DayRemoveContent = { remove: true }
      planned.push({ key: `dayrm:${day.id}`, kind: 'DAY_REMOVE', targetId: day.id, content })
    }
  }

  for (const day of board.days) {
    if (realDayIds.has(day.id) || day.isDraftDeleted) continue
    const content: NewDayContent = {
      scheduledDate: day.scheduledDate ?? null,
      stops: day.stops.filter((stop) => !stop.isDraftDeleted).map(newStopContent),
    }
    planned.push({ key: `newday:${day.id}`, kind: 'NEW_DAY', targetId: null, content })
  }

  const boardDayIds = new Set(board.days.map((day) => day.id))
  const originalOrder = [...itinerary.days]
    .filter((day) => boardDayIds.has(day.id))
    .sort((a, b) => a.dayNumber - b.dayNumber)
    .map((day) => day.id)
  const wantedOrder = board.days
    .filter((day) => realDayIds.has(day.id))
    .sort((a, b) => a.dayNumber - b.dayNumber)
    .map((day) => day.id)
  for (const [first, second] of daySwaps(originalOrder, wantedOrder)) {
    const content: SwapDaysContent = { otherDayId: second }
    planned.push({ key: `swap:${[first, second].sort().join(':')}`, kind: 'SWAP_DAYS', targetId: first, content })
  }

  for (const [stopId, { stop, dayId }] of originalStops) {
    const removal: PlannedSuggestion = {
      key: `stop:${stopId}`,
      kind: 'STOP_CHANGE',
      targetId: stopId,
      content: { remove: true } as StopChangeContent,
    }
    const day = boardDayOfStop.get(stopId)
    const edited = day?.stops.find((candidate) => candidate.id === stopId)
    if (!day || !edited) {
      // Taken off the board; if its whole day is being removed, that suggestion already covers it
      if (!dayIsGone(dayId)) planned.push(removal)
      continue
    }
    if (day.isDraftDeleted) {
      if (day.id !== dayId) planned.push(removal) // dropped into a day that is being removed
      continue
    }
    if (edited.isDraftDeleted || !realDayIds.has(day.id)) {
      planned.push(removal) // removed, or moved into a suggested day, where it is listed as a new stop
      continue
    }

    const content: StopChangeContent = {}
    const edit = changedFields(stop, edited)
    if (edit) content.edit = edit

    const realIdsHere = day.stops.filter((candidate) => originalStops.has(candidate.id)).map((candidate) => candidate.id)
    const inOriginalDay = itinerary.days.find((d) => d.id === dayId)!.stops.map((candidate) => candidate.id)
    const orderNow = realIdsHere.filter((id) => inOriginalDay.includes(id))
    const orderBefore = inOriginalDay.filter((id) => realIdsHere.includes(id))
    if (day.id !== dayId || orderNow.indexOf(stopId) !== orderBefore.indexOf(stopId)) {
      content.move = { dayId: day.id, position: realIdsHere.indexOf(stopId) + 1 }
    }
    if (content.edit || content.move) {
      planned.push({ key: `stop:${stopId}`, kind: 'STOP_CHANGE', targetId: stopId, content })
    }
  }

  for (const day of board.days) {
    if (!realDayIds.has(day.id) || day.isDraftDeleted) continue
    for (const stop of day.stops) {
      if (originalStops.has(stop.id) || stop.isDraftDeleted) continue
      planned.push({ key: `newstop:${stop.id}`, kind: 'NEW_STOP', targetId: day.id, content: newStopContent(stop) })
    }
  }
  return planned
}

// ==================== What to save ====================

export interface SyncPlan {
  /** Create or update; `id` is set when a saved suggestion already stands for it */
  upserts: (PlannedSuggestion & { id?: string })[]
  /** Saved suggestions the board no longer stands for */
  deletes: SuggestionResponse[]
}

/** The saved suggestion of mine that a planned one corresponds to, if any. */
function findSaved(
  item: PlannedSuggestion,
  mine: SuggestionResponse[],
  created: Record<string, string>,
): SuggestionResponse | undefined {
  if (item.kind === 'NEW_STOP' || item.kind === 'NEW_DAY') {
    // A thing made in this session is found by the id the server gave it; one loaded from the server carries it
    const boardId = item.key.slice(item.key.indexOf(':') + 1)
    const id = isSuggestedId(boardId) ? boardId.split(':')[1] : created[item.key]
    return mine.find((saved) => saved.id === id && saved.kind === item.kind)
  }
  if (item.kind === 'SWAP_DAYS') {
    const other = (item.content as SwapDaysContent).otherDayId
    return mine.find((saved) => {
      if (saved.kind !== 'SWAP_DAYS') return false
      const savedOther = (saved.content as SwapDaysContent).otherDayId
      return (
        (saved.targetId === item.targetId && savedOther === other) ||
        (saved.targetId === other && savedOther === item.targetId)
      )
    })
  }
  return mine.find((saved) => saved.kind === item.kind && saved.targetId === item.targetId)
}

/**
 * What to save so that the server's suggestions match the board.
 *
 * @param created planned key to the id the server gave it, for new stops and days made since the page loaded
 */
export function planSync(
  planned: PlannedSuggestion[],
  saved: SuggestionResponse[],
  created: Record<string, string> = {},
): SyncPlan {
  const mine = myLiveSuggestions(saved)
  const kept = new Set<string>()
  const upserts: SyncPlan['upserts'] = []
  for (const item of planned) {
    const existing = findSaved(item, mine, created)
    if (existing) kept.add(existing.id)
    // A swap is the same swap whichever day is named first, so a saved one never needs rewriting
    const unchanged = existing && (item.kind === 'SWAP_DAYS' || sameContent(existing.content, item.content))
    if (!unchanged) upserts.push({ ...item, id: existing?.id })
  }
  return { upserts, deletes: mine.filter((suggestion) => !kept.has(suggestion.id)) }
}

/** How many of the planned suggestions the others cannot see yet (new, changed since sent, or never sent). */
export function countUnsent(
  planned: PlannedSuggestion[],
  saved: SuggestionResponse[],
  created: Record<string, string> = {},
): number {
  const mine = myLiveSuggestions(saved)
  return planned.filter((item) => {
    const existing = findSaved(item, mine, created)
    return !(
      existing &&
      existing.status === 'PENDING' &&
      !existing.hasUnsentChanges &&
      sameContent(existing.content, item.content)
    )
  }).length
}

// ==================== What the board marks ====================

export interface BoardMarks {
  /** Real stops with an edit or a move */
  changedStops: Set<string>
  /** Real stops suggested for removal */
  removedStops: Set<string>
  /** Board ids of stops that exist only as a suggestion */
  newStops: Set<string>
  /** Board ids of days that exist only as a suggestion */
  newDays: Set<string>
  /** Real days suggested for removal or for a swap */
  changedDays: Set<string>
}

export function boardMarks(planned: PlannedSuggestion[]): BoardMarks {
  const marks: BoardMarks = {
    changedStops: new Set(),
    removedStops: new Set(),
    newStops: new Set(),
    newDays: new Set(),
    changedDays: new Set(),
  }
  for (const item of planned) {
    const boardId = item.key.slice(item.key.indexOf(':') + 1)
    if (item.kind === 'NEW_STOP') marks.newStops.add(boardId)
    else if (item.kind === 'NEW_DAY') marks.newDays.add(boardId)
    else if (item.kind === 'DAY_REMOVE') marks.changedDays.add(item.targetId!)
    else if (item.kind === 'SWAP_DAYS') {
      marks.changedDays.add(item.targetId!)
      marks.changedDays.add((item.content as SwapDaysContent).otherDayId)
    } else if ((item.content as StopChangeContent).remove) marks.removedStops.add(item.targetId!)
    else marks.changedStops.add(item.targetId!)
  }
  return marks
}
