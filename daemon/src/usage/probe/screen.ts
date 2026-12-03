// The /usage screen reader: Claude Code's Usage tab, read as plain text.
// Pure: no host, no files, no clock but the `now` it is given.

export type MeterRow = { title: string; pct: number; reset: string | null; resetsAt: number | null }
export type AllowanceScreen = {
  rows: MeterRow[]
  ok: boolean
  loading: boolean
  error: string | null
  partial: string | null
}
export type LlmWeek = { label: string; pct: number; resetsAt: number | null }
export type PlanBucket = { pct: number; resetsAt: number | null }

// ---------------------------------------------------------------------------
// Lines

/** Block elements and shades (U+2580–U+259F) and the squares Claude Code may draw a meter with. */
const METER_CHARS = '\\u2580-\\u259F\\u25A0\\u25A1'
const METER_LINE = new RegExp(`^[\\s${METER_CHARS}]*[${METER_CHARS}][\\s${METER_CHARS}]*$`)
/** A meter (or nothing, or spaces), then `N% used` at the end. */
const PERCENT_LINE = new RegExp(`^([\\s${METER_CHARS}]*?)(\\d{1,3}(?:\\.\\d+)?)%\\s+used\\s*$`)
const HAS_METER = new RegExp(`[${METER_CHARS}]`)
/** `<title> · Resets <when>` (the narrow layout's title line). */
const NARROW_TITLE = /^(.*?)\s+·\s+(?:Resets|Expires)\s+(.+?)\s*$/
/** `Resets <when>`, possibly with words before it after ` · `. */
const RESET_IN_LINE = /(?:^|\s·\s+)(?:Resets|Expires)\s+(.+?)\s*$/
const RESET_ONLY_LINE = /^\s*(?:Resets|Expires)\s/

const isBlank = (line: string): boolean => line.trim() === ''
const isMeter = (line: string): boolean => METER_LINE.test(line)
const isPercent = (line: string): boolean => PERCENT_LINE.test(line)

/** How far above the percent line a title may sit. */
const TITLE_REACH = 6
/** How many lines under the percent line a reset may sit. */
const RESET_REACH = 3

function findTitle(lines: string[], i: number): { title: string; reset: string | null } | null {
  const percentAlone = !HAS_METER.test(PERCENT_LINE.exec(lines[i])![1])
  let skippedBlank = false
  for (let j = i - 1; j >= 0 && i - j <= TITLE_REACH; j--) {
    const line = lines[j]
    if (isBlank(line)) {
      // The one blank line an empty narrow meter leaves between the title and the percent.
      if (skippedBlank || !percentAlone || j === 0) return null
      const above = lines[j - 1]
      const aboveThat = j >= 2 ? lines[j - 2] : ''
      if (isBlank(above) || isMeter(above) || isPercent(above) || RESET_ONLY_LINE.test(above)) return null
      if (isMeter(aboveThat) || isPercent(aboveThat)) return null
      skippedBlank = true
      continue
    }
    if (isPercent(line)) return null
    if (isMeter(line)) continue
    const text = line.trim()
    const narrow = NARROW_TITLE.exec(text)
    if (narrow) {
      const title = narrow[1].trim()
      return title ? { title, reset: narrow[2].trim() || null } : null
    }
    return { title: text, reset: null }
  }
  return null
}

function findResetBelow(lines: string[], i: number): string | null {
  for (let j = i + 1; j < lines.length && j - i <= RESET_REACH; j++) {
    const line = lines[j]
    if (isBlank(line) || isPercent(line)) return null
    const m = RESET_IN_LINE.exec(line.trim())
    if (m && m[1].trim()) return m[1].trim()
  }
  return null
}

const SESSION = 'current session'
const ALL_MODELS_WEEK = 'current week (all models)'

