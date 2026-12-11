import React, { createContext, useContext, useEffect, useState } from 'react'
import { SESSION_EXPIRED, clearStoredSession } from '@/utils/session'

type AuthUser = {
  email: string
}

type AuthContextValue = {
  isAuthenticated: boolean
  user: AuthUser | null
  accessToken: string | null
  setAuth: (token: string, user: AuthUser) => void
  clearAuth: () => void
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined)

/** Browser storage can hold anything; a damaged entry must not stop the app from loading. */
function readStoredUser(): AuthUser | null {
  const raw = localStorage.getItem('auth_user')
  if (!raw) return null
  try {
    return JSON.parse(raw) as AuthUser
  } catch {
    localStorage.removeItem('auth_user')
    return null
  }
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [accessToken, setAccessToken] = useState(
    localStorage.getItem('access_token'),
  )
  const [user, setUser] = useState<AuthUser | null>(readStoredUser)
  const isAuthenticated = Boolean(accessToken)

  const setAuth = (token: string, nextUser: AuthUser) => {
    localStorage.setItem('access_token', token)
    localStorage.setItem('auth_user', JSON.stringify(nextUser))
    setAccessToken(token)
    setUser(nextUser)
  }

  const clearAuth = () => {
    clearStoredSession()
    setAccessToken(null)
    setUser(null)
  }

  // The API layer announces a rejected token; ProtectedRoute then sends the user to sign in again
  useEffect(() => {
    window.addEventListener(SESSION_EXPIRED, clearAuth)
    return () => window.removeEventListener(SESSION_EXPIRED, clearAuth)
  }, [])

  const value = {
    isAuthenticated,
    user,
    accessToken,
    setAuth,
    clearAuth,
  }

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth must be used within AuthProvider')
  }
  return context
}
