import { useEffect, useRef } from 'react'
import type { HeldSeat } from './api'
import { categoryName, formatShowTime, formatVnd } from './format'
import { formatRemaining, useRemaining, type Timed } from './holds'
import { DateTile } from './ui'

/** Time left until a Hold's or Order's deadline by the server's clock; reports it once when it reaches zero. */
export function Countdown<T extends Timed>({ of, onExpired }: { of: T; onExpired: (timed: T) => void }) {
  const remaining = useRemaining(of)
  const reported = useRef<T>(undefined)

  useEffect(() => {
    if (remaining === 0 && reported.current !== of) {
      reported.current = of
      onExpired(of)
    }
  }, [remaining, of, onExpired])

  return <strong role="timer">{formatRemaining(remaining)}</strong>
}

/** Seats with their category and price; `onRemove`, when given, offers to remove each one. */
export function SeatList<T extends HeldSeat>({ seats, onRemove }: { seats: T[]; onRemove?: (seat: T) => void }) {
  return (
    <ul className="seat-list">
      {seats.map((seat) => (
        <li key={seat.id}>
          <span className="seat-list-seat">
            <span className={`seat-dot ${seat.category.toLowerCase()}`} aria-hidden="true" />
            <span>
              {seat.label} <span className="seat-list-category">· {categoryName(seat.category)}</span>
            </span>
          </span>
          <span className="seat-list-price">{formatVnd(seat.price)}</span>
          {onRemove ? (
            <button type="button" className="link" onClick={() => onRemove(seat)}>
              Remove
            </button>
          ) : (
            <span />
          )}
        </li>
      ))}
    </ul>
  )
}

export function Total({ count, amount }: { count: number; amount: number }) {
  return (
    <p className="total">
      <span>
        Total for {count} {count === 1 ? 'seat' : 'seats'}
      </span>
      <strong>{formatVnd(amount)}</strong>
    </p>
  )
}

/** The Show a Hold, Order or Ticket is for, as the head of its summary card. */
export function ShowSummaryHead({
  show,
}: {
  show: { eventName: string; venueName: string; venueTimeZone: string; startsAt: string; endsAt: string }
}) {
  return (
    <div className="summary-head">
      <DateTile startsAt={show.startsAt} timeZone={show.venueTimeZone} />
      <div>
        <h2>{show.eventName}</h2>
        <p>{show.venueName}</p>
        <p>{formatShowTime(show.startsAt, show.endsAt, show.venueTimeZone)}</p>
      </div>
    </div>
  )
}
