import type { ItinerarySummaryResponse } from '@/types/itineraryTypes'

export type TripTab = 'active' | 'archived'

export interface TripFilter {
  tab: TripTab
  /** Matched against the title and the destination, ignoring case and surrounding spaces */
  query: string
  /** Exact destination name picked from a chip, or '' for all */
  destination: string
}

/** Most chips shown; a person with more distinct places can still search by name. */
export const MAX_DESTINATION_CHIPS = 8

const inTab = (trip: ItinerarySummaryResponse, tab: TripTab) => Boolean(trip.archived) === (tab === 'archived')

/** Trips of the chosen tab that match the search and the destination chip. The input order is kept. */
export function filterTrips(trips: ItinerarySummaryResponse[], filter: TripFilter): ItinerarySummaryResponse[] {
  const query = filter.query.trim().toLowerCase()
  return trips.filter((trip) => {
    if (!inTab(trip, filter.tab)) return false
    if (filter.destination && trip.destinationName !== filter.destination) return false
    if (!query) return true
    return (
      trip.title.toLowerCase().includes(query) ||
      (trip.destinationName ?? '').toLowerCase().includes(query)
    )
  })
}

/** How many trips each tab holds, for the tab labels. */
export function countByTab(trips: ItinerarySummaryResponse[]): Record<TripTab, number> {
  const archived = trips.filter((trip) => trip.archived).length
  return { active: trips.length - archived, archived }
}

/** Distinct destination names in a tab, the ones with most trips first, then alphabetical. */
export function destinationChips(trips: ItinerarySummaryResponse[], tab: TripTab): string[] {
  const counts = new Map<string, number>()
  for (const trip of trips) {
    if (!inTab(trip, tab) || !trip.destinationName) continue
    counts.set(trip.destinationName, (counts.get(trip.destinationName) ?? 0) + 1)
  }
  return [...counts.entries()]
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .slice(0, MAX_DESTINATION_CHIPS)
    .map(([name]) => name)
}
