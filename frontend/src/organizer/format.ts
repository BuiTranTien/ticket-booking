import type { EventStatus } from './api'

export function eventStatusName(status: EventStatus): string {
  return status === 'PUBLISHED' ? 'Published' : 'Draft'
}
