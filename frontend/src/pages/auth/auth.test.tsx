import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import RootLayout from '@/components/layout/RootLayout'
import ProtectedRoute from '@/components/ProtectedRoute'
import { AuthProvider } from '@/contexts/AuthContext'
import { useAuth } from '@/contexts/useAuth'
import UserProfilePage from '@/pages/user/profile/UserProfilePage'
import api from '@/services/api'
import { apiError } from '@/test/apiMock'
import { SESSION_EXPIRED } from '@/utils/session'
import LoginPage from './LoginPage'
import RegisterPage from './RegisterPage'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

const mock = vi.mocked(api)

beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(console, 'log').mockImplementation(() => {})
  mock.post.mockResolvedValue({ data: { accessToken: 'tok' } })
})

function open(path: string) {
  render(
    <AuthProvider>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route element={<RootLayout />}>
            <Route path="/" element={<p>home</p>} />
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route element={<ProtectedRoute />}>
              <Route path="/profile" element={<UserProfilePage />} />
            </Route>
          </Route>
        </Routes>
      </MemoryRouter>
    </AuthProvider>,
  )
  return userEvent.setup()
}

const signedIn = () => {
  localStorage.setItem('access_token', 'tok')
  localStorage.setItem('auth_user', JSON.stringify({ email: 'me@example.com' }))
}

async function submit(user: ReturnType<typeof userEvent.setup>, button: string) {
  await user.type(screen.getByLabelText('Email'), 'me@example.com')
  await user.type(screen.getByLabelText('Password'), 'secret-password')
  await user.click(screen.getByRole('button', { name: button }))
}

describe.each([
  ['/login', 'Sign in', '/auth/login', 'Unable to sign in. Try again.'],
  ['/register', 'Create account', '/auth/register', 'Unable to create account. Try again.'],
])('%s', (path, button, endpoint, fallback) => {
  it('signs in and goes to the profile', async () => {
    const user = open(path)
    await submit(user, button)
    expect(mock.post).toHaveBeenCalledWith(endpoint, { email: 'me@example.com', password: 'secret-password' })
    expect(await screen.findByText('You are signed in')).toBeTruthy()
    expect(localStorage.getItem('access_token')).toBe('tok')
  })

  it('shows the server message on failure', async () => {
    mock.post.mockRejectedValue(apiError('Wrong password'))
    await submit(open(path), button)
    expect(await screen.findByText('Wrong password')).toBeTruthy()
    expect(localStorage.getItem('access_token')).toBeNull()
  })

  it('rejects a reply without a token', async () => {
    mock.post.mockResolvedValue({ data: {} })
    await submit(open(path), button)
    expect(await screen.findByText('Missing access token from server response.')).toBeTruthy()
  })

  it('shows a general message when there is none', async () => {
    mock.post.mockRejectedValue({ response: { data: {} } })
    await submit(open(path), button)
    expect(await screen.findByText(fallback)).toBeTruthy()
  })

  it('[Bug #39] the password is not written to the console', async () => {
    await submit(open(path), button)
    expect(JSON.stringify(vi.mocked(console.log).mock.calls)).not.toContain('secret-password')
  })
})

describe('sign-in state', () => {
  it('sends signed-out visitors to login', () => {
    open('/profile')
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeTruthy()
    expect(screen.getByText('Sign Up Free')).toBeTruthy()
  })

  it('is restored from browser storage', () => {
    signedIn()
    open('/profile')
    expect(screen.getByText('You are signed in')).toBeTruthy()
    expect(screen.getAllByText('me@example.com')).toHaveLength(2)
  })

  it('[Bug #38] returns to login when the server rejects the token', () => {
    signedIn()
    open('/profile')
    act(() => { window.dispatchEvent(new Event(SESSION_EXPIRED)) })
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeTruthy()
    expect(localStorage.getItem('access_token')).toBeNull()
  })

  it('is cleared by Sign out in the top bar', async () => {
    signedIn()
    const user = open('/profile')
    await user.click(screen.getByTitle('Sign Out'))
    expect(localStorage.getItem('access_token')).toBeNull()
    expect(localStorage.getItem('auth_user')).toBeNull()
  })

  it('is cleared by Sign out on the profile page', async () => {
    signedIn()
    const user = open('/profile')
    await user.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeTruthy()
  })

  it('cannot be read outside its provider', () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    const Bare = () => <>{useAuth().accessToken}</>
    expect(() => render(<Bare />)).toThrow('useAuth must be used within AuthProvider')
  })

  it('[Bug #37] damaged browser storage does not crash the app', () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    localStorage.setItem('auth_user', '{not json')
    expect(() => open('/')).not.toThrow()
  })
})
