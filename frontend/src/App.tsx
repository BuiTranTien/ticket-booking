import { useEffect, useState, type FormEvent, type ReactNode } from 'react'
import { Link, NavLink, Route, Routes, useLocation, useNavigate, useParams } from 'react-router'
import { catalogueUrl, searchFromQuery } from './catalogueSearch'
import { EventPage } from './EventPage'
import { currentEmail, logOut, restoreSession, useAuth, type Role } from './auth'
import { AccountPage } from './AccountPage'
import { AccountsPage } from './admin/AccountsPage'
import { AuditLogPage } from './admin/AuditLogPage'
import { DashboardPage } from './admin/DashboardPage'
import { CataloguePage } from './CataloguePage'
import { MyOrdersPage } from './MyOrdersPage'
import { MyTicketsPage } from './MyTicketsPage'
import { OrderPage } from './OrderPage'
import { EventEditorPage, NewEventPage } from './organizer/EventEditorPage'
import { EventListPage } from './organizer/EventListPage'
import { EventRevenuePage } from './organizer/EventRevenuePage'
import { EditShowPage, NewShowPage } from './organizer/ShowEditorPage'
import { ShowPreviewPage } from './organizer/ShowPreviewPage'
import {
  accountPath,
  adminAccountsPath,
  adminDashboardPath,
  auditLogPath,
  myOrdersPath,
  myTicketsPath,
  organizerEventsPath,
  registerPath,
  signInPath,
} from './paths'
import { PaymentPage } from './PaymentPage'
import { RegisterPage } from './RegisterPage'
import { ShowPage } from './ShowPage'
import { SignInPage } from './SignInPage'
import { TicketPage } from './TicketPage'
import { TicketsPage } from './TicketsPage'
import { Icon, Loading, SignInPrompt, type IconName } from './ui'

/**
 * Screens and their paths (`paths.ts`). Booking screens are for Customers, the Organizer tools for
 * Organizers and the Admin tools for Admins (ADR 0006).
 */
export function App() {
  const auth = useAuth()
  const location = useLocation()
  const here = location.pathname + location.search
  const signIn = signInPath(here)
  const onSignInScreen = location.pathname === '/sign-in' || location.pathname === '/register'

  useEffect(restoreSession, [])
  // A new screen starts at its top, as a page load would.
  useEffect(() => {
    window.scrollTo(0, 0)
  }, [location.pathname])

  return (
    <>
      <header className="app-header">
        <div className="container header-inner">
          <Brand />
          <HeaderSearch />
          <AccountMenu key={location.pathname} here={here} onSignInScreen={onSignInScreen} />
        </div>
      </header>
      {auth.status === 'signedOut' && auth.notice && !onSignInScreen && (
        <p role="alert" className="session-notice">
          {auth.notice} <Link to={signIn}>Sign in</Link>
        </p>
      )}
      {auth.status === 'restoring' ? (
        <main className="app-main">
          <Loading>Loading…</Loading>
        </main>
      ) : (
        // Keyed by who is signed in: switching accounts or logging out discards every screen's
        // private data, and the screens load again for the new account. The catalogue runs edge
        // to edge for its hero.
        <main className={location.pathname === '/' ? 'app-main wide' : 'app-main'} key={currentEmail(auth) ?? 'anonymous'}>
          <Routes>
            <Route path="/" element={<CataloguePage />} />
            <Route path="/events/:id" element={<WithId render={(id) => <EventPage key={id} eventId={id} />} />} />
            <Route path="/shows/:id" element={<WithId render={(id) => <ShowPage key={id} showId={id} />} />} />
            <Route path="/sign-in" element={<SignInPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route path="/account" element={<AccountPage />} />
            <Route path="/orders" element={<ForCustomers><MyOrdersPage /></ForCustomers>} />
            <Route
              path="/orders/:id"
              element={<ForCustomers><WithId render={(id) => <OrderPage key={id} orderId={id} />} /></ForCustomers>}
            />
            <Route
              path="/orders/:id/tickets"
              element={<ForCustomers><WithId render={(id) => <TicketsPage key={id} orderId={id} />} /></ForCustomers>}
            />
            <Route
              path="/payments/:id"
              element={<ForCustomers><WithId render={(id) => <PaymentPage key={id} attemptId={id} />} /></ForCustomers>}
            />
            <Route path="/tickets" element={<ForCustomers><MyTicketsPage /></ForCustomers>} />
            <Route
              path="/tickets/:id"
              element={<ForCustomers><WithId render={(id) => <TicketPage key={id} ticketId={id} />} /></ForCustomers>}
            />
            <Route path="/organizer" element={<ForOrganizers><EventListPage /></ForOrganizers>} />
            <Route path="/organizer/events/new" element={<ForOrganizers><NewEventPage /></ForOrganizers>} />
            <Route
              path="/organizer/events/:id"
              element={<ForOrganizers><WithId render={(id) => <EventEditorPage key={id} eventId={id} />} /></ForOrganizers>}
            />
            <Route
              path="/organizer/events/:id/shows/new"
              element={<ForOrganizers><WithId render={(id) => <NewShowPage key={id} eventId={id} />} /></ForOrganizers>}
            />
            <Route
              path="/organizer/events/:id/revenue"
              element={<ForOrganizers><WithId render={(id) => <EventRevenuePage key={id} eventId={id} />} /></ForOrganizers>}
            />
            <Route
              path="/organizer/shows/:id"
              element={<ForOrganizers><WithId render={(id) => <ShowPreviewPage key={id} showId={id} />} /></ForOrganizers>}
            />
            <Route
              path="/organizer/shows/:id/edit"
              element={<ForOrganizers><WithId render={(id) => <EditShowPage key={id} showId={id} />} /></ForOrganizers>}
            />
            <Route path="/admin" element={<ForAdmins><DashboardPage /></ForAdmins>} />
            <Route path="/admin/accounts" element={<ForAdmins><AccountsPage /></ForAdmins>} />
            <Route path="/admin/audit" element={<ForAdmins><AuditLogPage /></ForAdmins>} />
            <Route path="*" element={<PageNotFound />} />
          </Routes>
        </main>
      )}
      <Footer />
    </>
  )
}

/**
 * The catalogue's keyword search, in the header of every screen. Submitting it opens the catalogue
 * with that keyword; on the catalogue it keeps the Genre, city and dates and starts from the first
 * page. On the catalogue the box shows the keyword in its URL.
 */
function HeaderSearch() {
  const location = useLocation()
  const navigate = useNavigate()
  const onCatalogue = location.pathname === '/'
  const inUrl = onCatalogue ? (searchFromQuery(location.search).keyword ?? '') : ''
  const [keyword, setKeyword] = useState(inUrl)

  // Clearing the filters, or the back button, changes the keyword in the URL.
  useEffect(() => setKeyword(inUrl), [inUrl])

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const current = onCatalogue ? searchFromQuery(location.search) : {}
    navigate(catalogueUrl({ ...current, keyword: keyword.trim() || undefined, page: undefined }))
  }

  return (
    <form className="header-search" role="search" onSubmit={submit}>
      <Icon name="search" size={18} />
      <label className="visually-hidden" htmlFor="header-search">
        Search Events
      </label>
      <input
        id="header-search"
        type="search"
        placeholder="Search Events by name or description"
        value={keyword}
        onChange={(event) => setKeyword(event.target.value)}
      />
    </form>
  )
}