export function readAllowanceScreen(text: string, now: number = Date.now()): AllowanceScreen {
  const lines = text.replace(/\r/g, '').split('\n').map(l => l.replace(/\s+$/, ''))
  const rows: MeterRow[] = []
  for (let i = 0; i < lines.length; i++) {
    const m = PERCENT_LINE.exec(lines[i])
    if (!m) continue
    const found = findTitle(lines, i)
    if (!found) continue
    const reset = found.reset ?? findResetBelow(lines, i)
    rows.push({
      title: found.title,
      pct: Number(m[2]),
      reset,
      resetsAt: reset === null ? null : readRefill(reset, now),
    })
  }

  const ok = rows.some(r => {
    const t = r.title.toLowerCase()
    return t === SESSION || t === ALL_MODELS_WEEK
  })
  const loading = text.includes('Loading usage data') || text.includes('Refreshing…') || text.includes('Refreshing...')

  let error: string | null = null
  for (const line of lines) {
    const m = /^\s*Error:(.*)$/.exec(line)
    if (m && m[1].trim()) {
      error = m[1].trim()
      break
    }
  }
  if (error === null && (text.includes('Failed to load usage data') || text.includes('Usage endpoint is rate limited'))) {
    error = 'Failed to load usage data'
  }

  let partial: string | null = null
  for (const line of lines) {
    if (/^\s*(?:per-model breakdown unavailable|partial usage data)/i.test(line)) {
      partial = line.trim()
      break
    }
  }

  return { rows, ok, loading, error, partial }
}

// ---------------------------------------------------------------------------
// Rows to windows

export function llmWeeks(rows: MeterRow[]): LlmWeek[] {
  const out: LlmWeek[] = []
  const seen = new Set<string>()
  for (const row of rows) {
    const m = /^current week \((.*)\)$/i.exec(row.title.trim())
    if (!m) continue
    if (m[1].trim().toLowerCase() === 'all models') continue
    const label = m[1].trim().replace(/(?:^|\s+)only$/i, '').trim()
    if (!label || seen.has(label)) continue
    seen.add(label)
    out.push({ label, pct: row.pct, resetsAt: row.resetsAt })
  }
  return out
}

export function planBuckets(rows: MeterRow[]): { fiveHour: PlanBucket | null; sevenDay: PlanBucket | null } {
  const find = (title: string): PlanBucket | null => {
    const row = rows.find(r => r.title.trim().toLowerCase() === title)
    return row ? { pct: row.pct, resetsAt: row.resetsAt } : null
  }
  return { fiveHour: find(SESSION), sevenDay: find(ALL_MODELS_WEEK) }
}

// ---------------------------------------------------------------------------
// Reset times

const JAN_TO_DEC = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december']
const SUN_TO_SAT = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday']

function monthOf(word: string): number | null {
  const w = word.toLowerCase()
  const i = JAN_TO_DEC.findIndex(m => m === w || m.slice(0, 3) === w)
  return i < 0 ? null : i
}

function weekdayOf(word: string): number | null {
  const w = word.toLowerCase()
  const i = SUN_TO_SAT.findIndex(d => d === w || d.slice(0, 3) === w)
  return i < 0 ? null : i
}

/** A clock: `7pm`, `6:20am`, `12am`, `19:00`. Null when it isn't one. */
function clockOf(text: string): { h: number; mi: number } | null {
  let m = /^(\d{1,2})(?::(\d{2}))?\s*(am|pm)$/i.exec(text)
  if (m) {
    const h12 = Number(m[1])
    const mi = m[2] === undefined ? 0 : Number(m[2])
    if (h12 < 1 || h12 > 12 || mi > 59) return null
    const pm = m[3].toLowerCase() === 'pm'
    return { h: (h12 % 12) + (pm ? 12 : 0), mi }
  }
  m = /^(\d{1,2}):(\d{2})$/.exec(text)
  if (m) {
    const h = Number(m[1])
    const mi = Number(m[2])
    if (h > 23 || mi > 59) return null
    return { h, mi }
  }
  return null
}

type Wall = { y: number; mo: number; d: number; h: number; mi: number }

function zoneKnown(zone: string): boolean {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: zone })
    return true
  } catch {
    return false
  }
}

const formatters = new Map<string, Intl.DateTimeFormat>()
function formatter(zone: string): Intl.DateTimeFormat {
  let f = formatters.get(zone)
  if (!f) {
    f = new Intl.DateTimeFormat('en-US', {
      timeZone: zone, hourCycle: 'h23',
      year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric',
    })
    formatters.set(zone, f)
  }
  return f
}

/** The wall time (and weekday) at instant [t] in [zone], or the machine's own zone when null. */
function wallAt(t: number, zone: string | null): Wall & { wd: number } {
  if (zone === null) {
    const d = new Date(t)
    return { y: d.getFullYear(), mo: d.getMonth(), d: d.getDate(), h: d.getHours(), mi: d.getMinutes(), wd: d.getDay() }
  }
  const parts: Record<string, number> = {}
  for (const p of formatter(zone).formatToParts(new Date(t))) {
    if (p.type !== 'literal') parts[p.type] = Number(p.value)
  }
  const y = parts.year, mo = parts.month - 1, d = parts.day
  return { y, mo, d, h: parts.hour, mi: parts.minute, wd: new Date(Date.UTC(y, mo, d)).getUTCDay() }
}

