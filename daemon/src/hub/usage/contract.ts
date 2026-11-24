// Wire shapes and the host/meter contract. Types only.

// Wire names (change 1): a window's percent is `percentUsed`, its reset `refillTime`.
export type Window = { percentUsed: number; refillTime: number } // percentUsed 0..100, refillTime epoch ms
/** A reading offered to the meter. pace: the value the spend pace is told, when not percentUsed. */
export type Reading = Window & { pace?: number }
/** A model's own week, from the /usage screen. refillTime null when the screen gave none. */
export type ModelWindow = { caption: string; percentUsed: number; refillTime: number | null }
export type ProbeHealth = { success: boolean; beganTime: number | null }
/** The spend pace: owned by the host, passed through untouched. */
export type Rate = Record<string, unknown>
export type Usage = {
  shortWindow: Window | null
  weeklyWindow: Window | null
  pace?: Rate | null
  perLlm?: ModelWindow[]
  perModelSeenTime?: number | null
  perModelOld?: boolean
  sampler?: ProbeHealth
  comesFrom: 'from_anthropic' | 'nothing' | 'outdated'
  seenTime: number | null
}
/** A window as the /usage screen shows it: a whole percent, the reset to the minute or missing. */
export type PlanWindow = { pct: number; resetsAt: number | null }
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
  rate(working: boolean, fiveHour: Window | null, sevenDay: Window | null, now: number): Rate | null
  /** Send a message to every connected phone. */
  broadcast(msg: object): void
}

export type UsageMeter = {
  getUsage(): Usage
  offerUsage(five: Reading | null, seven: Reading | null, observedAt: number, forced?: boolean, noFive?: boolean): void
  offerScreenUsage(five: PlanWindow | null, seven: PlanWindow | null, observedAt: number, noFive?: boolean): void
  forceUsage(window: 'five_hour' | 'seven_day', resetsAt: number, observedAt: number): void
  offerModelUsage(models: ModelWindow[], now?: number): void
  markModelUsageStale(): void
  setProbeHealth(ok: boolean, since: number | null): void
  sendUsage(): void
  tickUsage(): void
}
