// The /usage screen reader. It reads Claude Code's Usage tab as plain text.
// Pure: no host, no files, no clock except the `now` it is given.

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

// ===========================================================================
// Sorting the lines

/** What a meter is drawn with: U+2580–U+259F, plus the two squares. */
const METER_GLYPHS = '\\u2580-\\u259F\\u25A0\\u25A1'
/** Only meter characters and spaces, at least one meter character. */
const BAR_ONLY = new RegExp(`^[\\s${METER_GLYPHS}]*[${METER_GLYPHS}][\\s${METER_GLYPHS}]*$`)
/** Meter characters and spaces (maybe none), then `N% used` to the end of the line. */
const USED = new RegExp(`^[\\s${METER_GLYPHS}]*?(\\d{1,3}(?:\\.\\d+)?)%\\s+used$`)
const ANY_BAR = new RegExp(`[${METER_GLYPHS}]`)
/** `Resets <when>` / `Expires <when>`, at the line's start or after ` · `. */
const REFILL_WORDS = /(?:^|\s·\s+)(?:Resets|Expires)\s+(\S.*)$/
/** A line that is only a reset, with nothing before it. */
const REFILL_LEADS = /^(?:Resets|Expires)\s/
/** The narrow layout: `<title> · Resets <when>`. */
const TITLE_AND_REFILL = /^(.*?)\s+·\s+(?:Resets|Expires)\s+(\S.*)$/

type Line =
  | { kind: 'blank' }
  | { kind: 'bar' }
  | { kind: 'used'; pct: number; bare: boolean }
  | { kind: 'words'; text: string }

function sortLine(raw: string): Line {
  const text = raw.trim()
  if (text === '') return { kind: 'blank' }
  const used = USED.exec(text)
  if (used) return { kind: 'used', pct: Number(used[1]), bare: !ANY_BAR.test(text) }
  if (BAR_ONLY.test(text)) return { kind: 'bar' }
  return { kind: 'words', text }
}

/** Furthest up a title may be, and furthest down a reset may be, counted from the percent line. */
const TITLE_SPAN = 6
const REFILL_SPAN = 3

/**
 * Whether the blank line at [b] is the one an empty narrow meter leaves. That holds only when the line
 * above it could be a title that starts its own block: words, not a bare reset, and not right under a
 * meter or a percent line (which would make it part of the block before).
 */
function emptyMeterGap(lines: Line[], b: number): boolean {
  const above = lines[b - 1]
  if (above === undefined || above.kind !== 'words' || REFILL_LEADS.test(above.text)) return false
  const higher = lines[b - 2]
  return higher === undefined || (higher.kind !== 'bar' && higher.kind !== 'used')
}

/** The title (and, in the narrow layout, the reset) of the percent line at [at], or null when it has none. */
function titleAbove(lines: Line[], at: number, bare: boolean): { title: string; reset: string | null } | null {
  let gapUsed = !bare
  for (let k = at - 1; k >= 0 && at - k <= TITLE_SPAN; k--) {
    const line = lines[k]
    switch (line.kind) {
      case 'used':
        return null
      case 'bar':
        continue
      case 'blank':
        if (gapUsed || !emptyMeterGap(lines, k)) return null
        gapUsed = true
        continue
      case 'words': {
        const both = TITLE_AND_REFILL.exec(line.text)
        if (!both) return { title: line.text, reset: null }
        const title = both[1].trim()
        return title === '' ? null : { title, reset: both[2].trim() }
      }
    }
  }
  return null
}

/** The reset in the first of the lines under the percent line at [at] that has one. */
function refillBelow(lines: Line[], at: number): string | null {
  for (let k = at + 1; k < lines.length && k - at <= REFILL_SPAN; k++) {
    const line = lines[k]
    if (line.kind === 'blank' || line.kind === 'used') return null
    if (line.kind !== 'words') continue
    const m = REFILL_WORDS.exec(line.text)
    if (m) return m[1].trim()
  }
  return null
}

// ===========================================================================
// The screen

const SESSION_TITLE = 'current session'
const WEEK_TITLE = 'current week (all models)'
const titleIs = (row: MeterRow, wanted: string): boolean => row.title.trim().toLowerCase() === wanted

const LOADING_MARKS = ['Loading usage data', 'Refreshing…', 'Refreshing...']
const FETCH_FAILURES = ['Failed to load usage data', 'Usage endpoint is rate limited']
const FETCH_FAILED = 'Failed to load usage data'
const ERROR_LINE = /^\s*Error:\s*(.*?)\s*$/
const PARTIAL_LINE = /^\s*(?:per-model breakdown unavailable|partial usage data)/i

function screenError(rawLines: string[], text: string): string | null {
  for (const raw of rawLines) {
    const m = ERROR_LINE.exec(raw)
    if (m && m[1] !== '') return m[1]
  }
  return FETCH_FAILURES.some(words => text.includes(words)) ? FETCH_FAILED : null
}

function screenPartial(rawLines: string[]): string | null {
  const line = rawLines.find(raw => PARTIAL_LINE.test(raw))
  return line === undefined ? null : line.trim()
}

