import { Link } from 'react-router'
import { fetchMyTickets, type ShowTickets, type Ticket } from './api'
import { useAuth } from './auth'
import { categoryName, formatShowTime, ticketStatusName } from './format'
import { myTicketsPath, signInPath, ticketPath } from './paths'
import { TicketQrThumbnail } from './TicketQr'
import { DateTile, EmptyState, ErrorState, Icon, Loading, PageHeader, SignInPrompt } from './ui'
import { errorMessage, useRemote } from './useRemote'

/**
 * "My tickets": the signed-in Customer's own Tickets grouped by Show and Order, newest first. Each
 * Ticket shows its seat, reference, status and QR, and opens as a full-screen QR.
 */
export function MyTicketsPage() {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(myTicketsPath())
    return <SignInPrompt to={signIn}>to see your Tickets.</SignInPrompt>
  }
  return <SignedInMyTickets />
}

function SignedInMyTickets() {
  const [mine, reload] = useRemote(fetchMyTickets, 'mine')

  if (mine.kind === 'failed') {
    return <ErrorState onRetry={reload}>Could not load your Tickets: {errorMessage(mine.error)}</ErrorState>
  }
  if (mine.kind === 'loading') {
    return <Loading>Loading your Tickets…</Loading>
  }
  const { shows } = mine.value
  return (
    <>
      <PageHeader
        eyebrow="Your account"
        title="My tickets"
        subtitle="Open a Ticket to show its QR full screen at the door."
      />
      {shows.length === 0 ? (
        <EmptyState
          title="You have no Tickets yet."
          action={
            <Link className="btn primary" to="/">
              See all Events
            </Link>
          }
        >
          Tickets appear here as soon as an Order is paid.
        </EmptyState>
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
      <div className="ticket-show-head">
        <DateTile startsAt={show.startsAt} timeZone={show.venueTimeZone} />
        <div>
          <h2>{show.eventName}</h2>
          <p className="show-meta">
            {show.venueName} · {formatShowTime(show.startsAt, show.endsAt, show.venueTimeZone)}
          </p>
        </div>
        {hasTakenPlace && <p className="taken-place">Show has taken place</p>}
      </div>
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
      <Link to={open} aria-label={`Open Ticket ${ticket.reference} as a full-screen QR`}>
        <TicketQrThumbnail ticketId={ticket.id} reference={ticket.reference} />
      </Link>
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
        <Link to={open} className="ticket-open">
          Open QR <Icon name="arrowRight" size={15} />
        </Link>
      </div>
    </li>
  )
}
