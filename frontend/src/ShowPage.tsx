import { useCallback, useEffect, useRef, useState } from 'react'
import {
  acquireHold,
  cancelHold,
  fetchHold,
  fetchShow,
  NotFoundError,
  type HeldSeat,
  type Hold,
  type HoldStatus,
  type ShowDetail,
  type ShowSeatView,
} from './api'
import { currentEmail, useAuth } from './auth'
import { categoryName, formatShowTime, formatVnd } from './format'
import { announceHoldChange, formatRemaining, useCurrentHold, useRemaining } from './holds'
import { onLinkClick, showPath, signInPath } from './navigation'
import { useSeatSelection } from './selection'
import { errorMessage, useRemote } from './useRemote'

/** A Hold covers at most six ShowSeats, so a selection never grows beyond that. */
const MAX_SELECTION = 6

export function ShowPage({ showId }: { showId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchShow(showId, signal), [showId])
  const [show, reload] = useRemote(load, showId)

  return (
    <>
      <a href="/" onClick={onLinkClick('/')}>
        ← All Events
      </a>
      {show.kind === 'loading' && <p>Loading the seat map…</p>}
      {show.kind === 'failed' &&
        (show.error instanceof NotFoundError ? (
          <p role="alert">This Show does not exist.</p>
        ) : (
          <p role="alert">
            Could not load the seat map: {errorMessage(show.error)}{' '}
            <button type="button" onClick={reload}>
              Try again
            </button>
          </p>
        ))}
      {show.kind === 'loaded' && <SeatSelection show={show.value} onRefresh={reload} />}
    </>
  )
}

/** An outcome the Customer must read; `retry` offers to send the same acquisition again. */
interface Message {
  text: string
  retry?: boolean
}

/** One acquisition request: retrying it after a lost response sends the same request id. */
interface Attempt {
  requestId: string
  seatIds: number[]
}

/**
 * The seat map with a selection kept only in this browser: selecting a seat reserves nothing until
 * the server confirms a Hold. Only available ShowSeats can be selected. The selection survives
 * signing in. A signed-in Customer's Hold, on this Show or another, is shown with its countdown.
 */
