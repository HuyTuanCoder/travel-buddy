// ==================== Enums (type — unions can't be interfaces) ====================

export type ItineraryStatus = 'DRAFT' | 'UPCOMING' | 'ONGOING' | 'COMPLETED' | 'CANCELLED'
export type MemberRole = 'OWNER' | 'EDITOR' | 'VIEWER'
export type StopType = 'ATTRACTION' | 'LODGING' | 'RESTAURANT' | 'TRANSIT'
/** OPEN: editors change the trip directly. REVIEW: only the owner does; editors suggest. */
export type CollaborationMode = 'OPEN' | 'REVIEW'

// ==================== Itinerary CRUD ====================

/** Where and when. Dates are calendar days (yyyy-mm-dd) in the trip's timezone, both given or neither. */
export interface TripDestinationAndDates {
  destinationName?: string | null
  destinationPlaceId?: string | null
  startDate?: string | null
  endDate?: string | null
}

export interface CreateItineraryRequest extends TripDestinationAndDates {
  title: string
  timezone: string
}

export interface UpdateItineraryRequest extends TripDestinationAndDates {
  title?: string
  timezone?: string
  status?: ItineraryStatus
  /** Needed when shortening the trip removes days that still have stops (the server answers 409 otherwise) */
  confirmRemoveDays?: boolean
  /** Owner only */
  collaborationMode?: CollaborationMode
}

export interface ItineraryResponse extends TripDestinationAndDates {
  id: string
  ownerId: string
  title: string
  status: ItineraryStatus
  timezone: string
  collaborationMode: CollaborationMode
  createdAt: string
  updatedAt: string
}

export interface ItinerarySummaryResponse extends TripDestinationAndDates {
  id: string
  title: string
  status: ItineraryStatus
  timezone: string
  collaborationMode: CollaborationMode
  role: MemberRole
  /** True when the signed-in user has hidden this trip from their own list */
  archived: boolean
  createdAt: string
}

// --- Nested types used in the detail view ---

export interface TripStopResponse {
  id: string
  googlePlaceId: string
  visitOrder: number
  arrivalTime: string | null
  departureTime: string | null
  stopType: StopType
  estimatedCost: number | null
  userNotes: string | null
  isDraftDeleted?: boolean
  // Fields populated by the Location Service
  locationName?: string
  address?: string
  latitude?: number
  longitude?: number
  imageUrl?: string
}

export interface ItineraryDayResponse {
  id: string
  dayNumber: number
  scheduledDate: string | null
  stops: TripStopResponse[]
  isDraftDeleted?: boolean
}

export interface ItineraryMemberResponse {
  userId: string
  role: MemberRole
  joinedAt: string
  /** From user-service; null when it could not be reached or the person has no profile yet */
  displayName?: string | null
  email?: string | null
}

export interface ItineraryDetailResponse extends TripDestinationAndDates {
  id: string
  ownerId: string
  title: string
  status: ItineraryStatus
  timezone: string
  collaborationMode: CollaborationMode
  /** The signed-in user's own role on this trip */
  role: MemberRole
  /** True when the signed-in user has hidden this trip from their own list */
  archived: boolean
  createdAt: string
  updatedAt: string
  members: ItineraryMemberResponse[]
  days: ItineraryDayResponse[]
}

// ==================== Group & Invitations ====================

/** Exactly one of inviteeEmail and inviteeUserId is sent */
export interface InviteRequest {
  inviteeEmail?: string
  inviteeUserId?: string
  role: MemberRole
}

export interface InvitationActionRequest {
  action: 'ACCEPTED' | 'DECLINED'
}

export interface InvitationResponse {
  id: string
  itineraryId: string
  userId: string
  role: MemberRole
  invitedAt: string
  displayName?: string | null
  email?: string | null
}

/** One row of the signed-in person's invitation inbox */
export interface PendingInvitationResponse {
  id: string
  itineraryId: string
  itineraryTitle: string
  role: MemberRole
  invitedAt: string
  inviterId: string
  inviterName?: string | null
}

export interface MemberListResponse {
  members: ItineraryMemberResponse[]
  pendingInvitations: InvitationResponse[]
}

// ==================== Day Management ====================

export interface AddDayRequest {
  scheduledDate?: string | null
}

// ==================== Stop Management ====================

export interface AddStopRequest {
  googlePlaceId: string
  stopType: StopType
  arrivalTime?: string | null
  departureTime?: string | null
  estimatedCost?: number | null
  userNotes?: string | null
}

export interface UpdateStopRequest {
  googlePlaceId?: string
  stopType?: StopType
  arrivalTime?: string | null
  departureTime?: string | null
  estimatedCost?: number | null
  userNotes?: string | null
}

export interface ReorderStopsRequest {
  stopIds: string[]
}

// ==================== Draft Save ====================

/** One stop of a saved Draft. A stop added in the Draft carries a temporary id the server replaces. */
export interface BatchUpdateStopRequest {
  id: string
  visitOrder: number
  googlePlaceId: string
  locationName?: string
  address?: string
  stopType: StopType
  userNotes: string | null
  arrivalTime: string | null
  departureTime: string | null
  estimatedCost: number | null
}

export interface BatchUpdateDayRequest {
  id: string
  dayNumber: number
  scheduledDate: string | null
  stops: BatchUpdateStopRequest[]
}

/** The whole Draft, sent in one request when the person applies it to the trip */
export interface BatchUpdateItineraryRequest {
  days: BatchUpdateDayRequest[]
}

/** Stops changed in a Draft, by id, and who changed them, so the board can mark them */
export type ModifiedStops = Record<string, { isAiModified?: boolean; isUserModified?: boolean }>
