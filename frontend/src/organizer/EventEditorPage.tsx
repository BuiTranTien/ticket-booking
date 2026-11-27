import { useCallback, useState, type ChangeEvent, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { GENRES, NotFoundError, type Genre } from '../api'
import { FormError } from '../auth'
import { FieldError } from '../FieldError'
import { formatShowTime, formatVnd, genreName } from '../format'
import {
  editShowPath,
  eventRevenuePath,
  newShowPath,
  organizerEventPath,
  organizerEventsPath,
  showPreviewPath,
} from '../paths'
import { errorMessage, useRemote } from '../useRemote'
import {
  ConflictError,
  createEvent,
  fetchOrganizerEvent,
  MAX_IMAGE_BYTES,
  publishEvent,
  removeShow,
  unpublishEvent,
  updateEvent,
  uploadEventImage,
  type EventDetails,
  type OrganizerEvent,
} from './api'
import { eventStatusName } from './format'

/** A new Draft Event: only its name is needed now; the rest can be filled in before publishing. */
export function NewEventPage() {
  const navigate = useNavigate()
  return (
    <>
      <Link to={organizerEventsPath()}>← My events</Link>
      <h1>New Event</h1>
      <EventForm
        initial={{ name: '', description: '', genre: null }}
        submitLabel="Create Draft"
        onSubmit={async (details) => {
          const event = await createEvent(details)
          navigate(organizerEventPath(event.id))
        }}
      />
    </>
  )
}

/** One of the Organizer's Events: its details and image, publishing, its Shows and a link to its revenue. */
export function EventEditorPage({ eventId }: { eventId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchOrganizerEvent(eventId, signal), [eventId])
  const [state, reload] = useRemote(load, eventId)
  const [event, setEvent] = useState<OrganizerEvent>()
  const current = event ?? (state.kind === 'loaded' ? state.value : undefined)

  return (
    <>
      <Link to={organizerEventsPath()}>← My events</Link>
      {state.kind === 'loading' && !current && <p>Loading the Event…</p>}
      {state.kind === 'failed' &&
        (state.error instanceof NotFoundError ? (
          <p role="alert">This Event does not exist.</p>
        ) : (
          <p role="alert">
            Could not load the Event: {errorMessage(state.error)}{' '}
            <button type="button" className="link" onClick={reload}>
              Try again
            </button>
          </p>
        ))}
      {current && <EventEditor event={current} onChanged={setEvent} />}
    </>
  )
}

function EventEditor({ event, onChanged }: { event: OrganizerEvent; onChanged: (event: OrganizerEvent) => void }) {
  return (
    <>
      <h1>
        {event.name}{' '}
        <span className={`badge status-${event.status.toLowerCase()}`}>{eventStatusName(event.status)}</span>
      </h1>
      <Publishing event={event} onChanged={onChanged} />
      <section aria-labelledby="details-heading">
        <h2 id="details-heading">Details</h2>
        <EventForm
          initial={{ name: event.name, description: event.description, genre: event.genre }}
          submitLabel="Save details"
          published={event.status === 'PUBLISHED'}
          onSubmit={async (details) => onChanged(await updateEvent(event.id, details))}
        />
      </section>
      <EventImage event={event} onChanged={onChanged} />
      <Shows event={event} onChanged={onChanged} />
      <p>
        <Link to={eventRevenuePath(event.id)}>See Event Revenue</Link>
      </p>
    </>
  )
}

function Publishing({ event, onChanged }: { event: OrganizerEvent; onChanged: (event: OrganizerEvent) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()

  async function change(action: (eventId: number) => Promise<OrganizerEvent>) {
    setBusy(true)
    setError(undefined)
    try {
      onChanged(await action(event.id))
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="publishing" aria-labelledby="publishing-heading">
      <h2 id="publishing-heading">Publishing</h2>
      {event.status === 'PUBLISHED' ? (
        <>
          <p>This Event is in the public catalogue. Unpublishing stops new Holds; existing Holds and Orders proceed.</p>
          <button type="button" disabled={busy} onClick={() => void change(unpublishEvent)}>
            Unpublish
          </button>
        </>
      ) : (
        <>
          <p>
            This Event is a Draft: only you can see it.
            {!event.publishable && <> To publish it, add {inWords(event.missingForPublishing)}.</>}
          </p>
          <button
            type="button"
            className="primary"
            disabled={busy || !event.publishable}
            onClick={() => void change(publishEvent)}
          >
            Publish
          </button>
        </>
      )}
      {error && <p role="alert">{error}</p>}
    </section>
  )
}

/** "a, b and c". */
function inWords(items: string[]): string {
  return items.length <= 1 ? items.join('') : `${items.slice(0, -1).join(', ')} and ${items[items.length - 1]}`
}

/** The Event's name, description and Genre. A Published Event must keep a description and Genre. */
function EventForm({
  initial,
  submitLabel,
  published = false,
  onSubmit,
}: {
  initial: EventDetails
  submitLabel: string
  published?: boolean
  onSubmit: (details: EventDetails) => Promise<void>
}) {
  const [name, setName] = useState(initial.name)
  const [description, setDescription] = useState(initial.description)
  const [genre, setGenre] = useState<Genre | null>(initial.genre)
  const [error, setError] = useState<FormError>()
  const [saved, setSaved] = useState(false)
  const [submitting, setSubmitting] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    setSaved(false)
    try {
      await onSubmit({ name, description, genre })
      setSaved(true)
    } catch (e) {
      setError(e instanceof FormError ? e : new FormError(`Could not save: ${errorMessage(e)}`))
    } finally {
      setSubmitting(false)
    }
  }

  const fields = error?.fieldErrors ?? {}
  return (
    <form className="sign-in organizer-form" onSubmit={submit} noValidate>
      <label>
        Name
        <input
          required
          maxLength={200}
          value={name}
          aria-invalid={fields.name ? true : undefined}
          aria-describedby="event-name-error"
          onChange={(e) => setName(e.target.value)}
        />
        <FieldError id="event-name-error" label="Name" messages={fields.name} />
      </label>
      <label>
        Description
        <textarea
          rows={4}
          maxLength={5000}
          value={description}
          aria-invalid={fields.description ? true : undefined}
          aria-describedby="event-description-error"
          onChange={(e) => setDescription(e.target.value)}
        />
        <FieldError id="event-description-error" label="Description" messages={fields.description} />
      </label>
      <label>
        Genre
        <select
          value={genre ?? ''}
          aria-invalid={fields.genre ? true : undefined}
          aria-describedby="event-genre-error"
          onChange={(e) => setGenre(e.target.value === '' ? null : (e.target.value as Genre))}
        >
          <option value="" disabled={published}>
            Not chosen yet
          </option>
          {GENRES.map((g) => (
            <option key={g} value={g}>
              {genreName(g)}
            </option>
          ))}
        </select>
        <FieldError id="event-genre-error" label="Genre" messages={fields.genre} />
      </label>
      {error && <p role="alert">{error.message}</p>}
      {saved && <p role="status">Saved.</p>}
      <button type="submit" disabled={submitting}>
        {submitting ? 'Saving…' : submitLabel}
      </button>
    </form>
  )
}

function EventImage({ event, onChanged }: { event: OrganizerEvent; onChanged: (event: OrganizerEvent) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()

  async function upload(change: ChangeEvent<HTMLInputElement>) {
    const input = change.target
    const file = input.files?.[0]
    if (!file) {
      return
    }
    setError(undefined)
    if (file.size > MAX_IMAGE_BYTES) {
      setError('The image is larger than 5 MB.')
      input.value = ''
      return
    }
    setBusy(true)
    try {
      onChanged(await uploadEventImage(event.id, file))
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy(false)
      input.value = ''
    }
  }

  return (
    <section aria-labelledby="image-heading">
      <h2 id="image-heading">Image</h2>
      {event.imageUrl ? (
        <img className="event-image organizer-image" src={event.imageUrl} alt={`Image of ${event.name}`} />
      ) : (
        <p>No image yet: the catalogue shows a placeholder.</p>
      )}
      <label className="upload">
        {event.imageUrl ? 'Replace the image' : 'Upload an image'} (JPEG, PNG or WebP, at most 5 MB){' '}
        <input type="file" accept="image/jpeg,image/png,image/webp" disabled={busy} onChange={(e) => void upload(e)} />
      </label>
      {busy && <p role="status">Uploading…</p>}
      {error && <p role="alert">{error}</p>}
    </section>
  )
}

function Shows({ event, onChanged }: { event: OrganizerEvent; onChanged: (event: OrganizerEvent) => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()

  async function remove(showId: number) {
    if (!window.confirm('Remove this Show and its seat map?')) {
      return
    }
    setBusy(true)
    setError(undefined)
    try {
      onChanged(await removeShow(showId))
    } catch (e) {
      setError(e instanceof ConflictError ? e.message : `Could not remove the Show: ${errorMessage(e)}`)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section aria-labelledby="shows-heading">
      <h2 id="shows-heading">Shows</h2>
      <p>
        <Link to={newShowPath(event.id)}>+ Add a Show</Link>
      </p>
      {event.shows.length === 0 ? (
        <p>No Shows yet.</p>
      ) : (
        <table className="organizer-table">
          <thead>
            <tr>
              <th scope="col">When</th>
              <th scope="col">Venue</th>
              <th scope="col">Prices</th>
              <th scope="col">Actions</th>
            </tr>
          </thead>
          <tbody>
            {event.shows.map((show) => (
              <tr key={show.id}>
                <td>{formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}</td>
                <td>
                  {show.venue.name} · {show.venue.city}
                </td>
                <td>
                  Standard {formatVnd(show.prices.standard)} · Premium {formatVnd(show.prices.premium)}
                </td>
                <td className="row-actions">
                  <Link to={showPreviewPath(show.id)}>Preview</Link>
                  {show.changeable ? (
                    <>
                      <Link to={editShowPath(show.id)}>Change</Link>
                      <button type="button" className="link" disabled={busy} onClick={() => void remove(show.id)}>
                        Remove
                      </button>
                    </>
                  ) : (
                    <span className="hint">Held: fixed</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {error && <p role="alert">{error}</p>}
    </section>
  )
}
