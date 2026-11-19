import { useCallback } from 'react'
import { fetchOrderTickets, NotFoundError } from './api'
import { useAuth } from './auth'
import { categoryName, formatShowTime } from './format'
import { myTicketsPath, onLinkClick, orderPath, orderTicketsPath, signInPath, ticketPath } from './navigation'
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
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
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
        This Order does not exist. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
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
                  <a href={ticketPath(ticket.id)} onClick={onLinkClick(ticketPath(ticket.id))}>
                    Show QR
                  </a>
                </li>
              ))}
            </ul>
            <p className="hint">
              The reference is for talking about a Ticket; it cannot be used in place of the Ticket's QR code.{' '}
              <a href={myTicketsPath()} onClick={onLinkClick(myTicketsPath())}>
                See all my tickets
              </a>
            </p>
          </>
        ) : (
          <p role="alert" className="hold-message">
            This Order has not been paid, so it has no Tickets.{' '}
            <a href={orderPath(order.id)} onClick={onLinkClick(orderPath(order.id))}>
              See your Order
            </a>
          </p>
        )}
      </section>
    </>
  )
}
