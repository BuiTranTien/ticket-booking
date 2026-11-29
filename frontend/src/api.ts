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
  city: string
  /** The street address within its city. */
  address: string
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

/** The kinds of an Event. Not seat categories, which are Standard and Premium. */
export const GENRES = ['CONCERT', 'THEATRE', 'SPORTS', 'CONFERENCE', 'OTHER'] as const

export type Genre = (typeof GENRES)[number]

/** A Published Event with those of its Shows that match the search and have not ended, in start order. */
export interface EventSummary {
  id: number
  name: string
  description: string
  genre: Genre
  /** `null` when the Event has no image. */
  imageUrl: string | null
  shows: ShowSummary[]
}

/** One page (from 0) of the catalogue: at most `size` Events of the `totalItems` that match. */
export interface EventPage {
  items: EventSummary[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

/**
 * What to search the catalogue by; every field is optional. `city` and the dates (`YYYY-MM-DD`,
 * both included) apply to a Show's date at its Venue.
 */
export interface EventSearch {
  keyword?: string
  genre?: Genre
  city?: string
  from?: string
  to?: string
  page?: number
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

const EVENTS_PER_PAGE = 6

export function fetchEvents(search: EventSearch, signal?: AbortSignal): Promise<EventPage> {
  const query = searchQuery(search)
  query.set('size', String(EVENTS_PER_PAGE))
  return getJson(`/api/events?${query}`, signal)
}

/** The most Events `GET /api/events` returns in one page. */
const MAX_EVENTS_PER_PAGE = 50

/**
 * One Published Event with its Shows that match `search` (which never has a page), as the
 * catalogue lists it. There is no endpoint for a single Event, so this looks through the
 * catalogue's pages for it; NotFoundError when it is not there.
 */
export async function fetchCatalogueEvent(
  eventId: number,
  search: EventSearch,
  signal?: AbortSignal,
): Promise<EventSummary> {
  for (let page = 0; ; page++) {
    const query = searchQuery({ ...search, page })
    query.set('size', String(MAX_EVENTS_PER_PAGE))
    const result = await getJson<EventPage>(`/api/events?${query}`, signal)
    const found = result.items.find((event) => event.id === eventId)
    if (found) {
      return found
    }
    if (page + 1 >= result.totalPages) {
      throw new NotFoundError('Not found')
    }
  }
}

/** The query parameters of `GET /api/events` for `search`, leaving out what it does not give. */
export function searchQuery(search: EventSearch): URLSearchParams {
  const query = new URLSearchParams()
  const parameters: [string, string | undefined][] = [
    ['q', search.keyword?.trim()],
    ['genre', search.genre],
    ['city', search.city],
    ['from', search.from],
    ['to', search.to],
    ['page', search.page ? String(search.page) : undefined],
  ]
  for (const [name, value] of parameters) {
    if (value) {
      query.set(name, value)
    }
  }
  return query
}

/** The cities that Venues are in. */
export function fetchCities(signal?: AbortSignal): Promise<string[]> {
  return getJson('/api/cities', signal)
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

/** Every status an Order can be listed in, in the order the history's filter offers them. */
export const ORDER_STATUSES = ['PENDING', 'PAID', 'EXPIRED', 'CANCELLED'] as const satisfies readonly OrderStatus[]

/**
 * One Order as its owner's history lists it. A Paid Order was paid at `paidAt`, a Cancelled one
 * at `cancelledAt` (`null` for Orders cancelled before that was recorded), and an Expired one
 * expired at its `deadline`.
 */
export interface OrderSummary {
  id: number
  status: OrderStatus
  createdAt: string
  deadline: string
  paidAt: string | null
  cancelledAt: string | null
  show: Order['show']
  seatCount: number
  total: number
}

/**
 * One page (from 0) of the Customer's Order history, newest first: at most `size` of the
 * `totalItems` that match. Every status is judged by the server's clock at `serverTime`.
 */
export interface OrderHistoryPage {
  items: OrderSummary[]
  page: number
  size: number
  totalItems: number
  totalPages: number
  serverTime: string
}

const ORDERS_PER_PAGE = 10

/** A page of the signed-in Customer's own Orders, newest first, only those in `status` if it is given. */
export async function fetchOrderHistory(
  { status, page }: { status?: OrderStatus; page?: number },
  signal?: AbortSignal,
): Promise<OrderHistoryPage> {
  const query = new URLSearchParams({ size: String(ORDERS_PER_PAGE) })
  if (status) {
    query.set('status', status)
  }
  if (page) {
    query.set('page', String(page))
  }
  const response = await authorizedFetch(`/api/orders?${query}`, { signal })
  return response.ok ? response.json() : failure(response)
}

export type OrderCancellation =
  /** The Order is cancelled, or had already expired or been cancelled and comes back unchanged. */
  | { kind: 'cancelled'; order: Order }
  /** The Order is Paid, which is final, so it was not cancelled. */
  | { kind: 'paid'; message: string; order: Order }

/**
 * Cancels a Pending Order, releasing its seats; a payment still open for it is rejected. Safe to
 * repeat: an Expired or Cancelled Order comes back unchanged.
 */
export async function cancelOrder(orderId: number): Promise<OrderCancellation> {
  const response = await authorizedFetch(`/api/orders/${orderId}/cancel`, { method: 'POST' })
  if (response.ok) {
    return { kind: 'cancelled', order: withClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    if (body.reason === 'ORDER_PAID') {
      return { kind: 'paid', message: body.message, order: withClockOffset(body.order) }
    }
  }
  return failure(response)
}

// --- Payment Attempts and Tickets (ADR 0005): private to the signed-in Customer -------------

/** `REJECTED`: the outcome arrived after the Order had expired or been cancelled, so nothing was paid. */
export type AttemptStatus = 'OPEN' | 'SUCCEEDED' | 'FAILED' | 'REJECTED'

/** A Ticket is always Valid: the demo has no check-in, used state, transfer or refund. */
export type TicketStatus = 'VALID'

/** A Ticket as listed: the seat it proves and its short reference. The secret Ticket code is never listed. */
export interface Ticket {
  id: number
  reference: string
  showSeatId: number
  seatLabel: string
  category: SeatCategory
  status: TicketStatus
  issuedAt: string
}

/**
 * One try to pay an Order's full locked total, with its Order as it is now and, once it has
 * succeeded, the Tickets it issued.
 */
export interface PaymentAttempt {
  id: number
  status: AttemptStatus
  amount: number
  order: Order
  tickets: Ticket[]
}

function attemptWithClockOffset(body: Omit<PaymentAttempt, 'order'> & { order: Omit<Order, 'clockOffsetMs'> }): PaymentAttempt {
  return { ...body, order: withClockOffset(body.order) }
}

export type PaymentStart =
  /** A new attempt, or the one already open for the Order. */
  | { kind: 'started'; attempt: PaymentAttempt }
  /** The Order is paid, expired or cancelled, as `order` shows; no attempt was created. */
  | { kind: 'orderEnded'; message: string; order: Order }

/** Starts paying an Order. Safe to retry: while an attempt is open, the server returns that one. */
export async function startPayment(orderId: number): Promise<PaymentStart> {
  const response = await authorizedFetch(`/api/orders/${orderId}/payment-attempts`, { method: 'POST' })
  if (response.status === 201 || response.status === 200) {
    return { kind: 'started', attempt: attemptWithClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    if (body.reason === 'ORDER_NOT_PENDING') {
      return { kind: 'orderEnded', message: body.message, order: withClockOffset(body.order) }
    }
  }
  return failure(response)
}

export async function fetchPaymentAttempt(attemptId: number, signal?: AbortSignal): Promise<PaymentAttempt> {
  const response = await authorizedFetch(`/api/payment-attempts/${attemptId}`, { signal })
  return response.ok ? attemptWithClockOffset(await response.json()) : failure(response)
}

export type PaymentOutcome = 'SUCCESS' | 'FAILURE'

export type Confirmation =
  /** The outcome was recorded, or had already been recorded by an earlier identical confirmation. */
  | { kind: 'settled'; attempt: PaymentAttempt }
  /** The Order had expired or been cancelled, so nothing was paid; `attempt` is now Rejected. */
  | { kind: 'rejected'; message: string; attempt: PaymentAttempt }
  /** The attempt had already been settled with the other outcome, which stands. */
  | { kind: 'conflict'; message: string; attempt: PaymentAttempt }

/** The mock gateway: confirms an attempt with the outcome the Customer chose. Safe to repeat. */
export async function confirmPayment(attemptId: number, outcome: PaymentOutcome): Promise<Confirmation> {
  const response = await authorizedFetch(`/api/payment-attempts/${attemptId}/confirm`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ outcome }),
  })
  if (response.ok) {
    return { kind: 'settled', attempt: attemptWithClockOffset(await response.json()) }
  }
  if (response.status === 409) {
    const body = await response.json()
    switch (body.reason) {
      case 'PAYMENT_REJECTED':
        return { kind: 'rejected', message: body.message, attempt: attemptWithClockOffset(body.attempt) }
      case 'OUTCOME_CONFLICT':
        return { kind: 'conflict', message: body.message, attempt: attemptWithClockOffset(body.attempt) }
    }
  }
  return failure(response)
}

/** An Order with the Tickets issued when it was paid (none unless it is Paid). */
export interface OrderTickets {
  order: Order
  tickets: Ticket[]
}

export async function fetchOrderTickets(orderId: number, signal?: AbortSignal): Promise<OrderTickets> {
  const response = await authorizedFetch(`/api/orders/${orderId}/tickets`, { signal })
  if (!response.ok) {
    return failure(response)
  }
  const body = await response.json()
  return { order: withClockOffset(body.order), tickets: body.tickets }
}

/** The Tickets one Paid Order issued, at `paidAt`, in seat-map order. */
export interface PaidOrderTickets {
  id: number
  paidAt: string
  tickets: Ticket[]
}

/** The Customer's Tickets for one Show. `hasTakenPlace` is true from the Show's start on, by server time. */
export interface ShowTickets {
  show: Order['show']
  hasTakenPlace: boolean
  /** Newest first. */
  orders: PaidOrderTickets[]
}

/** "My tickets": the signed-in Customer's own Tickets grouped by Show and Order, newest first, without codes. */
export interface MyTickets {
  serverTime: string
  shows: ShowTickets[]
}

export async function fetchMyTickets(signal?: AbortSignal): Promise<MyTickets> {
  const response = await authorizedFetch('/api/tickets', { signal })
  return response.ok ? response.json() : failure(response)
}

/**
 * One of the Customer's Tickets as its owner opens it. `code` is the secret Ticket code, the only
 * thing its QR encodes; it is never put in a URL, logged or kept beyond the screen showing it.
 */
export interface OwnedTicket {
  id: number
  reference: string
  code: string
  status: TicketStatus
  seatLabel: string
  category: SeatCategory
  orderId: number
  show: Order['show']
  hasTakenPlace: boolean
  serverTime: string
}

export async function fetchTicket(ticketId: number, signal?: AbortSignal): Promise<OwnedTicket> {
  const response = await authorizedFetch(`/api/tickets/${ticketId}`, { signal })
  return response.ok ? response.json() : failure(response)
}
