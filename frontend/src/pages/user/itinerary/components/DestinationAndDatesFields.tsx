import { X } from 'lucide-react'
import LocationSearchInput from '@/components/ui/LocationSearchInput'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { rangeProblem, tripLength } from '../utils/tripDates'

/** What the form holds; an empty string means "not chosen". */
export interface DestinationAndDatesValue {
  destinationName: string
  destinationPlaceId: string
  startDate: string
  endDate: string
}

interface Props {
  value: DestinationAndDatesValue
  onChange: (patch: Partial<DestinationAndDatesValue>) => void
  /** Keeps input ids unique when two forms are on the page */
  idPrefix?: string
}

/**
 * Destination search and a date range, shared by the create dialog and the edit-dates dialog.
 * It only shows what is wrong with the range; the caller decides whether the form can be sent.
 * Must sit inside a Google Maps APIProvider, which the place search needs.
 */
export default function DestinationAndDatesFields({ value, onChange, idPrefix = 'trip' }: Props) {
  const problem = rangeProblem(value.startDate, value.endDate)
  const hasRange = value.startDate && value.endDate && !problem

  const changeStart = (startDate: string) => {
    // A fresh start date fills in a one-day end date, and drags a now-earlier end date along
    const endDate = !value.endDate || value.endDate < startDate ? startDate : value.endDate
    onChange({ startDate, endDate })
  }

  return (
    <>
      <div className="space-y-2">
        <Label htmlFor={`${idPrefix}-destination`}>Destination</Label>
        <LocationSearchInput
          onPlaceSelected={(destinationPlaceId, destinationName) => onChange({ destinationPlaceId, destinationName })}
          className="flex h-9 w-full rounded-md border border-input bg-transparent px-3 py-1 text-sm shadow-xs outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50"
        />
        {value.destinationName && (
          <p className="flex items-center gap-1 text-xs font-medium text-emerald-600">
            Selected: {value.destinationName}
            <button
              type="button"
              aria-label="Clear destination"
              className="rounded p-0.5 text-slate-400 hover:text-slate-700"
              onClick={() => onChange({ destinationName: '', destinationPlaceId: '' })}
            >
              <X className="size-3" aria-hidden="true" />
            </button>
          </p>
        )}
      </div>

      <div className="space-y-2">
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-2">
            <Label htmlFor={`${idPrefix}-start`}>Start date</Label>
            <Input
              id={`${idPrefix}-start`}
              type="date"
              value={value.startDate}
              onChange={(e) => changeStart(e.target.value)}
            />
          </div>
          <div className="space-y-2">
            <Label htmlFor={`${idPrefix}-end`}>End date</Label>
            <Input
              id={`${idPrefix}-end`}
              type="date"
              value={value.endDate}
              min={value.startDate || undefined}
              onChange={(e) => onChange({ endDate: e.target.value })}
            />
          </div>
        </div>
        {problem ? (
          <p role="alert" className="text-xs text-red-600">{problem}</p>
        ) : (
          <p className="text-xs text-slate-500">
            {hasRange
              ? `${tripLength(value.startDate, value.endDate)} day${tripLength(value.startDate, value.endDate) === 1 ? '' : 's'}, with a day planned for each date.`
              : 'Optional. Pick dates and every day of the trip gets set up for you.'}
          </p>
        )}
      </div>
    </>
  )
}
