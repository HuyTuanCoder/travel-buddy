import type { Destination } from '@/types/destinationTypes'

export type Show = 'all' | 'been' | 'planned'
export type SortBy = 'trips' | 'recent' | 'name' | 'country'

export interface WorldFilter {
  query: string
  show: Show
  sort: SortBy
}

/** A place counts as been to once any trip there is under way or finished; otherwise it is only planned. */
export const isBeen = (d: Destination) => d.trips.some((t) => t.status === 'COMPLETED' || t.status === 'ONGOING')

/** The most recent start date among a place's dated trips (they are plain ISO dates, so text order is date order). */
const lastStart = (d: Destination) => d.trips.map((t) => t.startDate ?? '').reduce((a, b) => (a > b ? a : b), '')

export const hasPin = (d: Destination): d is Destination & { latitude: number; longitude: number } =>
  d.latitude !== null && d.longitude !== null

/** The headline numbers; countries are counted once however many places share one. */
export function summarize(destinations: Destination[]) {
  const countries = new Set(destinations.map((d) => d.country).filter((c): c is string => !!c))
  return {
    places: destinations.length,
    countries: countries.size,
    trips: destinations.reduce((sum, d) => sum + d.trips.length, 0),
    been: destinations.filter(isBeen).length,
  }
}

const byName = (a: Destination, b: Destination) => a.name.localeCompare(b.name)

const comparators: Record<SortBy, (a: Destination, b: Destination) => number> = {
  // Most trips first; ties fall back to the name so the order never jumps around
  trips: (a, b) => b.trips.length - a.trips.length || byName(a, b),
  // Most recent trip first; places with only undated trips last
  recent: (a, b) => {
    const [x, y] = [lastStart(a), lastStart(b)]
    if (x === y) return byName(a, b)
    if (!x) return 1
    if (!y) return -1
    return x < y ? 1 : -1
  },
  name: byName,
  // A to Z by country, places with no country last, then by name
  country: (a, b) => {
    if (a.country === b.country) return byName(a, b)
    if (!a.country) return 1
    if (!b.country) return -1
    return a.country.localeCompare(b.country)
  },
}

/** What the list shows: matching the search (name or country), the Been/Planned choice, in the chosen order. */
export function filterAndSort(destinations: Destination[], filter: WorldFilter): Destination[] {
  const query = filter.query.trim().toLowerCase()
  return destinations
    .filter((d) => {
      if (filter.show === 'been' && !isBeen(d)) return false
      if (filter.show === 'planned' && isBeen(d)) return false
      if (!query) return true
      return d.name.toLowerCase().includes(query) || (d.country ?? '').toLowerCase().includes(query)
    })
    .sort(comparators[filter.sort])
}

/** Pin diameter in pixels: grows with the number of trips, up to a limit. */
export const markerSize = (tripCount: number) => 26 + Math.min(Math.max(tripCount, 1) - 1, 6) * 3
