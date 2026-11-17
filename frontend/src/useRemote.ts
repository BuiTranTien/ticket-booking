import { useCallback, useEffect, useState } from 'react'

export type Remote<T> =
  | { kind: 'loading' }
  | { kind: 'loaded'; value: T }
  | { kind: 'failed'; error: unknown }

/**
 * Loads server state with `load` whenever `key` changes, cancelling the previous request.
 * `reload` fetches again, so a screen can recover from a lost response.
 */
export function useRemote<T>(load: (signal: AbortSignal) => Promise<T>, key: unknown): [Remote<T>, () => void] {
  const [state, setState] = useState<Remote<T>>({ kind: 'loading' })
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    setState({ kind: 'loading' })
    load(controller.signal)
      .then((value) => setState({ kind: 'loaded', value }))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          setState({ kind: 'failed', error })
        }
      })
    return () => controller.abort()
    // `load` changes only together with `key`; depending on it would refetch on every render.
  }, [key, attempt])

  const reload = useCallback(() => setAttempt((n) => n + 1), [])
  return [state, reload]
}

export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}
