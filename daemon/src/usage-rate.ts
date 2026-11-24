// Modified by Leonardo Merza, 2026. See NOTICE.
// Spend pace of the usage windows (5-hour and 7-day), in percent per minute.
// Pure: no I/O, no timers. The only state is the readings held below.

export type RateKey = 'five' | 'seven' // the 5-hour window, the week
/** The block phones receive; fields in this order. Paces in % per minute. */
export type Rate = { shortWindow: number | null; weeklyWindow: number | null; isBusy: boolean }
/** A usage window as the server keeps it (protocol names): percent used, reset time in ms. */
type UsageWindow = { percentUsed: number; refillTime: number }

type Reading = { t: number; pct: number }
type Window = { resetsAt: number | null; readings: Reading[] }

const MINUTE = 60_000
/** How far back readings count for the pace. */
const STRETCH: Record<RateKey, number> = { five: 10 * MINUTE, seven: 30 * MINUTE }
/** Least time between the first and last reading in the stretch. */
const SHORTEST_SPAN: Record<RateKey, number> = { five: 4 * MINUTE, seven: 12 * MINUTE }
const MIN_READINGS = 3
const STILL = 0.005 // %/min under this is standing still
const SAME_WINDOW_MS = 120_000 // reset time moving by no more than this is the same window
const SAME_READING_MS = 1_000 // readings no more than this apart are one reading
const FUTURE_SLACK_MS = 5_000 // readings up to this after `now` still count

const windows: Record<RateKey, Window> = {
  five: { resetsAt: null, readings: [] },
  seven: { resetsAt: null, readings: [] },
}

export function recordReading(k: RateKey, pct: number, resetsAt: number, t: number, forced: boolean = false): void {
  if (forced) return
  if (typeof pct !== 'number' || !Number.isFinite(pct) || pct >= 100) return
  // Not covered by the contract: a reading whose time or reset time isn't a finite number
  // can't be placed on a timeline, so it is ignored too (see NOTES.md).
  if (typeof t !== 'number' || !Number.isFinite(t)) return
  if (typeof resetsAt !== 'number' || !Number.isFinite(resetsAt)) return

  const w = windows[k]
  if (w.resetsAt === null || Math.abs(resetsAt - w.resetsAt) > SAME_WINDOW_MS) {
    w.readings = []
    w.resetsAt = resetsAt
  }

  const newest = w.readings[w.readings.length - 1]
  if (newest !== undefined && t <= newest.t + SAME_READING_MS) {
    newest.pct = Math.max(newest.pct, pct)
    return
  }

  w.readings.push({ t, pct })
  const oldest = t - 2 * STRETCH[k]
  w.readings = w.readings.filter((r) => r.t >= oldest)
}

export function paceOf(k: RateKey, now: number): number | null {
  const from = now - STRETCH[k]
  const to = now + FUTURE_SLACK_MS
  const pts = windows[k].readings.filter((r) => r.t >= from && r.t <= to)
  if (pts.length < MIN_READINGS) return null

  let tMin = Infinity
  let tMax = -Infinity
  for (const p of pts) {
    if (p.t < tMin) tMin = p.t
    if (p.t > tMax) tMax = p.t
  }
  if (tMax - tMin < SHORTEST_SPAN[k]) return null

  // Least squares, time in minutes measured from the first point (keeps the numbers small).
  const n = pts.length
  const xs = pts.map((p) => (p.t - tMin) / MINUTE)
  const ys = pts.map((p) => p.pct)
  const mx = xs.reduce((a, b) => a + b, 0) / n
  const my = ys.reduce((a, b) => a + b, 0) / n
  let sxy = 0
  let sxx = 0
  for (let i = 0; i < n; i++) {
    const dx = xs[i]! - mx
    sxy += dx * (ys[i]! - my)
    sxx += dx * dx
  }
  if (!(sxx > 0)) return null
  const slope = sxy / sxx
  if (!Number.isFinite(slope)) return null
  return slope < 0 ? 0 : slope
}

function windowValue(k: RateKey, win: UsageWindow | null, now: number): number | null {
  if (win === null || win === undefined) return null
  const pct = win.percentUsed
  const resetsAt = win.refillTime
  // A window missing these (e.g. one still using the old `pct`/`resetsAt` names) is no reading.
  if (typeof pct !== 'number' || !Number.isFinite(pct) || pct >= 100) return null
  if (typeof resetsAt !== 'number' || Number.isNaN(resetsAt)) return null
  if (now >= resetsAt) return null
  const kept = windows[k].resetsAt
  if (kept === null || !(Math.abs(resetsAt - kept) <= SAME_WINDOW_MS)) return null
  const pace = paceOf(k, now)
  if (pace === null) return null
  if (pace < STILL) return 0
  return Math.round(pace * 100) / 100
}

export function rateFor(
  working: boolean,
  five: UsageWindow | null,
  seven: UsageWindow | null,
  now: number = Date.now(),
): Rate | null {
  if (!working) return null
  return {
    shortWindow: windowValue('five', five, now),
    weeklyWindow: windowValue('seven', seven, now),
    isBusy: true,
  }
}

/** Forgets everything (tests use it between cases). */
export function resetRateHistory(): void {
  for (const k of ['five', 'seven'] as const) {
    windows[k] = { resetsAt: null, readings: [] }
  }
}
