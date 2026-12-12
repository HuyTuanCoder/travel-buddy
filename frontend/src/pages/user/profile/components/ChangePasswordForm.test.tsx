import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { apiError } from '@/test/apiMock'
import ChangePasswordForm from './ChangePasswordForm'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

const mock = vi.mocked(api)

beforeEach(() => {
  vi.resetAllMocks()
  mock.put.mockResolvedValue({ data: {} })
})

async function fill(current: string, next: string, confirm = next) {
  const user = userEvent.setup()
  render(<ChangePasswordForm />)
  await user.type(screen.getByLabelText('Current password'), current)
  await user.type(screen.getByLabelText('New password'), next)
  await user.type(screen.getByLabelText('Confirm new password'), confirm)
  await user.click(screen.getByRole('button', { name: 'Change password' }))
}

describe('change password', () => {
  it('sends both passwords, says it worked and clears the form', async () => {
    await fill('old-password', 'brand-new-pass')

    expect(mock.put).toHaveBeenCalledWith('/auth/password', { currentPassword: 'old-password', newPassword: 'brand-new-pass' })
    expect((await screen.findByRole('status')).textContent).toBe('Your password is changed.')
    expect((screen.getByLabelText('Current password') as HTMLInputElement).value).toBe('')
    expect((screen.getByLabelText('New password') as HTMLInputElement).value).toBe('')
  })

  it('does not send two new passwords that differ', async () => {
    await fill('old-password', 'brand-new-pass', 'brand-new-pasS')

    expect(screen.getByRole('alert').textContent).toBe('The two new passwords do not match.')
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('does not send a new password shorter than 8', async () => {
    await fill('old-password', 'short')

    expect(screen.getByRole('alert').textContent).toBe('Use at least 8 characters.')
    expect(mock.put).not.toHaveBeenCalled()
  })

  it('shows the server message for a wrong current password and keeps what was typed', async () => {
    mock.put.mockRejectedValue(apiError('Current password is incorrect.'))
    await fill('guess-guess', 'brand-new-pass')

    expect((await screen.findByRole('alert')).textContent).toBe('Current password is incorrect.')
    expect(screen.queryByRole('status')).toBeNull()
    expect((screen.getByLabelText('New password') as HTMLInputElement).value).toBe('brand-new-pass')
  })

  it('shows a general message when the server gives none', async () => {
    mock.put.mockRejectedValue({ response: { data: {} } })
    await fill('old-password', 'brand-new-pass')

    expect(await screen.findByText('Unable to change the password. Try again.')).toBeTruthy()
  })

  it('does not write the passwords to the console', async () => {
    const log = vi.spyOn(console, 'log').mockImplementation(() => {})
    await fill('old-password', 'brand-new-pass')
    await screen.findByRole('status')

    expect(JSON.stringify(log.mock.calls)).not.toMatch(/old-password|brand-new-pass/)
  })
})
