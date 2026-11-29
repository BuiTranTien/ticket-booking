import { Link, useNavigate } from 'react-router'
import { useCallback, useState } from 'react'
import {
  acquireHold,
  cancelHold,
  checkoutHold,
  fetchHold,
  fetchShow,
  NotFoundError,
  replaceHold,
  type HeldSeat,
  type Hold,
  type HoldStatus,
  type Order,
  type ShowDetail,
  type ShowSeatView,
} from './api'
import { currentEmail, useAuth } from './auth'
import { Countdown, SeatList, Total } from './BookingSummary'
import { categoryName, formatShowTime, formatVnd } from './format'
import { announceReservationChange, useCurrentHold } from './holds'
import { eventPath, orderPath, showPath, signInPath } from './paths'
import { useCurrentOrder } from './orders'
import { useSeatSelection } from './selection'
import { BackLink, DateTile, ErrorState, Icon, Loading } from './ui'
import { errorMessage, useRemote } from './useRemote'

/** A Hold covers at most six ShowSeats, so a selection never grows beyond that. */
const MAX_SELECTION = 6

export function ShowPage({ showId }: { showId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchShow(showId, signal), [showId])
  const [show, reload] = useRemote(load, showId)

  return (
    <>
      {show.kind === 'loaded' ? (
        <BackLink to={eventPath(show.value.event.id)}>All Shows of {show.value.event.name}</BackLink>
      ) : (
        <BackLink to="/">All Events</BackLink>
      )}
      {show.kind === 'loading' && <Loading>Loading the seat map…</Loading>}
      {show.kind === 'failed' &&
        (show.error instanceof NotFoundError ? (
          <UnlistedShow showId={showId} />
        ) : (
          <ErrorState onRetry={reload}>Could not load the seat map: {errorMessage(show.error)}</ErrorState>
        ))}
      {show.kind === 'loaded' && <SeatSelection show={show.value} onRefresh={reload} />}
    </>
  )
}

/**
 * A Show the public cannot open: it does not exist, or its Event was unpublished (ADR 0007). A
 * Customer whose Hold is for it keeps that Hold until its deadline and can still check it out here;
 * a Pending Order has its own screen.
 */
