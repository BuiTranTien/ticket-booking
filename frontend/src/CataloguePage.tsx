import { Link, useLocation, useNavigate } from 'react-router'
import { useMemo } from 'react'
import { fetchCities, fetchEvents, GENRES, type EventSearch, type EventSummary } from './api'
import { catalogueUrl, isFiltered, queryOf, searchFromQuery } from './catalogueSearch'
import { formatShowDate, formatVnd, genreName } from './format'
import { HeroCarousel } from './HeroCarousel'
import { eventPath } from './paths'
import { EmptyState, ErrorState, EventArt, Icon } from './ui'
import { errorMessage, useRemote } from './useRemote'

/**
 * The public catalogue: the Genres under the header, a carousel of Events on sale, and the
 * Published Events that match the search, one page at a time. Each Event opens its own page, where
 * the Customer chooses a Show. The search lives in the page's URL query (the keyword comes from the
 * header's search box), so a reload or the back button returns to the same results.
 */
export function CataloguePage() {
  const location = useLocation()
  const navigate = useNavigate()
  const search = useMemo(() => searchFromQuery(location.search), [location.search])
  const [events, reload] = useRemote((signal) => fetchEvents(search, signal), JSON.stringify(search))

  /** Genre, city and dates apply as soon as they change; any change starts again from the first page. */
  function apply(next: EventSearch) {
    navigate(catalogueUrl(next), { replace: true })
  }

  const filtered = isFiltered(search)
  // An Event's page keeps the search, so it lists only the Shows that match it.
  const eventQuery = queryOf({ ...search, page: undefined })

  return (
    <>
      <section className="showcase">
        <div className="container">
          <div className="pills genre-bar" role="group" aria-label="Genre">
            <button
              type="button"
              className="pill"
              aria-pressed={!search.genre}
              onClick={() => apply({ ...search, genre: undefined, page: 0 })}
            >
              All genres
            </button>
            {GENRES.map((genre) => (
              <button
                key={genre}
                type="button"
                className="pill"
                aria-pressed={search.genre === genre}
                onClick={() => apply({ ...search, genre, page: 0 })}
              >
                {genreName(genre)}
              </button>
            ))}
          </div>
          <HeroCarousel />
        </div>
      </section>

      <div className="container catalogue-body">
        <div className="results-bar">
          <div>
            <h2>{search.keyword ? `Results for “${search.keyword}”` : filtered ? 'Search results' : 'Upcoming Events'}</h2>
            {events.kind === 'loaded' && events.value.totalItems > 0 && (
              <p className="results-count" aria-live="polite">
                {`${events.value.totalItems} ${events.value.totalItems === 1 ? 'Event' : 'Events'}`}
              </p>
            )}
          </div>
          <Filters search={search} onSearch={(next) => apply({ ...next, page: 0 })} />
        </div>

        {events.kind === 'loading' && (
          <div className="event-grid" role="status" aria-label="Loading Events…">
            {[0, 1, 2].map((n) => (
              <div key={n} className="skeleton skeleton-card" aria-hidden="true" />
            ))}
          </div>
        )}
        {events.kind === 'failed' && (
          <ErrorState onRetry={reload}>Could not load Events: {errorMessage(events.error)}</ErrorState>
        )}
        {events.kind === 'loaded' && (
          <>
            {events.value.totalItems === 0 && (
              <EmptyState
                icon="search"
                title={<span aria-live="polite">No Events match your search.</span>}
                action={
                  filtered && (
                    <button type="button" onClick={() => apply({})}>
                      Clear filters
                    </button>
                  )
                }
              >
                Try another keyword, Genre, city or dates.
              </EmptyState>
            )}
            <div className="event-grid">
              {events.value.items.map((event) => (
                <EventCard key={event.id} event={event} to={eventPath(event.id, eventQuery)} />
              ))}
            </div>
            {events.value.items.length === 0 && events.value.totalItems > 0 && (
              <EmptyState icon="list" title="This page is past the last one.">
                <button type="button" className="link" onClick={() => apply({ ...search, page: 0 })}>
                  Go to the first page
                </button>
              </EmptyState>
            )}
            {events.value.totalPages > 1 && (
              <nav className="pagination" aria-label="Pages of Events">
                <button
                  type="button"
                  disabled={events.value.page === 0}
                  onClick={() => apply({ ...search, page: events.value.page - 1 })}
                >
                  <Icon name="chevronLeft" size={16} /> Previous
                </button>
                <span>
                  Page {events.value.page + 1} of {events.value.totalPages}
                </span>
                <button
                  type="button"
                  disabled={events.value.page + 1 >= events.value.totalPages}
                  onClick={() => apply({ ...search, page: events.value.page + 1 })}
                >
                  Next <Icon name="chevronRight" size={16} />
                </button>
              </nav>
            )}
          </>
        )}
      </div>
    </>
  )
}

