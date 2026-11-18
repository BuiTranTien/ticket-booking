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
  /** False from the Show's start time on (its Sales Cutoff), judged by the server's clock. */
  salesOpen: boolean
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
  /** False from the Show's start time on (its Sales Cutoff): no seat can then be held, whatever its availability. */
  salesOpen: boolean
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

/** `CHECKED_OUT`: the Hold became a Pending Order (`orderId`), which now holds its reservation. */
export type HoldStatus = 'ACTIVE' | 'CANCELLED' | 'EXPIRED' | 'CHECKED_OUT'

export interface HeldSeat {
  id: number
  label: string
  category: SeatCategory
  price: number
}

/**
 * A Hold as its owner sees it. `status` is judged by the server's clock at `serverTime`.
 * `revision` grows with every change; replacing or cancelling names the revision the Customer saw,
 * so a change from a stale tab is rejected instead of overwriting a newer one.
 */
export interface Hold {
  id: number
  revision: number
  status: HoldStatus
  deadline: string
  serverTime: string
  show: { id: number; eventName: string; venueName: string; venueTimeZone: string; startsAt: string; endsAt: string }
  seats: HeldSeat[]
  /** The Order the Hold was checked out into, or `null` if it has not been checked out. */
  orderId: number | null
  /** How far the server's clock is ahead of this browser's, so countdowns follow server time. */
  clockOffsetMs: number
}

export type Acquisition =
  | { kind: 'acquired'; hold: Hold }
  /** The same request had already created this Hold; it may since have been cancelled or expired. */
  | { kind: 'retried'; hold: Hold }
  | { kind: 'seatsUnavailable'; message: string; seats: { id: number; label: string }[] }
  | { kind: 'holdExists'; message: string; hold: Hold }
  /** The Customer's one reservation is already this Pending Order. */
  | { kind: 'orderPending'; message: string; orderId: number }
  /** The Show has started, past its Sales Cutoff; nothing was reserved. */
  | { kind: 'salesClosed'; message: string }
  | { kind: 'rejected'; message: string }

/** The server answered, but not with what the screen asked for. */
export class UnexpectedResponseError extends Error {}

function withClockOffset<T extends { serverTime: string }>(body: T): T & { clockOffsetMs: number } {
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
    switch (body.reason) {
      case 'HOLD_EXISTS':
        return { kind: 'holdExists', message: body.message, hold: withClockOffset(body.hold) }
      case 'ORDER_PENDING':
        return { kind: 'orderPending', message: body.message, orderId: body.orderId }
      case 'SALES_CLOSED':
        return { kind: 'salesClosed', message: body.message }
      case 'SEATS_UNAVAILABLE':
        return { kind: 'seatsUnavailable', message: body.message, seats: body.unavailableShowSeats }
    }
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

export type Replacement =
  /** The Hold now has exactly the new seats, with its original deadline. */
  | { kind: 'replaced'; hold: Hold }
  | { kind: 'seatsUnavailable'; message: string; seats: { id: number; label: string }[] }
  /** The Hold changed in another tab or device since `revision`; `hold` is how it is now. */
  | { kind: 'stale'; message: string; hold: Hold }
  /** The Hold is cancelled, expired or checked out, as `hold` shows, and can no longer change. */
  | { kind: 'ended'; message: string; hold: Hold }
  /** The new seats are for a Show that has started, past its Sales Cutoff; the Hold was not changed. */
  | { kind: 'salesClosed'; message: string }
  | { kind: 'rejected'; message: string }

/**
 * Asks the server to replace the selection of the Hold the Customer saw at `revision` with these
 * ShowSeats, which may be of another Show. All or nothing: anything but `replaced` changed nothing.
 */
export async function replaceHold(holdId: number, revision: number, showSeatIds: number[]): Promise<Replacement> {
  const response = await authorizedFetch(`/api/holds/${holdId}/replace`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ revision, showSeatIds }),
  })
  if (response.ok) {
    return { kind: 'replaced', hold: withClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    switch (body.reason) {
      case 'STALE_HOLD':
        return { kind: 'stale', message: body.message, hold: withClockOffset(body.hold) }
      case 'HOLD_NOT_ACTIVE':
        return { kind: 'ended', message: body.message, hold: withClockOffset(body.hold) }
      case 'SEATS_UNAVAILABLE':
        return { kind: 'seatsUnavailable', message: body.message, seats: body.unavailableShowSeats }
      case 'SALES_CLOSED':
        return { kind: 'salesClosed', message: body.message }
    }
  }
  if (response.status === 400) {
    return { kind: 'rejected', message: (await response.json()).message }
  }
  return failure(response)
}

