// Internal: how every request is shaped, and what of a failure may be logged.

export const REQUEST_TIMEOUT_MS = 8000

/** A GET that never follows a redirect, with a time limit, its headers a plain object with lower-case names. */
export function getInit(headers: Record<string, string>): RequestInit {
  const lower: Record<string, string> = {}
  for (const [k, v] of Object.entries(headers)) lower[k.toLowerCase()] = v
  return { method: 'GET', redirect: 'error', signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS), headers: lower }
}

/** An error's name only (never its message, which could carry an address or a body), and only when it looks like a name. */
export function errorName(e: unknown): string {
  const name = typeof e === 'object' && e !== null ? (e as { name?: unknown }).name : undefined
  return typeof name === 'string' && /^[A-Za-z][A-Za-z0-9_]{0,59}$/.test(name) ? name : 'Error'
}

/** Drops an answer's body unread, so nothing of it is kept around. */
export function discard(res: Response): void {
  try {
    res.body?.cancel().catch(() => {})
  } catch {
    // nothing to drop
  }
}

/** The answer's JSON, or undefined when it isn't JSON. */
export async function readJson(res: Response): Promise<unknown> {
  try {
    return await res.json()
  } catch {
    return undefined
  }
}