/** City and dates; the keyword is the header's and the Genre the bar under it. */
function Filters({ search, onSearch }: { search: EventSearch; onSearch: (search: EventSearch) => void }) {
  const [cities] = useRemote(fetchCities, 'cities')
  const cityOptions = cities.kind === 'loaded' ? cities.value : search.city ? [search.city] : []

  return (
    <form className="catalogue-filters" aria-label="Filter Events" onSubmit={(event) => event.preventDefault()}>
      <label>
        City
        <select
          value={search.city ?? ''}
          onChange={(event) => onSearch({ ...search, city: event.target.value || undefined })}
        >
          <option value="">All cities</option>
          {cityOptions.map((city) => (
            <option key={city} value={city}>
              {city}
            </option>
          ))}
        </select>
      </label>
      <label>
        From
        <input
          type="date"
          value={search.from ?? ''}
          max={search.to}
          onChange={(event) => onSearch({ ...search, from: event.target.value || undefined })}
        />
      </label>
      <label>
        To
        <input
          type="date"
          value={search.to ?? ''}
          min={search.from}
          onChange={(event) => onSearch({ ...search, to: event.target.value || undefined })}
        />
      </label>
      {isFiltered(search) && (
        <button type="button" className="link clear-filters" onClick={() => onSearch({})}>
          Clear filters
        </button>
      )}
    </form>
  )
}

/** One Event in the catalogue: opening it lists its Shows to choose from. */
function EventCard({ event, to }: { event: EventSummary; to: string }) {
  const lowest = event.shows.length > 0 ? Math.min(...event.shows.map((show) => show.prices.standard)) : undefined
  const first = event.shows[0]
  const cities = [...new Set(event.shows.map((show) => show.venue.city))]
  const onSale = event.shows.some((show) => show.salesOpen)
  return (
    <Link className="event" to={to}>
      <div className="event-media">
        <EventArt event={event} />
        <span className="badge genre">{genreName(event.genre)}</span>
        {lowest !== undefined && (
          <span className="event-price">
            From <strong>{formatVnd(lowest)}</strong>
          </span>
        )}
      </div>
      <div className="event-body">
        <h2>{event.name}</h2>
        <p className="event-description">{event.description}</p>
        <div className="event-meta">
          {first && (
            <span className="meta-item">
              <Icon name="calendar" size={16} />
              {formatShowDate(first.startsAt, first.venue.timeZone)}
              {event.shows.length > 1 && ` · ${event.shows.length} Shows`}
            </span>
          )}
          {cities.length > 0 && (
            <span className="meta-item">
              <Icon name="pin" size={16} />
              {cities.join(', ')}
            </span>
          )}
        </div>
        <span className={onSale ? 'event-cta' : 'event-cta closed'}>
          {onSale ? 'View Shows' : 'Sales closed'}
          <Icon name="arrowRight" size={16} />
        </span>
      </div>
    </Link>
  )
}