function UnlistedShow({ showId }: { showId: number }) {
  const auth = useAuth()
  const navigate = useNavigate()
  const customer = auth.status === 'signedIn' && auth.account.role === 'CUSTOMER'
  const noop = useCallback(() => {}, [])
  const current = useCurrentHold(customer, noop)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string>()
  const hold = current.state.kind === 'loaded' ? current.state.value : null

  if (hold === null || hold.show.id !== showId || hold.status !== 'ACTIVE') {
    return (
      <ErrorState>
        This Show does not exist. <Link to="/">See all Events</Link>
      </ErrorState>
    )
  }

  async function checkout(target: Hold) {
    setBusy(true)
    setMessage(undefined)
    try {
      const result = await checkoutHold(target.id, target.revision)
      if (result.kind === 'created' || result.kind === 'retried') {
        announceReservationChange()
        navigate(orderPath(result.order.id))
      } else {
        current.set(result.kind === 'stale' ? result.hold : null)
        setMessage(result.message)
      }
    } catch (error) {
      setMessage(`Could not check out: ${errorMessage(error)}.`)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="selection checkout" aria-live="polite">
      <h1>{hold.show.eventName}</h1>
      <p className="show-meta">
        {hold.show.venueName} · {formatShowTime(hold.show.startsAt, hold.show.endsAt, hold.show.venueTimeZone)}
      </p>
      <p role="status" className="notice warning">
        This Show is no longer listed, so no new seats can be held. Your Hold still stands until its deadline.
      </p>
      <p className="countdown">
        Your Hold ends in <Countdown of={hold} onExpired={() => current.reload()} />
      </p>
      <SeatList seats={hold.seats} />
      <Total count={hold.seats.length} amount={hold.seats.reduce((sum, seat) => sum + seat.price, 0)} />
      {message && (
        <p role="alert" className="hold-message">
          {message}
        </p>
      )}
      <button type="button" className="primary block" disabled={busy} onClick={() => void checkout(hold)}>
        {busy ? 'Checking out…' : 'Check out'}
      </button>
    </section>
  )
}

/** An outcome the Customer must read; `retry` offers to send the same request again. */
interface Message {
  text: string
  retry?: () => void
}

/** One acquisition request: retrying it after a lost response sends the same request id. */
interface Attempt {
  requestId: string
  seatIds: number[]
}

/** Changing the seats of the Hold as it was at `revision`: a change from a stale tab is rejected. */
interface Change {
  holdId: number
  revision: number
}

/** A change to `hold` as this tab sees it now. */
function changeOf(hold: Hold): Change {
  return { holdId: hold.id, revision: hold.revision }
}

/**
 * The seat map with a selection kept only in this browser: selecting a seat reserves nothing until
 * the server confirms a Hold. Only available ShowSeats can be selected. The selection survives
 * signing in. A signed-in Customer's Hold, on this Show or another, is shown with its countdown.
 * The Hold's seats can be changed, or the Hold moved to this Show, without changing its deadline,
 * and the Hold can be checked out into a Pending Order. While the Customer has a Pending Order,
 * that Order is their one reservation and no seats can be held.
 */
function SeatSelection({ show, onRefresh }: { show: ShowDetail; onRefresh: () => void }) {
  const navigate = useNavigate()
  const auth = useAuth()
  // Only Customers book (ADR 0006): an Organizer or Admin sees the seat map but cannot select seats.
  const signedIn = auth.status === 'signedIn' && auth.account.role === 'CUSTOMER'
  const notCustomer = auth.status === 'signedIn' && !signedIn
  const current = useCurrentHold(signedIn, onRefresh)
  const currentOrder = useCurrentOrder(signedIn)
  const [selected, setSelected] = useSeatSelection(show.id, currentEmail(auth))
  const [notice, setNotice] = useState<string>()
  const [message, setMessage] = useState<Message>()
  const [attempt, setAttempt] = useState<Attempt>()
  const [busy, setBusy] = useState(false)
  const [change, setChange] = useState<Change>()
  const signIn = signInPath(showPath(show.id))

  const hold = current.state.kind === 'loaded' ? current.state.value : null
  const pendingOrder = currentOrder.state.kind === 'loaded' ? currentOrder.state.value : null
  const holdHere = hold !== null && hold.show.id === show.id ? hold : null
  const heldIds = new Set(holdHere?.seats.map((seat) => seat.id) ?? [])
  // Once the Hold has ended or moved, or the Show has started, there is nothing left to change.
  const changing = show.salesOpen && change && holdHere?.id === change.holdId ? change : undefined
  // While changing seats, the Hold's own seats can be kept or dropped like available ones. Once the
  // Show has started (its Sales Cutoff), or while a Pending Order is the Customer's reservation, no
  // seat can be selected at all.
  const selectable = (seat: ShowSeatView) =>
    show.salesOpen && !notCustomer && pendingOrder === null && (seat.available || (changing !== undefined && heldIds.has(seat.id)))

  // Seats that became unavailable after a refresh drop out of the selection.
  const selection = show.seats.filter((seat) => selectable(seat) && selected.has(seat.id))
  const selectionIds = selection.map((seat) => seat.id)
  const total = selection.reduce((sum, seat) => sum + seat.price, 0)

  function toggle(seat: ShowSeatView) {
    if (!selectable(seat)) {
      return
    }
    if (holdHere !== null && !changing) {
      setNotice('Choose “Change seats” to pick different seats for your Hold.')
    } else if (selected.has(seat.id)) {
      setSelected(new Set([...selected].filter((id) => id !== seat.id)))
      setNotice(undefined)
    } else if (selection.length >= MAX_SELECTION) {
      setNotice(`You can choose up to ${MAX_SELECTION} seats.`)
    } else {
      setSelected(new Set([...selectionIds, seat.id]))
      setNotice(undefined)
    }
  }

  /** Starts choosing new seats for the Hold as it is now, beginning from its current seats. */
  function startChange(target: Hold) {
    setChange(changeOf(target))
    setSelected(new Set(target.seats.map((seat) => seat.id)))
    setMessage(undefined)
    setNotice(undefined)
  }

  function endChange() {
    setChange(undefined)
    setSelected(new Set())
  }

  /** The Hold changed on the server: show it, tell other tabs, and refresh the seat map. */
  function holdChanged(next: Hold | null, text?: string) {
    current.set(next)
    setMessage(text ? { text } : undefined)
    announceReservationChange()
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
        case 'orderPending':
          // Checked out in another tab or device: that Order is the Customer's reservation now.
          setMessage({ text: result.message })
          currentOrder.reload()
          break
        case 'salesClosed':
          // The Show started while this page was open: the refreshed seat map shows it closed.
          setSelected(new Set())
          setMessage({ text: `${result.message} Nothing was reserved.` })
          onRefresh()
          break
        case 'rejected':
          setMessage({ text: result.message })
          break
      }
    } catch (error) {
      // The answer was lost, so the seats may or may not be held. Trying again sends the same
      // request id, which returns that Hold rather than creating a second one.
      setMessage({ text: `Could not hold the seats: ${errorMessage(error)}.`, retry: () => void holdSeats(request) })
    } finally {
      setBusy(false)
    }
  }

  /**
   * Asks the server to replace the selection of the Hold as it was at `from.revision` with
   * `seatIds`. All or nothing: unless it succeeds, the Hold keeps its seats. Never extends the deadline.
   */
  async function replaceSeats(from: Change, seatIds: number[]) {
    setBusy(true)
    setMessage(undefined)
    setNotice(undefined)
    try {
      const result = await replaceHold(from.holdId, from.revision, seatIds)
      switch (result.kind) {
        case 'replaced':
          setChange(undefined)
          setSelected(new Set())
          holdChanged(result.hold, 'Your Hold now has these seats. Its deadline has not changed.')
          break
        case 'seatsUnavailable': {
          const taken = new Set(result.seats.map((seat) => seat.id))
          setSelected(new Set(seatIds.filter((id) => !taken.has(id))))
          setMessage({ text: `${result.message} Your Hold was not changed; those seats were removed from your selection.` })
          onRefresh()
          break
        }
        case 'stale':
          staleHold(result.hold, result.message)
          break
        case 'ended':
          setChange(undefined)
          current.set(null)
          setMessage({ text: endedMessage(result.hold.status) })
          currentOrder.reload()
          onRefresh()
          break
        case 'salesClosed':
          setChange(undefined)
          setSelected(new Set())
          setMessage({ text: `${result.message} Your Hold was not changed.` })
          onRefresh()
          break
        case 'rejected':
          setMessage({ text: result.message })
          break
      }
    } catch (error) {
      // The answer was lost, so the seats may or may not have changed: show the Hold as it is now.
      setMessage({ text: `Could not change your seats: ${errorMessage(error)}. Your Hold is shown as it is now.` })
      current.reload()
      onRefresh()
    } finally {
      setBusy(false)
    }
  }

  /** Another tab or device changed the Hold first: nothing changed here, so show the Hold as it is now. */
  function staleHold(latest: Hold, text: string) {
    setChange(undefined)
    setSelected(new Set())
    current.set(latest)
    setMessage({ text: `${text} Nothing was changed from this tab.` })
    onRefresh()
  }

  /**
   * Checks out the Hold as this tab sees it into a Pending Order and opens it. Retrying after a
   * lost answer is safe: a Hold creates at most one Order, and a retry returns that Order.
   */
  async function checkout(target: Hold) {
    setBusy(true)
    setMessage(undefined)
    setNotice(undefined)
    try {
      const result = await checkoutHold(target.id, target.revision)
      switch (result.kind) {
        case 'created':
        case 'retried':
          announceReservationChange()
          navigate(orderPath(result.order.id))
          break
        case 'stale':
          staleHold(result.hold, result.message)
          break
        case 'ended':
          holdChanged(null, endedMessage(result.hold.status))
          break
      }
    } catch (error) {
      setMessage({ text: `Could not check out: ${errorMessage(error)}.`, retry: () => void checkout(target) })
    } finally {
      setBusy(false)
    }
  }

  async function cancel(target: Hold) {
    setBusy(true)
    setMessage(undefined)
    try {
      const result = await cancelHold(target.id, target.revision)
      if (result.kind === 'stale') {
        staleHold(result.hold, result.message)
      } else {
        holdChanged(null, endedMessage(result.hold.status))
      }
    } catch (error) {
      setMessage({ text: `Could not cancel the Hold: ${errorMessage(error)}. Please try again.` })
      current.reload()
    } finally {
      setBusy(false)
    }
  }

  /** The Pending Order's countdown reached zero: ask the server, whose clock decides. */
  const orderCountdownEnded = useCallback(() => {
    currentOrder.reload()
    onRefresh()
  }, [currentOrder.reload, onRefresh])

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
      <ShowBanner show={show} />
      {!show.salesOpen && (
        <p className="sales-closed" role="status">
          This Show has started, so sales have closed: seats can no longer be held.
        </p>
      )}

      {notCustomer && (
        <p className="notice neutral" role="status">
          Only Customers can hold seats, so the seat map is for viewing only with this account.
        </p>
      )}

      <div className="booking-layout">
        <div className="seat-panel">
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

          <SeatMap
            seats={show.seats}
            salesOpen={show.salesOpen}
            viewOnly={notCustomer}
            selected={selected}
            held={heldIds}
            selectable={selectable}
            onToggle={toggle}
          />
        </div>

        <aside className="selection" aria-live="polite">
          {message && (
            <p role="alert" className="hold-message">
              {message.text}{' '}
              {message.retry && (
                <button type="button" className="link" disabled={busy} onClick={message.retry}>
                  Try again
                </button>
              )}
            </p>
          )}
          {currentOrder.state.kind === 'failed' && (
            <p role="alert">
              Could not load your Order: {errorMessage(currentOrder.state.error)}{' '}
              <button type="button" className="link" onClick={currentOrder.reload}>
                Try again
              </button>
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
          {pendingOrder ? (
            <PendingOrderNotice order={pendingOrder} onExpired={orderCountdownEnded} />
          ) : holdHere && changing ? (
            <>
              <h2>Change your seats</h2>
              <p className="countdown">
                Your Hold ends in <Countdown of={holdHere} onExpired={countdownEnded} />
              </p>
              {selection.length === 0 ? (
                <p>Select at least one seat. To release every seat, keep your current seats and cancel the Hold.</p>
              ) : (
                <>
                  <SeatList seats={selection} onRemove={toggle} />
                  <Total count={selection.length} amount={total} />
                </>
              )}
              <p className="hint">Your current seats stay held until the change succeeds, and the deadline stays the same.</p>
              <div className="actions">
                <button
                  type="button"
                  className="primary"
                  disabled={busy || selection.length === 0 || sameSeats(selectionIds, [...heldIds])}
                  onClick={() => void replaceSeats(changing, selectionIds)}
                >
                  {busy ? 'Changing…' : 'Hold these seats instead'}
                </button>
                <button type="button" disabled={busy} onClick={endChange}>
                  Keep current seats
                </button>
              </div>
            </>
          ) : holdHere ? (
            <HoldPanel
              hold={holdHere}
              salesOpen={show.salesOpen}
              busy={busy}
              onChange={startChange}
              onRemove={(target, seat) =>
                void replaceSeats(
                  changeOf(target),
                  target.seats.filter((s) => s.id !== seat.id).map((s) => s.id),
                )
              }
              onCancel={(target) => void cancel(target)}
              onCheckout={(target) => void checkout(target)}
              onExpired={countdownEnded}
            />
          ) : !show.salesOpen ? (
            hold !== null && <OtherShowHold hold={hold} canMoveHere={false} onExpired={countdownEnded} />
          ) : (
            <>
              {hold !== null && <OtherShowHold hold={hold} canMoveHere onExpired={countdownEnded} />}
              <h2>Your selection</h2>
              {selection.length === 0 ? (
                <div className="selection-empty">
                  <span className="state-icon">
                    <Icon name="ticket" size={22} />
                  </span>
                  <p>Select up to {MAX_SELECTION} available seats on the map.</p>
                </div>
              ) : (
                <>
                  <SeatList seats={selection} onRemove={toggle} />
                  <Total count={selection.length} amount={total} />
                  <p className="hint">
                    {hold === null
                      ? 'Nothing is reserved yet: the seats stay open to everyone until you hold them.'
                      : 'Your current Hold keeps its seats until you move it here, and its deadline stays the same.'}
                  </p>
                  {auth.status === 'signedOut' && (
                    <p className="notice">
                      <Link to={signIn}>
                        Sign in to hold these seats
                      </Link>{' '}
                      — your selection stays.
                    </p>
                  )}
                  {signedIn && hold === null && (
                    <button
                      type="button"
                      className="primary block"
                      disabled={busy || current.state.kind !== 'loaded' || currentOrder.state.kind !== 'loaded'}
                      onClick={() => void holdSeats()}
                    >
                      {busy ? 'Holding…' : `Hold ${selection.length === 1 ? 'this seat' : 'these seats'}`}
                    </button>
                  )}
                  {signedIn && hold !== null && (
                    <button
                      type="button"
                      className="primary block"
                      disabled={busy}
                      onClick={() => void replaceSeats(changeOf(hold), selectionIds)}
                    >
                      {busy ? 'Moving…' : `Move your Hold to ${selection.length === 1 ? 'this seat' : 'these seats'}`}
                    </button>
                  )}
                </>
              )}
            </>
          )}
          {notice && (
            <p role="status" className="notice">
              {notice}
            </p>
          )}
          <div className="refresh-link">
            <button type="button" className="link" onClick={onRefresh}>
              <Icon name="refresh" size={15} />
              Refresh availability
            </button>
          </div>
        </aside>
      </div>
    </>
  )
}

