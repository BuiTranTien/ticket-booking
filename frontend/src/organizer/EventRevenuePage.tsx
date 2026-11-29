import { useCallback } from 'react'
import { NotFoundError } from '../api'
import { formatShowTime, formatVnd } from '../format'
import { organizerEventPath } from '../paths'
import { BackLink, ErrorState, Icon, Loading, Meter, PageHeader } from '../ui'
import { errorMessage, useRemote } from '../useRemote'
import { fetchEventRevenue } from './api'

/** Event Revenue: the totals of the Event's Paid Orders per Show, with tickets sold out of capacity. */
export function EventRevenuePage({ eventId }: { eventId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchEventRevenue(eventId, signal), [eventId])
  const [revenue, reload] = useRemote(load, eventId)

  return (
    <>
      <BackLink to={organizerEventPath(eventId)}>Back to the Event</BackLink>
      {revenue.kind === 'loading' && <Loading>Loading Event Revenue…</Loading>}
      {revenue.kind === 'failed' &&
        (revenue.error instanceof NotFoundError ? (
          <ErrorState>This Event does not exist.</ErrorState>
        ) : (
          <ErrorState onRetry={reload}>Could not load Event Revenue: {errorMessage(revenue.error)}</ErrorState>
        ))}
      {revenue.kind === 'loaded' && (
        <>
          <PageHeader
            eyebrow="Organizer · Event Revenue"
            title={`Revenue: ${revenue.value.eventName}`}
            subtitle="Only Paid Orders count. Pending, Expired and Cancelled Orders do not."
          />
          <div className="stat-grid">
            <section className="figure">
              <h2>
                <span className="figure-icon">
                  <Icon name="chart" />
                </span>
                Revenue
              </h2>
              <p className="figure-value">{formatVnd(revenue.value.revenue)}</p>
              <p className="hint">Across {revenue.value.shows.length} {revenue.value.shows.length === 1 ? 'Show' : 'Shows'}.</p>
            </section>
            <section className="figure">
              <h2>
                <span className="figure-icon violet">
                  <Icon name="ticket" />
                </span>
                Tickets sold
              </h2>
              <p className="figure-value">
                {revenue.value.ticketsSold} / {revenue.value.capacity}
              </p>
              <Meter sold={revenue.value.ticketsSold} capacity={revenue.value.capacity} />
            </section>
          </div>
          <div className="table-card">
            <div className="table-scroll">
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
                        <Meter sold={show.ticketsSold} capacity={show.capacity} label />
                      </td>
                      <td className="num">{formatVnd(show.revenue)}</td>
                    </tr>
                  ))}
                </tbody>
                <tfoot>
                  <tr>
                    <th scope="row" colSpan={2}>
                      Total
                    </th>
                    <td className="num">
                      {revenue.value.ticketsSold} / {revenue.value.capacity}
                    </td>
                    <td className="num">{formatVnd(revenue.value.revenue)}</td>
                  </tr>
                </tfoot>
              </table>
            </div>
          </div>
        </>
      )}
    </>
  )
}
