import { useCallback } from 'react'
import { Link } from 'react-router'
import { genreName } from '../format'
import { newEventPath, organizerEventPath } from '../paths'
import { EmptyState, ErrorState, Icon, Loading, PageHeader } from '../ui'
import { errorMessage, useRemote } from '../useRemote'
import { fetchOrganizerEvents } from './api'
import { eventStatusName } from './format'

/** The Organizer's own Events, Drafts included, newest first. */
export function EventListPage() {
  const load = useCallback((signal: AbortSignal) => fetchOrganizerEvents(signal), [])
  const [events, reload] = useRemote(load, 'events')
  const newEvent = (
    <Link className="btn primary" to={newEventPath()}>
      <Icon name="plus" size={17} />
      New Event
    </Link>
  )

  return (
    <>
      <PageHeader
        eyebrow="Organizer"
        title="My events"
        subtitle="Draft, publish and schedule your Events, and follow their sales."
        actions={newEvent}
      />
      {events.kind === 'loading' && <Loading>Loading your Events…</Loading>}
      {events.kind === 'failed' && (
        <ErrorState onRetry={reload}>Could not load your Events: {errorMessage(events.error)}</ErrorState>
      )}
      {events.kind === 'loaded' &&
        (events.value.length === 0 ? (
          <EmptyState icon="calendar" title="You have no Events yet." action={newEvent}>
            Create a Draft, add its details, image and Shows, then publish it to the catalogue.
          </EmptyState>
        ) : (
          <div className="table-card">
            <div className="table-scroll">
              <table className="organizer-table">
                <thead>
                  <tr>
                    <th scope="col">Event</th>
                    <th scope="col">Genre</th>
                    <th scope="col">Status</th>
                    <th scope="col">Shows</th>
                  </tr>
                </thead>
                <tbody>
                  {events.value.map((event) => (
                    <tr key={event.id}>
                      <td>
                        <Link className="cell-title" to={organizerEventPath(event.id)}>
                          {event.name}
                        </Link>
                      </td>
                      <td>{event.genre ? genreName(event.genre) : '—'}</td>
                      <td>
                        <span className={`badge status-${event.status.toLowerCase()}`}>{eventStatusName(event.status)}</span>
                      </td>
                      <td className="num">{event.showCount}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        ))}
    </>
  )
}
