import api from '../api'
import type { Destination } from '@/types/destinationTypes'

// ==================== GET /itineraries/destinations ====================

export const listDestinations = async (): Promise<Destination[]> => {
  try {
    const response = await api.get('/itineraries/destinations')
    return response.data as Destination[]
  } catch (error: any) {
    throw error.response?.data ?? error
  }
}
