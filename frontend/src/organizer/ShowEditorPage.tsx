import { useCallback, useState, type FormEvent, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { NotFoundError } from '../api'
import { FormError } from '../auth'
import { FieldError } from '../FieldError'
import { organizerEventPath } from '../paths'
import { errorMessage, useRemote, type Remote } from '../useRemote'
import {
  ConflictError,
  createShow,
  fetchOrganizerEvent,
  fetchShowPreview,
  fetchVenues,
  updateShow,
  type OrganizerShow,
  type ShowDetails,
  type VenueOption,
} from './api'

/** Scheduling a new Show of one of the Organizer's Events. */
export function NewShowPage({ eventId }: { eventId: number }) {
  const navigate = useNavigate()
  const load = useCallback(
    async (signal: AbortSignal) => ({
      event: await fetchOrganizerEvent(eventId, signal),
      venues: await fetchVenues(signal),
    }),
    [eventId],
  )
  const [state, reload] = useRemote(load, eventId)

  return (
    <>
      <Link to={organizerEventPath(eventId)}>← Back to the Event</Link>
      <Loaded state={state} reload={reload}>
        {({ event, venues }) => (
          <>
            <h1>New Show of {event.name}</h1>
            <ShowForm
              venues={venues}
              initial={{ venueId: venues[0]?.id ?? 0, startsAt: '', endsAt: '', standardPrice: 0, premiumPrice: 0 }}
              submitLabel="Add Show"
              onSubmit={async (details) => {
                await createShow(eventId, details)
                navigate(organizerEventPath(eventId))
              }}
            />
          </>
        )}
      </Loaded>
    </>
  )
}

/** Changing one of the Organizer's Shows, which is possible only until its first Hold (ADR 0007). */
export function EditShowPage({ showId }: { showId: number }) {
  const navigate = useNavigate()
  const load = useCallback(
    async (signal: AbortSignal) => {
      const preview = await fetchShowPreview(showId, signal)
      const event = await fetchOrganizerEvent(preview.event.id, signal)
      const show = event.shows.find((s) => s.id === showId)
      if (!show) {
        throw new NotFoundError('Not found')
      }
      return { event, show, venues: await fetchVenues(signal) }
    },
    [showId],
  )
  const [state, reload] = useRemote(load, showId)

  return (
    <>
      <Loaded state={state} reload={reload}>
        {({ event, show, venues }) => (
          <>
            <Link to={organizerEventPath(event.id)}>← Back to the Event</Link>
            <h1>Change a Show of {event.name}</h1>
            {!show.changeable && (
              <p role="status">This Show has been held, so it can no longer be changed.</p>
            )}
            <ShowForm
              venues={venues}
              initial={detailsOf(show)}
              submitLabel="Save Show"
              disabled={!show.changeable}
              onSubmit={async (details) => {
                await updateShow(showId, details)
                navigate(organizerEventPath(event.id))
              }}
            />
          </>
        )}
      </Loaded>
    </>
  )
}

function Loaded<T>({
  state,
  reload,
  children,
}: {
  state: Remote<T>
  reload: () => void
  children: (value: T) => ReactNode
}) {
  if (state.kind === 'loading') {
    return <p>Loading…</p>
  }
  if (state.kind === 'failed') {
    return state.error instanceof NotFoundError ? (
      <p role="alert">This Event or Show does not exist.</p>
    ) : (
      <p role="alert">
        Could not load the Show: {errorMessage(state.error)}{' '}
        <button type="button" className="link" onClick={reload}>
          Try again
        </button>
      </p>
    )
  }
  return <>{children(state.value)}</>
}

/** The form's values for an existing Show: its local times without seconds, as datetime-local inputs take them. */
function detailsOf(show: OrganizerShow): ShowDetails {
  return {
    venueId: show.venue.id,
    startsAt: show.localStartsAt.slice(0, 16),
    endsAt: show.localEndsAt.slice(0, 16),
    standardPrice: show.prices.standard,
    premiumPrice: show.prices.premium,
  }
}

/** A Show's Venue, its local start and end at that Venue, and its category prices in whole dong. */
function ShowForm({
  venues,
  initial,
  submitLabel,
  disabled = false,
  onSubmit,
}: {
  venues: VenueOption[]
  initial: ShowDetails
  submitLabel: string
  disabled?: boolean
  onSubmit: (details: ShowDetails) => Promise<void>
}) {
  const [venueId, setVenueId] = useState(initial.venueId)
  const [startsAt, setStartsAt] = useState(initial.startsAt)
  const [endsAt, setEndsAt] = useState(initial.endsAt)
  const [standardPrice, setStandardPrice] = useState(initial.standardPrice ? String(initial.standardPrice) : '')
  const [premiumPrice, setPremiumPrice] = useState(initial.premiumPrice ? String(initial.premiumPrice) : '')
  const [error, setError] = useState<FormError>()
  const [submitting, setSubmitting] = useState(false)
  const venue = venues.find((v) => v.id === venueId)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitting(true)
    setError(undefined)
    try {
      await onSubmit({
        venueId,
        startsAt,
        endsAt,
        standardPrice: Number(standardPrice),
        premiumPrice: Number(premiumPrice),
      })
    } catch (e) {
      setError(
        e instanceof FormError
          ? e
          : new FormError(e instanceof ConflictError ? e.message : `Could not save the Show: ${errorMessage(e)}`),
      )
    } finally {
      setSubmitting(false)
    }
  }

  const fields = error?.fieldErrors ?? {}
  return (
    <form className="sign-in organizer-form" onSubmit={submit} noValidate>
      <fieldset disabled={disabled}>
        <label>
          Venue
          <select
            value={venueId}
            aria-invalid={fields.venueId ? true : undefined}
            aria-describedby="venue-hint venue-error"
            onChange={(e) => setVenueId(Number(e.target.value))}
          >
            {venues.map((v) => (
              <option key={v.id} value={v.id}>
                {v.name} · {v.city}
              </option>
            ))}
          </select>
          {venue && (
            <span id="venue-hint" className="field-hint">
              {venue.address}. {venue.premiumSeats} Premium and {venue.standardSeats} Standard Seats. Times are local to the
              Venue ({venue.timeZone}).
            </span>
          )}
          <FieldError id="venue-error" label="Venue" messages={fields.venueId} />
        </label>
        <label>
          Starts
          <input
            type="datetime-local"
            required
            value={startsAt}
            aria-invalid={fields.startsAt ? true : undefined}
            aria-describedby="starts-error"
            onChange={(e) => setStartsAt(e.target.value)}
          />
          <FieldError id="starts-error" label="The start" messages={fields.startsAt} />
        </label>
        <label>
          Ends
          <input
            type="datetime-local"
            required
            value={endsAt}
            aria-invalid={fields.endsAt ? true : undefined}
            aria-describedby="ends-error"
            onChange={(e) => setEndsAt(e.target.value)}
          />
          <FieldError id="ends-error" label="The end" messages={fields.endsAt} />
        </label>
        <label>
          Standard price (VND)
          <input
            type="number"
            min={1}
            step={1000}
            required
            value={standardPrice}
            aria-invalid={fields.standardPrice ? true : undefined}
            aria-describedby="standard-error"
            onChange={(e) => setStandardPrice(e.target.value)}
          />
          <FieldError id="standard-error" label="The Standard price" messages={fields.standardPrice} />
        </label>
        <label>
          Premium price (VND)
          <input
            type="number"
            min={1}
            step={1000}
            required
            value={premiumPrice}
            aria-invalid={fields.premiumPrice ? true : undefined}
            aria-describedby="premium-error"
            onChange={(e) => setPremiumPrice(e.target.value)}
          />
          <FieldError id="premium-error" label="The Premium price" messages={fields.premiumPrice} />
        </label>
        {error && <p role="alert">{error.message}</p>}
        <button type="submit" disabled={submitting}>
          {submitting ? 'Saving…' : submitLabel}
        </button>
      </fieldset>
    </form>
  )
}
