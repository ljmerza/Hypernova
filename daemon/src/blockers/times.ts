// Clock text as Claude Code writes a reset: "2am", "5:20pm", "Oct 17, 10am", "Oct 17, 2027, 10:30am",
// each optionally followed by a zone in parentheses. Pure: `now` is given; local time uses the
// machine's own time zone.

const JAN_TO_DEC = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec']
const DAY = 86_400_000

// Anchored and bounded: only position 0 is tried, and each part can match in one way only.
const CLOCK =
  /^(?:([a-z]{3}[a-z]{0,20})\.? (\d{1,2}),? (?:(\d{4}),? )?)?(\d{1,2})(?::(\d{2}))?\s{0,20}([ap])\.?m\.?(?:\s{0,20}\(([^)]{0,60})\))?$/i

type Wall = { y: number; mo: number; d: number; h: number; mi: number }

function knownZone(zone: string | undefined): string | undefined {
  if (!zone) return undefined
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: zone })
    return zone
  } catch {
    return undefined
  }
}

const formatters = new Map<string, Intl.DateTimeFormat>()
function formatter(zone: string): Intl.DateTimeFormat {
  let f = formatters.get(zone)
  if (!f) {
    f = new Intl.DateTimeFormat('en-US', {
      timeZone: zone, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric',
    })
    formatters.set(zone, f)
  }
  return f
}

/** The wall clock at `t`, in `zone` or local time. */
function wallAt(t: number, zone: string | undefined): Wall {
  if (!zone) {
    const d = new Date(t)
    return { y: d.getFullYear(), mo: d.getMonth() + 1, d: d.getDate(), h: d.getHours(), mi: d.getMinutes() }
  }
  const parts: Record<string, number> = {}
  for (const p of formatter(zone).formatToParts(new Date(t))) {
    if (p.type !== 'literal') parts[p.type] = Number(p.value)
  }
  return { y: parts.year!, mo: parts.month!, d: parts.day!, h: parts.hour! % 24, mi: parts.minute! }
}

/** How far the zone's wall clock is ahead of UTC at `t`, in ms (seconds ignored). */
function zoneShift(t: number, zone: string): number {
  const w = wallAt(t, zone)
  const asUtc = Date.UTC(w.y, w.mo - 1, w.d, w.h, w.mi)
  return asUtc - Math.floor(t / 60_000) * 60_000
}

/** Epoch ms of a wall-clock time; days past a month's end roll over. */
function epochOf(y: number, mo: number, d: number, h: number, mi: number, zone: string | undefined): number {
  if (!zone) {
    const dt = new Date(y, mo - 1, d, h, mi, 0, 0)
    if (y >= 0 && y < 100) dt.setFullYear(y)
    return dt.getTime()
  }
  const guess = Date.UTC(y, mo - 1, d, h, mi)
  const first = guess - zoneShift(guess, zone)
  return guess - zoneShift(first, zone)
}

export function readClockText(s: string, now: number): number | null {
  if (typeof s !== 'string' || !Number.isFinite(now)) return null
  const t = s.trim()
  if (t.length > 200) return null
  const m = CLOCK.exec(t)
  if (!m) return null
  const [, monthWord, dayText, yearText, hourText, minuteText, ampm, zoneText] = m
  const hour12 = Number(hourText)
  const minute = minuteText === undefined ? 0 : Number(minuteText)
  if (hour12 > 12 || minute > 59) return null
  const hour = (hour12 % 12) + (ampm!.toLowerCase() === 'p' ? 12 : 0)
  const zone = knownZone(zoneText?.trim())
  const wall = wallAt(now, zone)

  if (monthWord !== undefined) {
    const month = JAN_TO_DEC.indexOf(monthWord.slice(0, 3).toLowerCase())
    if (month < 0) return null
    const day = Number(dayText)
    if (yearText !== undefined) return epochOf(Number(yearText), month + 1, day, hour, minute, zone)
    const thisYear = epochOf(wall.y, month + 1, day, hour, minute, zone)
    if (thisYear < now - 2 * DAY) return epochOf(wall.y + 1, month + 1, day, hour, minute, zone)
    return thisYear
  }

  const today = epochOf(wall.y, wall.mo, wall.d, hour, minute, zone)
  if (today <= now - 60_000) return epochOf(wall.y, wall.mo, wall.d + 1, hour, minute, zone)
  return today
}
