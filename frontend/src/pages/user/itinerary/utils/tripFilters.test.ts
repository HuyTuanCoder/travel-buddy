import { describe, expect, it } from 'vitest'
import type { ItinerarySummaryResponse } from '@/types/itineraryTypes'
import { countByTab, destinationChips, filterTrips, MAX_DESTINATION_CHIPS } from './tripFilters'

const trip = (id: string, title: string, destinationName?: string, archived = false) =>
  ({
    id,
    title,
    destinationName,
    archived,
    status: 'UPCOMING',
    timezone: 'UTC',
    role: 'OWNER',
    createdAt: '2026-01-01T00:00:00Z',
  }) as ItinerarySummaryResponse

const trips = [
  trip('1', 'Spring in Kyoto', 'Kyoto, Japan'),
  trip('2', 'Lisbon weekend', 'Lisbon, Portugal'),
  trip('3', 'Tokyo food crawl', 'Tokyo, Japan', true),
  trip('4', 'Someday', undefined),
]
const all = { query: '', destination: '' }

describe('filterTrips', () => {
  it('splits the list into the active and archived tabs', () => {
    expect(filterTrips(trips, { ...all, tab: 'active' }).map((t) => t.id)).toEqual(['1', '2', '4'])
    expect(filterTrips(trips, { ...all, tab: 'archived' }).map((t) => t.id)).toEqual(['3'])
  })

  it('searches the title and the destination, ignoring case and spaces', () => {
    expect(filterTrips(trips, { ...all, tab: 'active', query: '  KYOTO ' }).map((t) => t.id)).toEqual(['1'])
    expect(filterTrips(trips, { ...all, tab: 'active', query: 'portugal' }).map((t) => t.id)).toEqual(['2'])
    expect(filterTrips(trips, { ...all, tab: 'active', query: 'nothing' })).toEqual([])
  })

  it('does not leave the tab when searching', () => {
    expect(filterTrips(trips, { ...all, tab: 'active', query: 'tokyo' })).toEqual([])
    expect(filterTrips(trips, { ...all, tab: 'archived', query: 'tokyo' }).map((t) => t.id)).toEqual(['3'])
  })

  it('combines a destination chip with the search', () => {
    const japan = { tab: 'active' as const, destination: 'Kyoto, Japan' }
    expect(filterTrips(trips, { ...japan, query: '' }).map((t) => t.id)).toEqual(['1'])
    expect(filterTrips(trips, { ...japan, query: 'lisbon' })).toEqual([])
  })

  it('treats a trip with no archived field as active', () => {
    const legacy = { ...trips[0], archived: undefined } as unknown as ItinerarySummaryResponse
    expect(filterTrips([legacy], { ...all, tab: 'active' })).toHaveLength(1)
  })
})

describe('countByTab', () => {
  it('counts each tab', () => {
    expect(countByTab(trips)).toEqual({ active: 3, archived: 1 })
    expect(countByTab([])).toEqual({ active: 0, archived: 0 })
  })
})

describe('destinationChips', () => {
  it('lists distinct destinations of the tab, most trips first, then alphabetical', () => {
    const many = [trip('a', 'A', 'Rome'), trip('b', 'B', 'Oslo'), trip('c', 'C', 'Rome'), trip('d', 'D', 'Bern')]
    expect(destinationChips(many, 'active')).toEqual(['Rome', 'Bern', 'Oslo'])
  })

  it('skips trips without a destination and trips of the other tab', () => {
    expect(destinationChips(trips, 'active')).toEqual(['Kyoto, Japan', 'Lisbon, Portugal'])
    expect(destinationChips(trips, 'archived')).toEqual(['Tokyo, Japan'])
  })

  it('caps the number of chips', () => {
    const many = Array.from({ length: 12 }, (_, i) => trip(String(i), `T${i}`, `Place ${String(i).padStart(2, '0')}`))
    expect(destinationChips(many, 'active')).toHaveLength(MAX_DESTINATION_CHIPS)
  })
})
