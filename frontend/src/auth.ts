import { useSyncExternalStore } from 'react'
import { adoptSelection, clearSelection } from './selection'

/**
 * The browser's sign-in session (ADR 0002), started by registering or signing in. The refresh
 * token is an HttpOnly cookie the server scopes to /api/auth, so a reload resumes the session
 * through a refresh and scripts never see the refresh token. The session is refreshed shortly
 * before each access token expires; if refreshing fails, the visitor is asked to sign in again. Booking actions send the access token
 * through {@link authorizedFetch}; it lives in memory only, never in storage.
 */

export type Role = 'CUSTOMER' | 'ORGANIZER' | 'ADMIN'

/** The signed-in Account (ADR 0006). */
export interface Account {
  email: string
  fullName: string
  role: Role
}

export type AuthState =
  | { status: 'restoring' }
  | { status: 'signedOut'; notice?: string }
  | { status: 'signedIn'; account: Account }

interface SessionResponse {
  accessToken: string
  accessTokenExpiresAt: string
  sessionExpiresAt: string
  account: Account
}

export class SignInError extends Error {}

/** What the server found wrong with a form, by field name; `message` says it for the whole form. */
export class FormError extends Error {
  constructor(
    message: string,
    readonly fieldErrors: Record<string, string[]> = {},
  ) {
    super(message)
  }
}

const SESSION_ENDED = 'Your session has ended. Please sign in again.'
/** Refresh this long before the access token expires, so requests never race its expiry. */
const REFRESH_MARGIN_MS = 60_000
/** Written to localStorage so other tabs notice a sign-in or logout here. */
const CHANGED_KEY = 'auth-changed'

let state: AuthState = { status: 'restoring' }
let accessToken: string | undefined
let refreshTimer: number | undefined
let refreshing: Promise<boolean> | undefined
const listeners = new Set<() => void>()

function setState(next: AuthState) {
  state = next
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useAuth(): AuthState {
  return useSyncExternalStore(subscribe, () => state)
}

/** The signed-in Account's email, or `null` when nobody is signed in. */
export function currentEmail(auth: AuthState): string | null {
  return auth.status === 'signedIn' ? auth.account.email : null
}

function startSession(session: SessionResponse) {
  window.clearTimeout(refreshTimer)
  accessToken = session.accessToken
  const delay = Date.parse(session.accessTokenExpiresAt) - Date.now() - REFRESH_MARGIN_MS
  refreshTimer = window.setTimeout(() => void refresh(), Math.max(delay, 0))
  // A selection made anonymously carries over; another account's selection never does.
  adoptSelection(session.account.email)
  if (state.status !== 'signedIn' || state.account.email !== session.account.email) {
    setState({ status: 'signedIn', account: session.account })
  }
}

function endSession(next: AuthState) {
  window.clearTimeout(refreshTimer)
  accessToken = undefined
  setState(next)
}

/** Asks for a new access token with the refresh cookie. Concurrent callers share one request. */
function refresh(): Promise<boolean> {
  refreshing ??= (async () => {
    try {
      const response = await fetch('/api/auth/refresh', { method: 'POST', headers: { Accept: 'application/json' } })
      if (response.ok) {
        startSession((await response.json()) as SessionResponse)
        return true
      }
      if (response.status === 401) {
        endSession(state.status === 'signedIn' ? { status: 'signedOut', notice: SESSION_ENDED } : { status: 'signedOut' })
      }
      return false
    } catch {
      // Offline or the server is down: keep the state and try again shortly.
      window.clearTimeout(refreshTimer)
      refreshTimer = window.setTimeout(() => void refresh(), 10_000)
      return false
    } finally {
      refreshing = undefined
    }
  })()
  return refreshing
}

/**
 * A request to a private endpoint as the signed-in Account. If the access token has just been
 * rejected (expired, or the server restarted), it refreshes once and tries again; a 401 that
 * remains means the session has ended, which refreshing has already reported.
 */
export async function authorizedFetch(path: string, init: RequestInit = {}): Promise<Response> {
  const send = () =>
    fetch(path, {
      ...init,
      headers: { Accept: 'application/json', ...init.headers, Authorization: `Bearer ${accessToken ?? ''}` },
    })
  const response = await send()
  if (response.status === 401 && (await refresh())) {
    return send()
  }
  return response
}

/** Resumes the session after a page load, if the refresh cookie still names an active one. */
export function restoreSession(): void {
  void refresh().then((ok) => {
    if (!ok && state.status === 'restoring') {
      setState({ status: 'signedOut' })
    }
  })
}

export async function signIn(email: string, password: string): Promise<void> {
  const response = await fetch('/api/auth/sign-in', {
    method: 'POST',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password }),
  })
  if (response.status === 401 || response.status === 400) {
    throw new SignInError('The email or password is incorrect.')
  }
  // The right credentials of an Account an Admin has locked.
  if (response.status === 403) {
    throw new SignInError('This account is locked.')
  }
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
  startSession((await response.json()) as SessionResponse)
  announceChange()
}

/**
 * Registers a Customer and signs them in, exactly as {@link signIn} does. Throws a
 * {@link FormError} when the server refuses the details: invalid fields, or an email already taken.
 */
export async function register(email: string, password: string, fullName: string): Promise<void> {
  const response = await fetch('/api/auth/register', {
    method: 'POST',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password, fullName }),
  })
  if (response.status === 409) {
    throw new FormError('An account with this email already exists.', {
      email: ['is already registered; sign in instead'],
    })
  }
  if (response.status === 400) {
    throw await formError(response)
  }
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
  startSession((await response.json()) as SessionResponse)
  announceChange()
}

/**
 * Changes the signed-in Account's password. The server ends every other session of the Account;
 * this one stays signed in. Throws a {@link FormError} when the current password is wrong or the
 * new one is refused.
 */
export async function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  const response = await authorizedFetch('/api/me/password', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ currentPassword, newPassword }),
  })
  if (response.status === 400) {
    throw await formError(response)
  }
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
}

async function formError(response: Response): Promise<FormError> {
  try {
    const body = (await response.json()) as { message?: string; fieldErrors?: Record<string, string[]> }
    return new FormError(body.message ?? 'Some fields are invalid.', body.fieldErrors ?? {})
  } catch {
    return new FormError('Some fields are invalid.')
  }
}

/**
 * Ends this browser's session on the server, then clears private data and the seat selection.
 * Throws if the server could not end it: the session would still be alive, and a reload would
 * resume it, so this browser must not look logged out.
 */
export async function logOut(): Promise<void> {
  const response = await fetch('/api/auth/logout', { method: 'POST' })
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
  forgetSession()
  announceChange()
}

/** Logged out here or in another tab: forget the Account and everything shown for it. */
function forgetSession() {
  clearSelection()
  endSession({ status: 'signedOut' })
}

function announceChange() {
  try {
    localStorage.setItem(CHANGED_KEY, String(Date.now()))
  } catch {
    // Storage unavailable: other tabs notice at their next refresh instead.
  }
}

// Another tab signed in or out: the shared refresh cookie may now name a different session, so
// take up whatever it names. A different account replaces this one, which clears its data.
window.addEventListener('storage', (event) => {
  if (event.key === CHANGED_KEY) {
    const wasSignedIn = state.status === 'signedIn'
    void refresh().then((ok) => {
      if (!ok && wasSignedIn) {
        // Logged out in another tab: that is a logout here too, not an ended session.
        forgetSession()
      }
    })
  }
})
