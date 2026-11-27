import { useEffect, useState } from 'react'
import { currentEmail, logOut, restoreSession, useAuth } from './auth'
import { AccountPage } from './AccountPage'
import { CataloguePage } from './CataloguePage'
import { MyOrdersPage } from './MyOrdersPage'
import { MyTicketsPage } from './MyTicketsPage'
import {
  accountPath,
  currentPath,
  myOrdersPath,
  myTicketsPath,
  onLinkClick,
  registerPath,
  signInPath,
  useRoute,
  type Route,
} from './navigation'
import { OrderPage } from './OrderPage'
import { PaymentPage } from './PaymentPage'
import { RegisterPage } from './RegisterPage'
import { ShowPage } from './ShowPage'
import { SignInPage } from './SignInPage'
import { TicketPage } from './TicketPage'
import { TicketsPage } from './TicketsPage'

export function App() {
  const route = useRoute()
  const auth = useAuth()
  const signIn = signInPath(currentPath())

  useEffect(restoreSession, [])

  return (
    <>
      <header className="app-header">
        <a href="/" onClick={onLinkClick('/')} className="brand">
          Ticket Booking
        </a>
        <AccountMenu route={route} />
      </header>
      {auth.status === 'signedOut' && auth.notice && route.screen !== 'signIn' && route.screen !== 'register' && (
        <p role="alert" className="session-notice">
          {auth.notice}{' '}
          <a href={signIn} onClick={onLinkClick(signIn)}>
            Sign in
          </a>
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
          {route.screen === 'catalogue' && <CataloguePage />}
          {/* Keyed by Show so a different Show starts with its own selection. */}
          {route.screen === 'show' && <ShowPage key={route.showId} showId={route.showId} />}
          {route.screen === 'order' && <OrderPage key={route.orderId} orderId={route.orderId} />}
          {route.screen === 'payment' && <PaymentPage key={route.attemptId} attemptId={route.attemptId} />}
          {route.screen === 'tickets' && <TicketsPage key={route.orderId} orderId={route.orderId} />}
          {route.screen === 'myOrders' && <MyOrdersPage />}
          {route.screen === 'myTickets' && <MyTicketsPage />}
          {route.screen === 'ticket' && <TicketPage key={route.ticketId} ticketId={route.ticketId} />}
          {route.screen === 'signIn' && <SignInPage />}
          {route.screen === 'register' && <RegisterPage />}
          {route.screen === 'account' && <AccountPage />}
          {route.screen === 'notFound' && (
            <p role="alert">
              This page does not exist. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
            </p>
          )}
        </main>
      )}
    </>
  )
}

function AccountMenu({ route }: { route: Route }) {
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
    return (
      <span className="account">
        <a href={myOrdersPath()} onClick={onLinkClick(myOrdersPath())}>
          My orders
        </a>
        <a href={myTicketsPath()} onClick={onLinkClick(myTicketsPath())}>
          My tickets
        </a>
        <a className="account-email" href={accountPath()} onClick={onLinkClick(accountPath())}>
          {auth.account.email}
        </a>
        <button type="button" className="link" onClick={() => void logOutHere()}>
          Log out
        </button>
        {error && <span role="alert">{error}</span>}
      </span>
    )
  }
  if (auth.status === 'signedOut' && route.screen !== 'signIn' && route.screen !== 'register') {
    const signIn = signInPath(currentPath())
    const register = registerPath(currentPath())
    return (
      <span className="account">
        <a href={signIn} onClick={onLinkClick(signIn)}>
          Sign in
        </a>
        <a href={register} onClick={onLinkClick(register)}>
          Register
        </a>
      </span>
    )
  }
  return null
}
