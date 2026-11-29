/**
 * The browser app's in-app paths, so screens survive reloads and can be linked. React Router
 * (`App.tsx`) maps them to screens; nginx serves index.html for every path.
 */

/**
 * A Published Event with its Shows, to choose one. `query` (a catalogue search, without `?`) keeps
 * only the Shows that match it, as the home page's search did.
 */
export function eventPath(eventId: number, query = ''): string {
  return query ? `/events/${eventId}?${query}` : `/events/${eventId}`
}

export function showPath(showId: number): string {
  return `/shows/${showId}`
}

export function orderPath(orderId: number): string {
  return `/orders/${orderId}`
}

/** The mock gateway screen for one Payment Attempt. */
export function paymentPath(attemptId: number): string {
  return `/payments/${attemptId}`
}

/** The Tickets issued for a Paid Order. */
export function orderTicketsPath(orderId: number): string {
  return `/orders/${orderId}/tickets`
}

/** "My orders": the signed-in Customer's Order history. */
export function myOrdersPath(): string {
  return '/orders'
}

/** "My tickets": all of the signed-in Customer's Tickets. */
export function myTicketsPath(): string {
  return '/tickets'
}

/** One Ticket opened as a full-screen QR. Addressed by its id; the Ticket code is never in a URL. */
export function ticketPath(ticketId: number): string {
  return `/tickets/${ticketId}`
}

/** The sign-in screen, returning to `next` (an in-app path) afterwards. */
export function signInPath(next: string): string {
  return next === '/' ? '/sign-in' : `/sign-in?${new URLSearchParams({ next })}`
}

/** The registration screen, returning to `next` (an in-app path) once registered and signed in. */
export function registerPath(next: string): string {
  return next === '/' ? '/register' : `/register?${new URLSearchParams({ next })}`
}

/** The signed-in Account's details and its change-password form. */
export function accountPath(): string {
  return '/account'
}

/** Where the sign-in and registration screens return to: only ever a path within this app. */
export function signInNext(): string {
  const next = new URLSearchParams(window.location.search).get('next')
  return next && next.startsWith('/') && !next.startsWith('//') ? next : '/'
}

/** The current in-app path, including its query. */
export function currentPath(): string {
  return window.location.pathname + window.location.search
}

// --- Organizer tools (ADR 0007): only for Organizers ------------------------------------------

/** The Organizer's own Events, Drafts included. */
export function organizerEventsPath(): string {
  return '/organizer'
}

/** The form for a new Draft Event. */
export function newEventPath(): string {
  return '/organizer/events/new'
}

/** One of the Organizer's Events: its details, image, publishing and Shows. */
export function organizerEventPath(eventId: number): string {
  return `/organizer/events/${eventId}`
}

/** The form for a new Show of one of the Organizer's Events. */
export function newShowPath(eventId: number): string {
  return `/organizer/events/${eventId}/shows/new`
}

/** The form for changing one of the Organizer's Shows. */
export function editShowPath(showId: number): string {
  return `/organizer/shows/${showId}/edit`
}

/** The Organizer's preview of one of its Shows with the seat map, also for a Draft Event. */
export function showPreviewPath(showId: number): string {
  return `/organizer/shows/${showId}`
}

/** Event Revenue of one of the Organizer's Events, per Show. */
export function eventRevenuePath(eventId: number): string {
  return `/organizer/events/${eventId}/revenue`
}

// --- Admin tools (ADR 0006): only for Admins --------------------------------------------------

/** The Admin dashboard: Orders, revenue, tickets sold, Accounts and failed Order Confirmations. */
export function adminDashboardPath(): string {
  return '/admin'
}

/** Every Account, locking and unlocking them, and creating Organizers. */
export function adminAccountsPath(): string {
  return '/admin/accounts'
}

/** Every Audit Entry, filtered by actor and action. */
export function auditLogPath(): string {
  return '/admin/audit'
}
