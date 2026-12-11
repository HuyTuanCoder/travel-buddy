import { useEffect, useState, useCallback, useRef } from 'react'
import { useNavigate } from 'react-router-dom'
import { getItineraryDetail, updateItinerary, deleteItinerary, batchUpdateItinerary } from '@/services/itinerary/itineraryService'
import { getMembers, inviteMember, removeMember, updateMemberRole, transferOwnership } from '@/services/itinerary/memberService'
import { addDay, removeDay, addStop, updateStop, removeStop, reorderStops, moveStop, swapDays } from '@/services/itinerary/timelineService'
import { applyDraftAction, renumberStops } from '../utils/draftReducer'
import type {
  ItineraryDetailResponse,
  MemberListResponse,
  UpdateItineraryRequest,
  AddDayRequest,
  AddStopRequest,
  UpdateStopRequest,
  InviteRequest,
  MemberRole,
} from '@/types/itineraryTypes'

// ==================== State shape ====================

interface DetailState {
  itinerary: ItineraryDetailResponse | null
  draftItinerary: ItineraryDetailResponse | null
  isDraftMode: boolean
  modifiedStops: Record<string, { isAiModified?: boolean; isUserModified?: boolean }>
  members: MemberListResponse | null
  isLoading: boolean
  error: string | null
}

// ==================== Helpers ====================

const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value))

/** True when the draft holds anything that Save would change, including added or removed days. */
const hasUnsavedChanges = (state: DetailState) =>
  Object.keys(state.modifiedStops).length > 0 ||
  JSON.stringify(state.draftItinerary?.days) !== JSON.stringify(state.itinerary?.days)

/** A copy of the trip with one stop moved, or null when either day does not exist. */
const withStopMoved = (
  itinerary: ItineraryDetailResponse,
  sourceDayId: string,
  destDayId: string,
  sourceIndex: number,
  destIndex: number,
) => {
  const next = clone(itinerary)
  const sourceDay = next.days.find((d) => d.id === sourceDayId)
  const destDay = next.days.find((d) => d.id === destDayId)
  if (!sourceDay || !destDay) return null

  const [movedStop] = sourceDay.stops.splice(sourceIndex, 1)
  destDay.stops.splice(destIndex, 0, movedStop)
  renumberStops(sourceDay)
  renumberStops(destDay)
  return { next, movedStopId: movedStop.id, sourceStopIds: sourceDay.stops.map((stop) => stop.id) }
}

// ==================== Hook ====================