export function readAllowanceScreen(text: string, now: number = Date.now()): AllowanceScreen {
  const rawLines = text.split(/\r?\n/).map(raw => raw.replace(/\r/g, ''))
  const lines = rawLines.map(sortLine)

  const rows: MeterRow[] = []
  lines.forEach((line, at) => {
    if (line.kind !== 'used') return
    const head = titleAbove(lines, at, line.bare)
    if (head === null) return
    const reset = head.reset ?? refillBelow(lines, at)
    rows.push({ title: head.title, pct: line.pct, reset, resetsAt: reset === null ? null : readRefill(reset, now) })
  })

  return {
    rows,
    ok: rows.some(row => titleIs(row, SESSION_TITLE) || titleIs(row, WEEK_TITLE)),
    loading: LOADING_MARKS.some(mark => text.includes(mark)),
    error: screenError(rawLines, text),
    partial: screenPartial(rawLines),
  }
}

// ===========================================================================
// What the rows mean

const MODEL_WEEK_TITLE = /^current week \((.*)\)$/i

export function llmWeeks(rows: MeterRow[]): LlmWeek[] {
  const weeks: LlmWeek[] = []
  for (const row of rows) {
    const m = MODEL_WEEK_TITLE.exec(row.title.trim())
    if (m === null) continue
    const name = m[1].trim()
    if (name.toLowerCase() === 'all models') continue
    const label = name.replace(/(?:^|\s+)only$/i, '').trim()
    if (label === '' || weeks.some(w => w.label === label)) continue
    weeks.push({ label, pct: row.pct, resetsAt: row.resetsAt })
  }
  return weeks
}

export function planBuckets(rows: MeterRow[]): { fiveHour: PlanBucket | null; sevenDay: PlanBucket | null } {
  const bucket = (wanted: string): PlanBucket | null => {
    for (const row of rows) if (titleIs(row, wanted)) return { pct: row.pct, resetsAt: row.resetsAt }
    return null
  }
  return { fiveHour: bucket(SESSION_TITLE), sevenDay: bucket(WEEK_TITLE) }
}

// ===========================================================================
// Reset times

const JAN_TO_DEC = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december']
const SUN_TO_SAT = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday']

/** Where [word] is in [names], by the whole name or its first three letters (letter case aside), or -1. */
function nameIndex(names: string[], word: string): number {
  const w = word.toLowerCase()
  return names.findIndex(name => name === w || name.slice(0, 3) === w)
}

/** A month's index; the name may end with a dot (`Oct.`). */
const monthIndex = (word: string): number => nameIndex(JAN_TO_DEC, word.replace(/\.$/, ''))

type Clock = { h: number; mi: number }

function readClock(token: string): Clock | null {
  const twelve = /^(\d{1,2})(?::(\d{2}))?(am|pm)$/i.exec(token)
  if (twelve) {
    const hour = Number(twelve[1])
    const mi = twelve[2] === undefined ? 0 : Number(twelve[2])
    if (hour < 1 || hour > 12 || mi > 59) return null
    return { h: (hour % 12) + (twelve[3].toLowerCase() === 'pm' ? 12 : 0), mi }
  }
  const day = /^(\d{1,2}):(\d{2})$/.exec(token)
  if (day) {
    const h = Number(day[1])
    const mi = Number(day[2])
    return h > 23 || mi > 59 ? null : { h, mi }
  }
  return null
}

/** A day of the month token (`21`, and after the month also `21st`), or null. */
function readDay(token: string, ordinal: boolean): number | null {
  const m = (ordinal ? /^(\d{1,2})(?:st|nd|rd|th)?$/i : /^(\d{1,2})$/).exec(token)
  if (m === null) return null
  const d = Number(m[1])
  return d >= 1 && d <= 31 ? d : null
}

/** What the words say, before any zone or `now` is applied. */
type Said =
  | { kind: 'time'; clock: Clock }
  | { kind: 'weekday'; weekday: number; clock: Clock }
  | { kind: 'date'; month: number; day: number; year: number | null; clock: Clock }

/** A word of the reset, and whether a comma followed it. */
type Token = { word: string; comma: boolean }

function tokenize(words: string): Token[] {
  return words
    .replace(/(\d)\s+(am|pm)\b/gi, '$1$2')
    .split(/\s+/)
    .filter(t => t !== '')
    .map(t => (t.endsWith(',') ? { word: t.slice(0, -1), comma: true } : { word: t, comma: false }))
}

