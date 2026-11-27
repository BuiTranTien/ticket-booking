import { Link } from 'react-router'
import { useCallback } from 'react'
import { fetchOrderTickets, NotFoundError } from './api'
import { useAuth } from './auth'
import { categoryName, formatShowTime } from './format'
import { myTicketsPath, orderPath, orderTicketsPath, signInPath, ticketPath } from './paths'
import { errorMessage, useRemote } from './useRemote'

/**
 * The Tickets issued for one of the signed-in Customer's Paid Orders, one per seat with its short
 * Ticket reference. The Customer lands here right after a successful payment.
 */
export function TicketsPage({ orderId }: { orderId: number }) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(orderTicketsPath(orderId))
    return (
      <p>
        <Link to={signIn}>
          Sign in
        </Link>{' '}
        to see your Tickets.
      </p>
    )
  }
  return <SignedInTickets orderId={orderId} />
}

function SignedInTickets({ orderId }: { orderId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchOrderTickets(orderId, signal), [orderId])
  const [issued, reload] = useRemote(load, orderId)

  if (issued.kind === 'failed') {
    return issued.error instanceof NotFoundError ? (
      <p role="alert">
        This Order does not exist. <Link to="/">See all Events</Link>
      </p>
    ) : (
      <p role="alert">
        Could not load your Tickets: {errorMessage(issued.error)}{' '}
        <button type="button" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  if (issued.kind === 'loading') {
    return <p>Loading your Tickets…</p>
  }
  const { order, tickets } = issued.value
  return (
    <>
      <h1>Your Tickets</h1>
      <p className="show-meta">
        {order.show.eventName} · {order.show.venueName} ·{' '}
        {formatShowTime(order.show.startsAt, order.show.endsAt, order.show.venueTimeZone)}
      </p>
      <section className="selection" aria-live="polite">
        {order.status === 'PAID' ? (
          <>
            <p role="status" className="hold-message">
              Payment succeeded. You have {tickets.length} {tickets.length === 1 ? 'Ticket' : 'Tickets'}, one for each
              seat.
            </p>
            <ul>
              {tickets.map((ticket) => (
                <li key={ticket.id}>
                  <span>
                    {ticket.seatLabel} · {categoryName(ticket.category)}
                  </span>
                  <span>
                    Ticket reference <strong className="ticket-reference">{ticket.reference}</strong>
                  </span>
                  <Link to={ticketPath(ticket.id)}>
                    Show QR
                  </Link>
                </li>
              ))}
            </ul>
            <p className="hint">
              The reference is for talking about a Ticket; it cannot be used in place of the Ticket's QR code.{' '}
              <Link to={myTicketsPath()}>
                See all my tickets
              </Link>
            </p>
          </>
        ) : (
          <p role="alert" className="hold-message">
            This Order has not been paid, so it has no Tickets.{' '}
            <Link to={orderPath(order.id)}>
              See your Order
            </Link>
          </p>
        )}
      </section>
    </>
  )
}
