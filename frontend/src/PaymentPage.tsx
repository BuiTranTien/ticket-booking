import { useCallback, useEffect, useState } from 'react'
import {
  cancelOrder,
  confirmPayment,
  fetchPaymentAttempt,
  NotFoundError,
  startPayment,
  type Order,
  type PaymentAttempt,
  type PaymentOutcome,
} from './api'
import { useAuth } from './auth'
import { Countdown, SeatList, Total } from './BookingSummary'
import { formatShowTime } from './format'
import { announceReservationChange, onChangedElsewhere } from './holds'
import { navigate, onLinkClick, orderPath, orderTicketsPath, paymentPath, showPath, signInPath } from './navigation'
import { errorMessage, useRemote } from './useRemote'

/**
 * The mock gateway: the Customer pays an Order's full locked total by choosing success or failure.
 * The attempt is shown as the server reports it, so a reload or a lost answer shows its real state.
 * Success leads straight to the Tickets just issued. After a failure the Order is still pending
 * until its original deadline, so the Customer may try again with a new attempt or cancel it.
 */
export function PaymentPage({ attemptId }: { attemptId: number }) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(paymentPath(attemptId))
    return (
      <p>
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
        to continue your payment.
      </p>
    )
  }
  return <SignedInPayment attemptId={attemptId} />
}

