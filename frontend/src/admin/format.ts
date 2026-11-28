import type { Role } from '../auth'
import type { AuditAction } from './api'

export function roleName(role: Role): string {
  switch (role) {
    case 'CUSTOMER':
      return 'Customer'
    case 'ORGANIZER':
      return 'Organizer'
    case 'ADMIN':
      return 'Admin'
  }
}

/** "EVENT_IMAGE_CHANGED" → "Event image changed". */
export function auditActionName(action: AuditAction): string {
  const words = action.toLowerCase().split('_').join(' ')
  return words.charAt(0).toUpperCase() + words.slice(1)
}

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

/** A moment in the viewer's own time zone, such as when an Audit Entry was written. */
export function formatMoment(instant: string): string {
  return dateTime.format(new Date(instant))
}
