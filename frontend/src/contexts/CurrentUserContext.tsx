import React, { createContext, useContext, useEffect, useState } from 'react'
import { useAuth } from '@/contexts/AuthContext'
import { getMyProfile } from '@/services/userService'
import type { UserProfile } from '@/types/userTypes'

type CurrentUserValue = {
  /** The signed-in person's profile, or null while loading, signed out, or when user-service is unreachable */
  profile: UserProfile | null
}

const NO_PROFILE: CurrentUserValue = { profile: null }

export const CurrentUserContext = createContext<CurrentUserValue>(NO_PROFILE)

/**
 * Loads the signed-in person's profile once per sign-in, so the navbar and the trip page can show a name
 * and know which member row is "you". A failed load is not an error for the app: callers fall back to the
 * email from sign-in.
 */
export function CurrentUserProvider({ children }: { children: React.ReactNode }) {
  const { accessToken } = useAuth()
  const [profile, setProfile] = useState<UserProfile | null>(null)

  useEffect(() => {
    if (!accessToken) {
      setProfile(null)
      return
    }
    // A sign-out or a different sign-in while the request is in flight must not leave the old profile behind
    let current = true
    getMyProfile()
      .then((loaded) => {
        if (current) setProfile(loaded)
      })
      .catch(() => {
        if (current) setProfile(null)
      })
    return () => {
      current = false
    }
  }, [accessToken])

  return <CurrentUserContext.Provider value={{ profile }}>{children}</CurrentUserContext.Provider>
}

/** Without a provider (most component tests) there is simply no profile. */
export function useCurrentUser(): CurrentUserValue {
  return useContext(CurrentUserContext)
}
