import api from '../api'
import type { SuggestionResponse, UpsertSuggestionRequest } from '@/types/suggestionTypes'

// ==================== GET /itineraries/{id}/suggestions ====================

/** My own suggestions (sent or not) plus everyone's sent ones. */
export const listSuggestions = async (itineraryId: string): Promise<SuggestionResponse[]> => {
  try {
    const response = await api.get(`/itineraries/${itineraryId}/suggestions`)
    return response.data as SuggestionResponse[]
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== POST /itineraries/{id}/suggestions ====================

/** Creates a suggestion, or updates mine for the same stop or day. Called as the user works, so nothing is lost. */
export const upsertSuggestion = async (
  itineraryId: string,
  payload: UpsertSuggestionRequest,
): Promise<SuggestionResponse> => {
  try {
    const response = await api.post(`/itineraries/${itineraryId}/suggestions`, payload)
    return response.data as SuggestionResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== POST /itineraries/{id}/suggestions/send ====================

/** Publishes all of my unsent suggestions. */
export const sendSuggestions = async (itineraryId: string): Promise<SuggestionResponse[]> => {
  try {
    const response = await api.post(`/itineraries/${itineraryId}/suggestions/send`)
    return response.data as SuggestionResponse[]
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== DELETE /itineraries/{id}/suggestions/unsent ====================

/** Discard all: drops my unsent suggestions and rolls sent ones back to what others see. */
export const discardUnsentSuggestions = async (itineraryId: string): Promise<void> => {
  try {
    await api.delete(`/itineraries/${itineraryId}/suggestions/unsent`)
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== POST /itineraries/suggestions/{id}/withdraw ====================

export const withdrawSuggestion = async (suggestionId: string): Promise<SuggestionResponse> => {
  try {
    const response = await api.post(`/itineraries/suggestions/${suggestionId}/withdraw`)
    return response.data as SuggestionResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== DELETE /itineraries/suggestions/{id} ====================

/** Deletes one unsent suggestion. A sent one must be withdrawn first. */
export const deleteSuggestion = async (suggestionId: string): Promise<void> => {
  try {
    await api.delete(`/itineraries/suggestions/${suggestionId}`)
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

// ==================== POST /itineraries/suggestions/{id}/accept | reject ====================

/** Applies a sent suggestion to the itinerary. Needs write access. */
export const acceptSuggestion = async (suggestionId: string): Promise<SuggestionResponse> => {
  try {
    const response = await api.post(`/itineraries/suggestions/${suggestionId}/accept`)
    return response.data as SuggestionResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}

export const rejectSuggestion = async (suggestionId: string): Promise<SuggestionResponse> => {
  try {
    const response = await api.post(`/itineraries/suggestions/${suggestionId}/reject`)
    return response.data as SuggestionResponse
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}