function Brand() {
  return (
    <Link to="/" className="brand">
      <span className="brand-mark" aria-hidden="true">
        <Icon name="ticket" size={18} />
      </span>
      <span>
        Ticket<span className="brand-accent">Booking</span>
      </span>
    </Link>
  )
}

function Footer() {
  const auth = useAuth()
  const customer = auth.status === 'signedIn' && auth.account.role === 'CUSTOMER'
  return (
    <footer className="app-footer">
      <div className="container footer-inner">
        <div>
          <Brand />
          <p>
            Reserved seats for concerts, theatre, sports and conferences. Pick your seats on the map and get QR Tickets
            in minutes.
          </p>
        </div>
        <nav aria-label="Explore">
          <h2>Explore</h2>
          <ul>
            <li>
              <Link to="/">All Events</Link>
            </li>
            {customer && (
              <>
                <li>
                  <Link to={myOrdersPath()}>My orders</Link>
                </li>
                <li>
                  <Link to={myTicketsPath()}>My tickets</Link>
                </li>
              </>
            )}
          </ul>
        </nav>
        <div>
          <h2>Good to know</h2>
          <ul>
            <li>Up to six seats per Hold</li>
            <li>Mock payments, no card needed</li>
            <li>QR Tickets in your account</li>
          </ul>
        </div>
      </div>
      <div className="container footer-bottom">
        <span>© {new Date().getFullYear()} Ticket Booking</span>
        <span>A reserved-seat booking demo</span>
      </div>
    </footer>
  )
}

/** The screen for the numeric `:id` in its path; any other `:id` is a page that does not exist. */
function WithId({ render }: { render: (id: number) => ReactNode }) {
  const { id } = useParams()
  return id && /^\d+$/.test(id) ? render(Number(id)) : <PageNotFound />
}

function PageNotFound() {
  return (
    <div className="not-found">
      <span className="code" aria-hidden="true">
        404
      </span>
      <p role="alert">
        This page does not exist. <Link to="/">See all Events</Link>
      </p>
    </div>
  )
}

/**
 * Booking screens: only Customers book (ADR 0006). Signed out, the screen itself asks to sign in;
 * an Organizer or Admin is told the screen is not for them instead of seeing the server's refusal.
 */
function ForCustomers({ children }: { children: ReactNode }) {
  return (
    <RoleGuard role="CUSTOMER" signedOut={children} refusal="Only Customers book Tickets, so this page is not for your account.">
      {children}
    </RoleGuard>
  )
}

