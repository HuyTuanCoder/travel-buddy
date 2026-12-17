import api from './api'
import { toApiError } from './errors'
import type { UserProfile } from '@/types/userTypes'

// ==================== GET /users/me ====================

/** The signed-in person's profile. The server creates it on the first call. */
export const getMyProfile = async (): Promise<UserProfile> => {
  try {
    const response = await api.get('/users/me')
    return response.data as UserProfile
  } catch (error) {
    throw toApiError(error)
  }
}
