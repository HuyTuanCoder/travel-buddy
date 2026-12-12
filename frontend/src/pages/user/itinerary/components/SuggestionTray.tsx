import { useState } from 'react'
import type { ItineraryDayResponse } from '@/types/itineraryTypes'
import type { SuggestionResponse } from '@/types/suggestionTypes'
import { describeChanges, type WaitingIndex } from '../utils/suggestionSummary'
import Gated from './Gated'

/**
 * What the cards need to show other people's (and my own sent) suggestions and let someone decide on them.
 * Deciding needs write access, and is off while the person has a Draft open, because applying a Draft
 * replaces the whole trip and would silently undo what was just accepted.
 */
export interface ReviewContext {
  waiting: WaitingIndex
  days: ItineraryDayResponse[]
  /** Why ✓ and ✕ are off, or null when this person can decide */
  decideReason: string | null
  /** The suggestion being accepted, rejected or withdrawn right now */
  busyId: string | null
  /** Which tray is open ("stop:<id>" or "day:<id>"); one at a time */
  openTray: string | null
  onToggleTray: (key: string) => void
  onAccept: (id: string) => void
  onReject: (id: string) => void
  onWithdraw: (id: string) => void
  /** True while Suggesting, when my own new stops and days are already on the board */
  ownOnBoard: boolean
}

const MAX_CHIPS = 2

/** One person's suggestion: who, what it changes, and ✓ ✕. */
export function SuggestionRow({ suggestion, review }: { suggestion: SuggestionResponse; review: ReviewContext }) {
  const [expanded, setExpanded] = useState(false)
  const chips = describeChanges(suggestion, review.days)
  const hidden = chips.length - MAX_CHIPS
  const busy = review.busyId === suggestion.id
  const off = review.decideReason !== null || busy

  const accept = () => {
    // A row with hidden changes opens first, so nobody accepts what they have not seen
    if (hidden > 0 && !expanded) setExpanded(true)
    else review.onAccept(suggestion.id)
  }

  return (
    <div className="flex items-start justify-between gap-2 rounded-lg border border-violet-200 bg-violet-50/70 px-2.5 py-1.5">
      <div className="min-w-0">
        <p className="truncate text-[11px] font-semibold text-violet-800">
          {suggestion.mine ? 'You' : (suggestion.authorName ?? suggestion.authorId)} · sent · waiting
        </p>
        <div className="mt-1 flex flex-wrap gap-1">
          {(expanded ? chips : chips.slice(0, MAX_CHIPS)).map((chip) => (
            <span key={chip} className="rounded-full bg-white px-2 py-0.5 text-[10px] text-slate-700 border border-violet-100">
              {chip}
            </span>
          ))}
          {hidden > 0 && !expanded && (
            <button className="text-[10px] font-semibold text-violet-700" onClick={() => setExpanded(true)}>
              +{hidden} more
            </button>
          )}
        </div>
        {suggestion.mine && (
          <button
            className="mt-1 text-[10px] font-semibold text-slate-500 hover:text-slate-800"
            onClick={() => review.onWithdraw(suggestion.id)}
            disabled={busy}
          >
            Withdraw
          </button>
        )}
      </div>
      <div className="flex shrink-0 items-center gap-1">
        <Gated reason={review.decideReason}>
          <button
            aria-label="Accept suggestion"
            title={review.decideReason ?? 'Accept: apply it to the trip'}
            disabled={off}
            onClick={accept}
            className="h-6 w-6 rounded-full bg-emerald-600 text-xs text-white hover:bg-emerald-700 disabled:opacity-40 disabled:pointer-events-none"
          >
            ✓
          </button>
        </Gated>
        <Gated reason={review.decideReason}>
          <button
            aria-label="Reject suggestion"
            title={review.decideReason ?? 'Reject'}
            disabled={off}
            onClick={() => review.onReject(suggestion.id)}
            className="h-6 w-6 rounded-full bg-slate-200 text-xs text-slate-700 hover:bg-slate-300 disabled:opacity-40 disabled:pointer-events-none"
          >
            ✕
          </button>
        </Gated>
      </div>
    </div>
  )
}

/** The rows under a stop or a day, opened from its count. */
export function SuggestionTray({ suggestions, review }: { suggestions: SuggestionResponse[]; review: ReviewContext }) {
  return (
    <div className="space-y-1.5 pl-6">
      {suggestions.map((suggestion) => (
        <SuggestionRow key={suggestion.id} suggestion={suggestion} review={review} />
      ))}
    </div>
  )
}

/** The small count on a card; opens its tray. */
export function SuggestionCount({ count, open, onClick }: { count: number; open: boolean; onClick: () => void }) {
  return (
    <button
      onClick={onClick}
      aria-expanded={open}
      className="rounded-full bg-violet-100 px-2 py-0.5 text-[10px] font-semibold text-violet-700 hover:bg-violet-200"
    >
      {count} suggestion{count === 1 ? '' : 's'}
    </button>
  )
}
