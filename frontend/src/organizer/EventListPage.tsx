import { useCallback } from 'react'
import { Link } from 'react-router'
import { genreName } from '../format'
import { newEventPath, organizerEventPath } from '../paths'
import { errorMessage, useRemote } from '../useRemote'
import { fetchOrganizerEvents } from './api'
import { eventStatusName } from './format'

/** The Organizer's own Events, Drafts included, newest first. */
export function EventListPage() {
  const load = useCallback((signal: AbortSignal) => fetchOrganizerEvents(signal), [])
  const [events, reload] = useRemote(load, 'events')

  return (
    <>
      <h1>My events</h1>
      <p>
        <Link to={newEventPath()}>+ New Event</Link>
      </p>
      {events.kind === 'loading' && <p>Loading your Events…</p>}
      {events.kind === 'failed' && (
        <p role="alert">
          Could not load your Events: {errorMessage(events.error)}{' '}
          <button type="button" className="link" onClick={reload}>
            Try again
          </button>
        </p>
      )}
      {events.kind === 'loaded' &&
        (events.value.length === 0 ? (
          <p>You have no Events yet.</p>
        ) : (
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
                    <Link to={organizerEventPath(event.id)}>{event.name}</Link>
                  </td>
                  <td>{event.genre ? genreName(event.genre) : '—'}</td>
                  <td>
                    <span className={`badge status-${event.status.toLowerCase()}`}>{eventStatusName(event.status)}</span>
                  </td>
                  <td>{event.showCount}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ))}
    </>
  )
}
