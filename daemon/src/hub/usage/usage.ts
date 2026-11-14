// The usage meter: merges readings of the 5-hour and 7-day windows into the one
// usage picture every phone is sent. Starts no process, reads no file.

import type {
  ModelWindow,
  PlanWindow,
  ProbeHealth,
  Reading,
  Usage,
  UsageHost,
  UsageMeter,
  Window,
  WindowKey,
} from './contract.ts'

export type {
  ModelWindow,
  PlanWindow,
  ProbeHealth,
  Rate,
  Reading,
  Usage,
  UsageHost,
  UsageMeter,
  Window,
  WindowKey,
} from './contract.ts'

export const FIVE_HOUR_MS = 5 * 60 * 60 * 1000
export const SEVEN_DAY_MS = 7 * 24 * 60 * 60 * 1000
/** Resets further apart than this belong to different windows. */
export const SAME_WINDOW_MS = 120_000
/** Readings within this of each other are "at the same time". */
export const SAME_TIME_MS = 1000
/** Slack allowed past a window's length for a screen reset (minute rounding). */
export const SCREEN_SLACK_MS = 5 * 60 * 1000

type Slot = {
  held: Window | null
  /** When the held numbers were true (newest observedAt taken); 0 at first. */
  at: number
  /** Whether they came from a limit being hit. */
  forced: boolean
}

const HOST_NAME: Record<WindowKey, 'five_hour' | 'seven_day'> = { five: 'five_hour', seven: 'seven_day' }

/** A window past its reset becomes a new, empty one; one not past it is as held. */
export function rollWindow(w: Window, length: number, now: number): Window {
  if (!(now > w.resetsAt)) return { pct: w.pct, resetsAt: w.resetsAt }
  const k = Math.max(1, Math.ceil((now - w.resetsAt) / length))
  let resetsAt = w.resetsAt + k * length
  // Guard against floating point putting the reset a hair before now.
  while (resetsAt < now) resetsAt += length
  return { pct: 0, resetsAt }
}

function sameNumber(a: number, b: number): boolean {
  return a === b || (Number.isNaN(a) && Number.isNaN(b))
}

function sameWindow(a: Window | null, b: Window | null): boolean {
  if (a === null || b === null) return a === b
  return sameNumber(a.pct, b.pct) && sameNumber(a.resetsAt, b.resetsAt)
}

function copyWindow(w: Window | null): Window | null {
  return w === null ? null : { pct: w.pct, resetsAt: w.resetsAt }
}

function copyModel(m: ModelWindow): ModelWindow {
  return { label: m.label, pct: m.pct, resetsAt: m.resetsAt }
}

/** Turn a /usage screen window into a reading against the held window (or nothing). */
export function screenReading(
  w: PlanWindow | null | undefined,
  cur: Window | null,
  observedAt: number,
  length: number,
): Reading | null {
  if (w == null || !Number.isFinite(w.pct)) return null
  let reset: number
  const r = w.resetsAt
  if (typeof r === 'number' && r > 0 && r <= observedAt + length + SCREEN_SLACK_MS) {
    reset = cur !== null && Math.abs(cur.resetsAt - r) <= SAME_WINDOW_MS ? cur.resetsAt : r
  } else if (cur !== null && cur.resetsAt > observedAt) {
    reset = cur.resetsAt
  } else {
    return null
  }
  const pace = w.pct < 100 ? w.pct + 0.5 : w.pct
  if (cur !== null && reset === cur.resetsAt && w.pct < cur.pct && cur.pct - w.pct < 1) {
    return { pct: cur.pct, resetsAt: reset, pace: Math.max(cur.pct, pace) }
  }
  return { pct: w.pct, resetsAt: reset, pace }
}

