import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError } from '@/test/apiMock'
import ItineraryListPage from './ItineraryListPage'

// The create dialog's place search needs Google Maps, which does not load in jsdom.
vi.mock('@vis.gl/react-google-maps', () => ({
  APIProvider: ({ children }: { children: React.ReactNode }) => children,
  useMapsLibrary: () => null,
}))
vi.mock('@/components/ui/LocationSearchInput', () => ({
  default: ({ onPlaceSelected }: { onPlaceSelected: (id: string, name: string) => void }) => (
    <button type="button" onClick={() => onPlaceSelected('place-kyoto', 'Kyoto')}>pick place</button>
  ),
}))
vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

const mock = vi.mocked(api)
const summary = (id: string, role: 'OWNER' | 'VIEWER') => ({
  id,
  title: `Trip ${id}`,
  status: 'DRAFT' as const,
  timezone: 'UTC',
  role,
  createdAt: '2026-01-15T12:00:00Z',
})

const invitation = (id: string, title: string) => ({
  id,
  itineraryId: `trip-${id}`,
  itineraryTitle: title,
  role: 'EDITOR' as const,
  invitedAt: '2026-12-01T10:00:00Z',
  inviterId: 'owner-9',
  inviterName: 'Nhu',
})

/** The trips list and the invitation inbox are two different reads. */
function serveLists(trips: unknown[], invitations: unknown[] = []) {
  mock.get.mockImplementation((url: string) =>
    Promise.resolve({ data: url === '/itineraries/invitations/pending' ? invitations : trips }),
  )
}

beforeEach(() => {
  vi.resetAllMocks()
  serveLists([summary('1', 'OWNER'), summary('2', 'VIEWER')])
  mock.delete.mockResolvedValue({ data: {} })
  mock.post.mockResolvedValue({ data: { id: 'new' } })
})

async function open() {
  render(
    <MemoryRouter initialEntries={['/trips']}>
      <Routes>
        <Route path="/trips" element={<ItineraryListPage />} />
        <Route path="/trips/:id" element={<p>trip page</p>} />
      </Routes>
    </MemoryRouter>,
  )
  await act(async () => {})
  return userEvent.setup()
}

const menuOf = (title: string) => screen.getByText(title).closest('[data-slot="card"]')!.querySelector('button')!

