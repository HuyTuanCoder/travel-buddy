import type { ItineraryDetailResponse, TripStopResponse } from '@/types/itineraryTypes'

/**
 * Builds an iCalendar (.ics) file for a trip: the standard calendar format (RFC 5545) that Google
 * Calendar, Apple Calendar and Outlook all import.
 *
 * - The trip itself becomes one all-day event spanning its dates; its description lists every day's stops.
 * - Each stop with an arrival time on a dated day becomes its own timed event.
 * - Times are written in UTC, converted from the trip's timezone, so a 10:00 museum visit in Tokyo
 *   shows at the right moment whatever timezone the calendar app is in.
 * - Event ids are stable (trip id, stop id), so importing the file again updates events instead of
 *   duplicating them in apps that honour ids.
 */

const PRODUCT_ID = '-//Travel Buddy//Trip export//EN'
const UID_DOMAIN = 'travel-buddy'
/** Used when a stop has an arrival time but no (later) departure time */
const DEFAULT_STOP_MINUTES = 60
/** The format allows 75 bytes per line; longer lines continue on the next line after a space */
const MAX_LINE_BYTES = 75

/** True when the trip has dates, which every event in the file is anchored to. */
export const canExportCalendar = (trip: Pick<ItineraryDetailResponse, 'startDate' | 'endDate'>) =>
  Boolean(trip.startDate && trip.endDate)

export function buildTripCalendar(trip: ItineraryDetailResponse, now: Date = new Date()): string {
  if (!trip.startDate || !trip.endDate) {
    throw new Error('A trip needs dates before it can be exported to a calendar.')
  }
  const stamp = formatUtc(now)
  const days = trip.days.filter((day) => !day.isDraftDeleted).sort((a, b) => a.dayNumber - b.dayNumber)

  const lines = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    `PRODID:${PRODUCT_ID}`,
    'CALSCALE:GREGORIAN',
    'METHOD:PUBLISH',
    `X-WR-CALNAME:${escapeText(trip.title)}`,
    'BEGIN:VEVENT',
    `UID:trip-${trip.id}@${UID_DOMAIN}`,
    `DTSTAMP:${stamp}`,
    `DTSTART;VALUE=DATE:${compactDate(trip.startDate)}`,
    // An all-day event ends on the morning after its last day
    `DTEND;VALUE=DATE:${compactDate(addDays(trip.endDate, 1))}`,
    `SUMMARY:${escapeText(trip.title)}`,
    ...(trip.destinationName ? [`LOCATION:${escapeText(trip.destinationName)}`] : []),
    `DESCRIPTION:${escapeText(dayByDaySummary(days))}`,
    'TRANSP:TRANSPARENT', // the trip spans whole days; it should not mark the person busy all day
    'END:VEVENT',
  ]

  for (const day of days) {
    if (!day.scheduledDate) continue
    for (const stop of visibleStops(day.stops)) {
      if (!stop.arrivalTime) continue
      lines.push(...stopEvent(stop, day.scheduledDate, trip.timezone, stamp))
    }
  }

  lines.push('END:VCALENDAR')
  // The format requires CRLF line endings, including after the last line
  return lines.map(foldLine).join('\r\n') + '\r\n'
}

/** A file name from the trip title: "Spring in Kyoto!" becomes spring-in-kyoto.ics */
export function calendarFileName(title: string): string {
  const slug = title
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '') // drop accents left over from normalising: é becomes e
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
  return `${slug || 'trip'}.ics`
}

