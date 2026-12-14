import type { Mock } from 'vitest'
import { makeMembers, makeTrip } from './fixtures'
import type { SuggestionResponse } from '@/types/suggestionTypes'

type MockedApi = { get: Mock; post: Mock; put: Mock; delete: Mock }

/** Makes the mocked axios instance answer the two reads the trip page does on load. */
export function serveTrip(
  api: unknown,
  trip = makeTrip(),
  members = makeMembers(),
  suggestions: SuggestionResponse[] = [],
) {
  const mock = api as MockedApi
  mock.get.mockImplementation((url: string) => {
    if (url.endsWith('/members')) return Promise.resolve({ data: members })
    if (url.endsWith('/suggestions')) return Promise.resolve({ data: suggestions })
    if (url.startsWith('/expenses/')) return Promise.resolve({ data: { items: [], totals: [], count: 0 } })
    if (url.endsWith('/history')) return Promise.resolve({ data: { messages: [] } })
    return Promise.resolve({ data: trip })
  })
  mock.post.mockResolvedValue({ data: trip })
  mock.put.mockResolvedValue({ data: {} })
  mock.delete.mockResolvedValue({ data: {} })
  return mock
}

/** The shape services expect from a failed request. */
export const apiError = (message: string) => ({ response: { data: { message } } })
