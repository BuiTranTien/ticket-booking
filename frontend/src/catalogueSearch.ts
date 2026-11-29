import { GENRES, searchQuery, type EventSearch } from './api'

/**
 * The catalogue's search as it lives in a URL query (`?q=…&genre=…&city=…&from=…&to=…&page=…`),
 * so a reload or the back button returns to the same results. The home page, the header's search
 * box and an Event's page all read and write it the same way.
 */

const DATE = /^\d{4}-\d{2}-\d{2}$/

/** The search in a URL query string; anything malformed is left out. */
export function searchFromQuery(queryString: string): EventSearch {
  const query = new URLSearchParams(queryString)
  const genre = query.get('genre')
  const date = (name: string) => {
    const value = query.get(name)
    return value && DATE.test(value) ? value : undefined
  }
  const from = date('from')
  const to = date('to')
  const page = Number(query.get('page'))
  return {
    keyword: query.get('q') || undefined,
    genre: GENRES.find((known) => known === genre),
    city: query.get('city') || undefined,
    from,
    to: to && !(from && to < from) ? to : undefined,
    page: Number.isInteger(page) && page > 0 ? page : undefined,
  }
}

/** The query string for `search`, without its leading `?`: the API's parameters, apart from the page size. */
export function queryOf(search: EventSearch): string {
  return searchQuery(search).toString()
}

/** The home page's URL for `search`. */
export function catalogueUrl(search: EventSearch): string {
  const query = queryOf(search)
  return query ? `/?${query}` : '/'
}

/** Whether `search` narrows the catalogue at all. */
export function isFiltered(search: EventSearch): boolean {
  return Boolean(search.keyword || search.genre || search.city || search.from || search.to)
}
