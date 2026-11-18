import { useCallback, useEffect, useState } from 'react'
import { fetchCurrentOrder, type Order } from './api'
import { onChangedElsewhere } from './holds'
import type { Remote } from './useRemote'

/** The current Pending Order (`null` when there is none), fetched again by `reload`. */
export interface CurrentOrder {
  state: Remote<Order | null>
  reload: () => void
}

/**
 * The signed-in Customer's Pending Order while `enabled`. Once a Hold is checked out, this is the
 * Customer's one reservation: every tab shows it, and a change announced by another tab fetches
 * it again.
 */
export function useCurrentOrder(enabled: boolean): CurrentOrder {
  const [state, setState] = useState<Remote<Order | null>>(enabled ? { kind: 'loading' } : NONE)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!enabled) {
      setState(NONE)
      return
    }
    const controller = new AbortController()
    fetchCurrentOrder(controller.signal)
      .then((value) => setState({ kind: 'loaded', value }))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          setState({ kind: 'failed', error })
        }
      })
    return () => controller.abort()
  }, [enabled, attempt])

  const reload = useCallback(() => setAttempt((n) => n + 1), [])
  useEffect(() => onChangedElsewhere(reload), [reload])

  return { state, reload }
}

const NONE: Remote<Order | null> = { kind: 'loaded', value: null }