function SeatSelection({ show, onRefresh }: { show: ShowDetail; onRefresh: () => void }) {
  const auth = useAuth()
  const signedIn = auth.status === 'signedIn'
  const current = useCurrentHold(signedIn, onRefresh)
  const [selected, setSelected] = useSeatSelection(show.id, currentEmail(auth))
  const [notice, setNotice] = useState<string>()
  const [message, setMessage] = useState<Message>()
  const [attempt, setAttempt] = useState<Attempt>()
  const [busy, setBusy] = useState(false)
  const signIn = signInPath(showPath(show.id))

  const hold = current.state.kind === 'loaded' ? current.state.value : null
  const holdHere = hold !== null && hold.show.id === show.id ? hold : null
  const heldIds = new Set(holdHere?.seats.map((seat) => seat.id) ?? [])

  // Seats that became unavailable after a refresh drop out of the selection.
  const selection = show.seats.filter((seat) => seat.available && selected.has(seat.id))
  const total = selection.reduce((sum, seat) => sum + seat.price, 0)

  function toggle(seat: ShowSeatView) {
    if (!seat.available) {
      return
    }
    if (hold !== null) {
      setNotice('Cancel your Hold before choosing other seats.')
    } else if (selected.has(seat.id)) {
      setSelected(new Set([...selected].filter((id) => id !== seat.id)))
      setNotice(undefined)
    } else if (selection.length >= MAX_SELECTION) {
      setNotice(`You can choose up to ${MAX_SELECTION} seats.`)
    } else {
      setSelected(new Set([...selection.map((s) => s.id), seat.id]))
      setNotice(undefined)
    }
  }

  /** The Hold changed on the server: show it, tell other tabs, and refresh the seat map. */
  function holdChanged(next: Hold | null, text?: string) {
    current.set(next)
    setMessage(text ? { text } : undefined)
    announceHoldChange()
    onRefresh()
  }

  /**
   * Asks the server to hold the selection. `retry` resends an attempt whose answer was lost, with
   * its request id and seats, even if the seat map has changed since. Holding the same seats again
   * after such a failure is a retry too; any other selection is a new request.
   */
  async function holdSeats(retry?: Attempt) {
    const seatIds = selection.map((seat) => seat.id)
    const request =
      retry ?? (attempt && sameSeats(attempt.seatIds, seatIds) ? attempt : { requestId: newRequestId(), seatIds })
    setAttempt(request)
    setBusy(true)
    setMessage(undefined)
    setNotice(undefined)
    try {
      const result = await acquireHold(request.requestId, request.seatIds)
      setAttempt(undefined)
      switch (result.kind) {
        case 'acquired':
        case 'retried':
          if (result.hold.status === 'ACTIVE') {
            setSelected(new Set())
            holdChanged(result.hold)
          } else {
            // That request's Hold has ended; whatever Hold the Customer has now is fetched afresh.
            setMessage({ text: endedMessage(result.hold.status) })
            current.reload()
            onRefresh()
          }
          break
        case 'seatsUnavailable': {
          const taken = new Set(result.seats.map((seat) => seat.id))
          setSelected(new Set(seatIds.filter((id) => !taken.has(id))))
          setMessage({ text: `${result.message} Nothing was reserved; those seats were removed from your selection.` })
          onRefresh()
          break
        }
        case 'holdExists':
          current.set(result.hold)
          setMessage({ text: result.message })
          break
        case 'rejected':
          setMessage({ text: result.message })
          break
      }
    } catch (error) {
      // The answer was lost, so the seats may or may not be held. Trying again sends the same
      // request id, which returns that Hold rather than creating a second one.
      setMessage({ text: `Could not hold the seats: ${errorMessage(error)}.`, retry: true })
    } finally {
      setBusy(false)
    }
  }

  async function cancel(target: Hold) {
    setBusy(true)
    setMessage(undefined)
    try {
      const result = await cancelHold(target.id)
      holdChanged(null, endedMessage(result.status))
    } catch (error) {
      setMessage({ text: `Could not cancel the Hold: ${errorMessage(error)}. Please try again.` })
      current.reload()
    } finally {
      setBusy(false)
    }
  }

  /** The countdown reached zero: ask the server, whose clock decides. */
  const countdownEnded = useCallback(
    async (target: Hold) => {
      try {
        const latest = await fetchHold(target.id)
        if (latest.status === 'ACTIVE') {
          // This browser counted a little fast; resume the countdown shortly rather than asking again at once.
          window.setTimeout(() => current.set(latest), 1000)
          return
        }
        current.set(null)
        setMessage({ text: endedMessage(latest.status) })
      } catch {
        current.reload()
      }
      onRefresh()
    },
    [current.set, current.reload, onRefresh],
  )

  return (
    <>
      <h1>{show.event.name}</h1>
      <p className="show-meta">
        {show.venue.name} · {formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}
      </p>

      <ul className="legend" aria-label="Legend">
        <li>
          <span className="seat premium" aria-hidden="true" /> Premium {formatVnd(show.prices.premium)}
        </li>
        <li>
          <span className="seat standard" aria-hidden="true" /> Standard {formatVnd(show.prices.standard)}
        </li>
        <li>
          <span className="seat selected" aria-hidden="true" /> Your selection
        </li>
        <li>
          <span className="seat held" aria-hidden="true" /> Your Hold
        </li>
        <li>
          <span className="seat unavailable" aria-hidden="true" /> Unavailable
        </li>
      </ul>

      <SeatMap seats={show.seats} selected={selected} held={heldIds} onToggle={toggle} />

      <aside className="selection" aria-live="polite">
        {message && (
          <p role="alert" className="hold-message">
            {message.text}{' '}
            {message.retry && (
              <button type="button" className="link" disabled={busy} onClick={() => void holdSeats(attempt)}>
                Try again
              </button>
            )}
          </p>
        )}
        {current.state.kind === 'failed' && (
          <p role="alert">
            Could not load your Hold: {errorMessage(current.state.error)}{' '}
            <button type="button" className="link" onClick={current.reload}>
              Try again
            </button>
          </p>
        )}
        {holdHere ? (
          <HoldPanel hold={holdHere} busy={busy} onCancel={(target) => void cancel(target)} onExpired={countdownEnded} />
        ) : (
          <>
            {hold !== null && <OtherShowHold hold={hold} onExpired={countdownEnded} />}
            <h2>Your selection</h2>
            {selection.length === 0 ? (
              <p>Select up to {MAX_SELECTION} available seats on the map.</p>
            ) : (
              <>
                <SeatList seats={selection} onRemove={toggle} />
                <Total count={selection.length} amount={total} />
                <p className="hint">Nothing is reserved yet: the seats stay open to everyone until you hold them.</p>
                {auth.status === 'signedOut' && (
                  <p>
                    <a href={signIn} onClick={onLinkClick(signIn)}>
                      Sign in to hold these seats
                    </a>{' '}
                    — your selection stays.
                  </p>
                )}
                {signedIn && (
                  <button
                    type="button"
                    className="primary"
                    disabled={busy || hold !== null || current.state.kind !== 'loaded'}
                    onClick={() => void holdSeats()}
                  >
                    {busy ? 'Holding…' : `Hold ${selection.length === 1 ? 'this seat' : 'these seats'}`}
                  </button>
                )}
              </>
            )}
          </>
        )}
        {notice && <p role="status">{notice}</p>}
        <button type="button" className="link" onClick={onRefresh}>
          Refresh availability
        </button>
      </aside>
    </>
  )
}

