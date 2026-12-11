/** Fired on `window` when the server rejects the sign-in token. */
export const SESSION_EXPIRED = 'auth:session-expired'

export function clearStoredSession() {
  localStorage.removeItem('access_token')
  localStorage.removeItem('auth_user')
}
