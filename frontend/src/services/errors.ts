// Error helpers shared by the services and the screens that call them.
//
// The services rethrow the backend's error body (for example { message, daysWithStops }) so the screens can
// read it without knowing about axios. Both helpers check the shape at runtime instead of trusting a type,
// because a caught value can be anything: an axios error, a body rethrown by a service, or a plain Error.

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null

/** The backend's error body when the request reached the server, otherwise the error itself. */
export const toApiError = (error: unknown): unknown => {
  if (isRecord(error) && isRecord(error.response) && error.response.data != null) {
    return error.response.data
  }
  return error
}

/** The message carried by a caught error, or the fallback when it has none. */
export const messageOf = (error: unknown, fallback: string): string =>
  isRecord(error) && typeof error.message === 'string' && error.message ? error.message : fallback
