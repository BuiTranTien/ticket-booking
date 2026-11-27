import { useCallback } from 'react'
import { Link } from 'react-router'
import { NotFoundError } from '../api'
import { formatShowTime, formatVnd } from '../format'
import { organizerEventPath } from '../paths'
import { SeatMap } from '../ShowPage'
import { errorMessage, useRemote } from '../useRemote'
import { fetchShowPreview } from './api'

const NOTHING = new Set<number>()

/** The Organizer's preview of one of its Shows with its seat map as Customers see it, also for a Draft Event. */
export function ShowPreviewPage({ showId }: { showId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchShowPreview(showId, signal), [showId])
  const [show, reload] = useRemote(load, showId)

  if (show.kind === 'loading') {
    return <p>Loading the seat map…</p>
  }
  if (show.kind === 'failed') {
    return show.error instanceof NotFoundError ? (
      <p role="alert">This Show does not exist.</p>
    ) : (
      <p role="alert">
        Could not load the seat map: {errorMessage(show.error)}{' '}
        <button type="button" className="link" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  const { value } = show
  const available = value.seats.filter((seat) => seat.available).length
  return (
    <>
      <Link to={organizerEventPath(value.event.id)}>← Back to the Event</Link>
      <h1>Preview: {value.event.name}</h1>
      <p className="show-meta">
        {value.venue.name} · {formatShowTime(value.startsAt, value.endsAt, value.venue.timeZone)}
      </p>
      <p>
        Premium {formatVnd(value.prices.premium)} · Standard {formatVnd(value.prices.standard)} · {available} of{' '}
        {value.seats.length} seats available
      </p>
      <SeatMap
        seats={value.seats}
        salesOpen={value.salesOpen}
        viewOnly
        selected={NOTHING}
        held={NOTHING}
        selectable={() => false}
        onToggle={() => {}}
      />
    </>
  )
}
