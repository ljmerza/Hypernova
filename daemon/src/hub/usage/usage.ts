// The usage meter: merges readings of the 5-hour and 7-day windows into the one
// usage picture every phone is sent. Starts no process, reads no file.

import type {
  LlmBucket,
  PlanBucket,
  ProbeVitals,
  Gauge,
  Allowance,
  UsageHost,
  UsageMeter,
  Bucket,
  WindowKey,
} from './contract.ts'

export type {
  LlmBucket as ModelWindow,
  PlanBucket as PlanWindow,
  ProbeVitals as ProbeHealth,
  Pace as Rate,
  Gauge as Reading,
  Allowance as Usage,
  UsageHost,
  UsageMeter,
  Bucket as Window,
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
  held: Bucket | null
  /** When the held numbers were true (newest observedAt taken); 0 at first. */
  at: number
  /** Whether they came from a limit being hit. */
  forced: boolean
}

const HOST_NAME: Record<WindowKey, 'five_hour' | 'seven_day'> = { five: 'five_hour', seven: 'seven_day' }

/** A window past its reset becomes a new, empty one; one not past it is as held. */
export function rollWindow(w: Bucket, length: number, now: number): Bucket {
  if (!(now > w.refillTime)) return { percentUsed: w.percentUsed, refillTime: w.refillTime }
  const k = Math.max(1, Math.ceil((now - w.refillTime) / length))
  let refillTime = w.refillTime + k * length
  // Guard against floating point putting the reset a hair before now.
  while (refillTime < now) refillTime += length
  return { percentUsed: 0, refillTime }
}

function sameNumber(a: number, b: number): boolean {
  return a === b || (Number.isNaN(a) && Number.isNaN(b))
}

function sameWindow(a: Bucket | null, b: Bucket | null): boolean {
  if (a === null || b === null) return a === b
  return sameNumber(a.percentUsed, b.percentUsed) && sameNumber(a.refillTime, b.refillTime)
}

function copyWindow(w: Bucket | null): Bucket | null {
  return w === null ? null : { percentUsed: w.percentUsed, refillTime: w.refillTime }
}

function copyModel(m: LlmBucket): LlmBucket {
  return { caption: m.caption, percentUsed: m.percentUsed, refillTime: m.refillTime }
}

/** Turn a /usage screen window into a reading against the held window (or nothing). */
export function screenReading(
  w: PlanBucket | null | undefined,
  cur: Bucket | null,
  observedAt: number,
  length: number,
): Gauge | null {
  if (w == null || !Number.isFinite(w.pct)) return null
  let reset: number
  const r = w.resetsAt
  if (typeof r === 'number' && r > 0 && r <= observedAt + length + SCREEN_SLACK_MS) {
    reset = cur !== null && Math.abs(cur.refillTime - r) <= SAME_WINDOW_MS ? cur.refillTime : r
  } else if (cur !== null && cur.refillTime > observedAt) {
    reset = cur.refillTime
  } else {
    return null
  }
  const pace = w.pct < 100 ? w.pct + 0.5 : w.pct
  if (cur !== null && reset === cur.refillTime && w.pct < cur.percentUsed && cur.percentUsed - w.pct < 1) {
    return { percentUsed: cur.percentUsed, refillTime: reset, pace: Math.max(cur.percentUsed, pace) }
  }
  return { percentUsed: w.pct, refillTime: reset, pace }
}

