import { useEffect, useRef } from 'react'
import { Link } from 'react-router-dom'
import { APIProvider } from '@vis.gl/react-google-maps'
import { Input } from '@/components/ui/input'
import { Skeleton } from '@/components/ui/skeleton'
import { useWorldLogic } from './useWorldLogic'
import PlaceRow from './components/PlaceRow'
import WorldMap from './components/WorldMap'
import type { Show, SortBy } from './utils/destinations'

const SHOW_OPTIONS: { value: Show; label: string }[] = [
  { value: 'all', label: 'All' },
  { value: 'been', label: 'Been' },
  { value: 'planned', label: 'Planned' },
]

const SORT_OPTIONS: { value: SortBy; label: string }[] = [
  { value: 'trips', label: 'Most trips' },
  { value: 'recent', label: 'Most recent' },
  { value: 'name', label: 'A to Z' },
  { value: 'country', label: 'Country' },
]

/**
 * Every place the person has a trip to, on a map and in a list: a world of destinations built from their
 * trips, nothing to maintain by hand. Read it, search and sort it, or open a trip from it.
 */
export default function WorldPage() {
  const world = useWorldLogic()
  const { summary } = world

  // Choosing a pin on the map scrolls its row into view in the list
  const rows = useRef(new Map<string, HTMLLIElement>())
  useEffect(() => {
    if (world.selectedId) rows.current.get(world.selectedId)?.scrollIntoView?.({ block: 'nearest' })
  }, [world.selectedId])

  return (
    <APIProvider apiKey={import.meta.env.VITE_GOOGLE_MAPS_API_KEY || ''}>
      <main className="flex h-[calc(100vh-4rem)] bg-slate-50 text-slate-900">
        {/* --- Left: numbers, search, sort and the list --- */}
        <aside className="flex w-[380px] shrink-0 flex-col border-r border-slate-200 bg-slate-50">
          <div className="space-y-4 border-b border-slate-200 bg-white p-4">
            <div>
              <p className="text-xs uppercase tracking-[0.2em] text-blue-600">Travel Buddy</p>
              <h1 className="text-xl font-semibold">My world</h1>
            </div>

            <div className="grid grid-cols-3 gap-2 text-center">
              {[
                ['Places', summary.places],
                ['Countries', summary.countries],
                ['Trips', summary.trips],
              ].map(([label, value]) => (
                <div key={label} className="rounded-xl bg-slate-50 py-2">
                  <p className="text-xl font-semibold text-slate-900" data-testid={`stat-${label}`}>{value}</p>
                  <p className="text-[11px] uppercase tracking-wide text-slate-500">{label}</p>
                </div>
              ))}
            </div>

            <Input
              value={world.query}
              onChange={(e) => world.setQuery(e.target.value)}
              placeholder="Search places or countries"
              aria-label="Search places"
              className="bg-white"
            />

            <div className="flex items-center justify-between gap-3">
              <div className="inline-flex rounded-lg border border-slate-200 bg-white p-0.5" role="group" aria-label="Show">
                {SHOW_OPTIONS.map((o) => (
                  <button
                    key={o.value}
                    aria-pressed={world.show === o.value}
                    onClick={() => world.setShow(o.value)}
                    className={`rounded-md px-3 py-1 text-xs font-medium transition-colors ${
                      world.show === o.value ? 'bg-blue-50 text-blue-700' : 'text-slate-500 hover:text-slate-700'
                    }`}
                  >
                    {o.label}
                  </button>
                ))}
              </div>
              <select
                aria-label="Sort by"
                value={world.sort}
                onChange={(e) => world.setSort(e.target.value as SortBy)}
                className="h-8 rounded-lg border border-slate-200 bg-white px-2 text-xs text-slate-700"
              >
                {SORT_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>{o.label}</option>
                ))}
              </select>
            </div>
          </div>

          <div className="flex-1 overflow-y-auto p-3">
            {world.error && (
              <div role="alert" className="mb-3 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-800">
                {world.error}
              </div>
            )}
            {world.isLoading && (
              <div className="space-y-2">
                {[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-14 rounded-xl" />)}
              </div>
            )}
            {!world.isLoading && !world.error && world.destinations.length === 0 && (
              <div className="py-12 text-center text-sm text-slate-500">
                <p className="font-medium text-slate-700">No places yet</p>
                <p className="mx-auto mt-1 max-w-[16rem]">
                  Give a trip a destination and it shows up here, on the map.
                </p>
                <Link to="/trips" className="mt-3 inline-block text-blue-600 hover:underline">Go to your trips</Link>
              </div>
            )}
            {!world.isLoading && world.destinations.length > 0 && world.visible.length === 0 && (
              <p className="py-12 text-center text-sm text-slate-500">No places match.</p>
            )}
            <ul className="space-y-2">
              {world.visible.map((d) => (
                <PlaceRow
                  key={d.placeId}
                  ref={(el) => {
                    if (el) rows.current.set(d.placeId, el)
                    else rows.current.delete(d.placeId)
                  }}
                  destination={d}
                  selected={d.placeId === world.selectedId}
                  onSelect={() => world.select(d.placeId)}
                />
              ))}
            </ul>
          </div>
        </aside>

        {/* --- Right: the map, showing the same places as the list --- */}
        <section className="relative min-w-0 flex-1" aria-label="Map of your places">
          <WorldMap
            destinations={world.visible}
            selectedId={world.selectedId}
            onSelect={(id) => world.select(id)}
          />
        </section>
      </main>
    </APIProvider>
  )
}
