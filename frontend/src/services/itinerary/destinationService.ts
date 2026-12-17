import api from '../api'
import { toApiError } from '../errors'
import type { Destination } from '@/types/destinationTypes'

// ==================== GET /itineraries/destinations ====================

export const listDestinations = async (): Promise<Destination[]> => {
  try {
    const response = await api.get('/itineraries/destinations')
    return response.data as Destination[]
  } catch (error) {
    throw toApiError(error)
  }
}