/** The Organizer tools: only for an Organizer, who must sign in first. */
function ForOrganizers({ children }: { children: ReactNode }) {
  const location = useLocation()
  const signIn = signInPath(location.pathname + location.search)
  return (
    <RoleGuard
      role="ORGANIZER"
      signedOut={
        <SignInPrompt to={signIn}>as an Organizer to manage Events.</SignInPrompt>
      }
      refusal="These pages are for Organizers only."
    >
      {children}
    </RoleGuard>
  )
}

/** The Admin tools: only for an Admin, who must sign in first. */
function ForAdmins({ children }: { children: ReactNode }) {
  const location = useLocation()
  const signIn = signInPath(location.pathname + location.search)
  return (
    <RoleGuard
      role="ADMIN"
      signedOut={
        <SignInPrompt to={signIn}>as an Admin to oversee Accounts and sales.</SignInPrompt>
      }
      refusal="These pages are for Admins only."
    >
      {children}
    </RoleGuard>
  )
}

function RoleGuard({
  role,
  signedOut,
  refusal,
  children,
}: {
  role: Role
  signedOut: ReactNode
  refusal: string
  children: ReactNode
}) {
  const auth = useAuth()
  if (auth.status !== 'signedIn') {
    return <>{signedOut}</>
  }
  if (auth.account.role !== role) {
    return (
      <div className="state state-empty">
        <span className="state-icon">
          <Icon name="lock" size={26} />
        </span>
        <h2>Not for this account</h2>
        <p role="alert">
          {refusal} <Link to="/">See all Events</Link>
        </p>
      </div>
    )
  }
  return <>{children}</>
}

/** One link in the header's navigation, marked while its screen is open. */
function NavItem({ to, icon, end = false, children }: { to: string; icon: IconName; end?: boolean; children: ReactNode }) {
  return (
    <NavLink to={to} end={end} className={({ isActive }) => (isActive ? 'nav-link active' : 'nav-link')}>
      <Icon name={icon} size={17} />
      {children}
    </NavLink>
  )
}

/** The initials of an Account's name, or of its email when it has none. */
function initials(name: string, email: string): string {
  return (name.trim() || email)
    .split(/[\s@.]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((word) => word.charAt(0))
    .join('')
}

/**
 * The header's navigation and the Account's links for its Role. On a narrow screen it folds behind
 * a menu button; keyed by the path, so opening another screen folds it again.
 */
function AccountMenu({ here, onSignInScreen }: { here: string; onSignInScreen: boolean }) {
  const auth = useAuth()
  const [error, setError] = useState<string>()
  const [open, setOpen] = useState(false)

  async function logOutHere() {
    setError(undefined)
    try {
      await logOut()
    } catch {
      setError('Could not log out. Please try again.')
    }
  }

  const role = auth.status === 'signedIn' ? auth.account.role : undefined
  let account: ReactNode = null
  if (auth.status === 'signedIn') {
    account = (
      <span className="account">
        {role !== 'CUSTOMER' && <span className="role-chip">{role === 'ORGANIZER' ? 'Organizer' : 'Admin'}</span>}
        <Link className="account-email" to={accountPath()}>
          <span className="avatar" aria-hidden="true">
            {initials(auth.account.fullName, auth.account.email)}
          </span>
          <span className="account-email-text">{auth.account.email}</span>
        </Link>
        <button type="button" className="small" onClick={() => void logOutHere()}>
          <Icon name="logOut" size={16} />
          Log out
        </button>
        {error && (
          <span role="alert" className="header-error">
            {error}
          </span>
        )}
      </span>
    )
  } else if (auth.status === 'signedOut' && !onSignInScreen) {
    account = (
      <span className="account">
        <Link className="btn small ghost" to={signInPath(here)}>
          Sign in
        </Link>
        <Link className="btn small primary" to={registerPath(here)}>
          Register
        </Link>
      </span>
    )
  }

  return (
    <>
      <button
        type="button"
        className="menu-toggle ghost"
        aria-expanded={open}
        aria-controls="site-nav"
        aria-label={open ? 'Close menu' : 'Open menu'}
        onClick={() => setOpen(!open)}
      >
        <Icon name={open ? 'close' : 'menu'} size={22} />
      </button>
      <nav id="site-nav" className={open ? 'nav open' : 'nav'} aria-label="Main">
        <span className="nav-links">
          <NavItem to="/" icon="sparkle" end>
            Events
          </NavItem>
          {role === 'CUSTOMER' && (
            <>
              <NavItem to={myOrdersPath()} icon="list">
                My orders
              </NavItem>
              <NavItem to={myTicketsPath()} icon="ticket">
                My tickets
              </NavItem>
            </>
          )}
          {role === 'ORGANIZER' && (
            <NavItem to={organizerEventsPath()} icon="calendar">
              My events
            </NavItem>
          )}
          {role === 'ADMIN' && (
            <>
              <NavItem to={adminDashboardPath()} icon="dashboard" end>
                Dashboard
              </NavItem>
              <NavItem to={adminAccountsPath()} icon="users">
                Accounts
              </NavItem>
              <NavItem to={auditLogPath()} icon="shield">
                Audit log
              </NavItem>
            </>
          )}
        </span>
        {account}
      </nav>
    </>
  )
}
