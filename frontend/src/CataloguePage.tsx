import { useState, type FormEvent } from 'react'
import { fetchCities, fetchEvents, GENRES, searchQuery, type EventSearch, type EventSummary, type Genre } from './api'
import { formatShowTime, formatVnd, genreName } from './format'
import { onLinkClick, showPath } from './navigation'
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

  return (
    <>
      <h1>Events</h1>
      <SearchForm search={search} onSearch={(next) => apply({ ...next, page: 0 })} />
      {events.kind === 'loading' && <p>Loading Events…</p>}
      {events.kind === 'failed' && (
        <p role="alert">
          Could not load Events: {errorMessage(events.error)}{' '}
          <button type="button" onClick={reload}>
            Try again
          </button>
        </p>
      )}
      {events.kind === 'loaded' && (
        <>
          <p className="results-count" aria-live="polite">
            {events.value.totalItems === 0
              ? 'No Events match your search.'
              : `${events.value.totalItems} ${events.value.totalItems === 1 ? 'Event' : 'Events'}`}
          </p>
          {events.value.items.map((event) => (
            <EventCard key={event.id} event={event} />
          ))}
          {events.value.items.length === 0 && events.value.totalItems > 0 && (
            <p>
              This page is past the last one.{' '}
              <button type="button" className="link" onClick={() => apply({ ...search, page: 0 })}>
                Go to the first page
              </button>
            </p>
          )}
          {events.value.totalPages > 1 && (
            <nav className="pagination" aria-label="Pages of Events">
              <button
                type="button"
                disabled={events.value.page === 0}
                onClick={() => apply({ ...search, page: events.value.page - 1 })}
              >
                ← Previous
              </button>
              <span>
                Page {events.value.page + 1} of {events.value.totalPages}
              </span>
              <button
                type="button"
                disabled={events.value.page + 1 >= events.value.totalPages}
                onClick={() => apply({ ...search, page: events.value.page + 1 })}
              >
                Next →
              </button>
            </nav>
          )}
        </>
      )}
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
          placeholder="Name or description"
          onChange={(event) => setKeyword(event.target.value)}
        />
      </label>
      <label>
        Genre
        <select
          value={search.genre ?? ''}
          onChange={(event) => onSearch({ ...search, keyword, genre: (event.target.value || undefined) as Genre | undefined })}
        >
          <option value="">All genres</option>
          {GENRES.map((genre) => (
            <option key={genre} value={genre}>
              {genreName(genre)}
            </option>
          ))}
        </select>
      </label>
      <label>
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
        <button type="submit">Search</button>
        {filtered && (
          <button type="button" className="link" onClick={clear}>
            Clear filters
          </button>
        )}
      </div>
    </form>
  )
}

function EventCard({ event }: { event: EventSummary }) {
  return (
    <article className="event">
      {event.imageUrl ? (
        <img className="event-image" src={event.imageUrl} alt="" loading="lazy" />
      ) : (
        <div className="event-image placeholder" aria-hidden="true">
          <span>{genreName(event.genre)}</span>
        </div>
      )}
      <div className="event-body">
        <h2>{event.name}</h2>
        <span className="badge genre">{genreName(event.genre)}</span>
        <p className="event-description">{event.description}</p>
        <ul className="shows">
          {event.shows.map((show) => (
            <li key={show.id}>
              <a className="show-card" href={showPath(show.id)} onClick={onLinkClick(showPath(show.id))}>
                <span className="show-venue">
                  {show.venue.name} · {show.venue.city}
                </span>
                <span className="show-meta">{show.venue.address}</span>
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
