import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError } from '@/test/apiMock'
import ItineraryListPage from './ItineraryListPage'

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
