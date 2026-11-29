import { useCallback } from 'react'
import { NotFoundError } from '../api'
import { formatVnd } from '../format'
import { organizerEventPath } from '../paths'
import { SeatMap, ShowBanner } from '../ShowPage'
import { BackLink, ErrorState, Loading } from '../ui'
import { errorMessage, useRemote } from '../useRemote'
import { fetchShowPreview } from './api'

const NOTHING = new Set<number>()

/** The Organizer's preview of one of its Shows with its seat map as Customers see it, also for a Draft Event. */
export function ShowPreviewPage({ showId }: { showId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchShowPreview(showId, signal), [showId])
  const [show, reload] = useRemote(load, showId)

  if (show.kind === 'loading') {
    return <Loading>Loading the seat map…</Loading>
  }
  if (show.kind === 'failed') {
    return show.error instanceof NotFoundError ? (
      <ErrorState>This Show does not exist.</ErrorState>
    ) : (
      <ErrorState onRetry={reload}>Could not load the seat map: {errorMessage(show.error)}</ErrorState>
    )
  }
  const { value } = show
  const available = value.seats.filter((seat) => seat.available).length
  return (
    <>
      <BackLink to={organizerEventPath(value.event.id)}>Back to the Event</BackLink>
      <ShowBanner show={value} eyebrow="Organizer preview" />
      <p className="notice neutral">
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
