import { fetchMyTickets, type ShowTickets, type Ticket } from './api'
import { useAuth } from './auth'
import { categoryName, formatShowTime, ticketStatusName } from './format'
import { myTicketsPath, onLinkClick, signInPath, ticketPath } from './navigation'
import { TicketQrThumbnail } from './TicketQr'
import { errorMessage, useRemote } from './useRemote'

/**
 * "My tickets": the signed-in Customer's own Tickets grouped by Show and Order, newest first. Each
 * Ticket shows its seat, reference, status and QR, and opens as a full-screen QR.
 */
export function MyTicketsPage() {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(myTicketsPath())
    return (
      <p>
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
        to see your Tickets.
      </p>
    )
  }
  return <SignedInMyTickets />
}

function SignedInMyTickets() {
  const [mine, reload] = useRemote(fetchMyTickets, 'mine')

  if (mine.kind === 'failed') {
    return (
      <p role="alert">
        Could not load your Tickets: {errorMessage(mine.error)}{' '}
        <button type="button" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  if (mine.kind === 'loading') {
    return <p>Loading your Tickets…</p>
  }
  const { shows } = mine.value
  return (
    <>
      <h1>My tickets</h1>
      {shows.length === 0 ? (
        <p>
          You have no Tickets yet. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
        </p>
      ) : (
        <>
          {shows.map((group) => (
            <ShowGroup key={group.show.id} group={group} />
          ))}
          <p className="hint">
            Open a Ticket to show its QR full screen. The Ticket reference is for talking about a Ticket; it cannot be
            used in place of the QR.
          </p>
        </>
      )}
    </>
  )
}

const paidAtFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function ShowGroup({ group }: { group: ShowTickets }) {
  const { show, hasTakenPlace } = group
  return (
    <section className="selection ticket-show">
      <h2>{show.eventName}</h2>
      <p className="show-meta">
        {show.venueName} · {formatShowTime(show.startsAt, show.endsAt, show.venueTimeZone)}
      </p>
      {hasTakenPlace && <p className="taken-place">Show has taken place</p>}
      {group.orders.map((order) => (
        <div key={order.id} className="ticket-order">
          <h3>
            Order {order.id} · paid {paidAtFormat.format(new Date(order.paidAt))}
          </h3>
          <ul className="ticket-list">
            {order.tickets.map((ticket) => (
              <TicketCard key={ticket.id} ticket={ticket} hasTakenPlace={hasTakenPlace} />
            ))}
          </ul>
        </div>
      ))}
    </section>
  )
}

function TicketCard({ ticket, hasTakenPlace }: { ticket: Ticket; hasTakenPlace: boolean }) {
  const open = ticketPath(ticket.id)
  return (
    <li className="ticket-card">
      <a href={open} onClick={onLinkClick(open)} aria-label={`Open Ticket ${ticket.reference} as a full-screen QR`}>
        <TicketQrThumbnail ticketId={ticket.id} reference={ticket.reference} />
      </a>
      <div>
        <p className="ticket-seat">
          {ticket.seatLabel} · {categoryName(ticket.category)}
        </p>
        <p>
          Ticket reference <strong className="ticket-reference">{ticket.reference}</strong>
        </p>
        <p>
          <span className="badge valid">{ticketStatusName(ticket.status)}</span>
          {hasTakenPlace && <span className="taken-place"> · Show has taken place</span>}
        </p>
        <a href={open} onClick={onLinkClick(open)}>
          Open QR
        </a>
      </div>
    </li>
  )
}
