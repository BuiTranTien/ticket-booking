import { useCallback, useEffect, useState } from 'react'
import { fetchCurrentHold, type Hold } from './api'
import type { Remote } from './useRemote'

/**
 * The signed-in Customer's current Hold as the server reports it. Every tab and device shows the
 * same Hold and deadline: a reload fetches it again, and a change made in another tab of this
 * browser is announced through localStorage so this tab fetches it again too.
 */

/**
 * Written to localStorage so other tabs notice a reservation change made here: a Hold acquired,
 * changed or cancelled, checked out into an Order, or an Order cancelled.
 */
const CHANGED_KEY = 'hold-changed'

export function announceReservationChange(): void {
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
 * value until the answer arrives. `changedElsewhere` runs after another tab announced a change.
 */
export function useCurrentHold(enabled: boolean, changedElsewhere: () => void): CurrentHold {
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

  useEffect(
    () =>
      onChangedElsewhere(() => {
        reload()
        changedElsewhere()
      }),
    [reload, changedElsewhere],
  )

  return { state, reload, set }
}

const NONE: Remote<Hold | null> = { kind: 'loaded', value: null }

/** Runs `listener` whenever another tab of this browser announces a reservation change; returns the unsubscribe. */
export function onChangedElsewhere(listener: () => void): () => void {
  const changed = (event: StorageEvent) => {
    if (event.key === CHANGED_KEY) {
      listener()
    }
  }
  window.addEventListener('storage', changed)
  return () => window.removeEventListener('storage', changed)
}

/** Anything with a server-side deadline: a Hold or an Order. */
export interface Timed {
  deadline: string
  clockOffsetMs: number
}

/**
 * Milliseconds left until a Hold's or Order's deadline by the server's clock, updated every
 * quarter second; never below zero.
 */
export function useRemaining(timed: Timed): number {
  const remaining = () => Math.max(0, Date.parse(timed.deadline) - (Date.now() + timed.clockOffsetMs))
  const [left, setLeft] = useState(remaining)

  useEffect(() => {
    setLeft(remaining())
    const timer = window.setInterval(() => setLeft(remaining()), 250)
    return () => window.clearInterval(timer)
    // `remaining` depends only on the Hold or Order.
  }, [timed])

  return left
}

/** A countdown such as "4:07". */
export function formatRemaining(ms: number): string {
  const seconds = Math.ceil(ms / 1000)
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}
