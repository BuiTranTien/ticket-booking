import { QRCodeSVG } from 'qrcode.react'
import { useCallback } from 'react'
import { fetchTicket, type OwnedTicket } from './api'
import { useRemote, type Remote } from './useRemote'

/**
 * One of the signed-in Customer's Tickets with its secret code, from the owner-only Ticket API.
 * Lists never carry the code, so each QR asks for its own Ticket.
 */
export function useOwnedTicket(ticketId: number): [Remote<OwnedTicket>, () => void] {
  const load = useCallback((signal: AbortSignal) => fetchTicket(ticketId, signal), [ticketId])
  return useRemote(load, ticketId)
}

/**
 * A Ticket's QR, drawn in the browser from its Ticket code and nothing else: no URL, seat, price
 * or personal detail. Always dark on white with a quiet zone, whatever the colour scheme, so any
 * scanner reads it.
 */
export function QrCode({ code, reference, className }: { code: string; reference: string; className?: string }) {
  return (
    <QRCodeSVG
      value={code}
      level="M"
      marginSize={4}
      bgColor="#ffffff"
      fgColor="#000000"
      title={`QR code of Ticket ${reference}`}
      className={className}
    />
  )
}

/** The small QR shown with a Ticket in a list, loaded on its own. */
export function TicketQrThumbnail({ ticketId, reference }: { ticketId: number; reference: string }) {
  const [ticket, reload] = useOwnedTicket(ticketId)
  if (ticket.kind === 'loaded') {
    return <QrCode code={ticket.value.code} reference={reference} className="ticket-qr" />
  }
  if (ticket.kind === 'failed') {
    return (
      <span className="ticket-qr ticket-qr-placeholder" role="alert">
        QR not loaded.{' '}
        <button type="button" className="link" onClick={reload}>
          Retry
        </button>
      </span>
    )
  }
  return <span className="ticket-qr ticket-qr-placeholder" aria-label="Loading QR code" />
}
