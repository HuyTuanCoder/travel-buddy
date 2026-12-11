import { render, screen } from '@testing-library/react'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { makeStop, makeTrip } from '@/test/fixtures'
import TripMapVisualizer from './TripMapVisualizer'

const maps = vi.hoisted(() => ({ map: null as null | { fitBounds: (...args: unknown[]) => void } }))
vi.mock('@vis.gl/react-google-maps', () => ({
  Map: ({ children }: { children: ReactNode }) => <div>{children}</div>,
  AdvancedMarker: ({ title }: { title: string }) => <div data-testid="marker">{title}</div>,
  Pin: () => null,
  useMap: () => maps.map,
}))

describe('map', () => {
  it('says so when no stop has a position', () => {
    render(<TripMapVisualizer itinerary={makeTrip()} />)
    expect(screen.getByText('No Locations Yet')).toBeTruthy()
    expect(screen.queryByTestId('marker')).toBeNull()
  })

  it('puts a marker on each stop with a position and fits the view to them', () => {
    const fitBounds = vi.fn()
    const points: unknown[] = []
    maps.map = { fitBounds }
    vi.stubGlobal('google', { maps: { LatLngBounds: class { extend(point: unknown) { points.push(point) } } } })
    const trip = makeTrip()
    trip.days[0].stops = [
      makeStop('a', 1, { latitude: 35.7, longitude: 139.7 }),
      makeStop('b', 2, { latitude: 35.6, longitude: 139.8, locationName: undefined }),
      makeStop('c', 3),
    ]
    const { rerender } = render(<TripMapVisualizer itinerary={trip} />)

    expect(screen.getAllByTestId('marker').map((marker) => marker.textContent)).toEqual(['Name a', 'Unknown Location'])
    expect(points).toEqual([{ lat: 35.7, lng: 139.7 }, { lat: 35.6, lng: 139.8 }])
    expect(fitBounds).toHaveBeenCalledTimes(1)

    // The page re-rendering must not undo the user's panning
    rerender(<TripMapVisualizer itinerary={trip} />)
    expect(fitBounds).toHaveBeenCalledTimes(1)
  })
})
