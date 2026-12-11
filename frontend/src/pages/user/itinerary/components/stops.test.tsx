import { DragDropContext } from '@hello-pangea/dnd'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { makeTrip } from '@/test/fixtures'
import { itWithJava, javaDto } from '@/test/javaContract'
import type { ItineraryDayResponse } from '@/types/itineraryTypes'
import AddStopForm from './AddStopForm'
import DayColumn from './DayColumn'

// The real search box needs Google Maps. This stand-in "picks" a place when clicked.
vi.mock('@/components/ui/LocationSearchInput', () => ({
  default: ({ onPlaceSelected }: { onPlaceSelected: (id: string, name: string) => void }) => (
    <button type="button" onClick={() => onPlaceSelected('place-x', 'Place X')}>pick place</button>
  ),
}))

function renderDay(props: Partial<React.ComponentProps<typeof DayColumn>> = {}, day: ItineraryDayResponse = makeTrip().days[0]) {
  const handlers = {
    onRemoveDay: vi.fn(),
    onAddStop: vi.fn(),
    onUpdateStop: vi.fn(),
    onRemoveStop: vi.fn(),
    onToggleAddStop: vi.fn(),
    onRestoreDay: vi.fn(),
    onRestoreStop: vi.fn(),
    onHardRemoveStop: vi.fn(),
  }
  const view = render(
    <DragDropContext onDragEnd={() => {}}>
      <DayColumn day={day} isAddStopOpen={false} {...handlers} {...props} />
    </DragDropContext>,
  )
  return { ...view, ...handlers, user: userEvent.setup() }
}

/** The card's buttons have icons but no names, so find them by icon. */
const iconButtons = (container: HTMLElement, icon: string) =>
  [...container.querySelectorAll(`svg.lucide-${icon}`)].map((svg) => svg.closest('button')!)

describe('add-stop form', () => {
  itWithJava('needs a place, then sends fields the server accepts', async () => {
    const onAddStop = vi.fn()
    const user = userEvent.setup()
    render(<AddStopForm dayId="day-1" onAddStop={onAddStop} onCancel={() => {}} />)
    await user.click(screen.getByText('pick place'))
    expect(screen.getByText('Selected: Place X')).toBeTruthy()
    await user.selectOptions(screen.getByRole('combobox'), 'LODGING')
    await user.click(screen.getByRole('button', { name: 'Add' }))

    const [dayId, payload] = onAddStop.mock.calls[0]
    expect(dayId).toBe('day-1')
    expect(payload).toMatchObject({ googlePlaceId: 'place-x', stopType: 'LODGING' })
    expect(javaDto('AddStopRequest').fields).toEqual(expect.arrayContaining(Object.keys(payload)))
  })

  it('does not submit without a place', async () => {
    const onAddStop = vi.fn()
    const alert = vi.fn()
    vi.stubGlobal('alert', alert)
    const { container } = render(<AddStopForm dayId="day-1" onAddStop={onAddStop} onCancel={() => {}} />)
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Add' }).disabled).toBe(true)
    container.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    expect(onAddStop).not.toHaveBeenCalled()
    expect(alert).toHaveBeenCalled()
  })

  it('can be cancelled', async () => {
    const onCancel = vi.fn()
    render(<AddStopForm dayId="day-1" onAddStop={() => {}} onCancel={onCancel} />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onCancel).toHaveBeenCalled()
  })
})

