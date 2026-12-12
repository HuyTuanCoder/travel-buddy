import type { CollaborationMode, ItineraryStatus, MemberRole } from '@/types/itineraryTypes'

/**
 * What the signed-in person may do on a trip, and the short reason for each thing they may not.
 * This only mirrors the server's rules so the page can grey a control out and say why on hover;
 * the server rejects a forbidden request whatever the browser sends.
 */
export interface TripPermissions {
  /** Change the trip directly: days, stops, trip settings. The owner always; an editor only in OPEN mode. */
  canEdit: boolean
  /** Why canEdit is false, or null */
  editReason: string | null
  /** Make and send suggestions. Owner and editor, unless the trip is completed or cancelled. */
  canSuggest: boolean
  suggestReason: string | null
  /** Delete the trip, manage members, change the collaboration mode */
  isOwner: boolean
  ownerReason: string | null
  /** Use the AI assistant */
  canUseAI: boolean
  aiReason: string | null
}

const VIEWER_REASON = "Viewers can't edit"
const REVIEW_REASON = 'The owner reviews changes'
const OWNER_REASON = 'Only the owner can do this'

export function getPermissions(
  role: MemberRole,
  mode: CollaborationMode,
  status: ItineraryStatus,
): TripPermissions {
  const isOwner = role === 'OWNER'
  const isViewer = role === 'VIEWER'
  const canEdit = isOwner || (role === 'EDITOR' && mode === 'OPEN')
  const closed = status === 'COMPLETED' || status === 'CANCELLED'
  const canSuggest = !isViewer && !closed

  return {
    canEdit,
    editReason: canEdit ? null : isViewer ? VIEWER_REASON : REVIEW_REASON,
    canSuggest,
    suggestReason: canSuggest
      ? null
      : isViewer
        ? VIEWER_REASON
        : `A ${status.toLowerCase()} trip takes no new suggestions`,
    isOwner,
    ownerReason: isOwner ? null : OWNER_REASON,
    canUseAI: !isViewer,
    aiReason: isViewer ? "Viewers can't use the AI assistant" : null,
  }
}