export type Cancellation =
  /** The Hold is cancelled, or had already ended and comes back unchanged. */
  | { kind: 'cancelled'; hold: Hold }
  /** The Hold changed in another tab or device since `revision`; `hold` is how it is now. */
  | { kind: 'stale'; message: string; hold: Hold }

/** Cancels the Hold the Customer saw at `revision`; an already cancelled or expired Hold comes back unchanged. */
export async function cancelHold(holdId: number, revision: number): Promise<Cancellation> {
  const response = await authorizedFetch(`/api/holds/${holdId}/cancel`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ revision }),
  })
  if (response.ok) {
    return { kind: 'cancelled', hold: withClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    if (body.reason === 'STALE_HOLD') {
      return { kind: 'stale', message: body.message, hold: withClockOffset(body.hold) }
    }
  }
  return failure(response)
}

// --- Orders (ADR 0004): private to the signed-in Customer ------------------------------------

export type OrderStatus = 'PENDING' | 'PAID' | 'EXPIRED' | 'CANCELLED'

/**
 * An Order as its owner sees it, with per-seat prices and total locked when it was created.
 * `status` is judged by the server's clock at `serverTime`; the deadline is the Hold's own.
 */
export interface Order {
  id: number
  status: OrderStatus
  deadline: string
  serverTime: string
  show: Hold['show']
  seats: HeldSeat[]
  total: number
  /** How far the server's clock is ahead of this browser's, so countdowns follow server time. */
  clockOffsetMs: number
}

export type Checkout =
  | { kind: 'created'; order: Order }
  /** The Hold had already been checked out into this Order, shown as it is now. */
  | { kind: 'retried'; order: Order }
  /** The Hold changed in another tab or device since `revision`; `hold` is how it is now. */
  | { kind: 'stale'; message: string; hold: Hold }
  /** The Hold is cancelled or expired, as `hold` shows; no Order was created. */
  | { kind: 'ended'; message: string; hold: Hold }

/**
 * Checks out the Hold the Customer saw at `revision` into a Pending Order with the same seats and
 * deadline. Safe to retry after a lost response: a Hold creates at most one Order.
 */
export async function checkoutHold(holdId: number, revision: number): Promise<Checkout> {
  const response = await authorizedFetch('/api/orders', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ holdId, revision }),
  })
  if (response.status === 201 || response.status === 200) {
    return { kind: response.status === 201 ? 'created' : 'retried', order: withClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    switch (body.reason) {
      case 'STALE_HOLD':
        return { kind: 'stale', message: body.message, hold: withClockOffset(body.hold) }
      case 'HOLD_NOT_ACTIVE':
        return { kind: 'ended', message: body.message, hold: withClockOffset(body.hold) }
    }
  }
  return failure(response)
}

export async function fetchOrder(orderId: number, signal?: AbortSignal): Promise<Order> {
  const response = await authorizedFetch(`/api/orders/${orderId}`, { signal })
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}

/** The signed-in Customer's Pending Order before its deadline, or `null` if they have none. */
export async function fetchCurrentOrder(signal?: AbortSignal): Promise<Order | null> {
  const response = await authorizedFetch('/api/orders/current', { signal })
  if (response.status === 204) {
    return null
  }
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}

/** Cancels a Pending Order, releasing its seats; an Order that has already ended comes back unchanged. */
export async function cancelOrder(orderId: number): Promise<Order> {
  const response = await authorizedFetch(`/api/orders/${orderId}/cancel`, { method: 'POST' })
  return response.ok ? withClockOffset(await response.json()) : failure(response)
}
