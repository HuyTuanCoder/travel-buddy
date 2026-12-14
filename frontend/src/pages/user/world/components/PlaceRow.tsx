import { forwardRef } from 'react'
import { Link } from 'react-router-dom'
import { Badge } from '@/components/ui/badge'
import type { Destination } from '@/types/destinationTypes'
import { formatRange } from '../../itinerary/utils/tripDates'
import { hasPin, isBeen } from '../utils/destinations'

interface Props {
  destination: Destination
  selected: boolean
  onSelect: () => void
}

const statusStyles: Record<string, string> = {
  DRAFT: 'bg-slate-100 text-slate-600 border-slate-200',
  UPCOMING: 'bg-emerald-50 text-emerald-700 border-emerald-200',
  ONGOING: 'bg-blue-50 text-blue-700 border-blue-200',
  COMPLETED: 'bg-amber-50 text-amber-700 border-amber-200',
}

/** One place in the list; opening it lists its trips, each a link to the trip. */
const PlaceRow = forwardRef<HTMLLIElement, Props>(function PlaceRow({ destination: d, selected, onSelect }, ref) {
  const count = `${d.trips.length} ${d.trips.length === 1 ? 'trip' : 'trips'}`
  return (
    <li ref={ref} className={`rounded-xl border bg-white transition-colors ${selected ? 'border-blue-300 shadow-sm' : 'border-slate-200'}`}>
      <button
        onClick={onSelect}
        aria-expanded={selected}
        className="flex w-full items-center gap-3 px-3 py-2.5 text-left"
      >
        <span
          className={`h-2.5 w-2.5 shrink-0 rounded-full ${isBeen(d) ? 'bg-blue-600' : 'bg-amber-500'}`}
          title={isBeen(d) ? 'Been' : 'Planned'}
        />
        <span className="min-w-0 flex-1">
          <span className="block truncate text-sm font-medium text-slate-900">{d.name}</span>
          <span className="block truncate text-xs text-slate-500">
            {d.country ? `${d.country} · ` : ''}{count}
            {!hasPin(d) && ' · not on the map'}
          </span>
        </span>
      </button>
      {selected && (
        <ul className="space-y-1 border-t border-slate-100 px-3 py-2">
          {d.trips.map((t) => (
            <li key={t.id}>
              <Link to={`/trips/${t.id}`} className="flex items-center gap-2 rounded-lg px-2 py-1.5 hover:bg-slate-50">
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-sm text-slate-800">{t.title}</span>
                  {t.startDate && t.endDate && (
                    <span className="block text-xs text-slate-500">{formatRange(t.startDate, t.endDate)}</span>
                  )}
                </span>
                <Badge variant="outline" className={statusStyles[t.status] ?? ''}>{t.status.toLowerCase()}</Badge>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </li>
  )
})

export default PlaceRow
