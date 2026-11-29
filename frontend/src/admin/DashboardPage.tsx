import { useCallback } from 'react'
import { ORDER_STATUSES } from '../api'
import type { Role } from '../auth'
import { formatShowTime, formatVnd, orderStatusName } from '../format'
import { EmptyState, ErrorState, Icon, Loading, Meter, PageHeader } from '../ui'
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
      <PageHeader
        eyebrow="Admin"
        title="Dashboard"
        subtitle={
          dashboard.kind === 'loaded' && (
            <p className="hint">As of {new Date(dashboard.value.serverTime).toLocaleString()}.</p>
          )
        }
        actions={
          dashboard.kind === 'loaded' && (
            <button type="button" onClick={reload}>
              <Icon name="refresh" size={16} />
              Refresh
            </button>
          )
        }
      />
      {dashboard.kind === 'loading' && <Loading>Loading the dashboard…</Loading>}
      {dashboard.kind === 'failed' && (
        <ErrorState onRetry={reload}>Could not load the dashboard: {errorMessage(dashboard.error)}</ErrorState>
      )}
      {dashboard.kind === 'loaded' && (
        <>
          <div className="stat-grid">
            <section className="figure">
              <h2>
                <span className="figure-icon">
                  <Icon name="chart" />
                </span>
                Revenue
              </h2>
              <p className="figure-value">{formatVnd(dashboard.value.revenue)}</p>
              <p className="hint">Across all Paid Orders.</p>
            </section>
            <section className="figure">
              <h2>
                <span className={dashboard.value.failedOrderConfirmations > 0 ? 'figure-icon danger' : 'figure-icon success'}>
                  <Icon name="mail" />
                </span>
                Failed Order Confirmations
              </h2>
              <p className="figure-value">{dashboard.value.failedOrderConfirmations}</p>
              <p className="hint">Emails given up on after five attempts; they are not resent.</p>
            </section>
            <section className="figure">
              <h2>
                <span className="figure-icon violet">
                  <Icon name="list" />
                </span>
                Orders
              </h2>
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
              <h2>
                <span className="figure-icon violet">
                  <Icon name="users" />
                </span>
                Accounts
              </h2>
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
          <div className="section-title">
            <h2>Tickets sold per Show</h2>
          </div>
          {dashboard.value.ticketsSoldPerShow.length === 0 ? (
            <EmptyState icon="calendar" title="There are no Shows yet." />
          ) : (
            <div className="table-card">
              <div className="table-scroll">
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
                        <td className="cell-title">{show.eventName}</td>
                        <td>{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</td>
                        <td>
                          {show.venue.name}, {show.venue.city}
                        </td>
                        <td>
                          <Meter sold={show.ticketsSold} capacity={show.capacity} label />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </>
      )}
    </>
  )
}
