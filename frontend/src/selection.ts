import { useSyncExternalStore } from 'react'

/**
 * The seat selection, kept in this tab's sessionStorage so it survives navigating to sign in and
 * reloading. It reserves nothing. It is tagged with the Customer who made it (`null` for an
 * anonymous visitor): an anonymous selection carries over when someone signs in, but one Customer's
 * selection is never shown to anyone else (ADR 0002). There is one selection at a time, for one
 * Show, because a Hold covers seats of a single Show.
 */
interface StoredSelection {
  owner: string | null
  showId: number
  seatIds: number[]
}

const KEY = 'seat-selection'
const NONE: ReadonlySet<number> = new Set()

let current = read()
const listeners = new Set<() => void>()

function read(): StoredSelection | null {
  try {
    const text = sessionStorage.getItem(KEY)
    return text ? (JSON.parse(text) as StoredSelection) : null
  } catch {
    return null
  }
}

function write(next: StoredSelection | null) {
  current = next
  try {
    if (next) {
      sessionStorage.setItem(KEY, JSON.stringify(next))
    } else {
      sessionStorage.removeItem(KEY)
    }
  } catch {
    // Storage unavailable: the selection still lives for this page.
  }
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/**
 * The selection for this Show as seen by `viewer` (an email, or `null` when signed out), and a
 * setter that records it as theirs. Another Customer's selection is never shown.
 */
export function useSeatSelection(
  showId: number,
  viewer: string | null,
): [ReadonlySet<number>, (seatIds: ReadonlySet<number>) => void] {
  const stored = useSyncExternalStore(subscribe, () => current)
  const visible = stored !== null && stored.showId === showId && (stored.owner === null || stored.owner === viewer)
  const selected = visible ? new Set(stored.seatIds) : NONE
  const select = (seatIds: ReadonlySet<number>) => write({ owner: viewer, showId, seatIds: [...seatIds] })
  return [selected, select]
}

/** `email` has signed in: an anonymous selection becomes theirs, another Customer's is dropped. */
export function adoptSelection(email: string): void {
  if (current && current.owner !== email) {
    write(current.owner === null ? { ...current, owner: email } : null)
  }
}

export function clearSelection(): void {
  write(null)
}
