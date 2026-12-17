import { createContext, useContext } from 'react'
import type { UserProfile } from '@/types/userTypes'

export type CurrentUserValue = {
  /** The signed-in person's profile, or null while loading, signed out, or when user-service is unreachable */
  profile: UserProfile | null
}

const NO_PROFILE: CurrentUserValue = { profile: null }

// Lives apart from CurrentUserProvider so that file exports only a component, which Fast Refresh needs
export const CurrentUserContext = createContext<CurrentUserValue>(NO_PROFILE)

/** Without a provider (most component tests) there is simply no profile. */
export function useCurrentUser(): CurrentUserValue {
  return useContext(CurrentUserContext)
}
