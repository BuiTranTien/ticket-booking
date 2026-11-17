import { useCallback, useState } from 'react'
import { fetchShow, NotFoundError, type ShowDetail, type ShowSeatView } from './api'
import { currentEmail, useAuth } from './auth'
import { categoryName, formatShowTime, formatVnd } from './format'
import { onLinkClick, showPath, signInPath } from './navigation'
import { useSeatSelection } from './selection'
import { errorMessage, useRemote } from './useRemote'

/** A Hold covers at most six ShowSeats, so a selection never grows beyond that. */
const MAX_SELECTION = 6

export function ShowPage({ showId }: { showId: number }) {
  const load = useCallback((signal: AbortSignal) => fetchShow(showId, signal), [showId])
  const [show, reload] = useRemote(load, showId)

  return (
    <>
      <a href="/" onClick={onLinkClick('/')}>
        ← All Events
      </a>
      {show.kind === 'loading' && <p>Loading the seat map…</p>}
      {show.kind === 'failed' &&
        (show.error instanceof NotFoundError ? (
          <p role="alert">This Show does not exist.</p>
        ) : (
          <p role="alert">
            Could not load the seat map: {errorMessage(show.error)}{' '}
            <button type="button" onClick={reload}>
              Try again
            </button>
          </p>
        ))}
      {show.kind === 'loaded' && <SeatSelection show={show.value} onRefresh={reload} />}
    </>
  )
}

/**
 * The seat map with a selection kept only in this browser: selecting a seat reserves nothing.
 * Only available ShowSeats can be selected. The selection survives signing in.
 */
function SeatSelection({ show, onRefresh }: { show: ShowDetail; onRefresh: () => void }) {
  const auth = useAuth()
  const [selected, setSelected] = useSeatSelection(show.id, currentEmail(auth))
  const [notice, setNotice] = useState<string>()
  const signIn = signInPath(showPath(show.id))

  // Seats that became unavailable after a refresh drop out of the selection.
  const selection = show.seats.filter((seat) => seat.available && selected.has(seat.id))
  const total = selection.reduce((sum, seat) => sum + seat.price, 0)

  function toggle(seat: ShowSeatView) {
    if (!seat.available) {
      return
    }
    if (selected.has(seat.id)) {
      setSelected(new Set([...selected].filter((id) => id !== seat.id)))
      setNotice(undefined)
    } else if (selection.length >= MAX_SELECTION) {
      setNotice(`You can choose up to ${MAX_SELECTION} seats.`)
    } else {
      setSelected(new Set([...selection.map((s) => s.id), seat.id]))
      setNotice(undefined)
    }
  }

  return (
    <>
      <h1>{show.event.name}</h1>
      <p className="show-meta">
        {show.venue.name} · {formatShowTime(show.startsAt, show.endsAt, show.venue.timeZone)}
      </p>

      <ul className="legend" aria-label="Legend">
        <li>
          <span className="seat premium" aria-hidden="true" /> Premium {formatVnd(show.prices.premium)}
        </li>
        <li>
          <span className="seat standard" aria-hidden="true" /> Standard {formatVnd(show.prices.standard)}
        </li>
        <li>
          <span className="seat selected" aria-hidden="true" /> Your selection
        </li>
        <li>
          <span className="seat unavailable" aria-hidden="true" /> Unavailable
        </li>
      </ul>

      <SeatMap seats={show.seats} selected={selected} onToggle={toggle} />

      <aside className="selection" aria-live="polite">
        <h2>Your selection</h2>
        {selection.length === 0 ? (
          <p>Select up to {MAX_SELECTION} available seats on the map.</p>
        ) : (
          <>
            <ul>
              {selection.map((seat) => (
                <li key={seat.id}>
                  <span>
                    {seat.label} · {categoryName(seat.category)}
                  </span>
                  <span>{formatVnd(seat.price)}</span>
                  <button type="button" className="link" onClick={() => toggle(seat)}>
                    Remove
                  </button>
                </li>
              ))}
            </ul>
            <p className="total">
              <span>
                Total for {selection.length} {selection.length === 1 ? 'seat' : 'seats'}
              </span>
              <strong>{formatVnd(total)}</strong>
            </p>
            <p className="hint">Nothing is reserved yet: the seats stay open to everyone until you hold them.</p>
            {auth.status === 'signedOut' && (
              <p>
                <a href={signIn} onClick={onLinkClick(signIn)}>
                  Sign in to hold these seats
                </a>{' '}
                — your selection stays.
              </p>
            )}
          </>
        )}
        {notice && <p role="status">{notice}</p>}
        <button type="button" className="link" onClick={onRefresh}>
          Refresh availability
        </button>
      </aside>
    </>
  )
}

function SeatMap({
  seats,
  selected,
  onToggle,
}: {
  seats: ShowSeatView[]
  selected: ReadonlySet<number>
  onToggle: (seat: ShowSeatView) => void
}) {
  const rows = new Map<string, ShowSeatView[]>()
  for (const seat of seats) {
    rows.set(seat.row, [...(rows.get(seat.row) ?? []), seat])
  }

  return (
    <div className="seat-map" role="group" aria-label="Seat map">
      <div className="stage">Stage</div>
      {[...rows].map(([row, rowSeats]) => (
        <div key={row} className="seat-row">
          <span className="row-label">{row}</span>
          {rowSeats.map((seat) => {
            const isSelected = seat.available && selected.has(seat.id)
            const category = categoryName(seat.category)
            return (
              <button
                key={seat.id}
                type="button"
                className={`seat ${seat.category.toLowerCase()}${isSelected ? ' selected' : ''}${seat.available ? '' : ' unavailable'}`}
                disabled={!seat.available}
                aria-pressed={isSelected}
                aria-label={`${seat.label}, ${category}, ${formatVnd(seat.price)}${seat.available ? '' : ', unavailable'}`}
                title={`${seat.label} · ${category} · ${formatVnd(seat.price)}`}
                onClick={() => onToggle(seat)}
              >
                {seat.number}
              </button>
            )
          })}
          <span className="row-label">{row}</span>
        </div>
      ))}
    </div>
  )
}