/** The Customer's active Hold on this Show: its seats, total and countdown, and a way to cancel it. */
function HoldPanel({
  hold,
  busy,
  onCancel,
  onExpired,
}: {
  hold: Hold
  busy: boolean
  onCancel: (hold: Hold) => void
  onExpired: (hold: Hold) => void
}) {
  const total = hold.seats.reduce((sum, seat) => sum + seat.price, 0)
  return (
    <>
      <h2>Your Hold</h2>
      <p className="countdown">
        Held for you for <Countdown hold={hold} onExpired={onExpired} />
      </p>
      <SeatList seats={hold.seats} />
      <Total count={hold.seats.length} amount={total} />
      <p className="hint">
        Only you see this countdown; everyone else sees these seats as unavailable. When it reaches zero the seats are
        released.
      </p>
      <button type="button" disabled={busy} onClick={() => onCancel(hold)}>
        {busy ? 'Cancelling…' : 'Cancel Hold'}
      </button>
    </>
  )
}

/** The Customer's active Hold is for another Show: say where, since a Customer has only one Hold. */
function OtherShowHold({ hold, onExpired }: { hold: Hold; onExpired: (hold: Hold) => void }) {
  const path = showPath(hold.show.id)
  return (
    <p className="other-hold" role="status">
      You have a Hold on {hold.seats.length} {hold.seats.length === 1 ? 'seat' : 'seats'} for {hold.show.eventName} at{' '}
      {hold.show.venueName}, <Countdown hold={hold} onExpired={onExpired} /> left.{' '}
      <a href={path} onClick={onLinkClick(path)}>
        Go to your Hold
      </a>{' '}
      — cancel it there to hold seats for this Show.
    </p>
  )
}

/** Time left by the server's clock; reports the Hold once when it reaches zero. */
function Countdown({ hold, onExpired }: { hold: Hold; onExpired: (hold: Hold) => void }) {
  const remaining = useRemaining(hold)
  const reported = useRef<Hold>(undefined)

  useEffect(() => {
    if (remaining === 0 && reported.current !== hold) {
      reported.current = hold
      onExpired(hold)
    }
  }, [remaining, hold, onExpired])

  return <strong role="timer">{formatRemaining(remaining)}</strong>
}

function SeatList<T extends HeldSeat>({ seats, onRemove }: { seats: T[]; onRemove?: (seat: T) => void }) {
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

function Total({ count, amount }: { count: number; amount: number }) {
  return (
    <p className="total">
      <span>
        Total for {count} {count === 1 ? 'seat' : 'seats'}
      </span>
      <strong>{formatVnd(amount)}</strong>
    </p>
  )
}

/** What the Customer is told when their Hold has ended, however they found out. */
function endedMessage(status: HoldStatus): string {
  return status === 'EXPIRED'
    ? 'Your Hold has expired and its seats were released. Select seats and hold them again to reserve them.'
    : 'Your Hold was cancelled and its seats released.'
}

function sameSeats(a: number[], b: number[]): boolean {
  return a.length === b.length && a.every((id) => b.includes(id))
}

/** A random id for one acquisition request; `crypto.randomUUID` needs HTTPS or localhost. */
function newRequestId(): string {
  if (typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

function SeatMap({
  seats,
  selected,
  held,
  onToggle,
}: {
  seats: ShowSeatView[]
  selected: ReadonlySet<number>
  /** ShowSeats in the viewer's own Hold, which the server reports as unavailable like any other. */
  held: ReadonlySet<number>
  onToggle: (seat: ShowSeatView) => void
}) {
  const rows = new Map<string, ShowSeatView[]>()
  for (const seat of seats) {
    rows.set(seat.row, [...(rows.get(seat.row) ?? []), seat])
  }

  return (
    <div className="seat-map" role="group" aria-label="Seat map">
      <div className="stage">Stage</div>
      {[...rows].map(([row, rowSeats]) => (
        <div key={row} className="seat-row">
          <span className="row-label">{row}</span>
          {rowSeats.map((seat) => {
            const isHeld = held.has(seat.id)
            const isSelected = seat.available && selected.has(seat.id)
            const category = categoryName(seat.category)
            const state = isHeld ? ', in your Hold' : seat.available ? '' : ', unavailable'
            return (
              <button
                key={seat.id}
                type="button"
                className={`seat ${seat.category.toLowerCase()}${isSelected ? ' selected' : ''}${isHeld ? ' held' : seat.available ? '' : ' unavailable'}`}
                disabled={!seat.available}
                aria-pressed={isSelected}
                aria-label={`${seat.label}, ${category}, ${formatVnd(seat.price)}${state}`}
                title={`${seat.label} · ${category} · ${formatVnd(seat.price)}${isHeld ? ' · in your Hold' : ''}`}
                onClick={() => onToggle(seat)}
              >
                {seat.number}
              </button>
            )
          })}
          <span className="row-label">{row}</span>
        </div>
      ))}
    </div>
  )
}