function readWords(words: string): Said | null {
  const tokens = tokenize(words)
  // A comma may follow any word but the last.
  if (tokens.length === 0 || tokens[tokens.length - 1].comma) return null

  // A weekday first (by its name, no dot); before a date it is ignored.
  let weekday: number | null = null
  if (tokens.length > 1 && nameIndex(SUN_TO_SAT, tokens[0].word) >= 0) weekday = nameIndex(SUN_TO_SAT, tokens.shift()!.word)

  if (tokens.length === 1) {
    const clock = readClock(tokens[0].word)
    if (clock === null) return null
    return weekday === null ? { kind: 'time', clock } : { kind: 'weekday', weekday, clock }
  }
  if (tokens.length < 2 || tokens[0].comma) return null

  // A date: `Oct 21` (an ordinal day too) or `21 Oct`, then a year, then a clock.
  let month = monthIndex(tokens[0].word)
  let day = readDay(tokens[1].word, true)
  if (month < 0) {
    month = monthIndex(tokens[1].word)
    day = readDay(tokens[0].word, false)
  }
  if (month < 0 || day === null) return null
  let rest = tokens.slice(2)
  let year: number | null = null
  if (rest.length > 0 && /^\d{4}$/.test(rest[0].word)) {
    year = Number(rest[0].word)
    rest = rest.slice(1)
  }
  if (rest.length > 1) return null
  let clock: Clock = { h: 0, mi: 0 }
  if (rest.length === 1) {
    const c = readClock(rest[0].word)
    if (c === null) return null
    clock = c
  }
  return { kind: 'date', month, day, year, clock }
}

/** A wall date and time; the day may run past the month's end (it rolls over). */
type Wall = { y: number; mo: number; d: number; h: number; mi: number }

const zoneParts = new Map<string, Intl.DateTimeFormat>()

/** The formatter for [zone], or null when this machine doesn't know it. */
function zoneFormat(zone: string): Intl.DateTimeFormat | null {
  const known = zoneParts.get(zone)
  if (known) return known
  try {
    const f = new Intl.DateTimeFormat('en-US', {
      timeZone: zone,
      hourCycle: 'h23',
      year: 'numeric', month: 'numeric', day: 'numeric',
      hour: 'numeric', minute: 'numeric', second: 'numeric',
    })
    zoneParts.set(zone, f)
    return f
  } catch {
    return null
  }
}

/** The wall clock in [f]'s zone at instant [t], read as if it were UTC (ms). */
function wallAsUtc(f: Intl.DateTimeFormat, t: number): number {
  const p: Record<string, number> = {}
  for (const part of f.formatToParts(new Date(t))) if (part.type !== 'literal') p[part.type] = Number(part.value)
  return Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second)
}

/** How far [f]'s zone is ahead of UTC at instant [t], in ms. */
function zoneShift(f: Intl.DateTimeFormat, t: number): number {
  return wallAsUtc(f, t) - (t - (((t % 1000) + 1000) % 1000))
}

/** Turns wall times into instants and back, in one zone (or the machine's own when [f] is null). */
type Zone = {
  toInstant(w: Wall): number
  today(t: number): { y: number; mo: number; d: number; weekday: number }
}

function zoneOf(f: Intl.DateTimeFormat | null): Zone {
  if (f === null) {
    return {
      toInstant: w => new Date(w.y, w.mo, w.d, w.h, w.mi).getTime(),
      today: t => {
        const d = new Date(t)
        return { y: d.getFullYear(), mo: d.getMonth(), d: d.getDate(), weekday: d.getDay() }
      },
    }
  }
  return {
    toInstant: w => {
      const asUtc = Date.UTC(w.y, w.mo, w.d, w.h, w.mi)
      const first = asUtc - zoneShift(f, asUtc)
      // Across a daylight-saving change the shift at the answer can differ from the shift at the guess.
      return asUtc - zoneShift(f, first)
    },
    today: t => {
      const wall = new Date(wallAsUtc(f, t))
      return { y: wall.getUTCFullYear(), mo: wall.getUTCMonth(), d: wall.getUTCDate(), weekday: wall.getUTCDay() }
    },
  }
}

/** A time may be this long gone and still be today's (or this weekday's). */
const LATE_BY_MS = 10 * 60 * 1000

/** A reset as Claude Code writes it, to the instant it means; null when it doesn't read. */
export function readRefill(text: string, now: number = Date.now()): number | null {
  if (typeof text !== 'string') return null
  let words = text.trim()
  let format: Intl.DateTimeFormat | null = null
  const named = /\(([^()]*)\)$/.exec(words)
  if (named) {
    const name = named[1].trim()
    if (name !== '') format = zoneFormat(name)
    words = words.slice(0, named.index).trim()
  }
  const said = readWords(words.replace(/\s+at\s+/gi, ', '))
  if (said === null) return null

  const zone = zoneOf(format)
  const today = zone.today(now)

  switch (said.kind) {
    case 'time':
    case 'weekday': {
      const ahead = said.kind === 'time' ? 0 : (said.weekday - today.weekday + 7) % 7
      const step = said.kind === 'time' ? 1 : 7
      const on = (days: number): number => zone.toInstant({ y: today.y, mo: today.mo, d: today.d + days, ...said.clock })
      const first = on(ahead)
      return first >= now - LATE_BY_MS ? first : on(ahead + step)
    }
    case 'date': {
      const at = (y: number): number => zone.toInstant({ y, mo: said.month, d: said.day, ...said.clock })
      if (said.year !== null) return at(said.year)
      return [today.y - 1, today.y, today.y + 1]
        .map(at)
        .reduce((best, t) => (Math.abs(t - now) < Math.abs(best - now) ? t : best))
    }
  }
}