/** The Show's Event, Venue, time and prices, at the top of its seat map. */
export function ShowBanner({ show, eyebrow }: { show: ShowDetail; eyebrow?: string }) {
  return (
    <section className="show-banner">
      <DateTile startsAt={show.startsAt} timeZone={show.venue.timeZone} />
      <div className="show-banner-text">
        {eyebrow && <p className="eyebrow">{eyebrow}</p>}
        <h1>{show.event.name}</h1>
        <p className="show-meta">
          <span className="meta-item">
            <Icon name="pin" size={16} />
            {show.venue.name} · {show.venue.city}
          </span>
          <span className="meta-item">
            <Icon name="clock" size={16} />
            {formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}
          </span>
        </p>
      </div>
      <div className="show-banner-prices">
        <span className="price-chip premium">
          Premium <strong>{formatVnd(show.prices.premium)}</strong>
        </span>
        <span className="price-chip standard">
          Standard <strong>{formatVnd(show.prices.standard)}</strong>
        </span>
      </div>
    </section>
  )
}

/**
 * The Customer's active Hold on this Show: its seats, total and countdown, and ways to change its
 * seats, remove one of several, or cancel it. Once the Show has started its seats can no longer
 * change, but the Hold keeps them until its own deadline.
 */
function HoldPanel({
  hold,
  salesOpen,
  busy,
  onChange,
  onRemove,
  onCancel,
  onCheckout,
  onExpired,
}: {
  hold: Hold
  salesOpen: boolean
  busy: boolean
  onChange: (hold: Hold) => void
  onRemove: (hold: Hold, seat: HeldSeat) => void
  onCancel: (hold: Hold) => void
  onCheckout: (hold: Hold) => void
  onExpired: (hold: Hold) => void
}) {
  const total = hold.seats.reduce((sum, seat) => sum + seat.price, 0)
  return (
    <>
      <h2>Your Hold</h2>
      <p className="countdown">
        Held for you for <Countdown of={hold} onExpired={onExpired} />
      </p>
      <SeatList
        seats={hold.seats}
        onRemove={salesOpen && hold.seats.length > 1 && !busy ? (seat) => onRemove(hold, seat) : undefined}
      />
      <Total count={hold.seats.length} amount={total} />
      <p className="hint">
        Only you see this countdown; everyone else sees these seats as unavailable. When it reaches zero the seats are
        released.
        {!salesOpen && ' The Show has started, so these seats can no longer be changed, but they stay yours until then.'}
      </p>
      <p className="hint">Checking out locks these prices and keeps the same deadline.</p>
      <div className="actions">
        <button type="button" className="primary" disabled={busy} onClick={() => onCheckout(hold)}>
          {busy ? 'Please wait…' : 'Check out'}
        </button>
        {salesOpen && (
          <button type="button" disabled={busy} onClick={() => onChange(hold)}>
            Change seats
          </button>
        )}
        <button type="button" disabled={busy} onClick={() => onCancel(hold)}>
          Cancel Hold
        </button>
      </div>
    </>
  )
}

