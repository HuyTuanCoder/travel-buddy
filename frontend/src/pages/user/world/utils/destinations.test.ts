import { describe, expect, it } from 'vitest'
import type { Destination } from '@/types/destinationTypes'
import type { ItineraryStatus } from '@/types/itineraryTypes'
import { filterAndSort, hasPin, isBeen, markerSize, summarize } from './destinations'

const dest = (name: string, country: string | null, trips: [ItineraryStatus, string | null][], pinned = true): Destination => ({
  placeId: `p-${name}`,
  name,
  country,
  latitude: pinned ? 1 : null,
  longitude: pinned ? 2 : null,
  trips: trips.map(([status, startDate], i) => ({ id: `${name}-${i}`, title: `${name} ${i}`, status, startDate, endDate: startDate })),
})

const kyoto = dest('Kyoto', 'Japan', [['COMPLETED', '2024-04-01'], ['UPCOMING', '2026-04-01']])
const tokyo = dest('Tokyo', 'Japan', [['COMPLETED', '2023-10-01']])
const lisbon = dest('Lisbon', 'Portugal', [['UPCOMING', '2027-06-01']])
const oslo = dest('Oslo', null, [['DRAFT', null]], false)
const all = [kyoto, tokyo, lisbon, oslo]
const base = { query: '', show: 'all' as const, sort: 'name' as const }
const names = (list: Destination[]) => list.map((d) => d.name)

describe('isBeen', () => {
  it('is true once a trip there is ongoing or completed', () => {
    expect(isBeen(kyoto)).toBe(true)
    expect(isBeen(dest('Now', 'X', [['ONGOING', '2026-12-01']]))).toBe(true)
    expect(isBeen(lisbon)).toBe(false)
    expect(isBeen(oslo)).toBe(false)
  })
})

describe('summarize', () => {
  it('counts places, distinct countries, trips and places been to', () => {
    expect(summarize(all)).toEqual({ places: 4, countries: 2, trips: 5, been: 2 })
    expect(summarize([])).toEqual({ places: 0, countries: 0, trips: 0, been: 0 })
  })
})

describe('filterAndSort', () => {
  it('filters to places been to or only planned', () => {
    expect(names(filterAndSort(all, { ...base, show: 'been' }))).toEqual(['Kyoto', 'Tokyo'])
    expect(names(filterAndSort(all, { ...base, show: 'planned' }))).toEqual(['Lisbon', 'Oslo'])
  })

  it('searches the name and the country, ignoring case', () => {
    expect(names(filterAndSort(all, { ...base, query: ' JAPAN ' }))).toEqual(['Kyoto', 'Tokyo'])
    expect(names(filterAndSort(all, { ...base, query: 'lis' }))).toEqual(['Lisbon'])
    expect(filterAndSort(all, { ...base, query: 'zzz' })).toEqual([])
  })

  it('sorts by number of trips, ties by name', () => {
    expect(names(filterAndSort(all, { ...base, sort: 'trips' }))).toEqual(['Kyoto', 'Lisbon', 'Oslo', 'Tokyo'])
  })

  it('sorts by most recent trip, undated places last', () => {
    expect(names(filterAndSort(all, { ...base, sort: 'recent' }))).toEqual(['Lisbon', 'Kyoto', 'Tokyo', 'Oslo'])
  })

  it('sorts by country, places without one last', () => {
    expect(names(filterAndSort(all, { ...base, sort: 'country' }))).toEqual(['Kyoto', 'Tokyo', 'Lisbon', 'Oslo'])
  })

  it('does not change the list it was given', () => {
    const before = names(all)
    filterAndSort(all, { ...base, sort: 'trips' })
    expect(names(all)).toEqual(before)
  })
})

describe('hasPin and markerSize', () => {
  it('knows which places can be put on the map', () => {
    expect(hasPin(kyoto)).toBe(true)
    expect(hasPin(oslo)).toBe(false)
  })

  it('grows the pin with the trips, within limits', () => {
    expect(markerSize(1)).toBe(26)
    expect(markerSize(3)).toBe(32)
    expect(markerSize(50)).toBe(44)
    expect(markerSize(0)).toBe(26)
  })
})
