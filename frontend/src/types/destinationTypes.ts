import type { ItineraryStatus } from './itineraryTypes'

// Mirrors DestinationResponse of itinerary-service: one place and every trip the signed-in person has to it.

export interface DestinationTrip {
  id: string
  title: string
  status: ItineraryStatus
  /** Plain calendar dates (YYYY-MM-DD), or null for an undated trip */
  startDate: string | null
  endDate: string | null
}

export interface Destination {
  placeId: string
  name: string
  /** The last part of the place's address; null when the location service could not say */
  country: string | null
  /** Null when the place could not be located; it still lists, it just has no pin */
  latitude: number | null
  longitude: number | null
  /** Newest trip first */
  trips: DestinationTrip[]
}
