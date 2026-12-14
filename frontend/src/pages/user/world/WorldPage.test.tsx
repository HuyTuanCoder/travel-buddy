import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError } from '@/test/apiMock'
import type { Destination } from '@/types/destinationTypes'
import WorldPage from './WorldPage'

const maps = vi.hoisted(() => ({
  map: { panTo: vi.fn(), setZoom: vi.fn(), getZoom: vi.fn(() => 2), setCenter: vi.fn(), fitBounds: vi.fn() },
}))
vi.mock('@vis.gl/react-google-maps', () => ({
  APIProvider: ({ children }: { children: ReactNode }) => children,
  Map: ({ children, mapTypeId }: { children: ReactNode; mapTypeId: string }) => <div data-testid="map" data-type={mapTypeId}>{children}</div>,
  AdvancedMarker: ({ children, onClick, title }: { children: ReactNode; onClick: () => void; title: string }) => (
    <button data-testid="marker" title={title} onClick={onClick}>{children}</button>
  ),
  useMap: () => maps.map,
}))
vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

const mock = vi.mocked(api)

const place = (name: string, country: string | null, trips: Destination['trips'], located = true): Destination => ({
  placeId: `p-${name}`,
  name,
  country,
  latitude: located ? 10 : null,
  longitude: located ? 20 : null,
  trips,
})
const trip = (id: string, title: string, status: Destination['trips'][number]['status'], startDate: string | null = null) => ({
  id,
  title,
  status,
  startDate,
  endDate: startDate,
})

const places = [
  place('Kyoto', 'Japan', [trip('t1', 'Spring in Kyoto', 'UPCOMING', '2026-04-01'), trip('t2', 'Kyoto 2024', 'COMPLETED', '2024-04-01')]),
  place('Lisbon', 'Portugal', [trip('t3', 'Lisbon weekend', 'UPCOMING', '2027-06-01')]),
  place('Oslo', null, [trip('t4', 'Someday', 'DRAFT')], false),
]

beforeEach(() => {
  vi.clearAllMocks()
  window.HTMLElement.prototype.scrollIntoView = vi.fn()
  vi.stubGlobal('google', { maps: { LatLngBounds: class { extend() {} } } })
})

async function open(data: unknown = places, fails = false) {
  if (fails) mock.get.mockRejectedValue(apiError('Could not load your places.'))
  else mock.get.mockResolvedValue({ data })
  render(
    <MemoryRouter initialEntries={['/world']}>
      <Routes>
        <Route path="/world" element={<WorldPage />} />
        <Route path="/trips/:id" element={<p>trip page</p>} />
        <Route path="/trips" element={<p>trips list</p>} />
      </Routes>
    </MemoryRouter>,
  )
  await act(async () => {})
  return userEvent.setup()
}

/** The text of each place row, in list order (rows are the buttons that can expand). */
const rows = () => screen.getAllByRole('button').filter((b) => b.hasAttribute('aria-expanded')).map((b) => b.textContent ?? '')

describe('my world', () => {
  it('shows the headline numbers and a row for each place, a pin for each that can be pinned', async () => {
    await open()
    expect(mock.get).toHaveBeenCalledWith('/itineraries/destinations')
    expect(screen.getByTestId('stat-Places').textContent).toBe('3')
    expect(screen.getByTestId('stat-Countries').textContent).toBe('2')
    expect(screen.getByTestId('stat-Trips').textContent).toBe('4')
    expect(screen.getByText(/Japan · 2 trips/)).toBeTruthy()
    // Oslo has no position: listed, but with no pin
    expect(screen.getByText(/1 trip · not on the map/)).toBeTruthy()
    expect(screen.getAllByTestId('marker')).toHaveLength(2)
  })

  it('opens a place to list its trips as links, and flies the map there', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: /Kyoto/, expanded: false }))
    const link = screen.getByRole('link', { name: /Kyoto 2024/ })
    expect(maps.map.panTo).toHaveBeenCalledWith({ lat: 10, lng: 20 })
    expect(maps.map.setZoom).toHaveBeenCalledWith(5)
    await user.click(link)
    expect(screen.getByText('trip page')).toBeTruthy()
  })

  it('selects a place when its pin is clicked, and clicking the row again closes it', async () => {
    const user = await open()
    await user.click(screen.getByTitle('Lisbon · 1 trip'))
    expect(screen.getByRole('link', { name: /Lisbon weekend/ })).toBeTruthy()
    await user.click(screen.getByRole('button', { name: /Lisbon/, expanded: true }))
    expect(screen.queryByRole('link', { name: /Lisbon weekend/ })).toBeNull()
  })

  it('filters to places been to or planned, and the map follows the list', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: 'Been' }))
    expect(rows()).toHaveLength(1)
    expect(rows()[0]).toMatch(/^Kyoto/)
    expect(screen.getAllByTestId('marker')).toHaveLength(1)
    await user.click(screen.getByRole('button', { name: 'Planned' }))
    expect(rows().map((r) => r.split(/Portugal|1 trip/)[0])).toEqual(['Lisbon', 'Oslo'])
  })

  it('searches places and countries and says when nothing matches', async () => {
    const user = await open()
    await user.type(screen.getByLabelText('Search places'), 'portugal')
    expect(rows()).toHaveLength(1)
    expect(rows()[0]).toMatch(/^Lisbon/)
    await user.clear(screen.getByLabelText('Search places'))
    await user.type(screen.getByLabelText('Search places'), 'zzz')
    expect(screen.getByText('No places match.')).toBeTruthy()
  })

  it('sorts the list', async () => {
    const user = await open()
    expect(rows()[0]).toMatch(/^Kyoto/)
    await user.selectOptions(screen.getByLabelText('Sort by'), 'recent')
    expect(rows()[0]).toMatch(/^Lisbon/)
    await user.selectOptions(screen.getByLabelText('Sort by'), 'name')
    expect(rows().map((r) => r.slice(0, 5))).toEqual(['Kyoto', 'Lisbo', 'Oslo1'].map((x) => x.slice(0, 5)))
  })

  it('switches the map between road map and satellite and refits on request', async () => {
    const user = await open()
    expect(screen.getByTestId('map').dataset.type).toBe('roadmap')
    await user.click(screen.getByRole('button', { name: 'Satellite' }))
    expect(screen.getByTestId('map').dataset.type).toBe('hybrid')
    maps.map.fitBounds.mockClear()
    await user.click(screen.getByRole('button', { name: 'Fit all' }))
    expect(maps.map.fitBounds).toHaveBeenCalledTimes(1)
  })

  it('invites a first destination when there are no places', async () => {
    await open([])
    expect(screen.getByText('No places yet')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Go to your trips' })).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Fit all' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('says why the places did not load', async () => {
    await open(null, true)
    expect(screen.getByRole('alert').textContent).toBe('Could not load your places.')
    expect(screen.queryByText('No places yet')).toBeNull()
  })

  it('ignores an answer that is not a list', async () => {
    await open({ unexpected: true })
    expect(screen.getByText('No places yet')).toBeTruthy()
  })
})
