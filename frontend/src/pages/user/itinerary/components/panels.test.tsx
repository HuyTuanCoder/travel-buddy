import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/services/api'
import { serveTrip } from '@/test/apiMock'
import { FakeEventSource, installFakeStream } from '@/test/fakeEventSource'
import { makeMembers, makeTrip } from '@/test/fixtures'
import { useAIChat } from '../hooks/useAIChat'
import AIChatPanel from './AIChatPanel'
import MemberPanel from './MemberPanel'

vi.mock('@/services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

describe('member panel', () => {
  function renderPanel() {
    const handlers = { onInvite: vi.fn(), onRemoveMember: vi.fn(), onUpdateRole: vi.fn(), onTransferOwnership: vi.fn() }
    render(<MemberPanel members={makeMembers()} {...handlers} />)
    return { ...handlers, user: userEvent.setup() }
  }

  it('lists members and pending invitations, with no remove button for the owner', () => {
    renderPanel()
    expect(screen.getByText('owner-1')).toBeTruthy()
    expect(screen.getByText('pending-1')).toBeTruthy()
    expect(screen.getAllByRole('button', { name: /^Remove / })).toHaveLength(1)
  })

  it('shows names with the email underneath, falling back to the email and then the id', () => {
    const members = makeMembers()
    members.members[0] = { ...members.members[0], displayName: 'Nhu Dinh', email: 'nhu@example.com' }
    members.members[1] = { ...members.members[1], displayName: null, email: 'alex@example.com' }
    members.pendingInvitations[0] = { ...members.pendingInvitations[0], displayName: 'Sam', email: 'sam@example.com' }
    render(<MemberPanel members={members} onInvite={vi.fn()} onRemoveMember={vi.fn()} onUpdateRole={vi.fn()} onTransferOwnership={vi.fn()} />)
    expect(screen.getByText('Nhu Dinh')).toBeTruthy()
    expect(screen.getByText('nhu@example.com')).toBeTruthy()
    expect(screen.getByText('alex@example.com')).toBeTruthy()
    expect(screen.getByText('Sam')).toBeTruthy()
    expect(screen.queryByText('owner-1')).toBeNull()
  })

  it('invites with the trimmed email, ignoring a blank one', async () => {
    const { onInvite, user } = renderPanel()
    const input = screen.getByLabelText('Email of the person to invite')
    await user.type(input, '   ')
    await user.click(screen.getByRole('button', { name: 'Send invite' }))
    expect(onInvite).not.toHaveBeenCalled()
    await user.clear(input)
    await user.type(input, ' friend@example.com ')
    await user.click(screen.getByRole('button', { name: 'Send invite' }))
    expect(onInvite).toHaveBeenCalledWith('friend@example.com', 'VIEWER')
  })

  it('offers your own row Leave trip instead of Remove, even when the owner-only controls are greyed out', async () => {
    const confirm = vi.fn().mockReturnValue(true)
    vi.stubGlobal('confirm', confirm)
    const handlers = { onInvite: vi.fn(), onRemoveMember: vi.fn(), onUpdateRole: vi.fn(), onTransferOwnership: vi.fn() }
    render(<MemberPanel members={makeMembers()} {...handlers} currentUserId="editor-1" ownerOnlyReason="Only the owner can do this" />)
    expect(screen.getByText('(you)')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /^Remove / })).toBeNull()
    const leave = screen.getByRole('button', { name: 'Leave trip' }) as HTMLButtonElement
    expect(leave.disabled).toBe(false)
    await userEvent.setup().click(leave)
    expect(handlers.onRemoveMember).toHaveBeenCalledWith('editor-1')
  })

  it('does not leave when the confirmation is declined, and the owner never sees Leave trip', async () => {
    vi.stubGlobal('confirm', vi.fn().mockReturnValue(false))
    const handlers = { onInvite: vi.fn(), onRemoveMember: vi.fn(), onUpdateRole: vi.fn(), onTransferOwnership: vi.fn() }
    const { unmount } = render(<MemberPanel members={makeMembers()} {...handlers} currentUserId="editor-1" />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Leave trip' }))
    expect(handlers.onRemoveMember).not.toHaveBeenCalled()
    unmount()
    render(<MemberPanel members={makeMembers()} {...handlers} currentUserId="owner-1" />)
    expect(screen.queryByRole('button', { name: 'Leave trip' })).toBeNull()
  })

  it('greys out inviting and managing members for anyone but the owner', async () => {
    const handlers = { onInvite: vi.fn(), onRemoveMember: vi.fn(), onUpdateRole: vi.fn(), onTransferOwnership: vi.fn() }
    render(<MemberPanel members={makeMembers()} {...handlers} ownerOnlyReason="Only the owner can do this" />)
    expect((screen.getByRole('button', { name: 'Send invite' }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByLabelText('Email of the person to invite') as HTMLInputElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: /^Remove / }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: 'Make Owner' }) as HTMLButtonElement).disabled).toBe(true)
    expect(screen.getAllByTitle('Only the owner can do this').length).toBeGreaterThan(2)
  })

  it('changes a role', async () => {
    const { onUpdateRole, user } = renderPanel()
    await user.selectOptions(screen.getByDisplayValue('EDITOR'), 'VIEWER')
    expect(onUpdateRole).toHaveBeenCalledWith('editor-1', 'VIEWER')
  })

  it('removes or promotes only after confirmation', async () => {
    const confirm = vi.fn().mockReturnValue(false)
    vi.stubGlobal('confirm', confirm)
    const { onRemoveMember, onTransferOwnership, user } = renderPanel()
    const press = async () => {
      await user.click(screen.getByRole('button', { name: /^Remove / }))
      await user.click(screen.getByRole('button', { name: 'Make Owner' }))
    }
    await press()
    expect(onRemoveMember).not.toHaveBeenCalled()
    expect(onTransferOwnership).not.toHaveBeenCalled()
    confirm.mockReturnValue(true)
    await press()
    expect(onRemoveMember).toHaveBeenCalledWith('editor-1')
    expect(onTransferOwnership).toHaveBeenCalledWith('editor-1')
  })
})

