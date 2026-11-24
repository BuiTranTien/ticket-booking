import { useState } from 'react'
import { fetchOrderHistory, ORDER_STATUSES, type OrderStatus, type OrderSummary } from './api'
import { useAuth } from './auth'
import { formatShowTime, formatVnd, orderStatusName } from './format'
import { myOrdersPath, onLinkClick, orderPath, orderTicketsPath, signInPath } from './navigation'
import { errorMessage, useRemote } from './useRemote'

/** What the history shows: Orders in one status, or all of them, one page (from 0) at a time. */
interface HistoryView {
  status?: OrderStatus
  page?: number
}

/**
 * "My orders": the signed-in Customer's own Orders in every status, newest first, one page at a
 * time and optionally filtered by status. A Paid Order opens its Tickets; any other opens the
 * Order screen, where a Pending Order is paid. The filter and page live in the URL query, so a
 * reload or the back button returns to the same page.
 */
export function MyOrdersPage() {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    const signIn = signInPath(myOrdersPath())
    return (
      <p>
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>{' '}
        to see your Orders.
      </p>
    )
  }
  return <SignedInMyOrders />
}

function SignedInMyOrders() {
  const [view, setView] = useState<HistoryView>(viewFromUrl)
  const [history, reload] = useRemote((signal) => fetchOrderHistory(view, signal), JSON.stringify(view))

  function apply(next: HistoryView) {
    window.history.replaceState(null, '', urlOf(next))
    setView(next)
  }

  return (
    <>
      <h1>My orders</h1>
      <label className="order-filter">
        Status{' '}
        <select
          value={view.status ?? ''}
          onChange={(event) => apply({ status: ORDER_STATUSES.find((status) => status === event.target.value) })}
        >
          <option value="">All</option>
          {ORDER_STATUSES.map((status) => (
            <option key={status} value={status}>
              {orderStatusName(status)}
            </option>
          ))}
        </select>
      </label>
      {history.kind === 'loading' && <p>Loading your Orders…</p>}
      {history.kind === 'failed' && (
        <p role="alert">
          Could not load your Orders: {errorMessage(history.error)}{' '}
          <button type="button" onClick={reload}>
            Try again
          </button>
        </p>
      )}
      {history.kind === 'loaded' && (
        <>
          {history.value.totalItems === 0 ? (
            view.status ? (
              <p>You have no {orderStatusName(view.status)} Orders.</p>
            ) : (
              <p>
                You have no Orders yet. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
              </p>
            )
          ) : (
            <ul className="order-list">
              {history.value.items.map((order) => (
                <OrderEntry key={order.id} order={order} />
              ))}
            </ul>
          )}
          {history.value.items.length === 0 && history.value.totalItems > 0 && (
            <p>
              This page is past the last one.{' '}
              <button type="button" className="link" onClick={() => apply({ ...view, page: 0 })}>
                Go to the first page
              </button>
            </p>
          )}
          {history.value.totalPages > 1 && (
            <nav className="pagination" aria-label="Pages of Orders">
              <button
                type="button"
                disabled={history.value.page === 0}
                onClick={() => apply({ ...view, page: history.value.page - 1 })}
              >
                ← Previous
              </button>
              <span>
                Page {history.value.page + 1} of {history.value.totalPages}
              </span>
              <button
                type="button"
                disabled={history.value.page + 1 >= history.value.totalPages}
                onClick={() => apply({ ...view, page: history.value.page + 1 })}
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

const momentFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function formatMoment(instant: string): string {
  return momentFormat.format(new Date(instant))
}

/** When the Order reached its status: created, paid, cancelled, or expired at its deadline. */
function happened(order: OrderSummary): string {
  switch (order.status) {
    case 'PENDING':
      return `Created ${formatMoment(order.createdAt)} · pay before ${formatMoment(order.deadline)}`
    case 'PAID':
      return order.paidAt ? `Paid ${formatMoment(order.paidAt)}` : 'Paid'
    case 'EXPIRED':
      return `Expired ${formatMoment(order.deadline)}`
    case 'CANCELLED':
      return order.cancelledAt ? `Cancelled ${formatMoment(order.cancelledAt)}` : `Created ${formatMoment(order.createdAt)}`
  }
}

function OrderEntry({ order }: { order: OrderSummary }) {
  const { show } = order
  const open = order.status === 'PAID' ? orderTicketsPath(order.id) : orderPath(order.id)
  const action = order.status === 'PAID' ? 'See Tickets' : order.status === 'PENDING' ? 'Continue to payment' : 'View Order'
  return (
    <li className="selection order-entry">
      <h2>
        <a href={open} onClick={onLinkClick(open)}>
          {show.eventName}
        </a>
      </h2>
      <p className="show-meta">
        {show.venueName} · {formatShowTime(show.startsAt, show.endsAt, show.venueTimeZone)}
      </p>
      <p>
        <span className={`badge order-status ${order.status.toLowerCase()}`}>{orderStatusName(order.status)}</span>{' '}
        Order {order.id} · {order.seatCount} {order.seatCount === 1 ? 'seat' : 'seats'} ·{' '}
        <strong>{formatVnd(order.total)}</strong>
      </p>
      <p className="hint">{happened(order)}</p>
      <a href={open} onClick={onLinkClick(open)} aria-label={`${action}: Order ${order.id}`}>
        {action}
      </a>
    </li>
  )
}

function viewFromUrl(): HistoryView {
  const query = new URLSearchParams(window.location.search)
  const status = query.get('status')
  const page = Number(query.get('page'))
  return {
    status: ORDER_STATUSES.find((known) => known === status),
    page: Number.isInteger(page) && page > 0 ? page : undefined,
  }
}

/** The history's own URL for `view`. */
function urlOf(view: HistoryView): string {
  const query = new URLSearchParams()
  if (view.status) {
    query.set('status', view.status)
  }
  if (view.page) {
    query.set('page', String(view.page))
  }
  const search = query.toString()
  return search ? `${myOrdersPath()}?${search}` : myOrdersPath()
}
