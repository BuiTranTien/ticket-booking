import { useCallback, useEffect, useState } from 'react'
import { cancelOrder, fetchOrder, NotFoundError, startPayment, type Order } from './api'
import { useAuth } from './auth'
import { Countdown, SeatList, Total } from './BookingSummary'
import { formatShowTime, formatVnd } from './format'
import { announceReservationChange, onChangedElsewhere } from './holds'
import { navigate, onLinkClick, orderPath, orderTicketsPath, paymentPath, showPath, signInPath } from './navigation'
import { errorMessage, useRemote } from './useRemote'

/**
 * One of the signed-in Customer's Orders as the server reports it, so a reload, another tab or
 * another device shows the same state and countdown. A Pending Order can be cancelled, releasing
 * its seats; an Expired or Cancelled one says so and leads back to seat selection.
 */
export function OrderPage({ orderId }: { orderId: number }) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(orderPath(orderId))
    return (
      <p>
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
        to see your Order.
      </p>
    )
  }
  return <SignedInOrder orderId={orderId} />
}

function SignedInOrder({ orderId }: { orderId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchOrder(orderId, signal), [orderId])
  const [order, reload] = useRemote(load, orderId)
  // The Order as last reported, by a fetch or by cancelling it.
  const [shown, setShown] = useState<Order>()

  useEffect(() => onChangedElsewhere(reload), [reload])
  useEffect(() => {
    if (order.kind === 'loaded') {
      setShown(order.value)
    }
  }, [order])

  if (order.kind === 'failed') {
    return order.error instanceof NotFoundError ? (
      <p role="alert">
        This Order does not exist. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
      </p>
    ) : (
      <p role="alert">
        Could not load your Order: {errorMessage(order.error)}{' '}
        <button type="button" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  if (shown === undefined) {
    return <p>Loading your Order…</p>
  }
  return <OrderDetails order={shown} onChanged={setShown} onReload={reload} />
}

function OrderDetails({
  order,
  onChanged,
  onReload,
}: {
  order: Order
  onChanged: (order: Order) => void
  onReload: () => void
}) {
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string>()
  const back = showPath(order.show.id)

  async function pay() {
    setBusy(true)
    setMessage(undefined)
    try {
      const started = await startPayment(order.id)
      if (started.kind === 'started') {
        navigate(paymentPath(started.attempt.id))
        return
      }
      setMessage(started.message)
      onChanged(started.order)
    } catch (error) {
      // Starting again is safe: the server returns the attempt already open for this Order.
      setMessage(`Could not start the payment: ${errorMessage(error)}. Please try again.`)
      onReload()
    } finally {
      setBusy(false)
    }
  }

  async function cancel() {
    setBusy(true)
    setMessage(undefined)
    try {
      const cancellation = await cancelOrder(order.id)
      if (cancellation.kind === 'paid') {
        // Paid meanwhile, in another tab or device.
        setMessage(cancellation.message)
      }
      onChanged(cancellation.order)
      announceReservationChange()
    } catch (error) {
      // The answer was lost, so the Order may or may not be cancelled: show it as it is now.
      setMessage(`Could not cancel the Order: ${errorMessage(error)}. It is shown as it is now.`)
      onReload()
    } finally {
      setBusy(false)
    }
  }

  /** The countdown reached zero: ask the server, whose clock decides. */
  const countdownEnded = useCallback(() => onReload(), [onReload])

  return (
    <>
      <a href={back} onClick={onLinkClick(back)}>
        ← Seat map
      </a>
      <h1>Your Order</h1>
      <p className="show-meta">
        {order.show.eventName} · {order.show.venueName} ·{' '}
        {formatShowTime(order.show.startsAt, order.show.endsAt, order.show.venueTimeZone)}
      </p>

      <section className="selection" aria-live="polite">
        {message && (
          <p role="alert" className="hold-message">
            {message}
          </p>
        )}
        {order.status === 'PENDING' && (
          <p className="countdown">
            Your seats are reserved for <Countdown of={order} onExpired={countdownEnded} />
          </p>
        )}
        {order.status === 'EXPIRED' && (
          <p role="alert" className="hold-message">
            This Order expired at its deadline and its seats were released.{' '}
            <a href={back} onClick={onLinkClick(back)}>
              Select seats again
            </a>
          </p>
        )}
        {order.status === 'CANCELLED' && (
          <p role="status" className="hold-message">
            You cancelled this Order and its seats were released.{' '}
            <a href={back} onClick={onLinkClick(back)}>
              Select seats again
            </a>
          </p>
        )}
        {order.status === 'PAID' && (
          <p role="status" className="hold-message">
            This Order is paid.{' '}
            <a href={orderTicketsPath(order.id)} onClick={onLinkClick(orderTicketsPath(order.id))}>
              See your Tickets
            </a>
          </p>
        )}

        <h2>Seats</h2>
        <SeatList seats={order.seats} />
        <Total count={order.seats.length} amount={order.total} />

        {order.status === 'PENDING' && (
          <>
            <p className="hint">
              The prices and total are locked. Checking out did not extend your deadline: when the countdown reaches
              zero, the seats are released. To choose different seats, cancel the Order and hold them again.
            </p>
            <div className="actions">
              <button type="button" className="primary" disabled={busy} onClick={() => void pay()}>
                Pay {formatVnd(order.total)}
              </button>
              <button type="button" disabled={busy} onClick={() => void cancel()}>
                Cancel Order
              </button>
            </div>
          </>
        )}
        <button type="button" className="link" onClick={onReload}>
          Refresh
        </button>
      </section>
    </>
  )
}
