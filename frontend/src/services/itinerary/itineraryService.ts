import api from '../api'
import { toApiError } from '../errors'
import type {
  CreateItineraryRequest,
  UpdateItineraryRequest,
  ItineraryResponse,
  ItinerarySummaryResponse,
  ItineraryDetailResponse,
  BatchUpdateItineraryRequest,
} from '@/types/itineraryTypes'

// ==================== POST /itineraries ====================

export const createItinerary = async (
  payload: CreateItineraryRequest,
): Promise<ItineraryResponse> => {
  try {
    const response = await api.post('/itineraries', payload)
    return response.data as ItineraryResponse
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== GET /itineraries ====================

export const listItineraries = async (): Promise<ItinerarySummaryResponse[]> => {
  try {
    const response = await api.get('/itineraries')
    return response.data as ItinerarySummaryResponse[]
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== GET /itineraries/{id} ====================

export const getItineraryDetail = async (
  itineraryId: string,
): Promise<ItineraryDetailResponse> => {
  try {
    const response = await api.get(`/itineraries/${itineraryId}`)
    return response.data as ItineraryDetailResponse
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== PUT /itineraries/{id} ====================

export const updateItinerary = async (
  itineraryId: string,
  payload: UpdateItineraryRequest,
): Promise<ItineraryResponse> => {
  try {
    const response = await api.put(`/itineraries/${itineraryId}`, payload)
    return response.data as ItineraryResponse
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== DELETE /itineraries/{id} ====================

export const deleteItinerary = async (itineraryId: string): Promise<void> => {
  try {
    await api.delete(`/itineraries/${itineraryId}`)
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== PUT /itineraries/{id}/archive ====================

// Hides or restores a trip in the caller's own list; nobody else sees a change
export const setItineraryArchived = async (itineraryId: string, archived: boolean): Promise<void> => {
  try {
    await api.put(`/itineraries/${itineraryId}/archive`, { archived })
  } catch (error) {
    throw toApiError(error)
  }
}

// ==================== POST /itineraries/{id}/batch-update ====================

export const batchUpdateItinerary = async (
  itineraryId: string,
  payload: BatchUpdateItineraryRequest,
): Promise<ItineraryDetailResponse> => {
  try {
    const response = await api.post(`/itineraries/${itineraryId}/batch-update`, payload)
    return response.data as ItineraryDetailResponse
  } catch (error) {
    throw toApiError(error)
  }
}
