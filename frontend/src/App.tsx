import { CataloguePage } from './CataloguePage'
import { onLinkClick, useRoute } from './navigation'
import { ShowPage } from './ShowPage'

export function App() {
  const route = useRoute()

  return (
    <>
      <header className="app-header">
        <a href="/" onClick={onLinkClick('/')} className="brand">
          Ticket Booking
        </a>
      </header>
      <main className="app-main">
        {route.screen === 'catalogue' && <CataloguePage />}
        {/* Keyed by Show so a different Show starts with an empty selection. */}
        {route.screen === 'show' && <ShowPage key={route.showId} showId={route.showId} />}
        {route.screen === 'notFound' && (
          <p role="alert">
            This page does not exist. <a href="/" onClick={onLinkClick('/')}>See all Events</a>
          </p>
        )}
      </main>
    </>
  )
}
