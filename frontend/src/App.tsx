import { useEffect, useState, type ReactNode } from 'react'
import { Link, Route, Routes, useLocation, useParams } from 'react-router'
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
        <Link to="/" className="brand">
          Ticket Booking
        </Link>
        <AccountMenu here={here} onSignInScreen={onSignInScreen} />
      </header>
      {auth.status === 'signedOut' && auth.notice && !onSignInScreen && (
        <p role="alert" className="session-notice">
          {auth.notice} <Link to={signIn}>Sign in</Link>
        </p>
      )}
      {auth.status === 'restoring' ? (
        <main className="app-main">
          <p>Loading…</p>
        </main>
      ) : (
        // Keyed by who is signed in: switching accounts or logging out discards every screen's
        // private data, and the screens load again for the new account.
        <main className="app-main" key={currentEmail(auth) ?? 'anonymous'}>
          <Routes>
            <Route path="/" element={<CataloguePage />} />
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
    </>
  )
}

/** The screen for the numeric `:id` in its path; any other `:id` is a page that does not exist. */
function WithId({ render }: { render: (id: number) => ReactNode }) {
  const { id } = useParams()
  return id && /^\d+$/.test(id) ? render(Number(id)) : <PageNotFound />
}

function PageNotFound() {
  return (
    <p role="alert">
      This page does not exist. <Link to="/">See all Events</Link>
    </p>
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
        <p>
          <Link to={signIn}>Sign in</Link> as an Organizer to manage Events.
        </p>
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
        <p>
          <Link to={signIn}>Sign in</Link> as an Admin to oversee Accounts and sales.
        </p>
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
      <p role="alert">
        {refusal} <Link to="/">See all Events</Link>
      </p>
    )
  }
  return <>{children}</>
}

function AccountMenu({ here, onSignInScreen }: { here: string; onSignInScreen: boolean }) {
  const auth = useAuth()
  const [error, setError] = useState<string>()

  async function logOutHere() {
    setError(undefined)
    try {
      await logOut()
    } catch {
      setError('Could not log out. Please try again.')
    }
  }

  if (auth.status === 'signedIn') {
    const { role } = auth.account
    return (
      <span className="account">
        {role === 'CUSTOMER' && (
          <>
            <Link to={myOrdersPath()}>My orders</Link>
            <Link to={myTicketsPath()}>My tickets</Link>
          </>
        )}
        {role === 'ORGANIZER' && <Link to={organizerEventsPath()}>My events</Link>}
        {role === 'ADMIN' && (
          <>
            <Link to={adminDashboardPath()}>Dashboard</Link>
            <Link to={adminAccountsPath()}>Accounts</Link>
            <Link to={auditLogPath()}>Audit log</Link>
          </>
        )}
        <Link className="account-email" to={accountPath()}>
          {auth.account.email}
        </Link>
        <button type="button" className="link" onClick={() => void logOutHere()}>
          Log out
        </button>
        {error && <span role="alert">{error}</span>}
      </span>
    )
  }
  if (auth.status === 'signedOut' && !onSignInScreen) {
    return (
      <span className="account">
        <Link to={signInPath(here)}>Sign in</Link>
        <Link to={registerPath(here)}>Register</Link>
      </span>
    )
  }
  return null
}
