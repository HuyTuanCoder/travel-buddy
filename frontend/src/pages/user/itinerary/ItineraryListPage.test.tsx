import { act, render, screen, waitFor } from '@testing-library/react'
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

beforeEach(() => {
  vi.resetAllMocks()
  mock.get.mockResolvedValue({ data: [summary('1', 'OWNER'), summary('2', 'VIEWER')] })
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

  it('invites you to create a first trip when there are none', async () => {
    mock.get.mockResolvedValue({ data: [] })
    await open()
    expect(screen.getByText('No trips yet')).toBeTruthy()
  })

  it('shows why the list could not load', async () => {
    mock.get.mockRejectedValue(apiError('Server down'))
    await open()
    expect(screen.getByText('Server down')).toBeTruthy()
  })
})
