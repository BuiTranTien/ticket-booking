import { authorizedFetch } from './auth'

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

// --- Holds (ADR 0003): private to the signed-in Customer -------------------------------------

export type HoldStatus = 'ACTIVE' | 'CANCELLED' | 'EXPIRED'

export interface HeldSeat {
  id: number
  label: string
  category: SeatCategory
  price: number
}

/** A Hold as its owner sees it. `status` is judged by the server's clock at `serverTime`. */
export interface Hold {
  id: number
  status: HoldStatus
  deadline: string
  serverTime: string
  show: { id: number; eventName: string; venueName: string; venueTimeZone: string; startsAt: string; endsAt: string }
  seats: HeldSeat[]
  /** How far the server's clock is ahead of this browser's, so countdowns follow server time. */
  clockOffsetMs: number
}

export type Acquisition =
  | { kind: 'acquired'; hold: Hold }
  /** The same request had already created this Hold; it may since have been cancelled or expired. */
  | { kind: 'retried'; hold: Hold }
  | { kind: 'seatsUnavailable'; message: string; seats: { id: number; label: string }[] }
  | { kind: 'holdExists'; message: string; hold: Hold }
  | { kind: 'rejected'; message: string }

/** The server answered, but not with what the screen asked for. */
export class UnexpectedResponseError extends Error {}

function withClockOffset(body: Omit<Hold, 'clockOffsetMs'>): Hold {
  return { ...body, clockOffsetMs: Date.parse(body.serverTime) - Date.now() }
}

async function failure(response: Response): Promise<never> {
  if (response.status === 404) {
    throw new NotFoundError('Not found')
  }
  throw new UnexpectedResponseError(`The server answered ${response.status}`)
}

/**
 * Asks the server to hold these ShowSeats. Send the same `requestId` again to retry after a lost
 * response: the server then returns the Hold that request created instead of creating another.
 */
export async function acquireHold(requestId: string, showSeatIds: number[]): Promise<Acquisition> {
  const response = await authorizedFetch('/api/holds', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ requestId, showSeatIds }),
  })
  if (response.status === 201 || response.status === 200) {
    return { kind: response.status === 201 ? 'acquired' : 'retried', hold: withClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    return body.reason === 'HOLD_EXISTS'
      ? { kind: 'holdExists', message: body.message, hold: withClockOffset(body.hold) }
      : { kind: 'seatsUnavailable', message: body.message, seats: body.unavailableShowSeats }
  }
  if (response.status === 400 || response.status === 422) {
    return { kind: 'rejected', message: (await response.json()).message }
  }
  return failure(response)
}

/** The signed-in Customer's active Hold, or `null` if they have none. */
export async function fetchCurrentHold(signal?: AbortSignal): Promise<Hold | null> {
  const response = await authorizedFetch('/api/holds/current', { signal })
  if (response.status === 204) {
    return null
  }
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}

export async function fetchHold(holdId: number): Promise<Hold> {
  const response = await authorizedFetch(`/api/holds/${holdId}`)
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}

/** Cancels the Hold; an already cancelled or expired Hold comes back unchanged. */
export async function cancelHold(holdId: number): Promise<Hold> {
  const response = await authorizedFetch(`/api/holds/${holdId}/cancel`, { method: 'POST' })
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}