describe('day and stop cards', () => {
  it('shows name, order, type, times, cost and notes', () => {
    renderDay()
    for (const text of ['Name a', 'Name b', '9:00 AM → 10:00 AM', '$20.00', 'Bring cash', 'Day 1', 'Sun, Dec 20']) {
      expect(screen.getByText(text)).toBeTruthy()
    }
    expect(screen.getAllByText('attraction')).toHaveLength(2)
  })

  it('falls back to the place id when there is no name', () => {
    const day = makeTrip().days[0]
    day.stops = [{ ...day.stops[0], locationName: undefined, departureTime: null, arrivalTime: '13:05' }]
    renderDay({}, day)
    expect(screen.getByText('Place: place-a')).toBeTruthy()
    expect(screen.getByText('1:05 PM → —')).toBeTruthy()
  })

  it('marks user changes as Unsaved and AI changes with a sparkle', () => {
    renderDay({ modifiedStops: { a: { isUserModified: true }, b: { isAiModified: true } } })
    expect(screen.getAllByText('Unsaved')).toHaveLength(1)
    expect(screen.getAllByTitle('AI Suggested')).toHaveLength(1)
  })

  it('asks before deleting a stop when Draft Mode is off', async () => {
    const { container, onRemoveStop, user } = renderDay()
    await user.click(iconButtons(container, 'trash-2')[0])
    expect(onRemoveStop).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Delete' }))
    expect(onRemoveStop).toHaveBeenCalledWith('a')
  })

  it('deletes without asking in Draft Mode, for stops and days', async () => {
    const { container, onRemoveStop, onRemoveDay, user } = renderDay({ isDraftMode: true })
    await user.click(iconButtons(container, 'trash-2')[0])
    await user.click(screen.getByRole('button', { name: 'Remove' }))
    expect(onRemoveStop).toHaveBeenCalledWith('a')
    expect(onRemoveDay).toHaveBeenCalledWith('day-1')
  })

  it('asks before removing a day, and cancel keeps it', async () => {
    const { onRemoveDay, user } = renderDay()
    await user.click(screen.getByRole('button', { name: 'Remove' }))
    await user.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onRemoveDay).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Remove' }))
    await user.click(screen.getByRole('button', { name: 'Delete' }))
    expect(onRemoveDay).toHaveBeenCalledWith('day-1')
  })

  it('offers restore or delete on a removed stop', async () => {
    const day = makeTrip().days[0]
    day.stops[0].isDraftDeleted = true
    const { onRestoreStop, onHardRemoveStop, user } = renderDay({ isDraftMode: true }, day)
    await user.click(screen.getByRole('button', { name: 'Restore' }))
    await user.click(screen.getByRole('button', { name: 'Delete' }))
    expect(onRestoreStop).toHaveBeenCalledWith('a')
    expect(onHardRemoveStop).toHaveBeenCalledWith('a')
  })

  it('offers restore on a removed day', async () => {
    const { onRestoreDay, user } = renderDay({}, { ...makeTrip().days[0], isDraftDeleted: true })
    await user.click(screen.getByRole('button', { name: 'Restore Day 1' }))
    expect(onRestoreDay).toHaveBeenCalledWith('day-1')
  })

  itWithJava('edits a stop: filled with current values, sends fields the server accepts', async () => {
    const { container, onUpdateStop, user } = renderDay()
    await user.click(iconButtons(container, 'pencil')[0])
    expect(screen.getByDisplayValue('09:00')).toBeTruthy()
    const cost = screen.getByDisplayValue('20')
    await user.clear(cost)
    await user.type(cost, '45.5')
    await user.click(screen.getByRole('button', { name: 'Save Changes' }))

    const [stopId, payload] = onUpdateStop.mock.calls[0]
    expect(stopId).toBe('a')
    expect(payload).toEqual({ stopType: 'ATTRACTION', arrivalTime: '09:00', departureTime: '10:00', estimatedCost: 45.5, userNotes: 'Bring cash' })
    expect(javaDto('UpdateStopRequest').fields).toEqual(expect.arrayContaining(Object.keys(payload)))
  })

  it('shows a hint for an empty day and opens the add form on request', async () => {
    const { onToggleAddStop, user } = renderDay({}, makeTrip().days[1])
    expect(screen.getByText(/No stops yet/)).toBeTruthy()
    await user.click(screen.getByRole('button', { name: '+ Stop' }))
    expect(onToggleAddStop).toHaveBeenCalled()
  })

  it('[Bug #35] a stop can be dropped onto an empty day', () => {
    const { container } = renderDay({}, makeTrip().days[1])
    expect(container.querySelector('[data-rfd-droppable-id="day-2"]')).not.toBeNull()
  })
})