/** The zone's offset from UTC at instant [t], in ms. */
function zoneShift(t: number, zone: string): number {
  const parts: Record<string, number> = {}
  for (const p of formatter(zone).formatToParts(new Date(t))) {
    if (p.type !== 'literal') parts[p.type] = Number(p.value)
  }
  const asUtc = Date.UTC(parts.year, parts.month - 1, parts.day, parts.hour, parts.minute, parts.second)
  return asUtc - Math.floor(t / 1000) * 1000
}

/** The instant a wall time in [zone] means (days past a month's end roll over). */
function instantOf(w: Wall, zone: string | null): number {
  if (zone === null) return new Date(w.y, w.mo, w.d, w.h, w.mi).getTime()
  const guess = Date.UTC(w.y, w.mo, w.d, w.h, w.mi)
  let t = guess - zoneShift(guess, zone)
  const second = zoneShift(t, zone)
  if (guess - second !== t) t = guess - second
  return t
}

/** How long ago a time may be and still count as today's (or this weekday's). */
const GRACE_MS = 10 * 60 * 1000

/** A reset as Claude Code writes it (`7pm (Europe/Moscow)`, `Oct 21, 10am`, `Thu 10am`…) to epoch ms, or null. */
export function readRefill(text: string, now: number = Date.now()): number | null {
  if (typeof text !== 'string') return null
  let s = text.trim()
  let zone: string | null = null
  const z = /\(([^()]*)\)\s*$/.exec(s)
  if (z) {
    const name = z[1].trim()
    if (name && zoneKnown(name)) zone = name
    s = s.slice(0, z.index).trim()
  }
  s = s.replace(/\s+at\s+/gi, ', ').replace(/\s+/g, ' ').trim()
  if (!s) return null

  const today = wallAt(now, zone)

  // A time alone.
  const alone = clockOf(s)
  if (alone) {
    let t = instantOf({ y: today.y, mo: today.mo, d: today.d, ...alone }, zone)
    if (t < now - GRACE_MS) t = instantOf({ y: today.y, mo: today.mo, d: today.d + 1, ...alone }, zone)
    return t
  }

  // A weekday and a time.
  let m = /^([a-z]+),? (.+)$/i.exec(s)
  if (m && weekdayOf(m[1]) !== null) {
    const clock = clockOf(m[2])
    if (clock) {
      const delta = (weekdayOf(m[1])! - today.wd + 7) % 7
      let t = instantOf({ y: today.y, mo: today.mo, d: today.d + delta, ...clock }, zone)
      if (t < now - GRACE_MS) t = instantOf({ y: today.y, mo: today.mo, d: today.d + delta + 7, ...clock }, zone)
      return t
    }
    // A weekday before a date: the date decides.
    s = m[2]
  }

  // A date: `Oct 21[, 2027][, 10am]` or `21 Oct[ 2026][, 19:00]`.
  let mo: number | null = null
  let day = 0
  let rest = ''
  m = /^([a-z]+)\.? (\d{1,2})(?:st|nd|rd|th)?(?:,? (.*))?$/i.exec(s)
  if (m && monthOf(m[1]) !== null) {
    mo = monthOf(m[1])
    day = Number(m[2])
    rest = m[3] ?? ''
  } else {
    m = /^(\d{1,2}) ([a-z]+)\.?(?:,? (.*))?$/i.exec(s)
    if (m && monthOf(m[2]) !== null) {
      mo = monthOf(m[2])
      day = Number(m[1])
      rest = m[3] ?? ''
    }
  }
  if (mo === null || day < 1 || day > 31) return null

  let year: number | null = null
  const y = /^(\d{4})(?:,? (.*))?$/.exec(rest)
  if (y) {
    year = Number(y[1])
    rest = y[2] ?? ''
  }
  let clock: { h: number; mi: number } = { h: 0, mi: 0 }
  if (rest) {
    const c = clockOf(rest)
    if (!c) return null
    clock = c
  }

  if (year !== null) return instantOf({ y: year, mo, d: day, ...clock }, zone)
  let best: number | null = null
  for (const yy of [today.y - 1, today.y, today.y + 1]) {
    const t = instantOf({ y: yy, mo, d: day, ...clock }, zone)
    if (best === null || Math.abs(t - now) < Math.abs(best - now)) best = t
  }
  return best
}