describe('AI chat panel', () => {
  let mock: ReturnType<typeof serveTrip>

  beforeEach(() => {
    vi.resetAllMocks()
    vi.spyOn(console, 'log').mockImplementation(() => {})
    Element.prototype.scrollIntoView = vi.fn()
    mock = serveTrip(api)
    installFakeStream()
  })

  // The page owns the chat connection and hands it to the panel
  function Chat() {
    const chat = useAIChat('trip-1')
    return <AIChatPanel chat={chat} workspaceDraft={makeTrip({ days: [] })} modifiedStops={{}} isDraftMode={false} />
  }

  async function renderChat() {
    render(<Chat />)
    await act(async () => {})
    return { user: userEvent.setup(), box: screen.getByRole<HTMLTextAreaElement>('textbox') }
  }

  it('greets an empty chat, sends on Enter and keeps Shift+Enter as a new line', async () => {
    const { user, box } = await renderChat()
    expect(screen.getByText(/I can help you brainstorm/)).toBeTruthy()
    await user.type(box, 'line one{Shift>}{Enter}{/Shift}line two')
    expect(mock.post).not.toHaveBeenCalled()
    await user.type(box, '{Enter}')
    expect(mock.post.mock.calls[0][1].message).toBe('line one\nline two')
    expect(box.value).toBe('')
  })

  it('shows the reasoning and locks the box while the AI works', async () => {
    const { box } = await renderChat()
    act(() => FakeEventSource.latest.emit('thought', 'Searching places'))
    expect(screen.getByText(/Searching places/)).toBeTruthy()
    expect(box.disabled).toBe(true)
    act(() => FakeEventSource.latest.emit('token', '**Done**'))
    act(() => FakeEventSource.latest.emit('done'))
    expect(screen.getByText('Done').tagName).toBe('STRONG')
    expect(box.disabled).toBe(false)
  })
})
