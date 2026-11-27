import { useCallback } from 'react'
import { Link } from 'react-router'
import { NotFoundError } from '../api'
import { formatShowTime, formatVnd } from '../format'
import { organizerEventPath } from '../paths'
import { errorMessage, useRemote } from '../useRemote'
import { fetchEventRevenue } from './api'

/** Event Revenue: the totals of the Event's Paid Orders per Show, with tickets sold out of capacity. */
export function EventRevenuePage({ eventId }: { eventId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchEventRevenue(eventId, signal), [eventId])
  const [revenue, reload] = useRemote(load, eventId)

  return (
    <>
      <Link to={organizerEventPath(eventId)}>← Back to the Event</Link>
      {revenue.kind === 'loading' && <p>Loading Event Revenue…</p>}
      {revenue.kind === 'failed' &&
        (revenue.error instanceof NotFoundError ? (
          <p role="alert">This Event does not exist.</p>
        ) : (
          <p role="alert">
            Could not load Event Revenue: {errorMessage(revenue.error)}{' '}
            <button type="button" className="link" onClick={reload}>
              Try again
            </button>
          </p>
        ))}
      {revenue.kind === 'loaded' && (
        <>
          <h1>Revenue: {revenue.value.eventName}</h1>
          <p className="hint">Only Paid Orders count. Pending, Expired and Cancelled Orders do not.</p>
          <table className="organizer-table">
            <thead>
              <tr>
                <th scope="col">Show</th>
                <th scope="col">Venue</th>
                <th scope="col">Tickets sold</th>
                <th scope="col">Revenue</th>
              </tr>
            </thead>
            <tbody>
              {revenue.value.shows.map((show) => (
                <tr key={show.showId}>
                  <td>{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</td>
                  <td>{show.venue.name}</td>
                  <td>
                    {show.ticketsSold} / {show.capacity}
                  </td>
                  <td>{formatVnd(show.revenue)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot>
              <tr>
                <th scope="row" colSpan={2}>
                  Total
                </th>
                <td>
                  {revenue.value.ticketsSold} / {revenue.value.capacity}
                </td>
                <td>{formatVnd(revenue.value.revenue)}</td>
              </tr>
            </tfoot>
          </table>
        </>
      )}
    </>
  )
}
