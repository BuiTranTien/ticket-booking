import { useCallback, useState } from 'react'
import { EmptyState, ErrorState, Icon, Loading, PageHeader } from '../ui'
import { errorMessage, useRemote } from '../useRemote'
import { AUDIT_ACTIONS, fetchAccounts, fetchAuditEntries, type AuditAction, type AuditFilter } from './api'
import { auditActionName, formatMoment, roleName } from './format'

/** Every Audit Entry, Organizers' and Admins', newest first, filtered by actor and action. */
export function AuditLogPage() {
  const [filter, setFilter] = useState<AuditFilter>({})
  const loadEntries = useCallback((signal: AbortSignal) => fetchAuditEntries(filter, signal), [filter])
  const [entries, reload] = useRemote(loadEntries, filter)
  // Only Organizers and Admins make audited changes, so only they are offered as actors.
  const loadActors = useCallback(
    (signal: AbortSignal) => fetchAccounts(signal).then((all) => all.filter((a) => a.role !== 'CUSTOMER')),
    [],
  )
  const [actors] = useRemote(loadActors, 'actors')

  return (
    <>
      <PageHeader
        eyebrow="Admin"
        title="Audit log"
        subtitle="Every change Organizers and Admins have made, newest first."
      />
      <form className="audit-filters form" onSubmit={(event) => event.preventDefault()}>
        <label>
          Actor
          <select
            value={filter.actorId ?? ''}
            onChange={(event) =>
              setFilter({ ...filter, actorId: event.target.value ? Number(event.target.value) : undefined, page: 0 })
            }
          >
            <option value="">Anyone</option>
            {actors.kind === 'loaded' &&
              actors.value.map((actor) => (
                <option key={actor.id} value={actor.id}>
                  {actor.fullName} ({actor.email}, {roleName(actor.role)})
                </option>
              ))}
          </select>
        </label>
        <label>
          Action
          <select
            value={filter.action ?? ''}
            onChange={(event) =>
              setFilter({ ...filter, action: (event.target.value || undefined) as AuditAction | undefined, page: 0 })
            }
          >
            <option value="">Any action</option>
            {AUDIT_ACTIONS.map((action) => (
              <option key={action} value={action}>
                {auditActionName(action)}
              </option>
            ))}
          </select>
        </label>
      </form>
      {entries.kind === 'loading' && <Loading>Loading Audit Entries…</Loading>}
      {entries.kind === 'failed' && (
        <ErrorState onRetry={reload}>Could not load the audit log: {errorMessage(entries.error)}</ErrorState>
      )}
      {entries.kind === 'loaded' &&
        (entries.value.items.length === 0 ? (
          <EmptyState icon="shield" title="No Audit Entries match." />
        ) : (
          <>
            <div className="table-card">
              <div className="table-scroll">
                <table className="organizer-table">
                  <thead>
                    <tr>
                      <th scope="col">When</th>
                      <th scope="col">Who</th>
                      <th scope="col">Action</th>
                      <th scope="col">Target</th>
                      <th scope="col">Change</th>
                    </tr>
                  </thead>
                  <tbody>
                    {entries.value.items.map((entry) => (
                      <tr key={entry.id}>
                        <td className="num">{formatMoment(entry.createdAt)}</td>
                        <td>
                          <span className="cell-title">{entry.actor.fullName}</span>
                          <span className="cell-sub">{entry.actor.email}</span>
                        </td>
                        <td>
                          <span className="badge role">{auditActionName(entry.action)}</span>
                        </td>
                        <td>
                          {entry.targetType.charAt(0) + entry.targetType.slice(1).toLowerCase()} {entry.targetId}
                        </td>
                        <td>{entry.summary}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
            <nav className="pagination" aria-label="Audit log pages">
              <button
                type="button"
                disabled={entries.value.page === 0}
                onClick={() => setFilter({ ...filter, page: entries.value.page - 1 })}
              >
                <Icon name="chevronLeft" size={16} /> Newer
              </button>
              <span>
                Page {entries.value.page + 1} of {Math.max(entries.value.totalPages, 1)} ({entries.value.totalItems}{' '}
                entries)
              </span>
              <button
                type="button"
                disabled={entries.value.page + 1 >= entries.value.totalPages}
                onClick={() => setFilter({ ...filter, page: entries.value.page + 1 })}
              >
                Older <Icon name="chevronRight" size={16} />
              </button>
            </nav>
          </>
        ))}
    </>
  )
}