describe('trip list', () => {
  it('shows each trip with its date, status and role', async () => {
    await open()
    expect(screen.getByText('Trip 1')).toBeTruthy()
    expect(screen.getAllByText('Jan 15, 2026')).toHaveLength(2)
    expect(screen.getByText('owner')).toBeTruthy()
    expect(screen.getByText('viewer')).toBeTruthy()
  })

  it('opens a trip when its card is clicked', async () => {
    const user = await open()
    await user.click(screen.getByText('Trip 2'))
    expect(screen.getByText('trip page')).toBeTruthy()
  })

  it('offers Delete only to the owner, and removes the card', async () => {
    const user = await open()
    await user.click(menuOf('Trip 2'))
    expect(screen.queryByRole('menuitem', { name: 'Delete' })).toBeNull()
    await user.keyboard('{Escape}')
    await user.click(menuOf('Trip 1'))
    await user.click(screen.getByRole('menuitem', { name: 'Delete' }))
    expect(mock.delete).toHaveBeenCalledWith('/itineraries/1')
    await waitFor(() => expect(screen.queryByText('Trip 1')).toBeNull())
  })

  it('keeps the card and shows why a delete failed', async () => {
    mock.delete.mockRejectedValue(apiError('Cannot delete'))
    const user = await open()
    await user.click(menuOf('Trip 1'))
    await user.click(screen.getByRole('menuitem', { name: 'Delete' }))
    expect(await screen.findByText('Cannot delete')).toBeTruthy()
    expect(screen.getByText('Trip 1')).toBeTruthy()
  })

  it('creates a trip and opens it', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: '+ New trip' }))
    await user.type(screen.getByLabelText('Trip name'), 'Osaka')
    await user.click(screen.getByRole('button', { name: 'Create trip' }))
    expect(mock.post).toHaveBeenCalledWith('/itineraries', { title: 'Osaka', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone })
    expect(await screen.findByText('trip page')).toBeTruthy()
  })

  it('creates a trip with a destination and dates', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: '+ New trip' }))
    await user.type(screen.getByLabelText('Trip name'), 'Kyoto autumn')
    await user.click(screen.getByText('pick place'))
    fireEvent.change(screen.getByLabelText('Start date'), { target: { value: '2026-11-12' } })
    // Picking a start date fills in a one-day trip, which shows the day count
    expect(screen.getByText(/^1 day,/)).toBeTruthy()
    fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-11-16' } })
    expect(screen.getByText(/^5 days,/)).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Create trip' }))
    expect(mock.post).toHaveBeenCalledWith('/itineraries', {
      title: 'Kyoto autumn',
      timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      destinationName: 'Kyoto',
      destinationPlaceId: 'place-kyoto',
      startDate: '2026-11-12',
      endDate: '2026-11-16',
    })
  })

  it('will not create a trip whose range the server would refuse', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: '+ New trip' }))
    await user.type(screen.getByLabelText('Trip name'), 'Long one')
    fireEvent.change(screen.getByLabelText('Start date'), { target: { value: '2026-01-01' } })
    fireEvent.change(screen.getByLabelText('End date'), { target: { value: '2026-03-02' } })
    expect(screen.getByRole('alert').textContent).toMatch(/at most 60 days/)
    expect((screen.getByRole('button', { name: 'Create trip' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('lets go of the picked destination', async () => {
    const user = await open()
    await user.click(screen.getByRole('button', { name: '+ New trip' }))
    await user.click(screen.getByText('pick place'))
    expect(screen.getByText(/Selected: Kyoto/)).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Clear destination' }))
    expect(screen.queryByText(/Selected:/)).toBeNull()
  })

  it('shows why creating failed', async () => {
    mock.post.mockRejectedValue(apiError('Title taken'))
    const user = await open()
    await user.click(screen.getByRole('button', { name: '+ New trip' }))
    await user.type(screen.getByLabelText('Trip name'), 'Osaka')
    await user.click(screen.getByRole('button', { name: 'Create trip' }))
    expect(await screen.findByText('Title taken')).toBeTruthy()
  })

  it('shows nothing extra when there are no invitations', async () => {
    await open()
    expect(screen.queryByRole('region', { name: 'Trip invitations' })).toBeNull()
  })

  it('lists each invitation with who invited you and the role', async () => {
    serveLists([summary('1', 'OWNER')], [invitation('i1', 'Tokyo'), invitation('i2', 'Lisbon')])
    await open()
    const inbox = screen.getByRole('region', { name: 'Trip invitations' })
    expect(within(inbox).getByText('Tokyo')).toBeTruthy()
    expect(within(inbox).getByText('Lisbon')).toBeTruthy()
    expect(within(inbox).getAllByText('Nhu')).toHaveLength(2)
    expect(within(inbox).getAllByText('as editor')).toHaveLength(2)
  })

  it('accepts an invitation, then reloads the inbox and the trips', async () => {
    serveLists([summary('1', 'OWNER')], [invitation('i1', 'Tokyo')])
    mock.put.mockImplementation(() => {
      serveLists([summary('1', 'OWNER'), summary('t', 'VIEWER')], [])
      return Promise.resolve({ data: {} })
    })
    const user = await open()
    await user.click(screen.getByRole('button', { name: 'Accept' }))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/invitations/i1/respond', { action: 'ACCEPTED' })
    await waitFor(() => expect(screen.queryByRole('region', { name: 'Trip invitations' })).toBeNull())
    expect(await screen.findByText('Trip t')).toBeTruthy()
  })

  it('declines an invitation without reloading the trips', async () => {
    serveLists([summary('1', 'OWNER')], [invitation('i1', 'Tokyo')])
    mock.put.mockImplementation(() => {
      serveLists([summary('1', 'OWNER')], [])
      return Promise.resolve({ data: {} })
    })
    const user = await open()
    mock.get.mockClear()
    await user.click(screen.getByRole('button', { name: 'Decline' }))
    expect(mock.put).toHaveBeenCalledWith('/itineraries/invitations/i1/respond', { action: 'DECLINED' })
    await waitFor(() => expect(screen.queryByRole('region', { name: 'Trip invitations' })).toBeNull())
    expect(mock.get).not.toHaveBeenCalledWith('/itineraries')
  })

  it('keeps the invitation and says why when answering fails', async () => {
    serveLists([], [invitation('i1', 'Tokyo')])
    mock.put.mockRejectedValue(apiError('Invitation not found'))
    const user = await open()
    await user.click(screen.getByRole('button', { name: 'Accept' }))
    expect(await screen.findByText('Invitation not found')).toBeTruthy()
    expect(screen.getByText('Tokyo')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Accept' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it('still shows the trips when the inbox cannot load', async () => {
    mock.get.mockImplementation((url: string) =>
      url === '/itineraries/invitations/pending'
        ? Promise.reject(apiError('down'))
        : Promise.resolve({ data: [summary('1', 'OWNER')] }),
    )
    await open()
    expect(screen.getByText('Trip 1')).toBeTruthy()
    expect(screen.queryByRole('region', { name: 'Trip invitations' })).toBeNull()
  })

  it('invites you to create a first trip when there are none', async () => {
    serveLists([])
    await open()
    expect(screen.getByText('No trips yet')).toBeTruthy()
  })

  it('shows why the list could not load', async () => {
    mock.get.mockImplementation((url: string) =>
      url === '/itineraries/invitations/pending' ? Promise.resolve({ data: [] }) : Promise.reject(apiError('Server down')),
    )
    await open()
    expect(screen.getByText('Server down')).toBeTruthy()
  })
})

describe('trip dates on the list', () => {
  const dated = (id: string, startDate: string | null, endDate: string | null, extra: object = {}) => ({
    ...summary(id, 'OWNER'),
    destinationName: 'Kyoto',
    destinationPlaceId: 'place-kyoto',
    startDate,
    endDate,
    ...extra,
  })

  it('shows the destination, the range and a countdown, soonest trip first, undated last', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-11-02T12:00:00Z') })
    try {
      serveLists([summary('none', 'OWNER'), dated('later', '2026-12-01', '2026-12-03', { timezone: 'UTC' }), dated('soon', '2026-11-12', '2026-11-16', { timezone: 'UTC' })])
      await open()
      const titles = screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent)
      expect(titles).toEqual(['Trip soon', 'Trip later', 'Trip none'])
      const soon = screen.getByText('Trip soon').closest('[data-slot="card"]') as HTMLElement
      expect(within(soon).getByText(/Kyoto/)).toBeTruthy()
      expect(within(soon).getByText(/12–16 Nov 2026/)).toBeTruthy()
      expect(within(soon).getByText('In 10 days')).toBeTruthy()
    } finally {
      vi.useRealTimers()
    }
  })

  describe('archive, search and filter', () => {
    const trip = (id: string, title: string, destinationName?: string, archived = false) => ({
      ...summary(id, 'OWNER'),
      title,
      destinationName,
      archived,
    })

    beforeEach(() => {
      serveLists([
        trip('1', 'Spring in Kyoto', 'Kyoto, Japan'),
        trip('2', 'Lisbon weekend', 'Lisbon, Portugal'),
        trip('3', 'Tokyo food crawl', 'Tokyo, Japan', true),
      ])
      mock.put.mockResolvedValue({ data: {} })
    })

    it('shows active trips first and archived ones on their own tab, with counts', async () => {
      const user = await open()
      expect(screen.getByText('Spring in Kyoto')).toBeTruthy()
      expect(screen.queryByText('Tokyo food crawl')).toBeNull()
      expect(screen.getByRole('tab', { name: 'Active 2' })).toBeTruthy()
      await user.click(screen.getByRole('tab', { name: 'Archived 1' }))
      expect(screen.getByText('Tokyo food crawl')).toBeTruthy()
      expect(screen.queryByText('Spring in Kyoto')).toBeNull()
    })

    it('archives from the card menu, moving the card to the Archived tab', async () => {
      const user = await open()
      await user.click(menuOf('Lisbon weekend'))
      await user.click(screen.getByRole('menuitem', { name: 'Archive' }))
      expect(mock.put).toHaveBeenCalledWith('/itineraries/2/archive', { archived: true })
      expect(screen.queryByText('Lisbon weekend')).toBeNull()
      expect(screen.getByRole('tab', { name: 'Archived 2' })).toBeTruthy()
    })

    it('restores an archived trip', async () => {
      const user = await open()
      await user.click(screen.getByRole('tab', { name: 'Archived 1' }))
      await user.click(menuOf('Tokyo food crawl'))
      await user.click(screen.getByRole('menuitem', { name: 'Restore' }))
      expect(mock.put).toHaveBeenCalledWith('/itineraries/3/archive', { archived: false })
      expect(screen.getByText('Nothing archived.')).toBeTruthy()
    })

    it('puts the card back and says why when the server refuses', async () => {
      mock.put.mockRejectedValue(apiError('Not a member'))
      const user = await open()
      await user.click(menuOf('Lisbon weekend'))
      await user.click(screen.getByRole('menuitem', { name: 'Archive' }))
      expect(await screen.findByText('Not a member')).toBeTruthy()
      expect(screen.getByText('Lisbon weekend')).toBeTruthy()
    })

    it('searches by name or destination and clears the filters', async () => {
      const user = await open()
      await user.type(screen.getByLabelText('Search trips'), 'portugal')
      expect(screen.getByText('Lisbon weekend')).toBeTruthy()
      expect(screen.queryByText('Spring in Kyoto')).toBeNull()
      await user.clear(screen.getByLabelText('Search trips'))
      await user.type(screen.getByLabelText('Search trips'), 'zzz')
      expect(screen.getByText(/No trips match "zzz"/)).toBeTruthy()
      await user.click(screen.getByRole('button', { name: 'Clear filters' }))
      expect(screen.getByText('Spring in Kyoto')).toBeTruthy()
    })

    it('filters by a destination chip and toggles it off', async () => {
      const user = await open()
      await user.click(screen.getByRole('button', { name: 'Kyoto, Japan' }))
      expect(screen.queryByText('Lisbon weekend')).toBeNull()
      await user.click(screen.getByRole('button', { name: 'Kyoto, Japan' }))
      expect(screen.getByText('Lisbon weekend')).toBeTruthy()
    })
  })
})
