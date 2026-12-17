import { useEffect, useMemo, useState } from 'react'
import { messageOf } from '@/services/errors'
import { listDestinations } from '@/services/itinerary/destinationService'
import type { Destination } from '@/types/destinationTypes'
import { filterAndSort, summarize, type Show, type SortBy } from './utils/destinations'

/** Loads the places once; search, filter, sort and selection are all done here on what was loaded. */
export function useWorldLogic() {
  const [destinations, setDestinations] = useState<Destination[]>([])
  const [isLoading, setIsLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  const [query, setQuery] = useState('')
  const [show, setShow] = useState<Show>('all')
  const [sort, setSort] = useState<SortBy>('trips')
  const [selectedId, setSelectedId] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    listDestinations()
      .then((loaded) => {
        if (!cancelled) setDestinations(Array.isArray(loaded) ? loaded : [])
      })
      .catch((err: unknown) => {
        if (!cancelled) setError(messageOf(err, 'Could not load your places.'))
      })
      .finally(() => {
        if (!cancelled) setIsLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  const visible = useMemo(() => filterAndSort(destinations, { query, show, sort }), [destinations, query, show, sort])
  const summary = useMemo(() => summarize(destinations), [destinations])

  // Choosing the selected place again closes it
  const select = (placeId: string | null) => setSelectedId((current) => (current === placeId ? null : placeId))

  return { destinations, visible, summary, isLoading, error, query, setQuery, show, setShow, sort, setSort, selectedId, select }
}
