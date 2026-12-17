import { createContext, useContext } from 'react'

export type AuthUser = {
  email: string
}

export type AuthContextValue = {
  isAuthenticated: boolean
  user: AuthUser | null
  accessToken: string | null
  setAuth: (token: string, user: AuthUser) => void
  clearAuth: () => void
}

// Lives apart from AuthProvider so that file exports only a component, which Fast Refresh needs
export const AuthContext = createContext<AuthContextValue | undefined>(undefined)

export function useAuth() {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth must be used within AuthProvider')
  }
  return context
}