/**
 * The Customer's active Hold is for another Show: say where, since a Customer has only one Hold.
 * `canMoveHere` is false once this Show has started, when the Hold can no longer move to it.
 */
function OtherShowHold({
  hold,
  canMoveHere,
  onExpired,
}: {
  hold: Hold
  canMoveHere: boolean
  onExpired: (hold: Hold) => void
}) {
  const path = showPath(hold.show.id)
  return (
    <p className="other-hold" role="status">
      You have a Hold on {hold.seats.length} {hold.seats.length === 1 ? 'seat' : 'seats'} for {hold.show.eventName} at{' '}
      {hold.show.venueName}, <Countdown of={hold} onExpired={onExpired} /> left.{' '}
      <Link to={path}>
        Go to your Hold
      </Link>
      {canMoveHere ? ', or select seats here to move your Hold to this Show with the same deadline.' : '.'}
    </p>
  )
}

/**
 * The Customer's one reservation is a Pending Order, checked out from their Hold: no seats can be
 * held until it is paid, cancelled or expired.
 */
function PendingOrderNotice({ order, onExpired }: { order: Order; onExpired: (order: Order) => void }) {
  const path = orderPath(order.id)
  return (
    <p className="other-hold" role="status">
      You have a Pending Order for {order.seats.length} {order.seats.length === 1 ? 'seat' : 'seats'} for{' '}
      {order.show.eventName} at {order.show.venueName}, <Countdown of={order} onExpired={onExpired} /> left.{' '}
      <Link to={path}>
        Go to your Order
      </Link>
      . To hold other seats, cancel it first.
    </p>
  )
}

