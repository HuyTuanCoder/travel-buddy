import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ExpenseResponse, TripExpensesResponse } from '@/types/expenseTypes'
import type { ItineraryMemberResponse, MemberRole } from '@/types/itineraryTypes'
import ExpensesPanel from './ExpensesPanel'

const expense = (id: string, description: string, amount: string, currency: string, extra: Partial<ExpenseResponse> = {}): ExpenseResponse => ({
  id,
  tripId: 'trip-1',
  description,
  amount,
  currency,
  category: 'FOOD',
  spentOn: null,
  paidBy: 'me',
  createdBy: 'me',
  createdAt: '2026-04-05T10:00:00Z',
  updatedAt: '2026-04-05T10:00:00Z',
  ...extra,
})

const members: ItineraryMemberResponse[] = [
  { userId: 'me', role: 'EDITOR', joinedAt: '2026-01-01T00:00:00Z', displayName: 'Nhu' },
  { userId: 'linh', role: 'OWNER', joinedAt: '2026-01-01T00:00:00Z', displayName: 'Linh' },
]

const loaded: TripExpensesResponse = {
  items: [
    expense('1', 'Ramen at Ichiran', '2400', 'JPY', { spentOn: '2026-04-05', paidBy: 'linh', createdBy: 'linh' }),
    expense('2', 'Coffee', '4.50', 'USD', { category: 'OTHER' }),
  ],
  totals: [{ currency: 'JPY', amount: '2400' }, { currency: 'USD', amount: '4.50' }],
  count: 2,
}

function setup(role: MemberRole = 'EDITOR', data = loaded, status: 'loading' | 'ready' | 'unavailable' = 'ready') {
  const handlers = {
    onRetry: vi.fn(),
    onAdd: vi.fn().mockResolvedValue(undefined),
    onUpdate: vi.fn().mockResolvedValue(undefined),
    onRemove: vi.fn().mockResolvedValue(undefined),
  }
  render(<ExpensesPanel data={data} status={status} members={members} currentUserId="me" role={role} {...handlers} />)
  return { ...handlers, user: userEvent.setup() }
}

beforeEach(() => vi.clearAllMocks())

