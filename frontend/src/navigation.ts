import { useEffect, useState, type MouseEvent } from 'react'

/**
 * The browser app's screens, addressed by URL so they survive reloads and can be linked. Uses the
 * History API directly; nginx serves index.html for every path.
 */
export type Route = { screen: 'catalogue' } | { screen: 'show'; showId: number } | { screen: 'notFound' }

export function parseRoute(path: string): Route {
  if (path === '/' || path === '') {
    return { screen: 'catalogue' }
  }
  const show = /^\/shows\/(\d+)\/?$/.exec(path)
  if (show) {
    return { screen: 'show', showId: Number(show[1]) }
  }
  return { screen: 'notFound' }
}

export function showPath(showId: number): string {
  return `/shows/${showId}`
}

const NAVIGATED = 'app:navigated'

export function navigate(path: string): void {
  if (path !== window.location.pathname) {
    window.history.pushState(null, '', path)
    window.dispatchEvent(new Event(NAVIGATED))
    window.scrollTo(0, 0)
  }
}

export function useRoute(): Route {
  const [route, setRoute] = useState(() => parseRoute(window.location.pathname))
  useEffect(() => {
    const update = () => setRoute(parseRoute(window.location.pathname))
    window.addEventListener('popstate', update)
    window.addEventListener(NAVIGATED, update)
    return () => {
      window.removeEventListener('popstate', update)
      window.removeEventListener(NAVIGATED, update)
    }
  }, [])
  return route
}

/** An in-app link: a real `<a href>` that navigates without reloading the page. */
export function onLinkClick(path: string) {
  return (event: MouseEvent<HTMLAnchorElement>) => {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return
    }
    event.preventDefault()
    navigate(path)
  }
}
