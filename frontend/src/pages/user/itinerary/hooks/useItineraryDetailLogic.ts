import { useEffect, useState, useCallback, useRef, useMemo } from 'react'
import { messageOf } from '@/services/errors'
import { useNavigate } from 'react-router-dom'
import { useCurrentUser } from '@/contexts/useCurrentUser'
import { getItineraryDetail, updateItinerary, deleteItinerary, batchUpdateItinerary, setItineraryArchived } from '@/services/itinerary/itineraryService'
import { getMembers, inviteMember, removeMember, updateMemberRole, transferOwnership } from '@/services/itinerary/memberService'
import { addDay, removeDay, addStop, updateStop, removeStop, reorderStops, moveStop, swapDays } from '@/services/itinerary/timelineService'
import {
  listSuggestions,
  upsertSuggestion,
  sendSuggestions,
  discardUnsentSuggestions,
  withdrawSuggestion,
  deleteSuggestion,
  acceptSuggestion,
  rejectSuggestion,
} from '@/services/itinerary/suggestionService'
import { applyDraftAction, renumberStops, type DraftAction } from '../utils/draftReducer'
import { getPermissions } from '../utils/permissions'
import type { DatesSaveResult } from '../utils/tripDates'
import {
  boardMarks,
  countUnsent,
  deriveBoard,
  diffBoard,
  myLiveSuggestions,
  planSync,
  type PlannedSuggestion,
} from '../utils/suggestionBoard'
import type {
  ItineraryDayResponse,
  ItineraryDetailResponse,
  MemberListResponse,
  UpdateItineraryRequest,
  AddDayRequest,
  AddStopRequest,
  UpdateStopRequest,
  InviteRequest,
  MemberRole,
  ModifiedStops,
} from '@/types/itineraryTypes'
import type { SuggestionResponse } from '@/types/suggestionTypes'

// ==================== State shape ====================

/** The switch at the top of the trip: change the trip, or suggest a change. Remembered per trip on this device. */
export type EditMode = 'EDITING' | 'SUGGESTING'

/** How long the board waits after the last change before saving its suggestions */
export const SUGGESTION_SAVE_DELAY_MS = 300

type SaveStatus = 'saved' | 'saving' | 'error'

/** A failure must not stop the saves queued after it, which all wait on the same chain. */
const keepQueueAlive = (err: unknown) => console.error('Saving suggestions failed.', err)

interface DetailState {
  itinerary: ItineraryDetailResponse | null
  /** Draft Mode: a private copy. Suggesting: the trip with my suggestions laid on it. Otherwise: the trip. */
  draftItinerary: ItineraryDetailResponse | null
  isDraftMode: boolean
  /** The person's choice of switch; whether it applies depends on their role (see isSuggesting) */
  editMode: EditMode
  /** Everyone's visible suggestions: all of mine, and the others' that were sent */
  suggestions: SuggestionResponse[]
  saveStatus: SaveStatus
  /** The sent suggestion being accepted, rejected or withdrawn right now */
  decidingId: string | null
  modifiedStops: ModifiedStops
  members: MemberListResponse | null
  isLoading: boolean
  error: string | null
}

// ==================== Helpers ====================

const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value))

const editModeKey = (itineraryId: string) => `travel-buddy:edit-mode:${itineraryId}`

const readEditMode = (itineraryId: string): EditMode =>
  localStorage.getItem(editModeKey(itineraryId)) === 'SUGGESTING' ? 'SUGGESTING' : 'EDITING'

/**
 * True when changes become suggestions: the person can suggest and either cannot change the trip directly
 * (an editor while the owner reviews) or has chosen Suggesting.
 */
const isSuggesting = (state: DetailState) => {
  const trip = state.itinerary
  if (!trip) return false
  const perms = getPermissions(trip.role, trip.collaborationMode, trip.status)
  return perms.canSuggest && (!perms.canEdit || state.editMode === 'SUGGESTING')
}

/** Changes go to the board on screen, not to the server: in Draft Mode, and while Suggesting. */
const isStaged = (state: DetailState) => state.isDraftMode || isSuggesting(state)