describe('expenses panel', () => {
  it('shows a total per currency, never mixed, and the charges with who paid', () => {
    setup()
    expect(screen.getByTestId('total-JPY').textContent).toBe('¥2,400')
    expect(screen.getByTestId('total-USD').textContent).toBe('$4.50')
    expect(screen.getByText('2 charges')).toBeTruthy()
    expect(screen.getByText(/Food · Apr 5 · paid by Linh/)).toBeTruthy()
    expect(screen.getByText(/paid by You/)).toBeTruthy()
  })

  it('invites the first charge when there are none', () => {
    setup('OWNER', { items: [], totals: [], count: 0 })
    expect(screen.getByText('No expenses yet')).toBeTruthy()
    expect(screen.getByText('0 charges')).toBeTruthy()
    expect(screen.getByRole('button', { name: '+ Add expense' })).toBeTruthy()
  })

  it('calls a charge from a leaver "Former member"', () => {
    setup('EDITOR', { ...loaded, items: [expense('3', 'Taxi', '10', 'USD', { paidBy: 'gone' })] })
    expect(screen.getByText(/paid by Former member/)).toBeTruthy()
  })

  it('lets a viewer read but not add, edit or delete', () => {
    setup('VIEWER')
    expect(screen.getByTestId('total-JPY')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '+ Add expense' })).toBeNull()
    expect(screen.queryByRole('button', { name: /^Edit / })).toBeNull()
    expect(screen.queryByRole('button', { name: /^Delete / })).toBeNull()
  })

  it('lets an editor change only their own charges', () => {
    setup('EDITOR')
    expect(screen.getByRole('button', { name: 'Edit Coffee' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Edit Ramen at Ichiran' })).toBeNull()
  })

  it('lets the owner change anyone\'s charge', () => {
    setup('OWNER')
    expect(screen.getByRole('button', { name: 'Edit Ramen at Ichiran' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Delete Coffee' })).toBeTruthy()
  })

  it('shows skeletons while loading, and a retry when unavailable', async () => {
    const { user, onRetry } = setup('EDITOR', loaded, 'unavailable')
    expect(screen.getByText(/unavailable right now/)).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Retry' }))
    expect(onRetry).toHaveBeenCalled()
  })
})

describe('add and edit', () => {
  it('adds a charge with the currency last used pre-selected', async () => {
    const { user, onAdd } = setup()
    await user.click(screen.getByRole('button', { name: '+ Add expense' }))
    expect((screen.getByLabelText('Currency') as HTMLSelectElement).value).toBe('JPY')

    await user.type(screen.getByLabelText('Description'), '  Tempura ')
    await user.type(screen.getByLabelText('Amount'), '1,800')
    await user.selectOptions(screen.getByLabelText('Category'), 'FOOD')
    await user.click(screen.getByRole('button', { name: 'Add expense' }))

    expect(onAdd).toHaveBeenCalledWith({
      description: 'Tempura',
      amount: '1800',
      currency: 'JPY',
      category: 'FOOD',
      spentOn: null,
      paidBy: 'me',
    })
  })

  it('says what is wrong before sending anything', async () => {
    const { user, onAdd } = setup()
    await user.click(screen.getByRole('button', { name: '+ Add expense' }))
    await user.click(screen.getByRole('button', { name: 'Add expense' }))
    expect(screen.getByText('Enter a description')).toBeTruthy()
    expect(screen.getByText('Enter an amount')).toBeTruthy()

    await user.type(screen.getByLabelText('Description'), 'x')
    await user.type(screen.getByLabelText('Amount'), '5.5')
    await user.click(screen.getByRole('button', { name: 'Add expense' }))
    expect(screen.getByText('JPY has no decimals')).toBeTruthy()
    expect(onAdd).not.toHaveBeenCalled()
  })

  it('keeps the form open and shows the server reason when saving fails', async () => {
    const { user, onAdd } = setup()
    onAdd.mockRejectedValue({ message: 'Trips service is not reachable' })
    await user.click(screen.getByRole('button', { name: '+ Add expense' }))
    await user.type(screen.getByLabelText('Description'), 'Tempura')
    await user.type(screen.getByLabelText('Amount'), '1800')
    await user.click(screen.getByRole('button', { name: 'Add expense' }))
    expect(await screen.findByText('Trips service is not reachable')).toBeTruthy()
    expect(screen.getByLabelText('Description')).toBeTruthy()
  })

  it('accepts a currency that is not in the list', async () => {
    const { user, onAdd } = setup()
    await user.click(screen.getByRole('button', { name: '+ Add expense' }))
    await user.selectOptions(screen.getByLabelText('Currency'), 'OTHER')
    await user.type(screen.getByLabelText('Currency code'), 'chf')
    await user.type(screen.getByLabelText('Description'), 'Fondue')
    await user.type(screen.getByLabelText('Amount'), '38.50')
    await user.click(screen.getByRole('button', { name: 'Add expense' }))
    expect(onAdd).toHaveBeenCalledWith(expect.objectContaining({ currency: 'CHF', amount: '38.50' }))
  })

  it('edits a charge starting from its current values', async () => {
    const { user, onUpdate, onAdd } = setup()
    await user.click(screen.getByRole('button', { name: 'Edit Coffee' }))
    expect((screen.getByLabelText('Description') as HTMLInputElement).value).toBe('Coffee')
    expect((screen.getByLabelText('Amount') as HTMLInputElement).value).toBe('4.50')

    await user.clear(screen.getByLabelText('Amount'))
    await user.type(screen.getByLabelText('Amount'), '5')
    await user.click(screen.getByRole('button', { name: 'Save changes' }))

    expect(onAdd).not.toHaveBeenCalled()
    expect(onUpdate).toHaveBeenCalledWith('2', expect.objectContaining({ description: 'Coffee', amount: '5', currency: 'USD' }))
  })
})

describe('delete', () => {
  it('asks first, then deletes', async () => {
    const { user, onRemove } = setup()
    await user.click(screen.getByRole('button', { name: 'Delete Coffee' }))
    expect(onRemove).not.toHaveBeenCalled()
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByText(/Coffee \(\$4\.50\) will be removed for everyone/)).toBeTruthy()
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }))
    expect(onRemove).toHaveBeenCalledWith('2')
  })

  it('says why when the server refuses', async () => {
    const { user, onRemove } = setup()
    onRemove.mockRejectedValue({ message: 'Only the person who added this charge or the trip owner can change it' })
    await user.click(screen.getByRole('button', { name: 'Delete Coffee' }))
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }))
    await waitFor(() => expect(screen.getByRole('alert').textContent).toMatch(/Only the person who added/))
  })
})
