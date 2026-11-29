import { Link, useLocation } from 'react-router'
import { useMemo } from 'react'
import { fetchCatalogueEvent, NotFoundError } from './api'
import { catalogueUrl, isFiltered, searchFromQuery } from './catalogueSearch'
import { formatShowTime, formatVnd, genreName } from './format'
import { eventPath, showPath } from './paths'
import { BackLink, DateTile, ErrorState, EventArt, Icon, Loading } from './ui'
import { errorMessage, useRemote } from './useRemote'

/**
 * A Published Event with its Shows, to choose the one to book. Opened from the catalogue, it keeps
 * the catalogue's search in its URL and lists only the Shows that match it, as the catalogue did.
 */
export function EventPage({ eventId }: { eventId: number }) {
  const location = useLocation()
  const search = useMemo(() => ({ ...searchFromQuery(location.search), page: undefined }), [location.search])
  const [event, reload] = useRemote(
    (signal) => fetchCatalogueEvent(eventId, search, signal),
    `${eventId} ${JSON.stringify(search)}`,
  )
  const filtered = isFiltered(search)

  return (
    <>
      <BackLink to={catalogueUrl(search)}>All Events</BackLink>
      {event.kind === 'loading' && <Loading>Loading the Event…</Loading>}
      {event.kind === 'failed' &&
        (!(event.error instanceof NotFoundError) ? (
          <ErrorState onRetry={reload}>Could not load the Event: {errorMessage(event.error)}</ErrorState>
        ) : filtered ? (
          <ErrorState>
            None of this Event's Shows match your search. <Link to={eventPath(eventId)}>See all its Shows</Link>
          </ErrorState>
        ) : (
          <ErrorState>
            This Event is not on sale. <Link to="/">See all Events</Link>
          </ErrorState>
        ))}
      {event.kind === 'loaded' && (
        <>
          <section className="event-hero">
            <div className="event-hero-media">
              <EventArt event={event.value} />
            </div>
            <div className="event-hero-text">
              <span className="badge genre">{genreName(event.value.genre)}</span>
              <h1>{event.value.name}</h1>
              <p>{event.value.description}</p>
              {event.value.shows.length > 0 && (
                <p className="event-hero-price">
                  From <strong>{formatVnd(Math.min(...event.value.shows.map((show) => show.prices.standard)))}</strong>
                </p>
              )}
            </div>
          </section>

          <div className="section-title">
            <h2>Choose a Show</h2>
            <span className="results-count">
              {event.value.shows.length} {event.value.shows.length === 1 ? 'Show' : 'Shows'}
            </span>
          </div>
          {filtered && (
            <p className="notice">
              Only the Shows that match your search are listed. <Link to={eventPath(eventId)}>See all Shows</Link>
            </p>
          )}
          <ul className="show-list">
            {event.value.shows.map((show) => (
              <li key={show.id}>
                <Link className={`show-row${show.salesOpen ? '' : ' closed'}`} to={showPath(show.id)}>
                  <DateTile startsAt={show.startsAt} timeZone={show.venue.timeZone} />
                  <span className="show-info">
                    <span className="show-venue">
                      {show.venue.name} · {show.venue.city}
                    </span>
                    <span className="show-address">{show.venue.address}</span>
                    <span className="show-time">
                      <Icon name="clock" size={14} /> {formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}
                    </span>
                  </span>
                  <span className="show-prices">
                    <span className="badge premium">Premium {formatVnd(show.prices.premium)}</span>
                    <span className="badge standard">Standard {formatVnd(show.prices.standard)}</span>
                  </span>
                  {show.salesOpen ? (
                    <span className="btn primary show-choose">
                      Choose seats <Icon name="arrowRight" size={16} />
                    </span>
                  ) : (
                    <span className="show-action closed">Sales closed — the Show has started</span>
                  )}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  )
}
