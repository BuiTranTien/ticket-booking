import { Link } from 'react-router'
import { useState } from 'react'
import { fetchOrderHistory, ORDER_STATUSES, type OrderStatus, type OrderSummary } from './api'
import { useAuth } from './auth'
import { formatShowTime, formatVnd, orderStatusName } from './format'
import { myOrdersPath, orderPath, orderTicketsPath, signInPath } from './paths'
import { DateTile, EmptyState, ErrorState, Icon, Loading, PageHeader, SignInPrompt } from './ui'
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
    return <SignInPrompt to={signIn}>to see your Orders.</SignInPrompt>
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
      <PageHeader eyebrow="Your account" title="My orders" subtitle="Every Order you have made, newest first." />
      <div className="filter-bar">
        <div className="pills" role="group" aria-label="Status">
          <button type="button" className="pill" aria-pressed={!view.status} onClick={() => apply({})}>
            All
          </button>
          {ORDER_STATUSES.map((status) => (
            <button
              key={status}
              type="button"
              className="pill"
              aria-pressed={view.status === status}
              onClick={() => apply({ status })}
            >
              {orderStatusName(status)}
            </button>
          ))}
        </div>
      </div>
      {history.kind === 'loading' && <Loading>Loading your Orders…</Loading>}
      {history.kind === 'failed' && (
        <ErrorState onRetry={reload}>Could not load your Orders: {errorMessage(history.error)}</ErrorState>
      )}
      {history.kind === 'loaded' && (
        <>
          {history.value.totalItems === 0 ? (
            view.status ? (
              <EmptyState icon="list" title={`You have no ${orderStatusName(view.status)} Orders.`} />
            ) : (
              <EmptyState
                icon="list"
                title="You have no Orders yet."
                action={
                  <Link className="btn primary" to="/">
                    See all Events
                  </Link>
                }
              >
                Choose seats for an Event to make your first Order.
              </EmptyState>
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
                <Icon name="chevronLeft" size={16} /> Previous
              </button>
              <span>
                Page {history.value.page + 1} of {history.value.totalPages}
              </span>
              <button
                type="button"
                disabled={history.value.page + 1 >= history.value.totalPages}
                onClick={() => apply({ ...view, page: history.value.page + 1 })}
              >
                Next <Icon name="chevronRight" size={16} />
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
      <DateTile startsAt={show.startsAt} timeZone={show.venueTimeZone} />
      <div>
        <h2>
          <Link to={open}>
            {show.eventName}
          </Link>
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
      </div>
      <Link
        to={open}
        className={order.status === 'PENDING' ? 'btn primary' : 'btn'}
        aria-label={`${action}: Order ${order.id}`}
      >
        {action}
      </Link>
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
