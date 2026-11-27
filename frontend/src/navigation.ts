import { useEffect, useState, type MouseEvent } from 'react'

/**
 * The browser app's screens, addressed by URL so they survive reloads and can be linked. Uses the
 * History API directly; nginx serves index.html for every path.
 */
export type Route =
  | { screen: 'catalogue' }
  | { screen: 'show'; showId: number }
  | { screen: 'order'; orderId: number }
  | { screen: 'payment'; attemptId: number }
  | { screen: 'tickets'; orderId: number }
  | { screen: 'myTickets' }
  | { screen: 'myOrders' }
  | { screen: 'ticket'; ticketId: number }
  | { screen: 'signIn' }
  | { screen: 'register' }
  | { screen: 'account' }
  | { screen: 'notFound' }

export function parseRoute(path: string): Route {
  if (path === '/' || path === '') {
    return { screen: 'catalogue' }
  }
  if (path === '/sign-in') {
    return { screen: 'signIn' }
  }
  if (path === '/register') {
    return { screen: 'register' }
  }
  if (path === '/account') {
    return { screen: 'account' }
  }
  const show = /^\/shows\/(\d+)\/?$/.exec(path)
  if (show) {
    return { screen: 'show', showId: Number(show[1]) }
  }
  if (path === '/orders' || path === '/orders/') {
    return { screen: 'myOrders' }
  }
  const order = /^\/orders\/(\d+)\/?$/.exec(path)
  if (order) {
    return { screen: 'order', orderId: Number(order[1]) }
  }
  const tickets = /^\/orders\/(\d+)\/tickets\/?$/.exec(path)
  if (tickets) {
    return { screen: 'tickets', orderId: Number(tickets[1]) }
  }
  if (path === '/tickets' || path === '/tickets/') {
    return { screen: 'myTickets' }
  }
  const ticket = /^\/tickets\/(\d+)\/?$/.exec(path)
  if (ticket) {
    return { screen: 'ticket', ticketId: Number(ticket[1]) }
  }
  const payment = /^\/payments\/(\d+)\/?$/.exec(path)
  if (payment) {
    return { screen: 'payment', attemptId: Number(payment[1]) }
  }
  return { screen: 'notFound' }
}

export function showPath(showId: number): string {
  return `/shows/${showId}`
}

export function orderPath(orderId: number): string {
  return `/orders/${orderId}`
}

/** The mock gateway screen for one Payment Attempt. */
export function paymentPath(attemptId: number): string {
  return `/payments/${attemptId}`
}

/** The Tickets issued for a Paid Order. */
export function orderTicketsPath(orderId: number): string {
  return `/orders/${orderId}/tickets`
}

/** "My orders": the signed-in Customer's Order history. */
export function myOrdersPath(): string {
  return '/orders'
}

/** "My tickets": all of the signed-in Customer's Tickets. */
export function myTicketsPath(): string {
  return '/tickets'
}

/** One Ticket opened as a full-screen QR. Addressed by its id; the Ticket code is never in a URL. */
export function ticketPath(ticketId: number): string {
  return `/tickets/${ticketId}`
}

/** The sign-in screen, returning to `next` (an in-app path) afterwards. */
export function signInPath(next: string): string {
  return next === '/' ? '/sign-in' : `/sign-in?${new URLSearchParams({ next })}`
}

/** The registration screen, returning to `next` (an in-app path) once registered and signed in. */
export function registerPath(next: string): string {
  return next === '/' ? '/register' : `/register?${new URLSearchParams({ next })}`
}

/** The signed-in Account's details and its change-password form. */
export function accountPath(): string {
  return '/account'
}

/** Where the sign-in and registration screens return to: only ever a path within this app. */
export function signInNext(): string {
  const next = new URLSearchParams(window.location.search).get('next')
  return next && next.startsWith('/') && !next.startsWith('//') ? next : '/'
}

/** The current in-app path, including its query. */
export function currentPath(): string {
  return window.location.pathname + window.location.search
}

const NAVIGATED = 'app:navigated'

export function navigate(path: string): void {
  if (path !== currentPath()) {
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
