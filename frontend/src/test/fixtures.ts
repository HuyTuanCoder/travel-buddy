import type { ItineraryDetailResponse, MemberListResponse, TripStopResponse } from '@/types/itineraryTypes'

export const makeStop = (id: string, visitOrder: number, extra: Partial<TripStopResponse> = {}): TripStopResponse => ({
  id,
  googlePlaceId: `place-${id}`,
  visitOrder,
  arrivalTime: null,
  departureTime: null,
  stopType: 'ATTRACTION',
  estimatedCost: null,
  userNotes: null,
  locationName: `Name ${id}`,
  ...extra,
})

/** A trip with two stops on day 1 and an empty day 2. A new object on every call. */
export const makeTrip = (overrides: Partial<ItineraryDetailResponse> = {}): ItineraryDetailResponse => ({
  id: 'trip-1',
  ownerId: 'owner-1',
  title: 'Tokyo',
  status: 'DRAFT',
  timezone: 'Asia/Tokyo',
  collaborationMode: 'OPEN',
  role: 'OWNER',
  archived: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  members: [],
  days: [
    {
      id: 'day-1',
      dayNumber: 1,
      scheduledDate: '2026-12-20',
      stops: [
        makeStop('a', 1, { arrivalTime: '09:00', departureTime: '10:00', userNotes: 'Bring cash', estimatedCost: 20 }),
        makeStop('b', 2),
      ],
    },
    { id: 'day-2', dayNumber: 2, scheduledDate: null, stops: [] },
  ],
  ...overrides,
})

export const makeMembers = (): MemberListResponse => ({
  members: [
    { userId: 'owner-1', role: 'OWNER', joinedAt: '2026-01-01T00:00:00Z' },
    { userId: 'editor-1', role: 'EDITOR', joinedAt: '2026-01-01T00:00:00Z' },
  ],
  pendingInvitations: [
    { id: 'inv-1', itineraryId: 'trip-1', userId: 'pending-1', role: 'VIEWER', invitedAt: '2026-01-01T00:00:00Z' },
  ],
})
