// Wire shapes and the host/meter contract. Types only.

// Wire names (change 1): a window's percent is `percentUsed`, its reset `refillTime`.
export type Bucket = { percentUsed: number; refillTime: number } // percentUsed 0..100, refillTime epoch ms
/** A reading offered to the meter. pace: the value the spend pace is told, when not percentUsed. */
export type Gauge = Bucket & { pace?: number }
/** A model's own week, from the /usage screen. refillTime null when the screen gave none. */
export type LlmBucket = { caption: string; percentUsed: number; refillTime: number | null }
export type ProbeVitals = { success: boolean; beganTime: number | null }
/** The spend pace: owned by the host, passed through untouched. */
export type Pace = Record<string, unknown>
export type Allowance = {
  shortWindow: Bucket | null
  weeklyWindow: Bucket | null
  pace?: Pace | null
  perLlm?: LlmBucket[]
  perModelSeenTime?: number | null
  perModelOld?: boolean
  sampler?: ProbeVitals
  comesFrom: 'from_anthropic' | 'nothing' | 'outdated'
  seenTime: number | null
}
/** A window as the /usage screen shows it: a whole percent, the reset to the minute or missing. */
export type PlanBucket = { pct: number; resetsAt: number | null }
export type WindowKey = 'five' | 'seven'

export type UsageHost = {
  /** The account is signed out, has no plan, or is on hold: status lines stop reporting limits then. */
  stale(): boolean
  /** The account is stopped right now at this window's limit. */
  limitedAt(window: 'five_hour' | 'seven_day'): boolean
  /** A session on the subscription, or agents one started, is at work now. */
  working(): boolean
  /** Tell the spend-pace keeper about a reading the meter took (see "Taking a reading"). */
  recordReading(window: WindowKey, pct: number, resetsAt: number, observedAt: number, forced: boolean): void
  /** The spend pace for these windows now; null when there is none. */
  rate(working: boolean, fiveHour: Bucket | null, sevenDay: Bucket | null, now: number): Pace | null
  /** Send a message to every connected phone. */
  broadcast(msg: object): void
}

export type UsageMeter = {
  getUsage(): Allowance
  offerUsage(five: Gauge | null, seven: Gauge | null, observedAt: number, forced?: boolean, noFive?: boolean): void
  offerScreenUsage(five: PlanBucket | null, seven: PlanBucket | null, observedAt: number, noFive?: boolean): void
  forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void
  offerModelUsage(models: LlmBucket[], now?: number): void
  markModelUsageStale(): void
  setProbeHealth(ok: boolean, since: number | null): void
  sendUsage(): void
  tickUsage(): void
}
