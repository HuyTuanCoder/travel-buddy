import { describe, it, expect } from 'vitest'
import type { ItineraryDetailResponse, TripStopResponse } from '@/types/itineraryTypes'
import { buildTripCalendar, calendarFileName, canExportCalendar, zonedToUtc } from './calendarExport'

const NOW = new Date('2026-12-15T09:30:00Z')

const stop = (overrides: Partial<TripStopResponse>): TripStopResponse => ({
  id: 's1',
  googlePlaceId: 'place',
  visitOrder: 1,
  arrivalTime: null,
  departureTime: null,
  stopType: 'ATTRACTION',
  estimatedCost: null,
  userNotes: null,
  locationName: 'Fushimi Inari',
  ...overrides,
})

const trip = (overrides: Partial<ItineraryDetailResponse> = {}): ItineraryDetailResponse => ({
  id: 't1',
  ownerId: 'u1',
  title: 'Spring in Kyoto',
  status: 'UPCOMING',
  timezone: 'Asia/Tokyo',
  collaborationMode: 'OPEN',
  role: 'OWNER',
  archived: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  destinationName: 'Kyoto, Japan',
  startDate: '2027-04-01',
  endDate: '2027-04-03',
  members: [],
  days: [
    {
      id: 'd1',
      dayNumber: 1,
      scheduledDate: '2027-04-01',
      stops: [stop({ id: 's1', arrivalTime: '10:00:00', departureTime: '12:30:00' })],
    },
    { id: 'd2', dayNumber: 2, scheduledDate: '2027-04-02', stops: [] },
  ],
  ...overrides,
})

/** The file's lines with folded lines joined back together, as a calendar app reads them. */
const unfolded = (ics: string) => ics.replace(/\r\n /g, '').split('\r\n')

const events = (ics: string) => ics.split('BEGIN:VEVENT').slice(1)

describe('buildTripCalendar', () => {
  it('writes a calendar with one all-day event spanning the whole trip', () => {
    const ics = buildTripCalendar(trip(), NOW)
    const lines = unfolded(ics)

    expect(lines[0]).toBe('BEGIN:VCALENDAR')
    expect(lines).toContain('UID:trip-t1@travel-buddy')
    expect(lines).toContain('DTSTART;VALUE=DATE:20270401')
    // All-day events end the morning after the last day: 1 to 3 April ends on the 4th
    expect(lines).toContain('DTEND;VALUE=DATE:20270404')
    expect(lines).toContain('SUMMARY:Spring in Kyoto')
    expect(lines).toContain('LOCATION:Kyoto\\, Japan')
    expect(lines).toContain('DTSTAMP:20261215T093000Z')
    expect(lines.at(-2)).toBe('END:VCALENDAR')
  })

  it('uses CRLF line endings throughout', () => {
    const ics = buildTripCalendar(trip(), NOW)
    expect(ics.endsWith('\r\n')).toBe(true)
    expect(ics.replace(/\r\n/g, '')).not.toContain('\n')
  })

  it('lists each day and its stops in the trip description', () => {
    const lines = unfolded(buildTripCalendar(trip(), NOW))
    expect(lines).toContain('DESCRIPTION:Day 1: Fushimi Inari\\nDay 2: nothing planned yet')
  })

  it('turns a timed stop into an event at the right moment in UTC', () => {
    const lines = unfolded(buildTripCalendar(trip(), NOW))
    // 10:00 to 12:30 in Tokyo (UTC+9) is 01:00 to 03:30 UTC
    expect(lines).toContain('UID:stop-s1@travel-buddy')
    expect(lines).toContain('DTSTART:20270401T010000Z')
    expect(lines).toContain('DTEND:20270401T033000Z')
    expect(lines).toContain('SUMMARY:Fushimi Inari')
  })

  it('gives a stop one hour when it has no departure time, or one before its arrival', () => {
    for (const departureTime of [null, '09:00:00']) {
      const ics = buildTripCalendar(trip({
        days: [{ id: 'd1', dayNumber: 1, scheduledDate: '2027-04-01', stops: [stop({ arrivalTime: '10:00', departureTime })] }],
      }), NOW)
      expect(unfolded(ics)).toContain('DTEND:20270401T020000Z')
    }
  })

  it('leaves untimed stops, undated days and removed stops out of the timed events', () => {
    const ics = buildTripCalendar(trip({
      days: [
        { id: 'd1', dayNumber: 1, scheduledDate: '2027-04-01', stops: [
          stop({ id: 'untimed' }),
          stop({ id: 'removed', arrivalTime: '09:00', isDraftDeleted: true }),
        ] },
        { id: 'd2', dayNumber: 2, scheduledDate: null, stops: [stop({ id: 'undated', arrivalTime: '09:00' })] },
      ],
    }), NOW)

    expect(events(ics)).toHaveLength(1) // only the trip itself
    expect(ics).not.toContain('stop-')
  })

  it('carries a stop\'s address, coordinates and notes', () => {
    const lines = unfolded(buildTripCalendar(trip({
      days: [{ id: 'd1', dayNumber: 1, scheduledDate: '2027-04-01', stops: [stop({
        arrivalTime: '10:00', address: '68 Fukakusa', latitude: 34.9671, longitude: 135.7727, userNotes: 'Go early; it gets busy',
      })] }],
    }), NOW))

    expect(lines).toContain('LOCATION:Fushimi Inari\\, 68 Fukakusa')
    expect(lines).toContain('GEO:34.9671;135.7727')
    expect(lines).toContain('DESCRIPTION:Go early\\; it gets busy')
  })

  it('escapes separators and newlines in free text', () => {
    const lines = unfolded(buildTripCalendar(trip({ title: 'A, B; C\\D\nE' }), NOW))
    expect(lines).toContain('SUMMARY:A\\, B\\; C\\\\D\\nE')
  })

  it('keeps every line within 75 bytes without splitting a character', () => {
    const longTitle = '京都の春 '.repeat(30)
    const ics = buildTripCalendar(trip({ title: longTitle }), NOW)
    const encoder = new TextEncoder()

    for (const line of ics.split('\r\n')) {
      expect(encoder.encode(line).length).toBeLessThanOrEqual(75)
      expect(line).not.toContain('�')
    }
    expect(unfolded(ics)).toContain(`SUMMARY:${longTitle}`)
  })

  it('refuses a trip without dates', () => {
    expect(() => buildTripCalendar(trip({ startDate: null, endDate: null }), NOW)).toThrow(/needs dates/)
  })
})

