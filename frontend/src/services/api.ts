import axios from 'axios'
import config from '@/utils/config'
import { SESSION_EXPIRED, clearStoredSession } from '@/utils/session'

const API_URL = config.apiUrl ?? 'http://localhost:8000'

const api = axios.create({
  baseURL: API_URL,
  withCredentials: true,
})

const isAuthEndpoint = (url?: string) =>
  Boolean(url?.includes('/auth/register') || url?.includes('/auth/login'))

api.interceptors.request.use(
  (requestConfig) => {
    if (!isAuthEndpoint(requestConfig.url)) {
      const token = localStorage.getItem('access_token')
      if (token) {
        requestConfig.headers.Authorization = `Bearer ${token}`
      }
    }

    return requestConfig
  },
  (error) => Promise.reject(error),
)

api.interceptors.response.use(
  (response) => response,
  (error) => {
    // The gateway answers 401 when the token is missing, expired or forged
    if (error.response?.status === 401 && !isAuthEndpoint(error.config?.url)) {
      clearStoredSession()
      window.dispatchEvent(new Event(SESSION_EXPIRED))
    }
    return Promise.reject(error)
  },
)

export default api
