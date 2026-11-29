import type { Genre, OrderStatus, SeatCategory, TicketStatus } from './api'

const vnd = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND', maximumFractionDigits: 0 })

/** A whole-dong amount, e.g. "150.000 ₫". */
export function formatVnd(amount: number): string {
  return vnd.format(amount)
}

/**
 * A Show's date and time as local time at its Venue, whatever the viewer's own time zone, e.g.
 * "Tuesday, January 8, 2030 at 7:30 PM–10:00 PM GMT+7".
 */
export function formatShowTime(startsAt: string, endsAt: string, venueTimeZone: string): string {
  const start = new Intl.DateTimeFormat(undefined, { dateStyle: 'full', timeStyle: 'short', timeZone: venueTimeZone })
  const end = new Intl.DateTimeFormat(undefined, {
    hour: 'numeric',
    minute: '2-digit',
    timeZoneName: 'short',
    timeZone: venueTimeZone,
  })
  return `${start.format(new Date(startsAt))}–${end.format(new Date(endsAt))}`
}

/** A Show's date alone, at its Venue, e.g. "Sun, Dec 6, 2026". */
export function formatShowDate(startsAt: string, venueTimeZone: string): string {
  return new Intl.DateTimeFormat('en', {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    timeZone: venueTimeZone,
  }).format(new Date(startsAt))
}

export function genreName(genre: Genre): string {
  switch (genre) {
    case 'CONCERT':
      return 'Concert'
    case 'THEATRE':
      return 'Theatre'
    case 'SPORTS':
      return 'Sports'
    case 'CONFERENCE':
      return 'Conference'
    case 'OTHER':
      return 'Other'
  }
}

export function categoryName(category: SeatCategory): string {
  return category === 'PREMIUM' ? 'Premium' : 'Standard'
}

export function ticketStatusName(status: TicketStatus): string {
  switch (status) {
    case 'VALID':
      return 'Valid'
  }
}

export function orderStatusName(status: OrderStatus): string {
  switch (status) {
    case 'PENDING':
      return 'Pending'
    case 'PAID':
      return 'Paid'
    case 'EXPIRED':
      return 'Expired'
    case 'CANCELLED':
      return 'Cancelled'
  }
}