describe('zonedToUtc', () => {
  it('follows daylight saving in the trip\'s timezone', () => {
    // New York is UTC-5 in winter and UTC-4 in summer
    expect(zonedToUtc('2027-01-15', '09:00', 'America/New_York').toISOString()).toBe('2027-01-15T14:00:00.000Z')
    expect(zonedToUtc('2027-07-15', '09:00', 'America/New_York').toISOString()).toBe('2027-07-15T13:00:00.000Z')
  })

  it('gets the morning after the clocks go forward right', () => {
    // Clocks jump from 02:00 to 03:00 on 14 March 2027 in New York; 09:00 that day is already UTC-4
    expect(zonedToUtc('2027-03-14', '09:00', 'America/New_York').toISOString()).toBe('2027-03-14T13:00:00.000Z')
  })

  it('reads seconds when the server sends them', () => {
    expect(zonedToUtc('2027-04-01', '10:00:30', 'UTC').toISOString()).toBe('2027-04-01T10:00:30.000Z')
  })

  it('falls back to the browser\'s timezone for an unknown zone name', () => {
    const local = new Date(2027, 3, 1, 10, 0, 0)
    expect(zonedToUtc('2027-04-01', '10:00', 'Not/AZone').getTime()).toBe(local.getTime())
  })
})

describe('calendarFileName', () => {
  it('makes a readable file name from the title', () => {
    expect(calendarFileName('Spring in Kyoto!')).toBe('spring-in-kyoto.ics')
    expect(calendarFileName('Café Crawl — Paris')).toBe('cafe-crawl-paris.ics')
  })

  it('falls back to trip.ics when nothing usable is left', () => {
    expect(calendarFileName('京都')).toBe('trip.ics')
  })
})

describe('canExportCalendar', () => {
  it('needs both dates', () => {
    expect(canExportCalendar({ startDate: '2027-04-01', endDate: '2027-04-03' })).toBe(true)
    expect(canExportCalendar({ startDate: null, endDate: null })).toBe(false)
  })
})