/** What the Customer is told when their Hold has ended, however they found out. */
function endedMessage(status: HoldStatus): string {
  switch (status) {
    case 'EXPIRED':
      return 'Your Hold has expired and its seats were released. Select seats and hold them again to reserve them.'
    case 'CHECKED_OUT':
      return 'Your Hold has been checked out into an Order.'
    default:
      return 'Your Hold was cancelled and its seats released.'
  }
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

export function SeatMap({
  seats,
  salesOpen,
  viewOnly = false,
  selected,
  held,
  selectable,
  onToggle,
}: {
  seats: ShowSeatView[]
  /** Nothing can be selected, but available seats keep their category's look: an Organizer's or Admin's view. */
  viewOnly?: boolean
  /** False once the Show has started: the whole map is then shown closed for booking. */
  salesOpen: boolean
  selected: ReadonlySet<number>
  /** ShowSeats in the viewer's own Hold, which the server reports as unavailable like any other. */
  held: ReadonlySet<number>
  /** Whether the viewer may select or deselect the seat now. */
  selectable: (seat: ShowSeatView) => boolean
  onToggle: (seat: ShowSeatView) => void
}) {
  const rows = new Map<string, ShowSeatView[]>()
  for (const seat of seats) {
    rows.set(seat.row, [...(rows.get(seat.row) ?? []), seat])
  }

  return (
    <div
      className={`seat-map${salesOpen ? '' : ' closed'}${viewOnly ? ' view-only' : ''}`}
      role="group"
      aria-label={salesOpen ? 'Seat map' : 'Seat map, closed for booking'}
    >
      <div className="stage">Stage</div>
      {[...rows].map(([row, rowSeats]) => (
        <div key={row} className="seat-row">
          <span className="row-label">{row}</span>
          {rowSeats.map((seat) => {
            const isHeld = held.has(seat.id)
            const canSelect = selectable(seat)
            const isSelected = canSelect && selected.has(seat.id)
            const category = categoryName(seat.category)
            const state = isHeld ? ', in your Hold' : seat.available ? '' : ', unavailable'
            const look = isSelected ? ' selected' : isHeld ? ' held' : seat.available ? '' : ' unavailable'
            return (
              <button
                key={seat.id}
                type="button"
                className={`seat ${seat.category.toLowerCase()}${look}`}
                disabled={!canSelect}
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
