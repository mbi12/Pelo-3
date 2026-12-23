import { transientRetry } from '@proj-airi/core-agent'

/** Tells the host app that a reply is late because the AI service is busy (5xx) or at its limit (429). */
export function onProviderWait(listener: (error: unknown, delayMs: number) => void) {
  transientRetry.onWait = listener
}
