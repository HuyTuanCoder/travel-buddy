import type { ItineraryDayResponse } from '@/types/itineraryTypes'
import type { SuggestionResponse } from '@/types/suggestionTypes'
import { describeChanges } from '../utils/suggestionSummary'
import { SuggestionRow, type ReviewContext } from './SuggestionTray'

/** The day a suggestion is about, for grouping; suggested new days have no day yet. */
const groupOf = (suggestion: SuggestionResponse, days: ItineraryDayResponse[]): string => {
  if (suggestion.kind === 'NEW_DAY') return 'New days'
  const day =
    suggestion.kind === 'STOP_CHANGE'
      ? days.find((candidate) => candidate.stops.some((stop) => stop.id === suggestion.targetId))
      : days.find((candidate) => candidate.id === suggestion.targetId)
  return day ? `Day ${day.dayNumber}` : 'Other'
}

const groupByDay = (suggestions: SuggestionResponse[], days: ItineraryDayResponse[]) => {
  const groups = new Map<string, SuggestionResponse[]>()
  for (const suggestion of suggestions) {
    const label = groupOf(suggestion, days)
    groups.set(label, [...(groups.get(label) ?? []), suggestion])
  }
  return [...groups.entries()].sort(([a], [b]) => a.localeCompare(b, undefined, { numeric: true }))
}

function Section({ title, count, children }: { title: string; count: number; children: React.ReactNode }) {
  if (count === 0) return null
  return (
    <section className="space-y-2">
      <h4 className="text-xs font-semibold uppercase tracking-wider text-slate-500">
        {title} <span className="text-slate-400">({count})</span>
      </h4>
      {children}
    </section>
  )
}

/** A line for a suggestion that is not waiting for a decision: unsent, outdated, accepted or rejected. */
function HistoryRow({ suggestion, days }: { suggestion: SuggestionResponse; days: ItineraryDayResponse[] }) {
  const state =
    suggestion.status === 'OUTDATED'
      ? 'outdated: what it changes was changed first'
      : suggestion.status === 'UNSENT'
        ? 'unsent'
        : suggestion.status.toLowerCase()
  return (
    <div className="rounded-lg border border-slate-200 bg-white px-2.5 py-1.5">
      <p className="truncate text-[11px] font-semibold text-slate-700">
        {suggestion.mine ? 'You' : (suggestion.authorName ?? suggestion.authorId)} · {state}
        {suggestion.resolvedBy ? ` · by ${suggestion.resolvedBy}` : ''}
      </p>
      <p className="mt-0.5 text-[11px] text-slate-500">{describeChanges(suggestion, days).join(' · ')}</p>
    </div>
  )
}

/**
 * Every suggestion on the trip in one place, grouped by day: those waiting for a decision (with ✓ and ✕),
 * my own unsent ones, ones that went outdated, and what has been decided.
 *
 * @param days the saved trip's days, to say which day a stop belongs to
 */
export default function SuggestionsPanel({ suggestions, days, review }: {
  suggestions: SuggestionResponse[]
  days: ItineraryDayResponse[]
  review: ReviewContext
}) {
  const waiting = suggestions.filter((s) => s.status === 'PENDING')
  const unsent = suggestions.filter((s) => s.status === 'UNSENT')
  const outdated = suggestions.filter((s) => s.status === 'OUTDATED')
  const decided = suggestions.filter((s) => s.status === 'ACCEPTED' || s.status === 'REJECTED')

  if (suggestions.length === 0) {
    return <p className="text-sm text-slate-400">No suggestions yet. Switch to Suggesting to make one.</p>
  }

  return (
    <div className="space-y-6">
      <Section title="Waiting for a decision" count={waiting.length}>
        {groupByDay(waiting, days).map(([label, group]) => (
          <div key={label} className="space-y-1.5">
            <p className="text-xs font-medium text-slate-600">{label}</p>
            {group.map((suggestion) => (
              <SuggestionRow key={suggestion.id} suggestion={suggestion} review={review} />
            ))}
          </div>
        ))}
      </Section>
      <Section title="Your unsent suggestions" count={unsent.length}>
        {unsent.map((suggestion) => <HistoryRow key={suggestion.id} suggestion={suggestion} days={days} />)}
      </Section>
      <Section title="Outdated" count={outdated.length}>
        {outdated.map((suggestion) => <HistoryRow key={suggestion.id} suggestion={suggestion} days={days} />)}
      </Section>
      <Section title="Decided" count={decided.length}>
        {decided.map((suggestion) => <HistoryRow key={suggestion.id} suggestion={suggestion} days={days} />)}
      </Section>
    </div>
  )
}
