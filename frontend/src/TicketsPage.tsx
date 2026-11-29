import { Link } from 'react-router'
import { useCallback } from 'react'
import { fetchOrderTickets, NotFoundError } from './api'
import { useAuth } from './auth'
import { ShowSummaryHead } from './BookingSummary'
import { categoryName } from './format'
import { myTicketsPath, orderPath, orderTicketsPath, signInPath, ticketPath } from './paths'
import { BookingSteps, ErrorState, Icon, Loading, SignInPrompt } from './ui'
import { errorMessage, useRemote } from './useRemote'

/**
 * The Tickets issued for one of the signed-in Customer's Paid Orders, one per seat with its short
 * Ticket reference. The Customer lands here right after a successful payment.
 */
export function TicketsPage({ orderId }: { orderId: number }) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(orderTicketsPath(orderId))
    return <SignInPrompt to={signIn}>to see your Tickets.</SignInPrompt>
  }
  return <SignedInTickets orderId={orderId} />
}

function SignedInTickets({ orderId }: { orderId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchOrderTickets(orderId, signal), [orderId])
  const [issued, reload] = useRemote(load, orderId)

  if (issued.kind === 'failed') {
    return issued.error instanceof NotFoundError ? (
      <ErrorState>
        This Order does not exist. <Link to="/">See all Events</Link>
      </ErrorState>
    ) : (
      <ErrorState onRetry={reload}>Could not load your Tickets: {errorMessage(issued.error)}</ErrorState>
    )
  }
  if (issued.kind === 'loading') {
    return <Loading>Loading your Tickets…</Loading>
  }
  const { order, tickets } = issued.value
  const paid = order.status === 'PAID'
  return (
    <div className="checkout">
      <BookingSteps current={paid ? 'Tickets' : 'Order'} />
      {paid ? (
        <div className="success-hero">
          <span className="state-icon">
            <Icon name="check" size={30} />
          </span>
          <h1>Your Tickets</h1>
          <p>You're all set. Show the QR of each Ticket at the door.</p>
        </div>
      ) : (
        <h1>Your Tickets</h1>
      )}
      <section className="selection" aria-live="polite">
        <ShowSummaryHead show={order.show} />
        {paid ? (
          <>
            <p role="status" className="notice success">
              Payment succeeded. You have {tickets.length} {tickets.length === 1 ? 'Ticket' : 'Tickets'}, one for each
              seat.
            </p>
            <ul className="ticket-stubs">
              {tickets.map((ticket) => (
                <li key={ticket.id} className="ticket-stub">
                  <span className="ticket-stub-seat">
                    {ticket.seatLabel}
                    <span>{categoryName(ticket.category)}</span>
                  </span>
                  <span className="ticket-stub-ref">
                    Ticket reference <strong className="ticket-reference">{ticket.reference}</strong>
                  </span>
                  <Link className="btn small primary" to={ticketPath(ticket.id)}>
                    <Icon name="qr" size={16} />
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
    </div>
  )
}
