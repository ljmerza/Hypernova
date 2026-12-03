// Local-calendar helpers. Every day boundary is computed from the local calendar
// (new Date(y, m, d)), never by adding 24 hours, so daylight-saving days are 23 or 25 hours long.

export const MINUTE = 60_000
export const SIXTY_MINUTES = 60 * MINUTE

function pad(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

export function dateKey(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

export function isDayKey(text: unknown): text is string {
  if (typeof text !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(text)) return false
  const [y, m, d] = text.split('-').map(Number)
  return m >= 1 && m <= 12 && d >= 1 && d <= 31 && y >= 1970
}

/** Local midnight that starts the day keyed `key`. */
export function keyStart(key: string): number {
  const [y, m, d] = key.split('-').map(Number)
  return new Date(y, m - 1, d).getTime()
}

export function midnightOf(ms: number): number {
  const d = new Date(ms)
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()
}

export function nextMidnight(ms: number): number {
  const d = new Date(ms)
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1).getTime()
}

/** The key `n` calendar days after (or before, if negative) `key`. */
export function shiftDate(key: string, n: number): string {
  const [y, m, d] = key.split('-').map(Number)
  return dateKey(new Date(y, m - 1, d + n).getTime())
}

/** Calls `add(key, ms)` for each local day the interval [start, end) touches. */
export function splitByDay(start: number, end: number, add: (key: string, ms: number) => void): void {
  let s = start
  while (s < end) {
    const boundary = nextMidnight(s)
    const e = Math.min(end, boundary)
    if (e > s) add(dateKey(s), e - s)
    if (boundary <= s) break // defensive: never loop forever
    s = e
  }
}

export type Interval = [number, number]

/** Sorts and merges intervals; returns a new array. */
export function unionIntervals(list: Interval[]): Interval[] {
  const sorted = list.filter(([s, e]) => e > s).sort((a, b) => a[0] - b[0])
  const out: Interval[] = []
  for (const [s, e] of sorted) {
    const last = out[out.length - 1]
    if (last && s <= last[1]) {
      if (e > last[1]) last[1] = e
    } else {
      out.push([s, e])
    }
  }
  return out
}
