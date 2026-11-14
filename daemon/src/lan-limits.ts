// Small decisions of the listener, kept apart so tests can drive them directly.
import { plainIp, privateAddress } from './lan-address.ts'

// ---------------------------------------------------------------------------------------------------------------
// Who may connect

export type DropReason = 'not-private' | 'too-many'

/**
 * The accept decision, made before any TLS: null to let the connection in, else why it is dropped.
 * `open` and `fromSource` count the connections already open (in all, and from this source).
 */
export function acceptDecision(
  ip: string,
  open: number,
  fromSource: number,
  limits: { connections: number; perSource: number },
): DropReason | null {
  if (!privateAddress(ip)) return 'not-private'
  if (open >= limits.connections) return 'too-many'
  if (fromSource >= limits.perSource) return 'too-many'
  return null
}

// ---------------------------------------------------------------------------------------------------------------
// Wrong pairing codes, per source address

export const PAIR_WINDOW_MS = 10 * 60 * 1000
export const PAIR_MAX_WRONG = 5
export const PAIR_MAX_SOURCES = 1024

/**
 * Wrong codes per source. The map's order is the order of each source's latest wrong code (a source is moved
 * to the end on each), so the first entry is always the one to forget first. Each source keeps only its
 * latest PAIR_MAX_WRONG times: that is all the rule ever needs.
 */
export class PairLimiter {
  private wrong = new Map<string, number[]>()

  /** Forgets wrong codes older than the window, from the front (oldest latest-code first). */
  private prune(now: number): void {
    for (const [ip, times] of this.wrong) {
      const latest = times[times.length - 1] ?? -Infinity
      if (latest > now - PAIR_WINDOW_MS) break
      this.wrong.delete(ip)
    }
  }

  private recent(ip: string, now: number): number[] {
    const times = this.wrong.get(ip)
    if (!times) return []
    const kept = times.filter((t) => t > now - PAIR_WINDOW_MS)
    if (kept.length === 0) this.wrong.delete(ip)
    else if (kept.length !== times.length) this.wrong.set(ip, kept)
    return kept
  }

  failed(rawIp: string, now = Date.now()): void {
    const ip = plainIp(rawIp)
    this.prune(now)
    const times = this.recent(ip, now)
    times.push(now)
    while (times.length > PAIR_MAX_WRONG) times.shift()
    this.wrong.delete(ip)
    this.wrong.set(ip, times)
    while (this.wrong.size > PAIR_MAX_SOURCES) {
      const first = this.wrong.keys().next().value
      if (first === undefined) break
      this.wrong.delete(first)
    }
  }

  allowed(rawIp: string, now = Date.now()): { ok: true } | { ok: false; retryAfterSeconds: number } {
    const ip = plainIp(rawIp)
    this.prune(now)
    const times = this.recent(ip, now)
    if (times.length < PAIR_MAX_WRONG) return { ok: true }
    // allowed again once enough of them have left the window that fewer than the limit remain
    const oldest = times[times.length - PAIR_MAX_WRONG]!
    const ms = oldest + PAIR_WINDOW_MS - now
    return { ok: false, retryAfterSeconds: Math.max(1, Math.ceil(ms / 1000)) }
  }

  reset(): void {
    this.wrong.clear()
  }

  get size(): number {
    return this.wrong.size
  }
}

// ---------------------------------------------------------------------------------------------------------------
// The address watch

export const ADDRESS_CHECK_MS = 5000

export const sameList = (a: readonly string[], b: readonly string[]): boolean =>
  a.length === b.length && a.every((x, i) => x === b[i])

/**
 * Every `everyMs`, reads the address list; when it differs from the last one seen and the listener runs,
 * announces it. The timer never keeps the process alive.
 */
export function startAddressWatch(opts: {
  initial: string[]
  read: () => string[]
  running: () => boolean
  announce: () => void
  everyMs?: number
}): { check: () => void; stop: () => void } {
  let last = opts.initial
  const check = (): void => {
    let now: string[]
    try {
      now = opts.read()
    } catch {
      return
    }
    if (sameList(now, last)) return
    last = now
    if (opts.running()) opts.announce()
  }
  const timer = setInterval(check, opts.everyMs ?? ADDRESS_CHECK_MS)
  timer.unref?.()
  return { check, stop: () => clearInterval(timer) }
}
