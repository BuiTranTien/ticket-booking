import { useEffect, useState } from 'react'
import { fetchSystemStatus, type SystemStatus } from './api'

type State =
  | { kind: 'loading' }
  | { kind: 'loaded'; status: SystemStatus }
  | { kind: 'failed'; message: string }

export function App() {
  const [state, setState] = useState<State>({ kind: 'loading' })

  useEffect(() => {
    const controller = new AbortController()
    fetchSystemStatus(controller.signal)
      .then((status) => setState({ kind: 'loaded', status }))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          setState({ kind: 'failed', message: error instanceof Error ? error.message : String(error) })
        }
      })
    return () => controller.abort()
  }, [])

  return (
    <main style={{ fontFamily: 'system-ui, sans-serif', maxWidth: 640, margin: '3rem auto', padding: '0 1rem' }}>
      <h1>Ticket Booking</h1>
      {state.kind === 'loading' && <p>Contacting the server…</p>}
      {state.kind === 'failed' && <p role="alert">Could not reach the server: {state.message}</p>}
      {state.kind === 'loaded' && (
        <dl>
          <dt>Server time</dt>
          <dd>{new Date(state.status.serverTime).toLocaleString()}</dd>
          <dt>Database</dt>
          <dd>{state.status.database}</dd>
        </dl>
      )}
    </main>
  )
}
