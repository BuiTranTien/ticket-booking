import { NotFoundError, UnexpectedResponseError, type Genre, type Prices, type ShowDetail, type VenueRef } from '../api'
import { authorizedFetch, FormError } from '../auth'

/**
 * The Organizer tools (ADR 0007): an Organizer's own Events, Shows and Event Revenue. Another
 * Organizer's Event answers Not Found, exactly as one that does not exist.
 */

export type EventStatus = 'DRAFT' | 'PUBLISHED'

/** One of the Organizer's Events as its list shows it. `genre` is `null` for a Draft without one. */
export interface OrganizerEventSummary {
  id: number
  name: string
  genre: Genre | null
  status: EventStatus
  imageUrl: string | null
  showCount: number
  firstShowStartsAt: string | null
  lastShowEndsAt: string | null
}

/**
 * A Show of one of the Organizer's Events. `localStartsAt` and `localEndsAt` are its times at the
 * Venue (`YYYY-MM-DDTHH:mm:ss`), for editing. `changeable` is false from its first Hold on.
 */
export interface OrganizerShow {
  id: number
  venue: VenueRef
  startsAt: string
  endsAt: string
  localStartsAt: string
  localEndsAt: string
  salesOpen: boolean
  changeable: boolean
  prices: Prices
  capacity: number
}

/** One of the Organizer's Events with every Show, and what it still lacks to be published. */
export interface OrganizerEvent {
  id: number
  name: string
  description: string
  genre: Genre | null
  imageUrl: string | null
  status: EventStatus
  publishable: boolean
  missingForPublishing: string[]
  shows: OrganizerShow[]
}

/** What an Organizer sets on an Event; a Draft may leave the description empty and the Genre unset. */
export interface EventDetails {
  name: string
  description: string
  genre: Genre | null
}

/** What an Organizer sets on a Show: times local to the Venue (`YYYY-MM-DDTHH:mm`), prices in whole dong. */
export interface ShowDetails {
  venueId: number
  startsAt: string
  endsAt: string
  standardPrice: number
  premiumPrice: number
}

/** A seeded Venue a Show can be scheduled at. */
export interface VenueOption {
  id: number
  name: string
  city: string
  address: string
  timeZone: string
  standardSeats: number
  premiumSeats: number
}

export interface ShowRevenue {
  showId: number
  venue: VenueRef
  startsAt: string
  endsAt: string
  revenue: number
  ticketsSold: number
  capacity: number
}

/** Event Revenue: the totals of the Event's Paid Orders, per Show, in whole dong. */
export interface EventRevenue {
  eventId: number
  eventName: string
  currency: 'VND'
  revenue: number
  ticketsSold: number
  capacity: number
  shows: ShowRevenue[]
}

/** The largest Event image the server accepts (ADR 0009). */
export const MAX_IMAGE_BYTES = 5 * 1024 * 1024

/** A change refused because of the Event's or Show's current state, such as a Show that has been held. */
export class ConflictError extends Error {}

async function read<T>(response: Response): Promise<T> {
  if (response.ok) {
    return (await response.json()) as T
  }
  if (response.status === 404) {
    throw new NotFoundError('Not found')
  }
  // 413: a body too large for nginx to pass on, which only an oversized image can be.
  if (response.status === 400 || response.status === 409 || response.status === 413) {
    const body = (await response.json().catch(() => ({}))) as {
      message?: string
      fieldErrors?: Record<string, string[]>
    }
    const message = body.message ?? `The server answered ${response.status}`
    throw response.status === 409 ? new ConflictError(message) : new FormError(message, body.fieldErrors ?? {})
  }
  throw new UnexpectedResponseError(`The server answered ${response.status}`)
}

function send(method: string, path: string, body?: unknown): Promise<Response> {
  return authorizedFetch(path, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

export async function fetchOrganizerEvents(signal?: AbortSignal): Promise<OrganizerEventSummary[]> {
  return read(await authorizedFetch('/api/organizer/events', { signal }))
}

export async function fetchOrganizerEvent(eventId: number, signal?: AbortSignal): Promise<OrganizerEvent> {
  return read(await authorizedFetch(`/api/organizer/events/${eventId}`, { signal }))
}

/** Creates a Draft Event. Throws a {@link FormError} when the server refuses the details. */
export async function createEvent(details: EventDetails): Promise<OrganizerEvent> {
  return read(await send('POST', '/api/organizer/events', details))
}

export async function updateEvent(eventId: number, details: EventDetails): Promise<OrganizerEvent> {
  return read(await send('PUT', `/api/organizer/events/${eventId}`, details))
}

/** Uploads the Event's image: a JPEG, PNG or WebP of at most 5 MB. */
export async function uploadEventImage(eventId: number, image: File): Promise<OrganizerEvent> {
  const form = new FormData()
  form.append('image', image)
  return read(await authorizedFetch(`/api/organizer/events/${eventId}/image`, { method: 'POST', body: form }))
}

/** Publishes the Event; throws a {@link ConflictError} saying what it lacks otherwise. */
export async function publishEvent(eventId: number): Promise<OrganizerEvent> {
  return read(await send('POST', `/api/organizer/events/${eventId}/publish`))
}

/** Returns the Event to Draft: no new Holds, while existing Holds and Pending Orders keep their deadlines. */
export async function unpublishEvent(eventId: number): Promise<OrganizerEvent> {
  return read(await send('POST', `/api/organizer/events/${eventId}/unpublish`))
}

export async function createShow(eventId: number, details: ShowDetails): Promise<OrganizerEvent> {
  return read(await send('POST', `/api/organizer/events/${eventId}/shows`, details))
}

/** Changes a Show; throws a {@link ConflictError} once it has been held or if it would overlap another. */
export async function updateShow(showId: number, details: ShowDetails): Promise<OrganizerEvent> {
  return read(await send('PUT', `/api/organizer/shows/${showId}`, details))
}

export async function removeShow(showId: number): Promise<OrganizerEvent> {
  return read(await send('DELETE', `/api/organizer/shows/${showId}`))
}

/** One of the Organizer's Shows with its seat map, also while its Event is a Draft. */
export async function fetchShowPreview(showId: number, signal?: AbortSignal): Promise<ShowDetail> {
  return read(await authorizedFetch(`/api/organizer/shows/${showId}`, { signal }))
}

export async function fetchVenues(signal?: AbortSignal): Promise<VenueOption[]> {
  return read(await authorizedFetch('/api/organizer/venues', { signal }))
}

export async function fetchEventRevenue(eventId: number, signal?: AbortSignal): Promise<EventRevenue> {
  return read(await authorizedFetch(`/api/organizer/events/${eventId}/revenue`, { signal }))
}
