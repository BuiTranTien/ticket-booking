export type SeatCategory = 'STANDARD' | 'PREMIUM'

/** A Show's category prices in whole dong. */
export interface Prices {
  currency: 'VND'
  standard: number
  premium: number
}

export interface VenueRef {
  id: number
  name: string
  /** IANA time zone that Show times at this Venue are local to. */
  timeZone: string
}

export interface ShowSummary {
  id: number
  startsAt: string
  endsAt: string
  venue: VenueRef
  prices: Prices
}

export interface EventSummary {
  id: number
  name: string
  shows: ShowSummary[]
}

/** One ShowSeat on a seat map, labelled and placed by its physical Seat. */
export interface ShowSeatView {
  id: number
  label: string
  row: string
  number: number
  category: SeatCategory
  price: number
  available: boolean
}

export interface ShowDetail {
  id: number
  event: { id: number; name: string }
  venue: VenueRef
  startsAt: string
  endsAt: string
  prices: Prices
  seats: ShowSeatView[]
}

export class NotFoundError extends Error {}

async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(path, { headers: { Accept: 'application/json' }, signal })
  if (response.status === 404) {
    throw new NotFoundError('Not found')
  }
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
  return (await response.json()) as T
}

export function fetchEvents(signal?: AbortSignal): Promise<EventSummary[]> {
  return getJson('/api/events', signal)
}

export function fetchShow(showId: number, signal?: AbortSignal): Promise<ShowDetail> {
  return getJson(`/api/shows/${showId}`, signal)
}
