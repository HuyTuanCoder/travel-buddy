import React, { useState } from 'react'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Separator } from '@/components/ui/separator'
import Gated from './Gated'
import type {
  CollaborationMode,
  MemberListResponse,
  MemberRole,
} from '@/types/itineraryTypes'

// ==================== Props ====================

interface MemberPanelProps {
  members: MemberListResponse
  onInvite: (userId: string, role: MemberRole) => void
  onRemoveMember: (userId: string) => void
  onUpdateRole: (userId: string, role: string) => void
  onTransferOwnership: (userId: string) => void
  /** Set when the person is not the owner: inviting and managing members grey out, with this as the hover reason */
  ownerOnlyReason?: string | null
  collaborationMode?: CollaborationMode
  onChangeCollaborationMode?: (mode: CollaborationMode) => void
}

// ==================== Role badge colors ====================

const roleStyles: Record<string, string> = {
  OWNER: 'bg-blue-50 text-blue-700 border-blue-200',
  EDITOR: 'bg-violet-50 text-violet-700 border-violet-200',
  VIEWER: 'bg-slate-50 text-slate-500 border-slate-200',
}

// ==================== Component ====================

export default function MemberPanel({ members, onInvite, onRemoveMember, onUpdateRole, onTransferOwnership, ownerOnlyReason, collaborationMode, onChangeCollaborationMode }: MemberPanelProps) {
  // Local state for the invite form — simple enough to live here
  const [inviteUserId, setInviteUserId] = useState('')
  const [inviteRole, setInviteRole] = useState<MemberRole>('VIEWER')

  const handleInviteSubmit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!inviteUserId.trim()) return
    onInvite(inviteUserId.trim(), inviteRole)
    setInviteUserId('')
  }

  return (
    <div className="rounded-2xl border border-slate-200 bg-white p-5 space-y-5 overflow-x-hidden">
      <h3 className="text-sm font-semibold text-slate-700 uppercase tracking-wider">
        Members
      </h3>

      {/* --- How editors work on this trip --- */}
      {collaborationMode && onChangeCollaborationMode && (
        <div className="space-y-2">
          <p className="text-xs font-medium text-slate-600 uppercase tracking-wider">Editors</p>
          <Gated reason={ownerOnlyReason} className="block">
            <select
              aria-label="How editors work on this trip"
              value={collaborationMode}
              onChange={(e) => onChangeCollaborationMode(e.target.value as CollaborationMode)}
              disabled={!!ownerOnlyReason}
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-blue-200 disabled:opacity-50 disabled:cursor-not-allowed"
            >
              <option value="OPEN">Open: editors change the trip directly</option>
              <option value="REVIEW">Review: editors suggest, only you change the trip</option>
            </select>
          </Gated>
          <Separator />
        </div>
      )}

      {/* --- Confirmed members list --- */}
      <div className="space-y-3">
        {members.members.map((member) => (
          <div
            key={member.userId}
            className="group flex flex-wrap items-center justify-between gap-2"
          >
            <div className="flex items-center gap-2 min-w-0">
              {/* Avatar placeholder — will integrate with user service later */}
              <div className="h-8 w-8 shrink-0 rounded-full bg-slate-100 flex items-center justify-center text-xs font-semibold text-slate-500">
                {member.userId.slice(0, 2).toUpperCase()}
              </div>
              <span className="text-sm text-slate-700 truncate">
                {member.userId}
              </span>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {member.role !== 'OWNER' ? (
                <Gated reason={ownerOnlyReason}>
                  <select
                    value={member.role}
                    onChange={(e) => onUpdateRole(member.userId, e.target.value)}
                    disabled={!!ownerOnlyReason}
                    className={`text-[10px] font-semibold uppercase tracking-wider rounded-full px-2 py-0.5 border outline-none disabled:opacity-50 disabled:cursor-not-allowed ${roleStyles[member.role] ?? ''}`}
                  >
                    <option value="EDITOR">EDITOR</option>
                    <option value="VIEWER">VIEWER</option>
                  </select>
                </Gated>
              ) : (
                <Badge
                  variant="outline"
                  className={`text-[10px] ${roleStyles[member.role] ?? ''}`}
                >
                  owner
                </Badge>
              )}

              {/* Show Transfer Ownership button only if looking at an EDITOR */}
              {member.role === 'EDITOR' && (
                <Gated reason={ownerOnlyReason}>
                  <Button
                    variant="ghost"
                    size="sm"
                    className="h-6 px-2 text-[10px] opacity-0 group-hover:opacity-100 transition-opacity text-blue-600 hover:text-blue-700 bg-blue-50"
                    disabled={!!ownerOnlyReason}
                    onClick={() => {
                      if (window.confirm(`Are you sure you want to transfer ownership to ${member.userId}? You will be demoted to an EDITOR.`)) {
                        onTransferOwnership(member.userId)
                      }
                    }}
                  >
                    Make Owner
                  </Button>
                </Gated>
              )}

              {member.role !== 'OWNER' && (
                <Gated reason={ownerOnlyReason}>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-6 w-6 opacity-0 group-hover:opacity-100 transition-opacity text-red-400 hover:text-red-600"
                    disabled={!!ownerOnlyReason}
                    onClick={() => {
                      if (window.confirm(`Remove ${member.userId} from the itinerary?`)) {
                        onRemoveMember(member.userId)
                      }
                    }}
                  >
                    ✕
                  </Button>
                </Gated>
              )}
            </div>
          </div>
        ))}
      </div>

      {/* --- Pending invitations --- */}
      {members.pendingInvitations.length > 0 && (
        <>
          <Separator />
          <div className="space-y-3">
            <p className="text-xs font-medium text-slate-400 uppercase tracking-wider">
              Pending
            </p>
            {members.pendingInvitations.map((invite) => (
              <div
                key={invite.id}
                className="flex items-center justify-between gap-2"
              >
                <span className="text-sm text-slate-500 italic truncate">
                  {invite.userId}
                </span>
                <Badge
                  variant="outline"
                  className="text-[10px] bg-amber-50 text-amber-600 border-amber-200"
                >
                  pending
                </Badge>
              </div>
            ))}
          </div>
        </>
      )}

      {/* --- Invite form --- */}
      <Separator />
      <form className="space-y-3" onSubmit={handleInviteSubmit}>
        <p className="text-xs font-medium text-slate-600 uppercase tracking-wider">
          Invite
        </p>
        <Gated reason={ownerOnlyReason} className="block space-y-3">
          <Input
            placeholder="User ID"
            value={inviteUserId}
            onChange={(e) => setInviteUserId(e.target.value)}
            disabled={!!ownerOnlyReason}
            required
          />
          <select
            value={inviteRole}
            onChange={(e) => setInviteRole(e.target.value as MemberRole)}
            disabled={!!ownerOnlyReason}
            className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-blue-200 disabled:opacity-50 disabled:cursor-not-allowed"
          >
            <option value="EDITOR">Editor</option>
            <option value="VIEWER">Viewer</option>
          </select>
          <Button type="submit" size="sm" className="w-full" disabled={!!ownerOnlyReason}>
            Send invite
          </Button>
        </Gated>
      </form>
    </div>
  )
}