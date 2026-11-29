import { Link } from 'react-router'
import { useEffect, useState, type CSSProperties } from 'react'
import { fetchEvents } from './api'
import { formatShowDate, genreName } from './format'
import { eventPath } from './paths'
import { EventArt, Icon } from './ui'
import { useRemote } from './useRemote'

const WIDE = '(min-width: 900px)'
const ADVANCE_MS = 6000

/** Two slides at a time on a wide screen, one on a narrow one. */
function usePerView(): number {
  const [wide, setWide] = useState(() => window.matchMedia(WIDE).matches)
  useEffect(() => {
    const media = window.matchMedia(WIDE)
    const onChange = () => setWide(media.matches)
    media.addEventListener('change', onChange)
    return () => media.removeEventListener('change', onChange)
  }, [])
  return wide ? 2 : 1
}

/**
 * The Events on sale (with a Show whose sales are open) from the first page of the catalogue,
 * one after another. It advances on its own unless the viewer points at it, focuses it or prefers
 * reduced motion; the arrows and dots move it by hand. Each slide opens its Event.
 */
export function HeroCarousel() {
  const [events] = useRemote((signal) => fetchEvents({}, signal), 'on-sale')
  const perView = usePerView()
  const [index, setIndex] = useState(0)
  const [paused, setPaused] = useState(false)

  const onSale = events.kind === 'loaded' ? events.value.items.filter((event) => event.shows.some((s) => s.salesOpen)) : []
  const last = Math.max(0, onSale.length - perView)
  const at = Math.min(index, last)

  useEffect(() => {
    if (paused || last === 0 || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      return
    }
    const timer = window.setInterval(() => setIndex((i) => (Math.min(i, last) >= last ? 0 : Math.min(i, last) + 1)), ADVANCE_MS)
    return () => window.clearInterval(timer)
  }, [paused, last])

  if (events.kind === 'loading') {
    return <div className="carousel carousel-loading skeleton" aria-hidden="true" />
  }
  // A failed load is told by the list below; with nothing on sale there is nothing to feature.
  if (onSale.length === 0) {
    return null
  }

  const go = (to: number) => setIndex(to < 0 ? last : to > last ? 0 : to)

  return (
    <section
      className="carousel"
      aria-roledescription="carousel"
      aria-label="Events on sale"
      style={{ '--per-view': perView } as CSSProperties}
      onMouseEnter={() => setPaused(true)}
      onMouseLeave={() => setPaused(false)}
      onFocus={() => setPaused(true)}
      onBlur={() => setPaused(false)}
    >
      <div className="carousel-viewport">
        <ul className="carousel-track" style={{ transform: `translateX(calc(${-at} * (100% + var(--slide-gap)) / ${perView}))` }}>
          {onSale.map((event, n) => {
            const shown = n >= at && n < at + perView
            const first = event.shows.find((show) => show.salesOpen) ?? event.shows[0]
            return (
              <li
                key={event.id}
                className="carousel-slide"
                aria-roledescription="slide"
                aria-label={`${n + 1} of ${onSale.length}`}
                inert={!shown}
              >
                <Link className="slide" to={eventPath(event.id)}>
                  <EventArt event={event} />
                  <span className="slide-shade" aria-hidden="true" />
                  <span className="slide-content">
                    <span className="badge genre">{genreName(event.genre)}</span>
                    <span className="slide-title">{event.name}</span>
                    {first && (
                      <span className="slide-meta">
                        <Icon name="calendar" size={15} />
                        {formatShowDate(first.startsAt, first.venue.timeZone)} · {first.venue.name}
                      </span>
                    )}
                    <span className="slide-cta">View details</span>
                  </span>
                </Link>
              </li>
            )
          })}
        </ul>
      </div>
      {last > 0 && (
        <div className="carousel-controls">
          <button type="button" className="carousel-arrow" aria-label="Previous Events" onClick={() => go(at - 1)}>
            <Icon name="chevronLeft" size={20} />
          </button>
          <div className="carousel-dots">
            {Array.from({ length: last + 1 }, (_, n) => (
              <button
                key={n}
                type="button"
                className="carousel-dot"
                aria-label={`Show slide ${n + 1}`}
                aria-current={n === at ? 'true' : undefined}
                onClick={() => go(n)}
              />
            ))}
          </div>
          <button type="button" className="carousel-arrow" aria-label="Next Events" onClick={() => go(at + 1)}>
            <Icon name="chevronRight" size={20} />
          </button>
        </div>
      )}
    </section>
  )
}