export function openUsage(host: UsageHost): UsageMeter {
  const slots: Record<WindowKey, Slot> = {
    five: { held: null, at: 0, forced: false },
    seven: { held: null, at: 0, forced: false },
  }
  /** Newest time a reading said there is no 5-hour window. */
  let noFiveAt = 0
  let models: LlmBucket[] = []
  let modelsObservedAt: number | null = null
  let modelsStale = false
  let probe: ProbeVitals = { success: true, beganTime: null }
  let source: Allowance['comesFrom'] = 'nothing'
  let observedAt: number | null = null
  /** JSON of the last usage sent; null before the first send. */
  let lastSent: string | null = null

  function getUsage(): Allowance {
    if (host.stale()) {
      return {
        shortWindow: copyWindow(slots.five.held),
        weeklyWindow: copyWindow(slots.seven.held),
        perLlm: models.map(copyModel),
        perModelSeenTime: modelsObservedAt,
        perModelOld: modelsStale,
        sampler: { success: probe.success, beganTime: probe.beganTime },
        comesFrom: 'outdated',
        seenTime: observedAt,
      }
    }
    const now = Date.now()
    const fiveHour = slots.five.held === null ? null : rollWindow(slots.five.held, FIVE_HOUR_MS, now)
    const sevenDay = slots.seven.held === null ? null : rollWindow(slots.seven.held, SEVEN_DAY_MS, now)
    const rolledModels = models.map((m) => {
      if (m.refillTime === null) return copyModel(m)
      const w = rollWindow({ percentUsed: m.percentUsed, refillTime: m.refillTime }, SEVEN_DAY_MS, now)
      return { caption: m.caption, percentUsed: w.percentUsed, refillTime: w.refillTime }
    })
    const rate = host.rate(host.working(), fiveHour, sevenDay, now)
    return {
      shortWindow: fiveHour,
      weeklyWindow: sevenDay,
      pace: rate,
      perLlm: rolledModels,
      perModelSeenTime: modelsObservedAt,
      perModelOld: modelsStale,
      sampler: { success: probe.success, beganTime: probe.beganTime },
      comesFrom: source,
      seenTime: observedAt,
    }
  }

  function send(usage: Allowance): void {
    lastSent = JSON.stringify(usage)
    host.broadcast({ topic: 'allowance.changed', allowance: usage })
  }

  function sendUsage(): void {
    send(getUsage())
  }

  function tickUsage(): void {
    const usage = getUsage()
    if (JSON.stringify(usage) !== lastSent) send(usage)
  }

  /** The offerUsage table: does this window take the offered reading? */
  function takes(key: WindowKey, r: Gauge | null, at: number, forced: boolean): boolean {
    const slot = slots[key]
    // 1
    if (r == null || !Number.isFinite(r.percentUsed)) return false
    // 2
    if (key === 'five' && !forced && !(at > noFiveAt)) return false
    const cur = slot.held
    // 3
    if (cur === null) return true
    // 4
    if (Math.abs(r.refillTime - cur.refillTime) > SAME_WINDOW_MS) return r.refillTime > cur.refillTime
    // 5
    if (forced) return r.percentUsed >= cur.percentUsed || at > slot.at
    // 6
    if (slot.forced && host.limitedAt(HOST_NAME[key])) return false
    // 7
    if (at > slot.at + SAME_TIME_MS) return true
    // 8
    if (at >= slot.at - SAME_TIME_MS && !slot.forced && r.percentUsed > cur.percentUsed) return true
    // 9
    return false
  }

  function take(key: WindowKey, r: Gauge, at: number, forced: boolean): void {
    const slot = slots[key]
    slot.at = Math.max(slot.at, at)
    slot.forced = forced
    host.recordReading(key, r.pace ?? r.percentUsed, r.refillTime, at, forced)
    slot.held = { percentUsed: r.percentUsed, refillTime: r.refillTime }
  }

  function offerUsage(
    five: Gauge | null,
    seven: Gauge | null,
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
    source = 'from_anthropic'
    observedAt = Math.max(observedAt ?? 0, at)
    sendUsage()
  }

  function offerScreenUsage(
    five: PlanBucket | null,
    seven: PlanBucket | null,
    at: number,
    noFive: boolean = false,
  ): void {
    const fiveReading = screenReading(five, slots.five.held, at, FIVE_HOUR_MS)
    const sevenReading = screenReading(seven, slots.seven.held, at, SEVEN_DAY_MS)
    offerUsage(fiveReading, sevenReading, at, false, noFive && five == null)
  }

  function forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, at: number): void {
    const r: Gauge = { percentUsed: 100, refillTime: resetsAt }
    if (window === 'five_hour') offerUsage(r, null, at, true)
    else offerUsage(null, r, at, true)
  }

  function offerModelUsage(list: LlmBucket[], now: number = Date.now()): void {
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
    if (probe.success === ok && probe.beganTime === since) return
    probe = { success: ok, beganTime: since }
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
