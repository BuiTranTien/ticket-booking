import { Link } from 'react-router'
import { useState, type FormEvent } from 'react'
import { fetchCities, fetchEvents, GENRES, searchQuery, type EventSearch, type EventSummary, type Genre } from './api'
import { formatShowTime, formatVnd, genreName } from './format'
import { showPath } from './paths'
import { DateTile, EmptyState, ErrorState, Icon, type IconName } from './ui'
import { errorMessage, useRemote } from './useRemote'

/**
 * The public catalogue: Published Events with their image, description and the Shows that match
 * the search, one page at a time. The search lives in the page's URL query, so a reload or the
 * back button from a seat map returns to the same results.
 */
export function CataloguePage() {
  const [search, setSearch] = useState<EventSearch>(searchFromUrl)
  const [events, reload] = useRemote((signal) => fetchEvents(search, signal), JSON.stringify(search))

  function apply(next: EventSearch) {
    window.history.replaceState(null, '', urlOf(next))
    setSearch(next)
  }

  const filtered = Boolean(search.keyword || search.genre || search.city || search.from || search.to)

  return (
    <>
      <section className="hero">
        <div className="container hero-inner">
          <p className="eyebrow">Concerts · Theatre · Sports · Conferences</p>
          <h1>
            Find your seat for the <em>next great night out</em>
          </h1>
          <p className="hero-lead">
            Browse live Events, pick the exact seats you want on the map, and keep your QR Tickets in your account.
          </p>
        </div>
      </section>
      <div className="container catalogue-body">
        <SearchForm search={search} onSearch={(next) => apply({ ...next, page: 0 })} />

        <div className="results-bar">
          <h2>{filtered ? 'Search results' : 'Upcoming Events'}</h2>
          {events.kind === 'loaded' && events.value.totalItems > 0 && (
            <p className="results-count" aria-live="polite">
              {`${events.value.totalItems} ${events.value.totalItems === 1 ? 'Event' : 'Events'}`}
            </p>
          )}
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
                <EventCard key={event.id} event={event} />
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

/**
 * The keyword applies when the form is submitted; Genre, city and dates apply as soon as they
 * change. Any change starts again from the first page.
 */
function SearchForm({ search, onSearch }: { search: EventSearch; onSearch: (search: EventSearch) => void }) {
  const [keyword, setKeyword] = useState(search.keyword ?? '')
  const [cities] = useRemote(fetchCities, 'cities')
  const cityOptions = cities.kind === 'loaded' ? cities.value : search.city ? [search.city] : []

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    onSearch({ ...search, keyword })
  }

  function clear() {
    setKeyword('')
    onSearch({})
  }

  const filtered = Boolean(search.keyword || search.genre || search.city || search.from || search.to)

  return (
    <form className="catalogue-search" role="search" onSubmit={submit}>
      <label className="search-keyword">
        Search
        <input
          type="search"
          value={keyword}
          placeholder="Event name or description"
          onChange={(event) => setKeyword(event.target.value)}
        />
        <Icon name="search" />
      </label>
      <label className="city-filter">
        City
        <select
          value={search.city ?? ''}
          onChange={(event) => onSearch({ ...search, keyword, city: event.target.value || undefined })}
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
          onChange={(event) => onSearch({ ...search, keyword, from: event.target.value || undefined })}
        />
      </label>
      <label>
        To
        <input
          type="date"
          value={search.to ?? ''}
          min={search.from}
          onChange={(event) => onSearch({ ...search, keyword, to: event.target.value || undefined })}
        />
      </label>
      <div className="search-actions">
        <button type="submit" className="primary">
          <Icon name="search" size={17} />
          Search
        </button>
      </div>
      <div className="genre-filter">
        <span className="genre-filter-label" id="genre-label">
          Genre
        </span>
        <div className="pills" role="group" aria-labelledby="genre-label">
          <GenrePill pressed={!search.genre} onClick={() => onSearch({ ...search, keyword, genre: undefined })}>
            All genres
          </GenrePill>
          {GENRES.map((genre) => (
            <GenrePill key={genre} pressed={search.genre === genre} onClick={() => onSearch({ ...search, keyword, genre })}>
              {genreName(genre)}
            </GenrePill>
          ))}
        </div>
        {filtered && (
          <button type="button" className="link clear-filters" onClick={clear}>
            Clear filters
          </button>
        )}
      </div>
    </form>
  )
}

function GenrePill({ pressed, onClick, children }: { pressed: boolean; onClick: () => void; children: string }) {
  return (
    <button type="button" className="pill" aria-pressed={pressed} onClick={onClick}>
      {children}
    </button>
  )
}

/** The icon on a Genre's placeholder, shown when its Event has no image. */
function genreIcon(genre: Genre): IconName {
  switch (genre) {
    case 'CONCERT':
      return 'music'
    case 'THEATRE':
      return 'mask'
    case 'SPORTS':
      return 'trophy'
    case 'CONFERENCE':
      return 'mic'
    case 'OTHER':
      return 'sparkle'
  }
}

function EventCard({ event }: { event: EventSummary }) {
  const lowest = event.shows.length > 0 ? Math.min(...event.shows.map((show) => show.prices.standard)) : undefined
  return (
    <article className="event">
      <div className="event-media">
        {event.imageUrl ? (
          <img className="event-image" src={event.imageUrl} alt="" loading="lazy" />
        ) : (
          <div className="event-image placeholder" aria-hidden="true">
            <Icon name={genreIcon(event.genre)} size={40} />
            <span>{genreName(event.genre)}</span>
          </div>
        )}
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
        <ul className="shows">
          {event.shows.map((show) => (
            <li key={show.id}>
              <Link className={`show-card${show.salesOpen ? '' : ' closed'}`} to={showPath(show.id)}>
                <DateTile startsAt={show.startsAt} timeZone={show.venue.timeZone} />
                <span className="show-info">
                  <span className="show-venue">
                    {show.venue.name} · {show.venue.city}
                  </span>
                  <span className="show-address">{show.venue.address}</span>
                  <span className="show-time">{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</span>
                  <span className="show-prices">
                    <span className="badge premium">Premium {formatVnd(show.prices.premium)}</span>
                    <span className="badge standard">Standard {formatVnd(show.prices.standard)}</span>
                  </span>
                </span>
                {show.salesOpen ? (
                  <span className="show-action">
                    <Icon name="arrowRight" size={17} />
                    <span className="visually-hidden">Choose seats</span>
                  </span>
                ) : (
                  <span className="show-action closed">Sales closed — the Show has started</span>
                )}
              </Link>
            </li>
          ))}
        </ul>
      </div>
    </article>
  )
}

const DATE = /^\d{4}-\d{2}-\d{2}$/

/** The search in the page's URL query; anything malformed is left out. */
function searchFromUrl(): EventSearch {
  const query = new URLSearchParams(window.location.search)
  const genre = query.get('genre')
  const date = (name: string) => {
    const value = query.get(name)
    return value && DATE.test(value) ? value : undefined
  }
  const from = date('from')
  const to = date('to')
  const page = Number(query.get('page'))
  return {
    keyword: query.get('q') ?? undefined,
    genre: GENRES.find((known) => known === genre),
    city: query.get('city') || undefined,
    from,
    to: to && !(from && to < from) ? to : undefined,
    page: Number.isInteger(page) && page > 0 ? page : undefined,
  }
}

/** The catalogue's own URL for `search`: the API's query parameters, apart from the page size. */
function urlOf(search: EventSearch): string {
  const query = searchQuery(search).toString()
  return query ? `/?${query}` : '/'
}
