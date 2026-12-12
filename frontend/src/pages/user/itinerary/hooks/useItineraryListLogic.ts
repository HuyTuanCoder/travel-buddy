import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  createItinerary,
  listItineraries,
  deleteItinerary,
} from '@/services/itinerary/itineraryService'
import { listPendingInvitations, respondToInvitation } from '@/services/itinerary/memberService'
import type {
  ItinerarySummaryResponse,
  CreateItineraryRequest,
  PendingInvitationResponse,
} from '@/types/itineraryTypes'
import { sortByStartDate } from '../utils/tripDates'

// ==================== State shape ====================

interface ItineraryListState {
  trips: ItinerarySummaryResponse[]
  isLoading: boolean
  error: string | null
}

interface CreateTripForm {
  title: string
  timezone: string
  destinationName: string
  destinationPlaceId: string
  startDate: string
  endDate: string
}

const emptyCreateForm = (): CreateTripForm => ({
  title: '',
  timezone: Intl.DateTimeFormat().resolvedOptions().timeZone, // auto-detect user timezone
  destinationName: '',
  destinationPlaceId: '',
  startDate: '',
  endDate: '',
})

// ==================== Hook ====================

export function useItineraryListLogic() {
  // --- Core state ---
  const [state, setState] = useState<ItineraryListState>({
    trips: [],
    isLoading: true,
    error: null,
  })

  // --- Create trip dialog state ---
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const [createForm, setCreateForm] = useState<CreateTripForm>(emptyCreateForm)
  const [isCreating, setIsCreating] = useState(false)

  // --- Invitation inbox ---
  const [invitations, setInvitations] = useState<PendingInvitationResponse[]>([])
  const [respondingId, setRespondingId] = useState<string | null>(null)

  const navigate = useNavigate()

  // --- Fetch all trips on mount ---
  async function fetchTrips() {
    setState((prev) => ({ ...prev, isLoading: true, error: null }))
    try {
      const trips = await listItineraries()
      setState({ trips: sortByStartDate(trips), isLoading: false, error: null })
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        isLoading: false,
        error: err?.message ?? 'Failed to load trips.',
      }))
    }
  }

  // The inbox is a nicety next to the trips: if it fails to load, the trips still show
  async function fetchInvitations() {
    try {
      const pending = await listPendingInvitations()
      setInvitations(Array.isArray(pending) ? pending : [])
    } catch {
      setInvitations([])
    }
  }

  useEffect(() => {
    fetchTrips()
    fetchInvitations()
  }, [])

  // --- Accept or decline an invitation ---
  const handleRespondToInvitation = async (invitationId: string, action: 'ACCEPTED' | 'DECLINED') => {
    setRespondingId(invitationId)
    try {
      await respondToInvitation(invitationId, { action })
      // An accepted trip joins the list below; either way the invitation leaves the inbox
      await Promise.all([fetchInvitations(), action === 'ACCEPTED' ? fetchTrips() : Promise.resolve()])
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Could not answer the invitation.',
      }))
    } finally {
      setRespondingId(null)
    }
  }

  // --- Create a new trip ---
  const updateCreateFields = (patch: Partial<CreateTripForm>) => {
    setCreateForm((prev) => ({ ...prev, ...patch }))
  }

  const handleCreate = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setIsCreating(true)

    try {
      // Where and when are optional; each pair goes together or not at all
      const payload: CreateItineraryRequest = {
        title: createForm.title,
        timezone: createForm.timezone,
        ...(createForm.destinationName && createForm.destinationPlaceId
          ? { destinationName: createForm.destinationName, destinationPlaceId: createForm.destinationPlaceId }
          : {}),
        ...(createForm.startDate && createForm.endDate
          ? { startDate: createForm.startDate, endDate: createForm.endDate }
          : {}),
      }
      const created = await createItinerary(payload)

      // Reset form and close dialog
      setCreateForm(emptyCreateForm())
      setIsCreateOpen(false)

      // Navigate to the newly created trip
      navigate(`/trips/${created.id}`)
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to create trip.',
      }))
    } finally {
      setIsCreating(false)
    }
  }

  // --- Delete a trip (owner only) ---
  const handleDelete = async (itineraryId: string) => {
    try {
      await deleteItinerary(itineraryId)
      // Optimistic removal from local state
      setState((prev) => ({
        ...prev,
        trips: prev.trips.filter((t) => t.id !== itineraryId),
      }))
    } catch (err: any) {
      setState((prev) => ({
        ...prev,
        error: err?.message ?? 'Failed to archive trip.',
      }))
    }
  }

  return {
    // List state
    trips: state.trips,
    isLoading: state.isLoading,
    error: state.error,

    // Create dialog state + handlers
    isCreateOpen,
    setIsCreateOpen,
    createForm,
    updateCreateFields,
    handleCreate,
    isCreating,

    // Invitation inbox
    invitations,
    respondingId,
    handleRespondToInvitation,

    // Actions
    handleDelete,
    refetch: fetchTrips,
  }
}