export function openUsage(host: UsageHost): UsageMeter {
  const slots: Record<WindowKey, Slot> = {
    five: { held: null, at: 0, forced: false },
    seven: { held: null, at: 0, forced: false },
  }
  /** Newest time a reading said there is no 5-hour window. */
  let noFiveAt = 0
  let models: ModelWindow[] = []
  let modelsObservedAt: number | null = null
  let modelsStale = false
  let probe: ProbeHealth = { ok: true, since: null }
  let source: Usage['source'] = 'none'
  let observedAt: number | null = null
  /** JSON of the last usage sent; null before the first send. */
  let lastSent: string | null = null

  function getUsage(): Usage {
    if (host.stale()) {
      return {
        fiveHour: copyWindow(slots.five.held),
        sevenDay: copyWindow(slots.seven.held),
        models: models.map(copyModel),
        modelsObservedAt,
        modelsStale,
        probe: { ok: probe.ok, since: probe.since },
        source: 'stale',
        observedAt,
      }
    }
    const now = Date.now()
    const fiveHour = slots.five.held === null ? null : rollWindow(slots.five.held, FIVE_HOUR_MS, now)
    const sevenDay = slots.seven.held === null ? null : rollWindow(slots.seven.held, SEVEN_DAY_MS, now)
    const rolledModels = models.map((m) => {
      if (m.resetsAt === null) return copyModel(m)
      const w = rollWindow({ pct: m.pct, resetsAt: m.resetsAt }, SEVEN_DAY_MS, now)
      return { label: m.label, pct: w.pct, resetsAt: w.resetsAt }
    })
    const rate = host.rate(host.working(), fiveHour, sevenDay, now)
    return {
      fiveHour,
      sevenDay,
      rate,
      models: rolledModels,
      modelsObservedAt,
      modelsStale,
      probe: { ok: probe.ok, since: probe.since },
      source,
      observedAt,
    }
  }

  function send(usage: Usage): void {
    lastSent = JSON.stringify(usage)
    host.broadcast({ t: 'usage', usage })
  }

  function sendUsage(): void {
    send(getUsage())
  }

  function tickUsage(): void {
    const usage = getUsage()
    if (JSON.stringify(usage) !== lastSent) send(usage)
  }

  /** The offerUsage table: does this window take the offered reading? */
  function takes(key: WindowKey, r: Reading | null, at: number, forced: boolean): boolean {
    const slot = slots[key]
    // 1
    if (r == null || !Number.isFinite(r.pct)) return false
    // 2
    if (key === 'five' && !forced && !(at > noFiveAt)) return false
    const cur = slot.held
    // 3
    if (cur === null) return true
    // 4
    if (Math.abs(r.resetsAt - cur.resetsAt) > SAME_WINDOW_MS) return r.resetsAt > cur.resetsAt
    // 5
    if (forced) return r.pct >= cur.pct || at > slot.at
    // 6
    if (slot.forced && host.limitedAt(HOST_NAME[key])) return false
    // 7
    if (at > slot.at + SAME_TIME_MS) return true
    // 8
    if (at >= slot.at - SAME_TIME_MS && !slot.forced && r.pct > cur.pct) return true
    // 9
    return false
  }

  function take(key: WindowKey, r: Reading, at: number, forced: boolean): void {
    const slot = slots[key]
    slot.at = Math.max(slot.at, at)
    slot.forced = forced
    host.recordReading(key, r.pace ?? r.pct, r.resetsAt, at, forced)
    slot.held = { pct: r.pct, resetsAt: r.resetsAt }
  }

  function offerUsage(
    five: Reading | null,
    seven: Reading | null,
    at: number,
    forced: boolean = false,
    noFive: boolean = false,
  ): void {
    const before = { five: copyWindow(slots.five.held), seven: copyWindow(slots.seven.held) }

    if (five != null && takes('five', five, at, forced)) take('five', five, at, forced)

    const f = slots.five
    if (noFive && five == null && at > f.at && !(f.forced && host.limitedAt('five_hour'))) {
      f.held = null
      noFiveAt = Math.max(noFiveAt, at)
      f.at = Math.max(f.at, at)
      f.forced = false
    }

    if (seven != null && takes('seven', seven, at, forced)) take('seven', seven, at, forced)

    if (sameWindow(before.five, slots.five.held) && sameWindow(before.seven, slots.seven.held)) return
    source = 'official'
    observedAt = Math.max(observedAt ?? 0, at)
    sendUsage()
  }

  function offerScreenUsage(
    five: PlanWindow | null,
    seven: PlanWindow | null,
    at: number,
    noFive: boolean = false,
  ): void {
    const fiveReading = screenReading(five, slots.five.held, at, FIVE_HOUR_MS)
    const sevenReading = screenReading(seven, slots.seven.held, at, SEVEN_DAY_MS)
    offerUsage(fiveReading, sevenReading, at, false, noFive && five == null)
  }

  function forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, at: number): void {
    const r: Reading = { pct: 100, resetsAt }
    if (window === 'five_hour') offerUsage(r, null, at, true)
    else offerUsage(null, r, at, true)
  }

  function offerModelUsage(list: ModelWindow[], now: number = Date.now()): void {
    models = list.map(copyModel)
    modelsObservedAt = now
    modelsStale = false
    sendUsage()
  }

  function markModelUsageStale(): void {
    if (modelsStale) return
    modelsStale = true
    sendUsage()
  }

  function setProbeHealth(ok: boolean, since: number | null): void {
    if (probe.ok === ok && probe.since === since) return
    probe = { ok, since }
    if (!ok) modelsStale = true
    sendUsage()
  }

  return {
    getUsage,
    offerUsage,
    offerScreenUsage,
    forceUsage,
    offerModelUsage,
    markModelUsageStale,
    setProbeHealth,
    sendUsage,
    tickUsage,
  }
}
