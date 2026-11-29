import { Link, useNavigate } from 'react-router'
import { useCallback, useEffect, useState } from 'react'
import { cancelOrder, fetchOrder, NotFoundError, startPayment, type Order } from './api'
import { useAuth } from './auth'
import { Countdown, SeatList, ShowSummaryHead, Total } from './BookingSummary'
import { formatVnd } from './format'
import { announceReservationChange, onChangedElsewhere } from './holds'
import { orderPath, orderTicketsPath, paymentPath, showPath, signInPath } from './paths'
import { BackLink, BookingSteps, ErrorState, Icon, Loading, SignInPrompt } from './ui'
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
    return <SignInPrompt to={signIn}>to see your Order.</SignInPrompt>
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
      <ErrorState>
        This Order does not exist. <Link to="/">See all Events</Link>
      </ErrorState>
    ) : (
      <ErrorState onRetry={reload}>Could not load your Order: {errorMessage(order.error)}</ErrorState>
    )
  }
  if (shown === undefined) {
    return <Loading>Loading your Order…</Loading>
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
  const navigate = useNavigate()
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
    <div className="checkout">
      <BackLink to={back}>Seat map</BackLink>
      <BookingSteps current={order.status === 'PAID' ? 'Tickets' : 'Order'} />
      <h1>Your Order</h1>

      <section className="selection" aria-live="polite">
        <ShowSummaryHead show={order.show} />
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
            <Link to={back}>
              Select seats again
            </Link>
          </p>
        )}
        {order.status === 'CANCELLED' && (
          <p role="status" className="notice neutral">
            You cancelled this Order and its seats were released.{' '}
            <Link to={back}>
              Select seats again
            </Link>
          </p>
        )}
        {order.status === 'PAID' && (
          <p role="status" className="notice success">
            This Order is paid.{' '}
            <Link to={orderTicketsPath(order.id)}>
              See your Tickets
            </Link>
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
                <Icon name="card" size={18} />
                Pay {formatVnd(order.total)}
              </button>
              <button type="button" className="danger" disabled={busy} onClick={() => void cancel()}>
                Cancel Order
              </button>
            </div>
          </>
        )}
        <div className="refresh-link">
          <button type="button" className="link" onClick={onReload}>
            <Icon name="refresh" size={15} />
            Refresh
          </button>
        </div>
      </section>
    </div>
  )
}