function SignedInPayment({ attemptId }: { attemptId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchPaymentAttempt(attemptId, signal), [attemptId])
  const [attempt, reload] = useRemote(load, attemptId)
  // The attempt as last reported, by a fetch or by confirming it.
  const [shown, setShown] = useState<PaymentAttempt>()

  // Another tab may pay or cancel the Order meanwhile.
  useEffect(() => onChangedElsewhere(reload), [reload])
  useEffect(() => {
    if (attempt.kind === 'loaded') {
      setShown(attempt.value)
    }
  }, [attempt])

  if (attempt.kind === 'failed') {
    return attempt.error instanceof NotFoundError ? (
      <p role="alert">
        This payment does not exist. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
      </p>
    ) : (
      <p role="alert">
        Could not load your payment: {errorMessage(attempt.error)}{' '}
        <button type="button" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  if (shown === undefined) {
    return <p>Loading your payment…</p>
  }
  return <Gateway attempt={shown} onChanged={setShown} onReload={reload} />
}

function Gateway({
  attempt,
  onChanged,
  onReload,
}: {
  attempt: PaymentAttempt
  onChanged: (attempt: PaymentAttempt) => void
  onReload: () => void
}) {
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<string>()
  const { order } = attempt
  const back = showPath(order.show.id)
  const tickets = orderTicketsPath(order.id)

  async function confirm(outcome: PaymentOutcome) {
    setBusy(true)
    setMessage(undefined)
    try {
      const result = await confirmPayment(attempt.id, outcome)
      announceReservationChange()
      if (result.kind === 'settled' && result.attempt.status === 'SUCCEEDED') {
        navigate(tickets)
        return
      }
      if (result.kind !== 'settled') {
        setMessage(result.message)
      }
      onChanged(result.attempt)
    } catch (error) {
      // The answer was lost, so the outcome may or may not be recorded: show the attempt as it is now.
      setMessage(`Could not confirm the payment: ${errorMessage(error)}. It is shown as it is now.`)
      onReload()
    } finally {
      setBusy(false)
    }
  }

  /** After a failure: a new attempt, or the open one if another tab already started it. */
  async function retry() {
    setBusy(true)
    setMessage(undefined)
    try {
      const started = await startPayment(order.id)
      if (started.kind === 'started') {
        navigate(paymentPath(started.attempt.id))
        return
      }
      setMessage(started.message)
      onReload()
    } catch (error) {
      setMessage(`Could not start a new payment: ${errorMessage(error)}. Please try again.`)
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
      announceReservationChange()
      if (cancellation.kind === 'cancelled') {
        navigate(orderPath(order.id))
        return
      }
      setMessage(cancellation.message)
      onReload()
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
  const canRetry = attempt.status === 'FAILED' && order.status === 'PENDING'

  return (
    <>
      <a href={orderPath(order.id)} onClick={onLinkClick(orderPath(order.id))}>
        ← Your Order
      </a>
      <h1>Mock payment gateway</h1>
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
        {(attempt.status === 'OPEN' || attempt.status === 'FAILED') && order.status === 'PENDING' && (
          <p className="countdown">
            Pay before your seats are released in <Countdown of={order} onExpired={countdownEnded} />
          </p>
        )}
        {attempt.status === 'SUCCEEDED' && (
          <p role="status" className="hold-message">
            This payment succeeded.{' '}
            <a href={tickets} onClick={onLinkClick(tickets)}>
              See your Tickets
            </a>
          </p>
        )}
        {attempt.status === 'FAILED' && <FailedPayment order={order} />}
        {attempt.status === 'OPEN' && (order.status === 'EXPIRED' || order.status === 'CANCELLED') && (
          <UnpayableOrder order={order} />
        )}
        {attempt.status === 'REJECTED' && (
          <p role="alert" className="hold-message">
            {order.status === 'CANCELLED'
              ? 'This payment was not accepted because the Order was cancelled.'
              : 'This payment was not accepted because the Order expired at its deadline.'}{' '}
            <a href={back} onClick={onLinkClick(back)}>
              Select seats again
            </a>
          </p>
        )}

        <h2>Seats</h2>
        <SeatList seats={order.seats} />
        <Total count={order.seats.length} amount={attempt.amount} />

        {attempt.status === 'OPEN' && order.status === 'PENDING' && (
          <>
            <p className="hint">This is a demo gateway: no card details are needed. Choose the outcome of the payment.</p>
            <div className="actions">
              <button type="button" className="primary" disabled={busy} onClick={() => void confirm('SUCCESS')}>
                Payment succeeds
              </button>
              <button type="button" disabled={busy} onClick={() => void confirm('FAILURE')}>
                Payment fails
              </button>
            </div>
          </>
        )}
        {canRetry && (
          <div className="actions">
            <button type="button" className="primary" disabled={busy} onClick={() => void retry()}>
              Try again
            </button>
            <button type="button" disabled={busy} onClick={() => void cancel()}>
              Cancel Order
            </button>
          </div>
        )}
        <button type="button" className="link" onClick={onReload}>
          Refresh
        </button>
      </section>
    </>
  )
}

/**
 * An attempt that is still open but can no longer pay its Order: the countdown reached the
 * deadline, so the Order expired and no outcome will be accepted (ADR 0005). An Order cancelled
 * before cancelling closed its open attempt can show the same way.
 */
function UnpayableOrder({ order }: { order: Order }) {
  const back = showPath(order.show.id)
  return (
    <p role="alert" className="hold-message">
      {order.status === 'EXPIRED'
        ? 'Your Order expired at its deadline and its seats were released, so it can no longer be paid.'
        : 'This Order was cancelled and its seats were released, so it can no longer be paid.'}{' '}
      <a href={back} onClick={onLinkClick(back)}>
        Select seats again
      </a>
    </p>
  )
}

/** A failed attempt, with what has become of its Order since. */
function FailedPayment({ order }: { order: Order }) {
  const back = showPath(order.show.id)
  const tickets = orderTicketsPath(order.id)
  switch (order.status) {
    case 'PENDING':
      return (
        <p role="alert" className="hold-message">
          This payment failed. Nothing was charged and your seats stay reserved until the same deadline. Try again
          or cancel the Order.
        </p>
      )
    case 'PAID':
      return (
        <p role="status" className="hold-message">
          This payment failed, but the Order has since been paid.{' '}
          <a href={tickets} onClick={onLinkClick(tickets)}>
            See your Tickets
          </a>
        </p>
      )
    case 'EXPIRED':
    case 'CANCELLED':
      return (
        <p role="alert" className="hold-message">
          {order.status === 'EXPIRED'
            ? 'This payment failed, and the Order has since expired at its deadline.'
            : 'This payment failed, and the Order has since been cancelled.'}{' '}
          Its seats were released.{' '}
          <a href={back} onClick={onLinkClick(back)}>
            Select seats again
          </a>
        </p>
      )
  }
}
