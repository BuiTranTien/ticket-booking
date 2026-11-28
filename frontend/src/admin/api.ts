import { NotFoundError, UnexpectedResponseError, type OrderStatus } from '../api'
import { authorizedFetch, FormError, type Role } from '../auth'

/**
 * The Admin tools (ADR 0006): the dashboard, Account management and the audit log. Admins oversee
 * Accounts and sales; they never book, change a Role, or moderate Events.
 */

export interface AdminVenue {
  id: number
  name: string
  city: string
  timeZone: string
}

/** The Tickets sold for one Show out of its capacity. */
export interface ShowSales {
  showId: number
  eventId: number
  eventName: string
  venue: AdminVenue
  startsAt: string
  endsAt: string
  ticketsSold: number
  capacity: number
}

/**
 * The dashboard at `serverTime`. A Pending Order counts as Expired from its deadline on; `revenue`
 * is the sum of all Paid Orders' totals in whole dong.
 */
export interface AdminDashboard {
  serverTime: string
  ordersByStatus: Record<OrderStatus, number>
  currency: 'VND'
  revenue: number
  ticketsSoldPerShow: ShowSales[]
  accountsByRole: Record<Role, number>
  failedOrderConfirmations: number
}

/** An Account as an Admin manages it. */
export interface ManagedAccount {
  id: number
  email: string
  fullName: string
  role: Role
  createdAt: string
  locked: boolean
  lockedAt: string | null
}

export interface NewOrganizer {
  email: string
  fullName: string
  temporaryPassword: string
}

export const AUDIT_ACTIONS = [
  'EVENT_CREATED',
  'EVENT_UPDATED',
  'EVENT_IMAGE_CHANGED',
  'EVENT_PUBLISHED',
  'EVENT_UNPUBLISHED',
  'SHOW_CREATED',
  'SHOW_UPDATED',
  'SHOW_REMOVED',
  'ORGANIZER_CREATED',
  'ACCOUNT_LOCKED',
  'ACCOUNT_UNLOCKED',
] as const

export type AuditAction = (typeof AUDIT_ACTIONS)[number]

export interface AuditEntry {
  id: number
  actor: { id: number; email: string; fullName: string; role: Role }
  action: AuditAction
  targetType: 'EVENT' | 'SHOW' | 'ACCOUNT'
  targetId: number
  summary: string
  createdAt: string
}

/** One page (from 0) of Audit Entries, newest first. */
export interface AuditEntryPage {
  items: AuditEntry[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface AuditFilter {
  actorId?: number
  action?: AuditAction
  page?: number
}

/** A change refused because of the Account's state, such as locking an Admin. */
export class ConflictError extends Error {}

async function read<T>(response: Response): Promise<T> {
  if (response.ok) {
    return (await response.json()) as T
  }
  if (response.status === 404) {
    throw new NotFoundError('This Account does not exist.')
  }
  if (response.status === 400 || response.status === 409) {
    const body = (await response.json().catch(() => ({}))) as {
      message?: string
      fieldErrors?: Record<string, string[]>
    }
    const message = body.message ?? `The server answered ${response.status}`
    throw response.status === 409 ? new ConflictError(message) : new FormError(message, body.fieldErrors ?? {})
  }
  throw new UnexpectedResponseError(`The server answered ${response.status}`)
}

function post(path: string, body?: unknown): Promise<Response> {
  return authorizedFetch(path, {
    method: 'POST',
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

export async function fetchDashboard(signal?: AbortSignal): Promise<AdminDashboard> {
  return read(await authorizedFetch('/api/admin/dashboard', { signal }))
}

/** Every Account in creation order. */
export async function fetchAccounts(signal?: AbortSignal): Promise<ManagedAccount[]> {
  return read(await authorizedFetch('/api/admin/accounts', { signal }))
}

/**
 * Creates an Organizer with a temporary password. Throws a {@link FormError} for invalid details
 * and a {@link ConflictError} when the email is taken.
 */
export async function createOrganizer(organizer: NewOrganizer): Promise<ManagedAccount> {
  return read(await post('/api/admin/organizers', organizer))
}

/** Locks the Account: its Sessions end at once and it cannot sign in. Admins cannot be locked. */
export async function lockAccount(accountId: number): Promise<ManagedAccount> {
  return read(await post(`/api/admin/accounts/${accountId}/lock`))
}

export async function unlockAccount(accountId: number): Promise<ManagedAccount> {
  return read(await post(`/api/admin/accounts/${accountId}/unlock`))
}

export async function fetchAuditEntries(filter: AuditFilter, signal?: AbortSignal): Promise<AuditEntryPage> {
  const query = new URLSearchParams()
  if (filter.actorId !== undefined) query.set('actorId', String(filter.actorId))
  if (filter.action) query.set('action', filter.action)
  if (filter.page) query.set('page', String(filter.page))
  const suffix = query.toString() ? `?${query}` : ''
  return read(await authorizedFetch(`/api/admin/audit-entries${suffix}`, { signal }))
}
