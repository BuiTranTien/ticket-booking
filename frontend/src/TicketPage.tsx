import { Link, useNavigate } from 'react-router'
import { useEffect } from 'react'
import { NotFoundError } from './api'
import { useAuth } from './auth'
import { categoryName, formatShowTime, ticketStatusName } from './format'
import { myTicketsPath, signInPath, ticketPath } from './paths'
import { QrCode, useOwnedTicket } from './TicketQr'
import { ErrorState, Icon, Loading, SignInPrompt } from './ui'
import { errorMessage } from './useRemote'

/**
 * One of the signed-in Customer's Tickets opened as a full-screen QR to present at the door,
 * also after its Show has taken place. Escape or Close goes back to "My tickets".
 */
export function TicketPage({ ticketId }: { ticketId: number }) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(ticketPath(ticketId))
    return <SignInPrompt to={signIn}>to see your Ticket.</SignInPrompt>
  }
  return <SignedInTicket ticketId={ticketId} />
}

function SignedInTicket({ ticketId }: { ticketId: number }) {
  const navigate = useNavigate()
  const [ticket, reload] = useOwnedTicket(ticketId)
  const close = myTicketsPath()

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        navigate(close)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [close, navigate])

  if (ticket.kind === 'failed') {
    return ticket.error instanceof NotFoundError ? (
      <ErrorState>
        This Ticket does not exist.{' '}
        <Link to={close}>
          See my tickets
        </Link>
      </ErrorState>
    ) : (
      <ErrorState onRetry={reload}>Could not load your Ticket: {errorMessage(ticket.error)}</ErrorState>
    )
  }
  if (ticket.kind === 'loading') {
    return <Loading>Loading your Ticket…</Loading>
  }
  const { show, reference, code, seatLabel, category, status, hasTakenPlace } = ticket.value
  return (
    <div className="ticket-fullscreen" role="dialog" aria-modal="true" aria-label={`Ticket ${reference}`}>
      <span className="ticket-fullscreen-brand">
        <Icon name="ticket" size={16} />
        Ticket Booking
      </span>
      <QrCode code={code} reference={reference} className="ticket-qr-large" />
      <div className="ticket-fullscreen-details">
        <p className="ticket-event">{show.eventName}</p>
        <p>{formatShowTime(show.startsAt, show.endsAt, show.venueTimeZone)}</p>
        <p>{show.venueName}</p>
        <p className="ticket-seat">
          {seatLabel} · {categoryName(category)}
        </p>
        <p>
          Ticket reference <strong className="ticket-reference">{reference}</strong> ·{' '}
          <span className="badge valid">{ticketStatusName(status)}</span>
        </p>
        {hasTakenPlace && <p className="taken-place">Show has taken place</p>}
        <Link to={close} className="btn ticket-close">
          <Icon name="close" size={16} />
          Close
        </Link>
      </div>
    </div>
  )
}
