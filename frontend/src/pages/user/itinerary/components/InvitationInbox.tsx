import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import type { PendingInvitationResponse } from '@/types/itineraryTypes'

// ==================== Props ====================

interface InvitationInboxProps {
  invitations: PendingInvitationResponse[]
  /** The invitation being answered right now, so its buttons wait instead of double-sending */
  respondingId: string | null
  onRespond: (invitationId: string, action: 'ACCEPTED' | 'DECLINED') => void
}

const roleLabel: Record<string, string> = { EDITOR: 'editor', VIEWER: 'viewer' }

// ==================== Component ====================

/** Trips other people invited this person to, shown above their own trips until they answer. */
export default function InvitationInbox({ invitations, respondingId, onRespond }: InvitationInboxProps) {
  if (invitations.length === 0) return null

  return (
    <section aria-label="Trip invitations" className="mb-8 space-y-3">
      <h2 className="text-sm font-semibold text-slate-700">
        Invitations <span className="text-slate-400">({invitations.length})</span>
      </h2>
      <ul className="space-y-2">
        {invitations.map((invite) => {
          const busy = respondingId === invite.id
          return (
            <li
              key={invite.id}
              className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-blue-200 bg-blue-50/60 px-4 py-3"
            >
              <p className="min-w-0 text-sm text-slate-700">
                <span className="font-semibold">{invite.inviterName ?? 'Someone'}</span> invited you to{' '}
                <span className="font-semibold">{invite.itineraryTitle}</span>{' '}
                <Badge variant="outline" className="ml-1 text-[10px] bg-white text-slate-600">
                  as {roleLabel[invite.role] ?? invite.role.toLowerCase()}
                </Badge>
              </p>
              <div className="flex gap-2">
                <Button size="sm" disabled={busy} onClick={() => onRespond(invite.id, 'ACCEPTED')}>
                  Accept
                </Button>
                <Button size="sm" variant="outline" disabled={busy} onClick={() => onRespond(invite.id, 'DECLINED')}>
                  Decline
                </Button>
              </div>
            </li>
          )
        })}
      </ul>
    </section>
  )
}
