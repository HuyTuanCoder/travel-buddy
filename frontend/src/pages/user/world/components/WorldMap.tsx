import { useEffect, useEffectEvent, useRef, useState } from 'react'
import { AdvancedMarker, Map, useMap } from '@vis.gl/react-google-maps'
import { Maximize2 } from 'lucide-react'
import type { Destination } from '@/types/destinationTypes'
import { hasPin, isBeen, markerSize } from '../utils/destinations'

interface Props {
  /** Every place with a position; the page decides which ones are shown */
  destinations: Destination[]
  selectedId: string | null
  onSelect: (placeId: string) => void
}

const WORLD = { lat: 20, lng: 0 }

/**
 * The places on a pannable, zoomable map. A pin is a circle holding the number of trips, blue for places been
 * to and amber for places only planned. Selecting a place (here or in the list) flies to it.
 */
export default function WorldMap({ destinations, selectedId, onSelect }: Props) {
  const map = useMap()
  const [satellite, setSatellite] = useState(false)
  const pinned = destinations.filter(hasPin)

  const fitAll = () => {
    if (!map || pinned.length === 0) return
    if (pinned.length === 1) {
      map.setCenter({ lat: pinned[0].latitude, lng: pinned[0].longitude })
      map.setZoom(5)
      return
    }
    const bounds = new window.google.maps.LatLngBounds()
    pinned.forEach((d) => bounds.extend({ lat: d.latitude, lng: d.longitude }))
    map.fitBounds(bounds, { top: 80, right: 80, bottom: 80, left: 80 })
  }

  // Fit once when the places arrive; searching or filtering must not undo the person's panning.
  // An effect event reads the latest places without the places being a reason to run again.
  const fitted = useRef(false)
  const fitOnce = useEffectEvent(() => {
    if (!map || fitted.current || pinned.length === 0) return
    fitted.current = true
    fitAll()
  })
  useEffect(() => {
    fitOnce()
  }, [map, pinned.length])

  // Fly to the chosen place, zooming in only if the view is still wide. Runs when the choice changes, not
  // when the list of places does.
  const flyTo = useEffectEvent((placeId: string | null) => {
    const target = pinned.find((d) => d.placeId === placeId)
    if (!map || !target) return
    map.panTo({ lat: target.latitude, lng: target.longitude })
    if ((map.getZoom() ?? 0) < 5) map.setZoom(5)
  })
  useEffect(() => {
    flyTo(selectedId)
  }, [map, selectedId])

  return (
    <div className="relative h-full w-full bg-slate-100">
      <Map
        mapId="DEMO_MAP_ID" // Required for AdvancedMarker
        defaultZoom={2}
        defaultCenter={WORLD}
        mapTypeId={satellite ? 'hybrid' : 'roadmap'}
        gestureHandling="greedy"
        disableDefaultUI={true}
        zoomControl={true}
      >
        {pinned.map((d) => {
          const size = markerSize(d.trips.length)
          const selected = d.placeId === selectedId
          return (
            <AdvancedMarker
              key={d.placeId}
              position={{ lat: d.latitude, lng: d.longitude }}
              title={`${d.name} · ${d.trips.length} ${d.trips.length === 1 ? 'trip' : 'trips'}`}
              zIndex={selected ? 10 : 1}
              onClick={() => onSelect(d.placeId)}
            >
              <div
                data-testid={`pin-${d.placeId}`}
                style={{ width: size, height: size }}
                className={`flex items-center justify-center rounded-full border-2 border-white text-xs font-semibold text-white shadow-md transition-transform ${
                  isBeen(d) ? 'bg-blue-600' : 'bg-amber-500'
                } ${selected ? 'scale-125 ring-4 ring-blue-300/70' : 'hover:scale-110'}`}
              >
                {d.trips.length}
              </div>
            </AdvancedMarker>
          )
        })}
      </Map>

      {/* View controls */}
      <div className="absolute right-3 top-3 flex gap-2">
        <button
          onClick={() => setSatellite((on) => !on)}
          aria-pressed={satellite}
          className="rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 shadow-sm hover:bg-slate-50"
        >
          {satellite ? 'Map' : 'Satellite'}
        </button>
        <button
          onClick={fitAll}
          disabled={pinned.length === 0}
          className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 shadow-sm hover:bg-slate-50 disabled:opacity-50"
        >
          <Maximize2 size={12} aria-hidden="true" />
          Fit all
        </button>
      </div>

      {/* Legend */}
      <div className="absolute bottom-4 left-3 flex items-center gap-4 rounded-lg border border-slate-200 bg-white/95 px-3 py-1.5 text-xs text-slate-600 shadow-sm">
        <span className="flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-full bg-blue-600" />Been</span>
        <span className="flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-full bg-amber-500" />Planned</span>
        <span className="text-slate-400">Number = trips</span>
      </div>
    </div>
  )
}
