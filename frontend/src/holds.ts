import { useCallback, useEffect, useState } from 'react'
import { fetchCurrentHold, type Hold } from './api'
import type { Remote } from './useRemote'

/**
 * The signed-in Customer's current Hold as the server reports it. Every tab and device shows the
 * same Hold and deadline: a reload fetches it again, and a change made in another tab of this
 * browser is announced through localStorage so this tab fetches it again too.
 */

/** Written to localStorage so other tabs notice a Hold acquired or cancelled here. */
const CHANGED_KEY = 'hold-changed'

export function announceHoldChange(): void {
  try {
    localStorage.setItem(CHANGED_KEY, String(Date.now()))
  } catch {
    // Storage unavailable: other tabs see the change when they next load.
  }
}

/** The current Hold (`null` when there is none), fetched again by `reload` or replaced by `set`. */
export interface CurrentHold {
  state: Remote<Hold | null>
  reload: () => void
  set: (hold: Hold | null) => void
}

/**
 * The current Hold while `enabled` (a Customer is signed in). Reloading keeps showing the previous
 * value until the answer arrives. `onChangedElsewhere` runs after another tab announced a change.
 */
export function useCurrentHold(enabled: boolean, onChangedElsewhere: () => void): CurrentHold {
  const [state, setState] = useState<Remote<Hold | null>>(enabled ? { kind: 'loading' } : NONE)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!enabled) {
      setState(NONE)
      return
    }
    const controller = new AbortController()
    fetchCurrentHold(controller.signal)
      .then((value) => setState({ kind: 'loaded', value }))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) {
          setState({ kind: 'failed', error })
        }
      })
    return () => controller.abort()
  }, [enabled, attempt])

  const reload = useCallback(() => setAttempt((n) => n + 1), [])
  const set = useCallback((hold: Hold | null) => setState({ kind: 'loaded', value: hold }), [])

  useEffect(() => {
    const changed = (event: StorageEvent) => {
      if (event.key === CHANGED_KEY) {
        reload()
        onChangedElsewhere()
      }
    }
    window.addEventListener('storage', changed)
    return () => window.removeEventListener('storage', changed)
  }, [reload, onChangedElsewhere])

  return { state, reload, set }
}

const NONE: Remote<Hold | null> = { kind: 'loaded', value: null }

/**
 * Milliseconds left until the Hold's deadline by the server's clock, updated every quarter
 * second; never below zero.
 */
export function useRemaining(hold: Hold): number {
  const remaining = () => Math.max(0, Date.parse(hold.deadline) - (Date.now() + hold.clockOffsetMs))
  const [left, setLeft] = useState(remaining)

  useEffect(() => {
    setLeft(remaining())
    const timer = window.setInterval(() => setLeft(remaining()), 250)
    return () => window.clearInterval(timer)
    // `remaining` depends only on the Hold.
  }, [hold])

  return left
}

/** A countdown such as "4:07". */
export function formatRemaining(ms: number): string {
  const seconds = Math.ceil(ms / 1000)
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}
