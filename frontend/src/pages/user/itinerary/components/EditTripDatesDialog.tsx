import { useEffect, useState } from 'react'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import type { UpdateItineraryRequest } from '@/types/itineraryTypes'
import DestinationAndDatesFields, { type DestinationAndDatesValue } from './DestinationAndDatesFields'
import { rangeProblem, type DatesSaveResult } from '../utils/tripDates'

interface Props {
  open: boolean
  onOpenChange: (open: boolean) => void
  current: DestinationAndDatesValue
  onSave: (payload: UpdateItineraryRequest) => Promise<DatesSaveResult>
}

const dayList = (numbers: number[]) =>
  numbers.length === 1 ? `Day ${numbers[0]}` : `${numbers.slice(0, -1).map((n) => `Day ${n}`).join(', ')} and Day ${numbers.at(-1)}`

/**
 * Owner-only: change where and when. Shortening a trip over days that have stops asks first, naming the
 * days, and only then repeats the request with the owner's agreement.
 */
export default function EditTripDatesDialog({ open, onOpenChange, current, onSave }: Props) {
  const [form, setForm] = useState(current)
  const [isSaving, setIsSaving] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [daysToRemove, setDaysToRemove] = useState<number[] | null>(null)

  // Each opening starts from the trip as it is now. Keyed on `open` alone: the caller builds `current`
  // anew on every render, and depending on it would wipe what the person is typing.
  useEffect(() => {
    if (open) {
      setForm(current)
      setError(null)
      setDaysToRemove(null)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  const dates = form.startDate && form.endDate
  const unchanged =
    form.startDate === current.startDate &&
    form.endDate === current.endDate &&
    form.destinationPlaceId === current.destinationPlaceId
  const blocked = !dates || !!rangeProblem(form.startDate, form.endDate) || unchanged

  const save = async (confirmRemoveDays: boolean) => {
    setIsSaving(true)
    setError(null)
    // Only what changed goes to the server, so an untouched destination is never re-sent
    const payload: UpdateItineraryRequest = {
      ...(form.startDate !== current.startDate || form.endDate !== current.endDate
        ? { startDate: form.startDate, endDate: form.endDate }
        : {}),
      ...(form.destinationPlaceId !== current.destinationPlaceId && form.destinationPlaceId
        ? { destinationName: form.destinationName, destinationPlaceId: form.destinationPlaceId }
        : {}),
      ...(confirmRemoveDays ? { confirmRemoveDays: true } : {}),
    }
    const result = await onSave(payload)
    setIsSaving(false)
    if (result.kind === 'saved') onOpenChange(false)
    else if (result.kind === 'needs-confirmation') setDaysToRemove(result.dayNumbers)
    else setError(result.message)
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        {daysToRemove ? (
          <>
            <DialogHeader>
              <DialogTitle>Remove {dayList(daysToRemove)}?</DialogTitle>
              <DialogDescription>
                Shortening the trip removes {dayList(daysToRemove)}, which {daysToRemove.length === 1 ? 'has' : 'have'} stops.
                Those stops are deleted with {daysToRemove.length === 1 ? 'it' : 'them'}.
              </DialogDescription>
            </DialogHeader>
            {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
            <DialogFooter className="gap-2 sm:gap-0">
              <Button variant="outline" onClick={() => setDaysToRemove(null)} disabled={isSaving}>
                Back
              </Button>
              <Button variant="destructive" onClick={() => save(true)} disabled={isSaving}>
                {isSaving ? 'Saving...' : 'Remove days and save'}
              </Button>
            </DialogFooter>
          </>
        ) : (
          <>
            <DialogHeader>
              <DialogTitle>{current.startDate ? 'Edit dates' : 'Add dates'}</DialogTitle>
              <DialogDescription>
                Days are added or removed at the end to match. Days you keep stay in order with their stops.
              </DialogDescription>
            </DialogHeader>
            <form
              className="space-y-5 pt-2"
              onSubmit={(event) => {
                event.preventDefault()
                if (!blocked) save(false)
              }}
            >
              <DestinationAndDatesFields
                value={form}
                onChange={(patch) => setForm((prev) => ({ ...prev, ...patch }))}
                idPrefix="edit-trip"
              />
              {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
              <div className="flex justify-end gap-3 pt-2">
                <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
                  Cancel
                </Button>
                <Button type="submit" disabled={isSaving || blocked}>
                  {isSaving ? 'Saving...' : 'Save'}
                </Button>
              </div>
            </form>
          </>
        )}
      </DialogContent>
    </Dialog>
  )
}
