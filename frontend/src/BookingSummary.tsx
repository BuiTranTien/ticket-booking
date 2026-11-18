import { useEffect, useRef } from 'react'
import type { HeldSeat } from './api'
import { categoryName, formatVnd } from './format'
import { formatRemaining, useRemaining, type Timed } from './holds'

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
    <ul>
      {seats.map((seat) => (
        <li key={seat.id}>
          <span>
            {seat.label} · {categoryName(seat.category)}
          </span>
          <span>{formatVnd(seat.price)}</span>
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