/** Saves the file through the browser's normal download. */
export function downloadTripCalendar(trip: ItineraryDetailResponse): void {
  const blob = new Blob([buildTripCalendar(trip)], { type: 'text/calendar;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = calendarFileName(trip.title)
  link.click()
  URL.revokeObjectURL(url)
}

// ==================== Events ====================

function stopEvent(stop: TripStopResponse, date: string, timezone: string, stamp: string): string[] {
  const start = zonedToUtc(date, stop.arrivalTime!, timezone)
  const departure = stop.departureTime ? zonedToUtc(date, stop.departureTime, timezone) : null
  const end = departure && departure > start ? departure : new Date(start.getTime() + DEFAULT_STOP_MINUTES * 60_000)
  const location = [stop.locationName, stop.address].filter(Boolean).join(', ')

  return [
    'BEGIN:VEVENT',
    `UID:stop-${stop.id}@${UID_DOMAIN}`,
    `DTSTAMP:${stamp}`,
    `DTSTART:${formatUtc(start)}`,
    `DTEND:${formatUtc(end)}`,
    `SUMMARY:${escapeText(stopName(stop))}`,
    ...(location ? [`LOCATION:${escapeText(location)}`] : []),
    ...(stop.latitude != null && stop.longitude != null ? [`GEO:${stop.latitude};${stop.longitude}`] : []),
    ...(stop.userNotes ? [`DESCRIPTION:${escapeText(stop.userNotes)}`] : []),
    'END:VEVENT',
  ]
}

function dayByDaySummary(days: ItineraryDetailResponse['days']): string {
  return days
    .map((day) => {
      const names = visibleStops(day.stops).map(stopName)
      return `Day ${day.dayNumber}: ${names.length > 0 ? names.join(', ') : 'nothing planned yet'}`
    })
    .join('\n')
}

const visibleStops = (stops: TripStopResponse[]) =>
  stops.filter((stop) => !stop.isDraftDeleted).sort((a, b) => a.visitOrder - b.visitOrder)

const stopName = (stop: TripStopResponse) => stop.locationName || 'Unnamed stop'

// ==================== Dates and times ====================

/**
 * The UTC moment when a wall clock in `timezone` shows `date` `time`.
 * Guesses by reading the wall time as UTC, measures how far the zone is from UTC at that moment,
 * and corrects; the second pass settles the guess when a daylight-saving change falls in between.
 * An unknown timezone name falls back to the browser's own timezone.
 */
export function zonedToUtc(date: string, time: string, timezone: string): Date {
  const [year, month, day] = date.split('-').map(Number)
  const [hour, minute, second = 0] = time.split(':').map(Number)
  const wallAsUtc = Date.UTC(year, month - 1, day, hour, minute, second)

  let offset: (utcMs: number) => number
  try {
    offset = zoneOffsetReader(timezone)
  } catch {
    return new Date(year, month - 1, day, hour, minute, second)
  }
  const firstGuess = wallAsUtc - offset(wallAsUtc)
  return new Date(wallAsUtc - offset(firstGuess))
}

/** A function giving how many ms the zone's wall clock is ahead of UTC at a moment. Throws for unknown zones. */
function zoneOffsetReader(timezone: string): (utcMs: number) => number {
  const format = new Intl.DateTimeFormat('en-US', {
    timeZone: timezone,
    hourCycle: 'h23',
    year: 'numeric', month: 'numeric', day: 'numeric',
    hour: 'numeric', minute: 'numeric', second: 'numeric',
  })
  return (utcMs) => {
    const parts = Object.fromEntries(format.formatToParts(new Date(utcMs)).map((part) => [part.type, part.value]))
    const wall = Date.UTC(+parts.year, +parts.month - 1, +parts.day, +parts.hour, +parts.minute, +parts.second)
    return wall - Math.floor(utcMs / 1000) * 1000
  }
}

const pad = (value: number) => String(value).padStart(2, '0')

/** 2026-05-12T01:00:00Z becomes 20260512T010000Z */
const formatUtc = (moment: Date) =>
  `${moment.getUTCFullYear()}${pad(moment.getUTCMonth() + 1)}${pad(moment.getUTCDate())}` +
  `T${pad(moment.getUTCHours())}${pad(moment.getUTCMinutes())}${pad(moment.getUTCSeconds())}Z`

const compactDate = (isoDate: string) => isoDate.replaceAll('-', '')

function addDays(isoDate: string, count: number): string {
  const [year, month, day] = isoDate.split('-').map(Number)
  const next = new Date(Date.UTC(year, month - 1, day + count))
  return `${next.getUTCFullYear()}-${pad(next.getUTCMonth() + 1)}-${pad(next.getUTCDate())}`
}

// ==================== Text encoding ====================

/** Backslash, semicolon and comma are separators in the format, so they are escaped; newlines become \n. */
const escapeText = (text: string) =>
  text.replace(/\\/g, '\\\\').replace(/;/g, '\\;').replace(/,/g, '\\,').replace(/\r?\n/g, '\\n')

/** Splits a line longer than 75 bytes, never inside a character, continuing each part after a space. */
function foldLine(line: string): string {
  const encoder = new TextEncoder()
  const parts: string[] = []
  let current = ''
  let currentBytes = 0
  for (const char of line) {
    const size = encoder.encode(char).length
    // Continuation lines start with a space, which counts toward their 75 bytes
    const limit = parts.length === 0 ? MAX_LINE_BYTES : MAX_LINE_BYTES - 1
    if (currentBytes + size > limit) {
      parts.push(current)
      current = ''
      currentBytes = 0
    }
    current += char
    currentBytes += size
  }
  parts.push(current)
  return parts.join('\r\n ')
}