export function useItineraryDetailLogic(itineraryId: string) {
  const [state, setState] = useState<DetailState>({
    itinerary: null,
    draftItinerary: null,
    isDraftMode: false,
    modifiedStops: {},
    members: null,
    isLoading: true,
    error: null,
  })

  // --- Track which day is expanded for adding stops ---
  const [addStopDayId, setAddStopDayId] = useState<string | null>(null)

  const navigate = useNavigate()

  // ==================== Data Fetching ====================

  // Fetch full itinerary detail (days, stops, members)
  const fetchDetail = useCallback(async () => {
    setState((prev) => ({ ...prev, isLoading: true, error: null }))
    try {
      const [detail, memberList] = await Promise.all([
        getItineraryDetail(itineraryId),
        getMembers(itineraryId),
      ])
      setState((prev) => {
        // A reload (after a rename, say) must not throw away work that has not been saved
        const keepDraft = prev.draftItinerary?.id === detail.id && hasUnsavedChanges(prev)
        return {
          itinerary: detail,
          draftItinerary: keepDraft ? { ...detail, days: prev.draftItinerary!.days } : clone(detail),
          isDraftMode: keepDraft,
          modifiedStops: keepDraft ? prev.modifiedStops : {},
          members: memberList,
          isLoading: false,
          error: null,
        }
      })
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        isLoading: false,
        error: err?.message ?? 'Failed to load trip details.',
      }))
    }
  }, [itineraryId, navigate])

  useEffect(() => {
    fetchDetail()
  }, [fetchDetail])

  // ==================== Itinerary Actions ====================

  // Update trip settings (title, timezone, status)
  const handleUpdateItinerary = async (payload: UpdateItineraryRequest) => {
    try {
      await updateItinerary(itineraryId, payload)
      await fetchDetail() // Refetch to sync all nested data
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to update trip.',
      }))
    }
  }

  // Delete the entire trip and navigate back to list
  const handleDeleteItinerary = async () => {
    try {
      await deleteItinerary(itineraryId)
      navigate('/trips')
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to delete trip.',
      }))
    }
  }

  // ==================== Day Actions ====================

  // Append a new day to the timeline
  const handleAddDay = async (payload: AddDayRequest) => {
    if (state.isDraftMode) {
      setState(prev => {
        if (!prev.draftItinerary) return prev
        const newDraft = JSON.parse(JSON.stringify(prev.draftItinerary))
        const tempDay = {
          id: `temp-day-${Date.now()}`,
          itineraryId,
          // Not the day count: after a removal that would repeat an existing number
          dayNumber: Math.max(0, ...newDraft.days.map((d: any) => d.dayNumber)) + 1,
          scheduledDate: payload.scheduledDate,
          stops: []
        }
        newDraft.days.push(tempDay)
        return { ...prev, draftItinerary: newDraft }
      })
      return
    }

    try {
      await addDay(itineraryId, payload)
      await fetchDetail()
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to add day.',
      }))
    }
  }

  // Remove a day and its stops
  const handleRemoveDay = async (dayId: string) => {
    if (state.isDraftMode) {
      setState(prev => {
        if (!prev.draftItinerary) return prev
        const newDraft = JSON.parse(JSON.stringify(prev.draftItinerary))
        newDraft.days = newDraft.days.filter((d: any) => d.id !== dayId)
        return { ...prev, draftItinerary: newDraft }
      })
      return
    }

    try {
      await removeDay(dayId)
      await fetchDetail()
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to remove day.',
      }))
    }
  }

  // ==================== Stop Actions ====================

  // Add a stop to a specific day
  const handleAddStop = async (dayId: string, payload: AddStopRequest) => {
    try {
      await addStop(dayId, payload)
      setAddStopDayId(null) // Close the add-stop form
      await fetchDetail()
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to add stop.',
      }))
    }
  }

  // Update a stop's details
  const handleUpdateStop = async (stopId: string, payload: UpdateStopRequest) => {
    try {
      await updateStop(stopId, payload)
      await fetchDetail()
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to update stop.',
      }))
    }
  }

  // Remove a stop
  const handleRemoveStop = async (stopId: string) => {
    try {
      await removeStop(stopId)
      await fetchDetail()
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to remove stop.',
      }))
    }
  }

  // Writes made by dragging go to the server one at a time, in the order they were made
  const writeQueueRef = useRef<Promise<void>>(Promise.resolve())
  const failedWritesRef = useRef(0)

  const queueWrite = (write: () => Promise<unknown>) => {
    const failuresWhenQueued = failedWritesRef.current
    // Chaining onto the previous promise keeps requests in order, and none is ever dropped
    writeQueueRef.current = writeQueueRef.current.then(async () => {
      // An earlier write failed after this one was queued, so this one assumes a state the server lacks
      if (failedWritesRef.current !== failuresWhenQueued) return
      try {
        await write()
        // Do NOT fetchDetail() here to avoid breaking the user's flow. Silent success!
      } catch (err: any) {
        failedWritesRef.current += 1
        console.error('Saving a drag failed, reverting.', err)
        await fetchDetail() // Revert to source of truth on error
      }
    })
  }

  // Unified Optimistic Drag and Drop (Handles Reorder and Move across Days for both modes)
  const handleOptimisticDragDrop = (
    stopId: string,
    sourceDayId: string,
    destDayId: string,
    sourceIndex: number,
    destIndex: number
  ) => {
    const current = state.isDraftMode ? state.draftItinerary : state.itinerary
    const moved = current && withStopMoved(current, sourceDayId, destDayId, sourceIndex, destIndex)
    if (!moved) return

    // 1. Silent Acceptance: Instantly mutate the correct state (Draft or Normal)
    const { next, movedStopId, sourceStopIds } = moved
    setState((prev) =>
      prev.isDraftMode
        ? {
            ...prev,
            draftItinerary: next,
            modifiedStops: {
              ...prev.modifiedStops,
              [movedStopId]: { ...prev.modifiedStops[movedStopId], isUserModified: true },
            },
          }
        : { ...prev, itinerary: next, draftItinerary: next }, // Sync draft in normal mode
    )

    // 2. If in Draft Mode, we do NOT hit the DB. We just let local state persist.
    if (state.isDraftMode) return

    // 3. Normal Mode: send in the background
    if (sourceDayId === destDayId) {
      queueWrite(() => reorderStops(sourceDayId, { stopIds: sourceStopIds }))
    } else {
      queueWrite(() => moveStop(stopId, { targetDayId: destDayId, targetVisitOrder: destIndex + 1 }))
    }
  }

  // Swap Days (Optimistic)
  const handleSwapDays = (dayA: number, dayB: number) => {
    setState((prev) => {
      const targetItinerary = prev.isDraftMode ? prev.draftItinerary : prev.itinerary;
      if (!targetItinerary) return prev;
      
      const newItin = JSON.parse(JSON.stringify(targetItinerary));
      const dayAIndex = newItin.days.findIndex((d: any) => d.dayNumber === dayA);
      const dayBIndex = newItin.days.findIndex((d: any) => d.dayNumber === dayB);
      if (dayAIndex !== -1 && dayBIndex !== -1) {
        const temp = newItin.days[dayAIndex].dayNumber;
        newItin.days[dayAIndex].dayNumber = newItin.days[dayBIndex].dayNumber;
        newItin.days[dayBIndex].dayNumber = temp;
      }
      newItin.days.sort((a: any, b: any) => a.dayNumber - b.dayNumber);

      return prev.isDraftMode 
        ? { ...prev, draftItinerary: newItin }
        : { ...prev, itinerary: newItin, draftItinerary: newItin };
    });

    if (state.isDraftMode) return;

    queueWrite(() => swapDays(itineraryId, { dayA, dayB }))
  }

  // ==================== Draft / Co-Drafting Actions ====================

  const toggleDraftMode = (force?: boolean) => {
    setState((prev) => {
      const isDraftMode = force !== undefined ? force : !prev.isDraftMode
      // Leaving with unsaved work would send the next click to the saved trip, underneath the draft
      if (!isDraftMode && hasUnsavedChanges(prev)) return prev
      return { ...prev, isDraftMode }
    })
  }

  // Apply an AI or User modification to the local draft state only
  const handleDraftUpdate = (
    updater: (draft: ItineraryDetailResponse) => void,
    stopIds: string[],
    source: 'AI' | 'USER'
  ) => {
    setState((prev) => {
      if (!prev.draftItinerary) return prev
      
      const newDraft = JSON.parse(JSON.stringify(prev.draftItinerary))
      updater(newDraft)

      const newModifiedStops = { ...prev.modifiedStops }
      stopIds.forEach(id => {
        if (!newModifiedStops[id]) newModifiedStops[id] = {}
        if (source === 'AI') newModifiedStops[id].isAiModified = true
        if (source === 'USER') newModifiedStops[id].isUserModified = true
      })

      return { ...prev, isDraftMode: true, draftItinerary: newDraft, modifiedStops: newModifiedStops }
    })
  }



  // Unified React Draft Dispatcher
  const dispatchDraftActions = useCallback((actions: any[]) => {
    setState((prev) => {
      if (!prev.draftItinerary) return prev;
      const newDraft = JSON.parse(JSON.stringify(prev.draftItinerary));
      const newModifiedStops = { ...prev.modifiedStops };

      for (const action of actions) {
        applyDraftAction(newDraft, action, newModifiedStops, itineraryId);
      }

      // Sort days by dayNumber so UI reflects swaps properly
      newDraft.days.sort((a: any, b: any) => a.dayNumber - b.dayNumber);

      return { ...prev, isDraftMode: true, draftItinerary: newDraft, modifiedStops: newModifiedStops };
    });
  }, [itineraryId]);

  // Discard all local drafts and revert to pristine DB state
  const handleDraftDiscard = () => {
    setState((prev) => ({
      ...prev,
      draftItinerary: prev.itinerary ? JSON.parse(JSON.stringify(prev.itinerary)) : null,
      isDraftMode: false,
      modifiedStops: {}
    }))
  }

  // Save drafts by pushing the entire draftItinerary to the backend batch-update
  const handleDraftSave = async () => {
    if (!state.draftItinerary) return

    setState((prev) => ({ ...prev, isLoading: true, error: null }))
    try {
      // 1. Strip Ghosts
      const validDays = state.draftItinerary.days.filter((d: any) => !d.isDraftDeleted);

      // 2. Re-Index Days and Stops
      const payload = {
        days: validDays.map((day: any, dayIndex: number) => {
          const validStops = day.stops.filter((s: any) => !s.isDraftDeleted);
          return {
            id: day.id,
            dayNumber: dayIndex + 1, // Force sequence!
            scheduledDate: day.scheduledDate,
            stops: validStops.map((stop: any, stopIndex: number) => ({
              id: stop.id,
              visitOrder: stopIndex + 1, // Force sequence!
              googlePlaceId: stop.googlePlaceId,
              locationName: stop.locationName,
              address: stop.address,
              stopType: stop.stopType,
              userNotes: stop.userNotes,
              arrivalTime: stop.arrivalTime,
              departureTime: stop.departureTime,
              estimatedCost: stop.estimatedCost,
            })),
          };
        }),
      }

      const updatedDetail = await batchUpdateItinerary(itineraryId, payload)
      setState((prev) => ({
        ...prev,
        itinerary: updatedDetail,
        draftItinerary: JSON.parse(JSON.stringify(updatedDetail)),
        isDraftMode: false,
        modifiedStops: {},
        isLoading: false,
      }))
    } catch (err: any) {
      console.error('Failed to save drafts:', err)
      setState((prev) => ({
        ...prev,
        isLoading: false,
        error: err.message || 'Failed to save drafts.',
      }))
    }
  }

  // ==================== Member Actions ====================

  // Invite a user to the trip
  const handleInvite = async (inviteeUserId: string, role: MemberRole) => {
    try {
      const payload: InviteRequest = { inviteeUserId, role }
      await inviteMember(itineraryId, payload)
      // Refetch members to show the new pending invitation
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to invite member.',
      }))
    }
  }

  // Kick a member or leave the trip
  const handleRemoveMember = async (targetUserId: string) => {
    try {
      await removeMember(itineraryId, targetUserId)
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to remove member.',
      }))
    }
  }

  // Update a member's role
  const handleUpdateMemberRole = async (targetUserId: string, role: string) => {
    try {
      await updateMemberRole(itineraryId, targetUserId, role)
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to update member role.',
      }))
    }
  }

  // Transfer ownership to another member
  const handleTransferOwnership = async (targetUserId: string) => {
    try {
      await transferOwnership(itineraryId, targetUserId)
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to transfer ownership.',
      }))
    }
  }

  return {
    // State
    itinerary: state.itinerary,
    draftItinerary: state.draftItinerary,
    isDraftMode: state.isDraftMode,
    modifiedStops: state.modifiedStops,
    hasUnsavedChanges: hasUnsavedChanges(state),
    members: state.members,
    isLoading: state.isLoading,
    error: state.error,

    // Itinerary actions
    handleUpdateItinerary,
    handleDeleteItinerary,

    // Day actions
    handleAddDay,
    handleRemoveDay,

    // Stop actions (DB)
    addStopDayId,
    setAddStopDayId,
    handleAddStop,
    handleUpdateStop,
    handleRemoveStop,
    handleOptimisticDragDrop,
    handleSwapDays,

    // Draft Actions (UI Overlay)
    toggleDraftMode,
    dispatchDraftActions,
    handleDraftDiscard,
    handleDraftSave,
    handleDraftUpdate,

    // Member actions
    handleInvite,
    handleRemoveMember,
    handleUpdateMemberRole,
    handleTransferOwnership,

    // Utilities
    refetch: fetchDetail,
  }
}
