import { describe, expect, it } from 'vitest'
import { countdownLabel, daysBetween, formatRange, rangeProblem, sortByStartDate, todayIn, tripLength } from './tripDates'

describe('counting days', () => {
  it('counts both ends of a trip', () => {
    expect(tripLength('2026-11-12', '2026-11-16')).toBe(5)
    expect(tripLength('2026-11-12', '2026-11-12')).toBe(1)
  })

  it('is not thrown off by a daylight-saving change or New Year', () => {
    expect(daysBetween('2026-03-07', '2026-03-09')).toBe(2)
    expect(daysBetween('2026-12-30', '2027-01-02')).toBe(3)
    expect(daysBetween('2026-05-02', '2026-05-01')).toBe(-1)
  })
})

describe('today where the trip is', () => {
  // 20:00 UTC on the 1st is already the 2nd in Tokyo and still the 1st in Los Angeles
  const instant = new Date('2026-06-01T20:00:00Z')

  it('uses the trip timezone, not the browser', () => {
    expect(todayIn('Asia/Tokyo', instant)).toBe('2026-06-02')
    expect(todayIn('America/Los_Angeles', instant)).toBe('2026-06-01')
  })

  it('falls back to the browser timezone for an unknown name', () => {
    expect(todayIn('Not/AZone', instant)).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  })
})

describe('range checks', () => {
  it('allows no dates, and a range of 1 to 60 days', () => {
    expect(rangeProblem('', '')).toBeNull()
    expect(rangeProblem('2026-11-12', '2026-11-12')).toBeNull()
    expect(rangeProblem('2026-01-01', '2026-03-01')).toBeNull() // exactly 60 days
  })

  it('says what is wrong with the rest', () => {
    expect(rangeProblem('2026-11-12', '')).toMatch(/both/)
    expect(rangeProblem('2026-11-12', '2026-11-10')).toMatch(/before/)
    expect(rangeProblem('2026-01-01', '2026-03-02')).toMatch(/at most 60/)
  })
})

describe('range text', () => {
  it('shortens what repeats', () => {
    expect(formatRange('2026-11-12', '2026-11-16')).toBe('12–16 Nov 2026')
    expect(formatRange('2026-11-28', '2026-12-02')).toBe('28 Nov – 2 Dec 2026')
    expect(formatRange('2026-12-30', '2027-01-02')).toBe('30 Dec 2026 – 2 Jan 2027')
    expect(formatRange('2026-11-12', '2026-11-12')).toBe('12 Nov 2026')
  })
})

describe('countdown chip', () => {
  const trip = { status: 'UPCOMING' as const, timezone: 'UTC', startDate: '2026-11-12', endDate: '2026-11-16' }
  const at = (day: string) => new Date(`${day}T12:00:00Z`)

  it('counts down to the start', () => {
    expect(countdownLabel(trip, at('2026-11-02'))).toBe('In 10 days')
    expect(countdownLabel(trip, at('2026-11-11'))).toBe('Tomorrow')
    expect(countdownLabel(trip, at('2026-11-12'))).toBe('Starts today')
  })

  it('shows the day you are on while the trip runs', () => {
    expect(countdownLabel(trip, at('2026-11-13'))).toBe('Day 2 of 5')
    expect(countdownLabel(trip, at('2026-11-16'))).toBe('Day 5 of 5')
  })

  it('says nothing once it is over, finished, cancelled or has no dates', () => {
    expect(countdownLabel(trip, at('2026-11-17'))).toBeNull()
    expect(countdownLabel({ ...trip, status: 'COMPLETED' }, at('2026-11-02'))).toBeNull()
    expect(countdownLabel({ ...trip, status: 'CANCELLED' }, at('2026-11-02'))).toBeNull()
    expect(countdownLabel({ ...trip, startDate: null, endDate: null }, at('2026-11-02'))).toBeNull()
  })

  it('counts days in the trip timezone', () => {
    // Still 11 Nov in Los Angeles, already 12 Nov in Tokyo
    const instant = new Date('2026-11-11T20:00:00Z')
    expect(countdownLabel({ ...trip, timezone: 'America/Los_Angeles' }, instant)).toBe('Tomorrow')
    expect(countdownLabel({ ...trip, timezone: 'Asia/Tokyo' }, instant)).toBe('Starts today')
  })
})

describe('list order', () => {
  const t = (id: string, startDate: string | null, createdAt = '2026-01-01T00:00:00Z') => ({ id, startDate, createdAt })

  it('puts the soonest trip first and undated trips last, newest first', () => {
    const sorted = sortByStartDate([
      t('undated-old', null, '2026-01-01T00:00:00Z'),
      t('later', '2026-12-01'),
      t('undated-new', null, '2026-02-01T00:00:00Z'),
      t('sooner', '2026-11-01'),
    ])
    expect(sorted.map((x) => x.id)).toEqual(['sooner', 'later', 'undated-new', 'undated-old'])
  })

  it('leaves the original array alone', () => {
    const input = [t('b', '2026-12-01'), t('a', '2026-11-01')]
    sortByStartDate(input)
    expect(input.map((x) => x.id)).toEqual(['b', 'a'])
  })
})
