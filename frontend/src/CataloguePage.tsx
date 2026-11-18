import { fetchEvents } from './api'
import { formatShowTime, formatVnd } from './format'
import { onLinkClick, showPath } from './navigation'
import { errorMessage, useRemote } from './useRemote'

/** Every Event with its Shows: Venue, date and time, and category prices. */
export function CataloguePage() {
  const [events, reload] = useRemote(fetchEvents, 'events')

  if (events.kind === 'loading') {
    return <p>Loading Events…</p>
  }
  if (events.kind === 'failed') {
    return (
      <p role="alert">
        Could not load Events: {errorMessage(events.error)}{' '}
        <button type="button" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }

  return (
    <>
      <h1>Events</h1>
      {events.value.map((event) => (
        <section key={event.id} className="event">
          <h2>{event.name}</h2>
          <ul className="shows">
            {event.shows.map((show) => (
              <li key={show.id}>
                <a className="show-card" href={showPath(show.id)} onClick={onLinkClick(showPath(show.id))}>
                  <span className="show-venue">{show.venue.name}</span>
                  <span className="show-time">{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</span>
                  <span className="show-prices">
                    <span className="badge premium">Premium {formatVnd(show.prices.premium)}</span>
                    <span className="badge standard">Standard {formatVnd(show.prices.standard)}</span>
                  </span>
                  <span className={`show-action${show.salesOpen ? '' : ' closed'}`}>
                    {show.salesOpen ? 'Choose seats →' : 'Sales closed — the Show has started'}
                  </span>
                </a>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </>
  )
}
