import { act, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { AuthProvider } from './AuthContext'
import { useAuth } from './useAuth'
import { CurrentUserProvider } from './CurrentUserContext'
import { useCurrentUser } from './useCurrentUser'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

const mock = vi.mocked(api)

function Probe() {
  const { profile } = useCurrentUser()
  const { setAuth, clearAuth } = useAuth()
  return (
    <>
      <p>{profile ? `${profile.displayName} (${profile.id})` : 'no profile'}</p>
      <button onClick={() => setAuth('token-1', { email: 'nhu@example.com' })}>sign in</button>
      <button onClick={clearAuth}>sign out</button>
    </>
  )
}

const renderProbe = () =>
  render(
    <AuthProvider>
      <CurrentUserProvider>
        <Probe />
      </CurrentUserProvider>
    </AuthProvider>,
  )

beforeEach(() => {
  vi.resetAllMocks()
  localStorage.clear()
})

describe('current user', () => {
  it('has no profile and asks for none while signed out', async () => {
    renderProbe()
    await act(async () => {})
    expect(screen.getByText('no profile')).toBeTruthy()
    expect(mock.get).not.toHaveBeenCalled()
  })

  it('loads the profile after sign-in and drops it on sign-out', async () => {
    mock.get.mockResolvedValue({ data: { id: 'u1', displayName: 'Nhu', email: 'nhu@example.com' } })
    renderProbe()

    await act(async () => screen.getByText('sign in').click())
    expect(await screen.findByText('Nhu (u1)')).toBeTruthy()
    expect(mock.get).toHaveBeenCalledWith('/users/me')

    await act(async () => screen.getByText('sign out').click())
    await waitFor(() => expect(screen.getByText('no profile')).toBeTruthy())
  })

  it('stays without a profile when user-service cannot be reached', async () => {
    mock.get.mockRejectedValue({ response: { data: { message: 'down' } } })
    renderProbe()
    await act(async () => screen.getByText('sign in').click())
    await waitFor(() => expect(mock.get).toHaveBeenCalled())
    expect(screen.getByText('no profile')).toBeTruthy()
  })
})
