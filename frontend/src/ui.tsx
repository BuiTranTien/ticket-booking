import type { ReactNode } from 'react'
import { Link } from 'react-router'
import type { EventSummary, Genre } from './api'
import { genreName } from './format'

/**
 * The shared building blocks of every screen: icons, page headers, back links, and the loading,
 * error and empty states. Their look lives in `styles.css`, built on its design tokens.
 */

const circle = (cx: number, cy: number, r: number) => `M${cx - r} ${cy}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`

const ICONS = {
  search: [circle(11, 11, 7), 'M20.5 20.5l-4.6-4.6'],
  calendar: ['M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z', 'M16 3v4M8 3v4M3 10h18'],
  pin: ['M12 21s-7-6.1-7-11a7 7 0 1 1 14 0c0 4.9-7 11-7 11z', circle(12, 10, 2.5)],
  clock: [circle(12, 12, 9), 'M12 7v5l3 2'],
  ticket: ['M4 6h16v4a2 2 0 0 0 0 4v4H4v-4a2 2 0 0 0 0-4z', 'M14.5 6v2M14.5 11v2M14.5 16v2'],
  arrowLeft: ['M19 12H5', 'M11 18l-6-6 6-6'],
  arrowRight: ['M5 12h14', 'M13 6l6 6-6 6'],
  chevronLeft: ['M15 18l-6-6 6-6'],
  chevronRight: ['M9 18l6-6-6-6'],
  user: [circle(12, 8, 4), 'M4 21a8 8 0 0 1 16 0'],
  logOut: ['M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4', 'M9 17l-5-5 5-5', 'M4 12h11'],
  menu: ['M4 7h16M4 12h16M4 17h16'],
  close: ['M6 6l12 12M18 6L6 18'],
  refresh: ['M20 11a8 8 0 1 0-2.3 5.7', 'M20 4v7h-7'],
  plus: ['M12 5v14M5 12h14'],
  chart: ['M4 20V11M10 20V5M16 20v-6M21 20H3'],
  users: [circle(9, 8, 3.5), 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.6a3.5 3.5 0 0 1 0 6.8', 'M18 14.2a6.5 6.5 0 0 1 3.5 5.8'],
  list: ['M9 6h11M9 12h11M9 18h11', 'M4.5 6h.01M4.5 12h.01M4.5 18h.01'],
  image: ['M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z', circle(9, 10, 2), 'M21 15l-5-5-11 10'],
  check: ['M5 12.5l4.5 4.5L19 7'],
  alert: [circle(12, 12, 9), 'M12 7.5v5.5M12 16.5h.01'],
  info: [circle(12, 12, 9), 'M12 11v5.5M12 7.5h.01'],
  dashboard: ['M4 4h7v7H4zM13 4h7v4h-7zM13 10h7v10h-7zM4 13h7v7H4z'],
  shield: ['M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z', 'M9 12l2 2 4-4'],
  eye: ['M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z', circle(12, 12, 3)],
  edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
  trash: ['M4 7h16', 'M10 11v6M14 11v6', 'M6 7l1 13h10l1-13', 'M9 7V4h6v3'],
  lock: ['M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1z', 'M8 11V8a4 4 0 0 1 8 0v3'],
  unlock: ['M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1z', 'M8 11V8a4 4 0 0 1 7.7-1.5'],
  qr: ['M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4z', 'M14 14h2v2h-2zM18 14h2M14 18v2M18 18h2v2'],
  music: ['M9 18V5l11-2v13', circle(6.5, 18, 2.5), circle(17.5, 16, 2.5)],
  mask: ['M4 5c5 2 11 2 16 0v6a8 8 0 0 1-16 0z', 'M9 10h.01M15 10h.01', 'M9.5 14.5a3.5 3.5 0 0 0 5 0'],
  trophy: ['M8 4h8v5a4 4 0 0 1-8 0z', 'M8 6H5a3 3 0 0 0 3 4M16 6h3a3 3 0 0 1-3 4', 'M12 13v4M8 21h8M9 17h6v4H9z'],
  mic: ['M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3z', 'M5 11a7 7 0 0 0 14 0M12 18v3'],
  sparkle: ['M12 3l2 5.5L19.5 10 14 12l-2 6-2-6-5.5-2L10 8.5z'],
  card: ['M3 6h18v12H3z', 'M3 10h18M7 15h4'],
  mail: ['M4 6h16v12H4z', 'M4 7l8 6 8-6'],
} satisfies Record<string, string[]>

export type IconName = keyof typeof ICONS

/** A line icon drawn in the current text colour; decorative, so hidden from assistive technology. */
export function Icon({ name, size = 18, className }: { name: IconName; size?: number; className?: string }) {
  return (
    <svg
      className={className ? `icon ${className}` : 'icon'}
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {ICONS[name].map((d) => (
        <path key={d} d={d} />
      ))}
    </svg>
  )
}

/** A screen's title, with an optional eyebrow above, a line below and actions to its right. */
export function PageHeader({
  eyebrow,
  title,
  subtitle,
  actions,
}: {
  eyebrow?: ReactNode
  title: ReactNode
  subtitle?: ReactNode
  actions?: ReactNode
}) {
  return (
    <header className="page-header">
      <div className="page-heading">
        {eyebrow && <p className="eyebrow">{eyebrow}</p>}
        <h1>{title}</h1>
        {subtitle && <div className="page-subtitle">{subtitle}</div>}
      </div>
      {actions && <div className="page-actions">{actions}</div>}
    </header>
  )
}

/** The way back to the screen this one belongs to. */
export function BackLink({ to, children }: { to: string; children: ReactNode }) {
  return (
    <Link to={to} className="back-link">
      <Icon name="arrowLeft" size={16} />
      {children}
    </Link>
  )
}

/** Something is loading; says what. */
export function Loading({ children }: { children: ReactNode }) {
  return (
    <div className="state state-loading" role="status">
      <span className="spinner" aria-hidden="true" />
      <span>{children}</span>
    </div>
  )
}

/** Something could not be loaded or done, with a way to try again when there is one. */
export function ErrorState({ children, onRetry }: { children: ReactNode; onRetry?: () => void }) {
  return (
    <div className="state state-error" role="alert">
      <Icon name="alert" size={22} />
      <div>
        <p>{children}</p>
        {onRetry && (
          <button type="button" onClick={onRetry}>
            <Icon name="refresh" size={16} />
            Try again
          </button>
        )}
      </div>
    </div>
  )
}

/** Nothing to show yet: what this space is for, and where to go from here. */
export function EmptyState({
  icon = 'ticket',
  title,
  children,
  action,
}: {
  icon?: IconName
  title: ReactNode
  children?: ReactNode
  action?: ReactNode
}) {
  return (
    <div className="state state-empty">
      <span className="state-icon">
        <Icon name={icon} size={26} />
      </span>
      <h2>{title}</h2>
      {children && <p>{children}</p>}
      {action}
    </div>
  )
}

/** A screen that needs the visitor to sign in first, with the link to do so. */
export function SignInPrompt({ to, children }: { to: string; children: ReactNode }) {
  return (
    <div className="state state-empty">
      <span className="state-icon">
        <Icon name="user" size={26} />
      </span>
      <h2>Sign in to continue</h2>
      <p>
        <Link to={to}>Sign in</Link> {children}
      </p>
    </div>
  )
}

/** The sign-in and registration screens: the form beside a panel saying what an Account is for. */
export function AuthLayout({ children }: { children: ReactNode }) {
  return (
    <div className="auth-layout">
      <aside className="auth-aside">
        <div>
          <p className="eyebrow">Ticket Booking</p>
          <h2>Your seats, your night.</h2>
          <p>Sign in to hold seats, check out, and keep every Ticket in one place.</p>
        </div>
        <ul className="auth-perks">
          <li>
            <span className="perk-icon">
              <Icon name="eye" size={17} />
            </span>
            See every seat before you choose
          </li>
          <li>
            <span className="perk-icon">
              <Icon name="clock" size={17} />
            </span>
            Seats held for you while you check out
          </li>
          <li>
            <span className="perk-icon">
              <Icon name="qr" size={17} />
            </span>
            QR Tickets ready for the door
          </li>
        </ul>
      </aside>
      <div className="auth-main">{children}</div>
    </div>
  )
}

/** Already signed in on a sign-in or registration screen: carry on to where the visitor was going. */
export function SignedInAlready({ email, next }: { email: string; next: string }) {
  return (
    <div className="state state-empty">
      <span className="state-icon">
        <Icon name="check" size={26} />
      </span>
      <h2>You are signed in</h2>
      <p>
        You are signed in as {email}. <Link to={next}>Continue</Link>
      </p>
    </div>
  )
}

const STEPS = ['Seats', 'Order', 'Payment', 'Tickets'] as const

/** Where the Customer is in booking: choosing seats, the Order, paying it, and the Tickets. */
export function BookingSteps({ current }: { current: (typeof STEPS)[number] }) {
  const at = STEPS.indexOf(current)
  return (
    <ol className="steps" aria-label="Booking progress">
      {STEPS.map((step, index) => (
        <li
          key={step}
          className={index < at ? 'done' : index === at ? 'current' : undefined}
          aria-current={index === at ? 'step' : undefined}
        >
          <span className="step-dot" aria-hidden="true">
            {index < at ? <Icon name="check" size={14} /> : index + 1}
          </span>
          <span className="step-label">{step}</span>
        </li>
      ))}
    </ol>
  )
}

/** A Show's date as a small calendar tile: weekday, day and month at its Venue. */
export function DateTile({ startsAt, timeZone }: { startsAt: string; timeZone: string }) {
  const date = new Date(startsAt)
  const part = (options: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en', { ...options, timeZone }).format(date)
  return (
    <span className="date-tile" aria-hidden="true">
      <span className="date-tile-month">{part({ month: 'short' })}</span>
      <span className="date-tile-day">{part({ day: 'numeric' })}</span>
      <span className="date-tile-weekday">{part({ weekday: 'short' })}</span>
    </span>
  )
}

/** Tickets sold out of capacity as a bar, with the figures beside it when `label` is set. */
export function Meter({ sold, capacity, label = false }: { sold: number; capacity: number; label?: boolean }) {
  const share = capacity > 0 ? Math.min(100, Math.round((sold / capacity) * 100)) : 0
  return (
    <span className="meter">
      {label && (
        <span className="meter-label">
          {sold} / {capacity}
        </span>
      )}
      <span className="meter-bar" aria-hidden="true">
        <span style={{ width: `${share}%` }} />
      </span>
    </span>
  )
}

/** The icon on a Genre's placeholder, shown when its Event has no image. */
function genreIcon(genre: Genre): IconName {
  switch (genre) {
    case 'CONCERT':
      return 'music'
    case 'THEATRE':
      return 'mask'
    case 'SPORTS':
      return 'trophy'
    case 'CONFERENCE':
      return 'mic'
    case 'OTHER':
      return 'sparkle'
  }
}

/** An Event's image, or its Genre on a tinted panel when it has none. Decorative: the name is beside it. */
export function EventArt({ event }: { event: Pick<EventSummary, 'imageUrl' | 'genre'> }) {
  return event.imageUrl ? (
    <img className="event-image" src={event.imageUrl} alt="" loading="lazy" />
  ) : (
    <div className="event-image placeholder" aria-hidden="true">
      <Icon name={genreIcon(event.genre)} size={40} />
      <span>{genreName(event.genre)}</span>
    </div>
  )
}
