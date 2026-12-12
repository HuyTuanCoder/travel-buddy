import type { CollaborationMode, StopType } from './itineraryTypes'

// Mirrors the Java enums in model/. A test compares these lists with the Java source.
export const COLLABORATION_MODES: CollaborationMode[] = ['OPEN', 'REVIEW']
export const SUGGESTION_KINDS = ['STOP_CHANGE', 'NEW_STOP', 'DAY_REMOVE', 'NEW_DAY', 'SWAP_DAYS'] as const
export const SUGGESTION_STATUSES = ['UNSENT', 'PENDING', 'ACCEPTED', 'REJECTED', 'OUTDATED'] as const

export type SuggestionKind = (typeof SUGGESTION_KINDS)[number]
export type SuggestionStatus = (typeof SUGGESTION_STATUSES)[number]

// ==================== Content, by kind ====================

/** The stop fields a suggestion can change. A key set to null means "clear it"; a missing key means "leave it". */
export interface StopEdit {
  arrivalTime?: string | null
  departureTime?: string | null
  estimatedCost?: string | number | null
  userNotes?: string | null
  stopType?: StopType
}

/** A stop that does not exist yet (a new stop, a replacement, or a stop inside a new day). */
export interface NewStopContent extends StopEdit {
  googlePlaceId: string
  stopType: StopType
  /** Display only: the name the author saw. The server ignores it. */
  placeName?: string
}

/** STOP_CHANGE: all of one person's changes to one existing stop. */
export interface StopChangeContent {
  edit?: StopEdit
  move?: { dayId: string; position?: number }
  remove?: boolean
  /** Only with remove: the new stop that takes the old one's place. */
  replaceWith?: NewStopContent
}

/** NEW_DAY */
export interface NewDayContent {
  scheduledDate?: string | null
  stops?: NewStopContent[]
}

/** DAY_REMOVE */
export interface DayRemoveContent {
  remove: true
}

/** SWAP_DAYS */
export interface SwapDaysContent {
  otherDayId: string
}

export type SuggestionContent =
  | StopChangeContent
  | NewStopContent
  | NewDayContent
  | DayRemoveContent
  | SwapDaysContent

// ==================== Requests and responses ====================

export interface UpsertSuggestionRequest {
  /** Pass to update a specific suggestion. Required to update a NEW_STOP or NEW_DAY. */
  id?: string
  kind: SuggestionKind
  /** STOP_CHANGE: the stop. NEW_STOP: the day. DAY_REMOVE and SWAP_DAYS: the day. NEW_DAY: none. */
  targetId?: string | null
  content: SuggestionContent
}

export interface SuggestionResponse {
  id: string
  itineraryId: string
  authorId: string
  /** From user-service; null when it could not be reached */
  authorName?: string | null
  /** True when the signed-in user wrote it */
  mine: boolean
  kind: SuggestionKind
  targetId: string | null
  status: SuggestionStatus
  /** The author's current version; for everyone else, the sent version */
  content: SuggestionContent
  /** Author only: the version others see, or null if never sent */
  sentContent?: SuggestionContent | null
  /** Author only: edited since it was last sent */
  hasUnsentChanges: boolean
  createdAt: string
  updatedAt: string
  sentAt: string | null
  resolvedAt: string | null
  resolvedBy: string | null
}