/** True when the Draft holds anything that Apply to trip would change, including added or removed days. */
const hasUnsavedChanges = (state: DetailState) =>
  !isSuggesting(state) &&
  (Object.keys(state.modifiedStops).length > 0 ||
    JSON.stringify(state.draftItinerary?.days) !== JSON.stringify(state.itinerary?.days))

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
    editMode: readEditMode(itineraryId),
    suggestions: [],
    saveStatus: 'saved',
    decidingId: null,
    modifiedStops: {},
    members: null,
    isLoading: true,
    error: null,
  })

  // Read by saves that run after the render that queued them
  const stateRef = useRef(state)
  stateRef.current = state
  // Saves of suggestions run one at a time, in order; `created` remembers the ids the server gave new stops and days
  const saveQueueRef = useRef<Promise<void>>(Promise.resolve())
  const createdRef = useRef<Record<string, string>>({})

  // --- Track which day is expanded for adding stops ---
  const [addStopDayId, setAddStopDayId] = useState<string | null>(null)

  const navigate = useNavigate()
  const { profile } = useCurrentUser()

  // ==================== Data Fetching ====================

  // Fetch full itinerary detail (days, stops, members)
  const fetchDetail = useCallback(async () => {
    setState((prev) => ({ ...prev, isLoading: true, error: null }))
    try {
      // Suggestions still being saved must reach the server first, or the reload would show the trip without them
      await saveQueueRef.current
      const [detail, memberList, suggestionList] = await Promise.all([
        getItineraryDetail(itineraryId),
        getMembers(itineraryId),
        // The trip is still worth showing if its suggestions cannot be read
        listSuggestions(itineraryId).catch((): SuggestionResponse[] => []),
      ])
      setState((prev) => {
        const next = { ...prev, itinerary: detail, suggestions: suggestionList }
        // A reload (after a rename, say) must not throw away work that has not been saved
        const keepDraft = prev.draftItinerary?.id === detail.id && hasUnsavedChanges(prev)
        return {
          ...next,
          draftItinerary: isSuggesting(next)
            ? deriveBoard(detail, suggestionList)
            : keepDraft
              ? { ...detail, days: prev.draftItinerary!.days }
              : clone(detail),
          isDraftMode: keepDraft,
          modifiedStops: keepDraft ? prev.modifiedStops : {},
          members: memberList,
          isLoading: false,
          error: null,
        }
      })
    } catch (err) {
      setState((prev) => ({
        ...prev,
        isLoading: false,
        error: messageOf(err, 'Failed to load trip details.'),
      }))
    }
  }, [itineraryId])

  useEffect(() => {
    fetchDetail()
  }, [fetchDetail])

  // ==================== Itinerary Actions ====================

  // Update trip settings (title, timezone, status)
  const handleUpdateItinerary = async (payload: UpdateItineraryRequest) => {
    try {
      await updateItinerary(itineraryId, payload)
      await fetchDetail() // Refetch to sync all nested data
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to update trip.'),
      }))
    }
  }

  // Hide or restore this trip in the signed-in user's own list
  const handleArchive = async (archived: boolean) => {
    try {
      await setItineraryArchived(itineraryId, archived)
      await fetchDetail()
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, archived ? 'Could not archive the trip.' : 'Could not restore the trip.'),
      }))
    }
  }

  // Change where and when. The caller needs to know about a 409 (days with stops) to ask first, so this
  // reports the outcome instead of putting it in the page's error banner.
  const handleUpdateDates = async (payload: UpdateItineraryRequest): Promise<DatesSaveResult> => {
    try {
      await updateItinerary(itineraryId, payload)
      await fetchDetail() // The days changed with the dates
      return { kind: 'saved' }
    } catch (err) {
      // The 409 body names the days that would lose their stops
      const daysWithStops = (err as { daysWithStops?: unknown } | null)?.daysWithStops
      if (Array.isArray(daysWithStops)) return { kind: 'needs-confirmation', dayNumbers: daysWithStops }
      return { kind: 'failed', message: messageOf(err, 'Could not change the dates.') }
    }
  }

  // Delete the entire trip and navigate back to list
  const handleDeleteItinerary = async () => {
    try {
      await deleteItinerary(itineraryId)
      navigate('/trips')
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to delete trip.'),
      }))
    }
  }

  // ==================== Day Actions ====================

  // Append a new day to the timeline
  const handleAddDay = async (payload: AddDayRequest) => {
    if (isStaged(state)) {
      setState(prev => {
        if (!prev.draftItinerary) return prev
        const newDraft = clone(prev.draftItinerary)
        const tempDay: ItineraryDayResponse = {
          id: `temp-day-${Date.now()}`,
          // Not the day count: after a removal that would repeat an existing number
          dayNumber: Math.max(0, ...newDraft.days.map((d) => d.dayNumber)) + 1,
          scheduledDate: payload.scheduledDate ?? null,
          stops: [],
        }
        newDraft.days.push(tempDay)
        return { ...prev, draftItinerary: newDraft }
      })
      return
    }

    try {
      await addDay(itineraryId, payload)
      await fetchDetail()
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to add day.'),
      }))
    }
  }

  // Remove a day and its stops
  const handleRemoveDay = async (dayId: string) => {
    if (isStaged(state)) {
      setState(prev => {
        if (!prev.draftItinerary) return prev
        const newDraft = clone(prev.draftItinerary)
        const existsOnServer = prev.itinerary?.days.some((d) => d.id === dayId)
        if (isSuggesting(prev) && existsOnServer) {
          // A suggested removal stays on the board as a ghost, so it can be undone
          const ghost = newDraft.days.find((d) => d.id === dayId)
          if (ghost) ghost.isDraftDeleted = true
        } else {
          newDraft.days = newDraft.days.filter((d) => d.id !== dayId)
        }
        return { ...prev, draftItinerary: newDraft }
      })
      return
    }

    try {
      await removeDay(dayId)
      await fetchDetail()
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to remove day.'),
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
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to add stop.'),
      }))
    }
  }

  // Update a stop's details
  const handleUpdateStop = async (stopId: string, payload: UpdateStopRequest) => {
    try {
      await updateStop(stopId, payload)
      await fetchDetail()
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to update stop.'),
      }))
    }
  }

  // Remove a stop
  const handleRemoveStop = async (stopId: string) => {
    try {
      await removeStop(stopId)
      await fetchDetail()
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to remove stop.'),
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
      } catch (err) {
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
    const current = isStaged(state) ? state.draftItinerary : state.itinerary
    const moved = current && withStopMoved(current, sourceDayId, destDayId, sourceIndex, destIndex)
    if (!moved) return

    // 1. Silent Acceptance: Instantly mutate the correct state (Draft or Normal)
    const { next, movedStopId, sourceStopIds } = moved
    setState((prev) =>
      isStaged(prev)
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

    // 2. In Draft Mode or while Suggesting, we do NOT change the trip. The board on screen holds the change.
    if (isStaged(state)) return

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
      const targetItinerary = isStaged(prev) ? prev.draftItinerary : prev.itinerary;
      if (!targetItinerary) return prev;
      
      const newItin = clone(targetItinerary);
      const dayAIndex = newItin.days.findIndex((d) => d.dayNumber === dayA);
      const dayBIndex = newItin.days.findIndex((d) => d.dayNumber === dayB);
      if (dayAIndex !== -1 && dayBIndex !== -1) {
        const temp = newItin.days[dayAIndex].dayNumber;
        newItin.days[dayAIndex].dayNumber = newItin.days[dayBIndex].dayNumber;
        newItin.days[dayBIndex].dayNumber = temp;
      }
      newItin.days.sort((a, b) => a.dayNumber - b.dayNumber);

      return isStaged(prev)
        ? { ...prev, draftItinerary: newItin }
        : { ...prev, itinerary: newItin, draftItinerary: newItin };
    });

    if (isStaged(state)) return;

    queueWrite(() => swapDays(itineraryId, { dayA, dayB }))
  }

  // ==================== Draft / Co-Drafting Actions ====================

  const toggleDraftMode = (force?: boolean) => {
    setState((prev) => {
      // Draft Mode belongs to Editing; while Suggesting the board already holds changes privately
      if (isSuggesting(prev)) return prev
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
      
      const newDraft = clone(prev.draftItinerary)
      updater(newDraft)

      const newModifiedStops = { ...prev.modifiedStops }
      stopIds.forEach(id => {
        if (!newModifiedStops[id]) newModifiedStops[id] = {}
        if (source === 'AI') newModifiedStops[id].isAiModified = true
        if (source === 'USER') newModifiedStops[id].isUserModified = true
      })

      return { ...prev, isDraftMode: prev.isDraftMode || !isSuggesting(prev), draftItinerary: newDraft, modifiedStops: newModifiedStops }
    })
  }



  // Unified React Draft Dispatcher
  const dispatchDraftActions = useCallback((actions: DraftAction[]) => {
    setState((prev) => {
      if (!prev.draftItinerary) return prev;
      const newDraft = clone(prev.draftItinerary);
      const newModifiedStops = { ...prev.modifiedStops };

      for (const action of actions) {
        applyDraftAction(newDraft, action, newModifiedStops);
      }

      // Sort days by dayNumber so UI reflects swaps properly
      newDraft.days.sort((a, b) => a.dayNumber - b.dayNumber);

      // While Suggesting the changes are suggestions; otherwise they open a Draft
      return { ...prev, isDraftMode: prev.isDraftMode || !isSuggesting(prev), draftItinerary: newDraft, modifiedStops: newModifiedStops };
    });
  }, []);

  // Discard all local drafts and revert to pristine DB state
  const handleDraftDiscard = () => {
    setState((prev) => ({
      ...prev,
      draftItinerary: prev.itinerary ? clone(prev.itinerary) : null,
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
      const validDays = state.draftItinerary.days.filter((d) => !d.isDraftDeleted);

      // 2. Re-Index Days and Stops
      const payload = {
        days: validDays.map((day, dayIndex) => {
          const validStops = day.stops.filter((s) => !s.isDraftDeleted);
          return {
            id: day.id,
            dayNumber: dayIndex + 1, // Force sequence!
            scheduledDate: day.scheduledDate,
            stops: validStops.map((stop, stopIndex) => ({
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
        draftItinerary: clone(updatedDetail),
        isDraftMode: false,
        modifiedStops: {},
        isLoading: false,
      }))
    } catch (err) {
      console.error('Failed to save drafts:', err)
      setState((prev) => ({
        ...prev,
        isLoading: false,
        error: messageOf(err, 'Failed to save drafts.'),
      }))
    }
  }

  // ==================== Suggesting ====================

  /**
   * Makes the server's suggestions match a set of planned ones: deletes what the board dropped (a sent one is
   * withdrawn first), creates and updates the rest. Returns the suggestions as they now stand.
   * Reads state through refs, so it stays the same function across renders and the autosave below keeps its timer.
   */
  const savePlan = useCallback(async (planned: PlannedSuggestion[]): Promise<SuggestionResponse[]> => {
    const current = stateRef.current.suggestions
    const plan = planSync(planned, current, createdRef.current)
    if (plan.upserts.length === 0 && plan.deletes.length === 0) return current

    setState((prev) => ({ ...prev, saveStatus: 'saving' }))
    let latest = current
    try {
      for (const gone of plan.deletes) {
        if (gone.status === 'PENDING') await withdrawSuggestion(gone.id)
        await deleteSuggestion(gone.id)
        latest = latest.filter((suggestion) => suggestion.id !== gone.id)
      }
      for (const item of plan.upserts) {
        const saved = await upsertSuggestion(itineraryId, {
          id: item.id,
          kind: item.kind,
          targetId: item.targetId,
          content: item.content,
        })
        createdRef.current[item.key] = saved.id
        latest = [...latest.filter((suggestion) => suggestion.id !== saved.id), saved]
      }
      setState((prev) => ({ ...prev, suggestions: latest, saveStatus: 'saved' }))
    } catch (err) {
      // What did get saved stays known, so the next try does not create it twice
      setState((prev) => ({
        ...prev,
        suggestions: latest,
        saveStatus: 'error',
        error: messageOf(err, 'Failed to save your suggestions.'),
      }))
    }
    return latest
  }, [itineraryId])

  /** Saves what the board stands for. Queued, so saves never overlap. */
  const saveSuggestions = useCallback((): Promise<void> => {
    saveQueueRef.current = saveQueueRef.current.then(async () => {
      const current = stateRef.current
      if (!current.itinerary || !current.draftItinerary || !isSuggesting(current)) return
      await savePlan(diffBoard(current.itinerary, current.draftItinerary))
    }).catch(keepQueueAlive)
    return saveQueueRef.current
  }, [savePlan])

  const suggesting = isSuggesting(state)

  // Autosave: shortly after the board last changed, as in a shared document
  useEffect(() => {
    if (!suggesting) return
    const timer = setTimeout(saveSuggestions, SUGGESTION_SAVE_DELAY_MS)
    return () => clearTimeout(timer)
  }, [state.draftItinerary, suggesting, saveSuggestions])

  // Leaving the page must not lose the last change
  useEffect(() => () => { void saveSuggestions() }, [saveSuggestions])

  const reloadSuggestions = async () => {
    const list = await listSuggestions(itineraryId)
    setState((prev) =>
      isSuggesting(prev)
        ? {
            ...prev,
            suggestions: list,
            draftItinerary: prev.itinerary ? deriveBoard(prev.itinerary, list) : prev.draftItinerary,
            modifiedStops: {},
            saveStatus: 'saved',
          }
        : { ...prev, suggestions: list },
    )
  }

  /** Switch between changing the trip and suggesting changes. */
  const handleSetEditMode = async (mode: EditMode) => {
    const current = stateRef.current
    if (!current.itinerary || mode === current.editMode) return
    if (mode === 'SUGGESTING') {
      const perms = getPermissions(current.itinerary.role, current.itinerary.collaborationMode, current.itinerary.status)
      // A Draft with changes must be applied, discarded or suggested first: one thing at a time covers the board
      if (!perms.canSuggest || hasUnsavedChanges(current)) return
      localStorage.setItem(editModeKey(itineraryId), mode)
      setState((prev) => ({
        ...prev,
        editMode: mode,
        isDraftMode: false,
        modifiedStops: {},
        draftItinerary: prev.itinerary ? deriveBoard(prev.itinerary, prev.suggestions) : null,
      }))
      return
    }
    await saveSuggestions() // the board is about to be replaced by the real trip
    localStorage.setItem(editModeKey(itineraryId), mode)
    setState((prev) => ({
      ...prev,
      editMode: mode,
      modifiedStops: {},
      draftItinerary: prev.itinerary ? clone(prev.itinerary) : null,
    }))
  }

  /** Publishes all my unsent suggestions. */
  const handleSendSuggestions = async () => {
    await saveSuggestions()
    try {
      await sendSuggestions(itineraryId)
      await reloadSuggestions()
    } catch (err) {
      setState((prev) => ({ ...prev, error: messageOf(err, 'Failed to send your suggestions.') }))
    }
  }

  /** Drops my unsent suggestions and rolls sent ones back to what others see. */
  const handleDiscardSuggestions = async () => {
    await saveSuggestions()
    try {
      await discardUnsentSuggestions(itineraryId)
      await reloadSuggestions()
    } catch (err) {
      setState((prev) => ({ ...prev, error: messageOf(err, 'Failed to discard your suggestions.') }))
    }
  }

  /**
   * Moves the Draft's changes into unsent suggestions. The Draft is found by comparing it with the trip; where
   * I already had a suggestion for the same stop, the Draft's version replaces it.
   */
  const handleSuggestInstead = () => {
    saveQueueRef.current = saveQueueRef.current.then(async () => {
      const current = stateRef.current
      if (!current.itinerary || !current.draftItinerary || !current.isDraftMode) return
      const fromDraft = diffBoard(current.itinerary, current.draftItinerary)
      const mine = diffBoard(current.itinerary, deriveBoard(current.itinerary, current.suggestions))
      const replaced = new Set(fromDraft.map((item) => item.key))
      const saved = await savePlan([...mine.filter((item) => !replaced.has(item.key)), ...fromDraft])
      localStorage.setItem(editModeKey(itineraryId), 'SUGGESTING')
      setState((prev) => ({
        ...prev,
        editMode: 'SUGGESTING',
        isDraftMode: false,
        modifiedStops: {},
        draftItinerary: prev.itinerary ? deriveBoard(prev.itinerary, saved) : null,
      }))
    }).catch(keepQueueAlive)
    return saveQueueRef.current
  }

  /**
   * Accepts or rejects a sent suggestion. Accepting changes the trip, so everything is reloaded afterwards; if it
   * went out of date meanwhile the server says so, and the reload shows the trip as it is now.
   */
  const handleDecideSuggestion = async (suggestionId: string, decision: 'accept' | 'reject') => {
    setState((prev) => ({ ...prev, decidingId: suggestionId, error: null }))
    let failure: string | null = null
    try {
      await (decision === 'accept' ? acceptSuggestion : rejectSuggestion)(suggestionId)
    } catch (err) {
      failure = messageOf(err, `Failed to ${decision} the suggestion.`)
    }
    await fetchDetail() // clears the error banner, so the failure is shown after it
    setState((prev) => ({ ...prev, decidingId: null, error: failure ?? prev.error }))
  }

  /** Takes one of my sent suggestions back: only I can see it again until I send it. */
  const handleWithdrawSuggestion = async (suggestionId: string) => {
    setState((prev) => ({ ...prev, decidingId: suggestionId, error: null }))
    try {
      await saveSuggestions()
      await withdrawSuggestion(suggestionId)
      await reloadSuggestions()
    } catch (err) {
      setState((prev) => ({ ...prev, error: messageOf(err, 'Failed to withdraw the suggestion.') }))
    }
    setState((prev) => ({ ...prev, decidingId: null }))
  }

  // What the board stands for right now: the colours on the cards and the count on the bar
  const plannedSuggestions = useMemo(
    () =>
      (suggesting || state.isDraftMode) && state.itinerary && state.draftItinerary
        ? diffBoard(state.itinerary, state.draftItinerary)
        : [],
    [suggesting, state.isDraftMode, state.itinerary, state.draftItinerary],
  )

  // ==================== Member Actions ====================

  // Invite a person to the trip by the email of their account
  const handleInvite = async (inviteeEmail: string, role: MemberRole) => {
    try {
      const payload: InviteRequest = { inviteeEmail, role }
      await inviteMember(itineraryId, payload)
      // Refetch members to show the new pending invitation
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to invite member.'),
      }))
    }
  }

  // Kick a member or leave the trip
  const handleRemoveMember = async (targetUserId: string) => {
    try {
      await removeMember(itineraryId, targetUserId)
      // Leaving ends this person's access, so there is no trip page left to refresh
      if (profile && targetUserId === profile.id) {
        navigate('/trips')
        return
      }
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to remove member.'),
      }))
    }
  }

  // Update a member's role
  const handleUpdateMemberRole = async (targetUserId: string, role: string) => {
    try {
      await updateMemberRole(itineraryId, targetUserId, role)
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to update member role.'),
      }))
    }
  }

  // Transfer ownership to another member
  const handleTransferOwnership = async (targetUserId: string) => {
    try {
      await transferOwnership(itineraryId, targetUserId)
      const memberList = await getMembers(itineraryId)
      setState((prev) => ({ ...prev, members: memberList }))
    } catch (err) {
      setState((prev) => ({
        ...prev,
        error: messageOf(err, 'Failed to transfer ownership.'),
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

    // Suggesting
    isSuggesting: suggesting,
    /** Where edits go: the board on screen (a Draft, or suggestions) rather than the saved trip */
    isStaged: isStaged(state),
    editMode: (suggesting ? 'SUGGESTING' : 'EDITING') as EditMode,
    suggestions: state.suggestions,
    saveStatus: state.saveStatus,
    unsentCount: suggesting ? countUnsent(plannedSuggestions, state.suggestions, createdRef.current) : 0,
    /** Open suggestions of mine, shown on the switch while Editing */
    myOpenSuggestionCount: myLiveSuggestions(state.suggestions).length,
    marks: boardMarks(plannedSuggestions),
    /** How many changes the Draft or the suggestions hold, counted the way they would be saved */
    plannedSuggestionCount: plannedSuggestions.length,
    handleSetEditMode,
    handleSendSuggestions,
    handleDiscardSuggestions,
    handleSuggestInstead,
    decidingId: state.decidingId,
    handleDecideSuggestion,
    handleWithdrawSuggestion,
    members: state.members,
    isLoading: state.isLoading,
    error: state.error,

    // Itinerary actions
    handleUpdateItinerary,
    handleUpdateDates,
    handleArchive,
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
    currentUserId: profile?.id,
    handleInvite,
    handleRemoveMember,
    handleUpdateMemberRole,
    handleTransferOwnership,

    // Utilities
    refetch: fetchDetail,
  }
}
