import React, { useEffect, useState } from 'react'
import { useAuth } from '@/contexts/useAuth'
import { getMyProfile } from '@/services/userService'
import type { UserProfile } from '@/types/userTypes'
import { CurrentUserContext } from './useCurrentUser'

/** A loaded profile, remembered with the sign-in it belongs to */
type Loaded = { token: string; profile: UserProfile | null }

/**
 * Loads the signed-in person's profile once per sign-in, so the navbar and the trip page can show a name
 * and know which member row is "you". A failed load is not an error for the app: callers fall back to the
 * email from sign-in.
 */
export function CurrentUserProvider({ children }: { children: React.ReactNode }) {
  const { accessToken } = useAuth()
  const [loaded, setLoaded] = useState<Loaded | null>(null)

  // Worked out on each render rather than reset in the effect: a profile shows only for the sign-in that
  // loaded it, so after a sign-out or a different sign-in the old one is gone from the very first render
  const profile = loaded && loaded.token === accessToken ? loaded.profile : null

  useEffect(() => {
    if (!accessToken) return
    // A sign-out or a different sign-in while the request is in flight must not leave the old profile behind
    let current = true
    getMyProfile()
      .then((result) => {
        if (current) setLoaded({ token: accessToken, profile: result })
      })
      .catch(() => {
        if (current) setLoaded({ token: accessToken, profile: null })
      })
    return () => {
      current = false
    }
  }, [accessToken])

  return <CurrentUserContext.Provider value={{ profile }}>{children}</CurrentUserContext.Provider>
}
