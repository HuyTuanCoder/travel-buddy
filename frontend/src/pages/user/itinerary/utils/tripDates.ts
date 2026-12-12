import type { ItineraryStatus } from '@/types/itineraryTypes'

/** The longest trip the server accepts (TripRange.MAX_DAYS in itinerary-service). */
export const MAX_TRIP_DAYS = 60

const MS_PER_DAY = 86_400_000

/** A yyyy-mm-dd date as a UTC midnight, so subtracting two of them never meets a daylight-saving jump. */
const toUtcDay = (isoDate: string) => {
  const [year, month, day] = isoDate.split('-').map(Number)
  return Date.UTC(year, month - 1, day)
}

/** Whole days from one calendar date to another; negative when `to` is earlier. */
export const daysBetween = (from: string, to: string) => Math.round((toUtcDay(to) - toUtcDay(from)) / MS_PER_DAY)

/** Both dates included: 12 to 16 November is five days. */
export const tripLength = (startDate: string, endDate: string) => daysBetween(startDate, endDate) + 1

/** Today's calendar date where the trip is, since a trip starts when the day starts there, not here. */
export function todayIn(timezone: string, now: Date = new Date()): string {
  try {
    // The en-CA locale prints yyyy-mm-dd
    return new Intl.DateTimeFormat('en-CA', { timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(now)
  } catch {
    // An unknown timezone name: fall back to the browser's own
    return new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit' }).format(now)
  }
}

/** "Why this range is not allowed", or null when it is fine. Mirrors the server, which has the final say. */
export function rangeProblem(startDate: string, endDate: string): string | null {
  if (!startDate && !endDate) return null
  if (!startDate || !endDate) return 'Pick both a start date and an end date.'
  if (endDate < startDate) return 'The end date cannot be before the start date.'
  if (tripLength(startDate, endDate) > MAX_TRIP_DAYS) return `A trip can be at most ${MAX_TRIP_DAYS} days long.`
  return null
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

/** "12–16 Nov 2026", "28 Nov – 2 Dec 2026", or with both years when the trip spans New Year. */
export function formatRange(startDate: string, endDate: string): string {
  const [startYear, startMonth, startDay] = startDate.split('-').map(Number)
  const [endYear, endMonth, endDay] = endDate.split('-').map(Number)
  if (startDate === endDate) return `${startDay} ${MONTHS[startMonth - 1]} ${startYear}`
  if (startYear !== endYear) {
    return `${startDay} ${MONTHS[startMonth - 1]} ${startYear} – ${endDay} ${MONTHS[endMonth - 1]} ${endYear}`
  }
  if (startMonth !== endMonth) {
    return `${startDay} ${MONTHS[startMonth - 1]} – ${endDay} ${MONTHS[endMonth - 1]} ${endYear}`
  }
  return `${startDay}–${endDay} ${MONTHS[endMonth - 1]} ${endYear}`
}

interface Dated {
  status: ItineraryStatus
  timezone: string
  startDate?: string | null
  endDate?: string | null
}

/**
 * The short chip on a trip card: how far away the trip is, or how far into it you are.
 * Nothing for a trip without dates, a finished or cancelled one, or one whose dates are over.
 */
export function countdownLabel(trip: Dated, now: Date = new Date()): string | null {
  if (!trip.startDate || !trip.endDate) return null
  if (trip.status === 'COMPLETED' || trip.status === 'CANCELLED') return null

  const today = todayIn(trip.timezone, now)
  const untilStart = daysBetween(today, trip.startDate)
  if (untilStart > 1) return `In ${untilStart} days`
  if (untilStart === 1) return 'Tomorrow'
  if (daysBetween(today, trip.endDate) < 0) return null
  return untilStart === 0 ? 'Starts today' : `Day ${-untilStart + 1} of ${tripLength(trip.startDate, trip.endDate)}`
}

/**
 * Sort order for the trip list: soonest start first, trips without dates last, newest first among those.
 * Returns a new array.
 */
export function sortByStartDate<T extends { startDate?: string | null; createdAt: string }>(trips: T[]): T[] {
  return [...trips].sort((a, b) => {
    if (a.startDate && b.startDate) return a.startDate.localeCompare(b.startDate)
    if (a.startDate) return -1
    if (b.startDate) return 1
    return b.createdAt.localeCompare(a.createdAt)
  })
}

/** How a change of dates ended. "needs-confirmation" means shortening would delete days that have stops. */
export type DatesSaveResult =
  | { kind: 'saved' }
  | { kind: 'needs-confirmation'; dayNumbers: number[] }
  | { kind: 'failed'; message: string }
