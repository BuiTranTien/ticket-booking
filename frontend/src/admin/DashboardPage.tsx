import { useCallback } from 'react'
import { ORDER_STATUSES } from '../api'
import type { Role } from '../auth'
import { formatShowTime, formatVnd, orderStatusName } from '../format'
import { errorMessage, useRemote } from '../useRemote'
import { fetchDashboard } from './api'
import { roleName } from './format'

const ROLES: Role[] = ['CUSTOMER', 'ORGANIZER', 'ADMIN']

/**
 * The Admin dashboard: Orders by status (Expired from the deadline on), revenue across Paid Orders,
 * tickets sold per Show, Accounts by Role and Order Confirmations marked Failed.
 */
export function DashboardPage() {
  const load = useCallback((signal: AbortSignal) => fetchDashboard(signal), [])
  const [dashboard, reload] = useRemote(load, 'dashboard')

  return (
    <>
      <h1>Dashboard</h1>
      {dashboard.kind === 'loading' && <p>Loading the dashboard…</p>}
      {dashboard.kind === 'failed' && (
        <p role="alert">
          Could not load the dashboard: {errorMessage(dashboard.error)}{' '}
          <button type="button" className="link" onClick={reload}>
            Try again
          </button>
        </p>
      )}
      {dashboard.kind === 'loaded' && (
        <>
          <p className="hint">
            As of {new Date(dashboard.value.serverTime).toLocaleString()}.{' '}
            <button type="button" className="link" onClick={reload}>
              Refresh
            </button>
          </p>
          <div className="dashboard-figures">
            <section className="figure">
              <h2>Revenue</h2>
              <p className="figure-value">{formatVnd(dashboard.value.revenue)}</p>
              <p className="hint">Across all Paid Orders.</p>
            </section>
            <section className="figure">
              <h2>Failed Order Confirmations</h2>
              <p className="figure-value">{dashboard.value.failedOrderConfirmations}</p>
              <p className="hint">Emails given up on after five attempts; they are not resent.</p>
            </section>
            <section className="figure">
              <h2>Orders</h2>
              <dl className="account-details">
                {ORDER_STATUSES.map((status) => (
                  <div key={status} className="figure-row">
                    <dt>{orderStatusName(status)}</dt>
                    <dd>{dashboard.value.ordersByStatus[status]}</dd>
                  </div>
                ))}
              </dl>
              <p className="hint">A Pending Order counts as Expired from its deadline on.</p>
            </section>
            <section className="figure">
              <h2>Accounts</h2>
              <dl className="account-details">
                {ROLES.map((role) => (
                  <div key={role} className="figure-row">
                    <dt>{roleName(role)}</dt>
                    <dd>{dashboard.value.accountsByRole[role]}</dd>
                  </div>
                ))}
              </dl>
            </section>
          </div>
          <h2>Tickets sold per Show</h2>
          {dashboard.value.ticketsSoldPerShow.length === 0 ? (
            <p>There are no Shows yet.</p>
          ) : (
            <table className="organizer-table">
              <thead>
                <tr>
                  <th scope="col">Event</th>
                  <th scope="col">Show</th>
                  <th scope="col">Venue</th>
                  <th scope="col">Tickets sold</th>
                </tr>
              </thead>
              <tbody>
                {dashboard.value.ticketsSoldPerShow.map((show) => (
                  <tr key={show.showId}>
                    <td>{show.eventName}</td>
                    <td>{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</td>
                    <td>
                      {show.venue.name}, {show.venue.city}
                    </td>
                    <td>
                      {show.ticketsSold} / {show.capacity}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </>
  )
}
