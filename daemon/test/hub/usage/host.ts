// A stand-in host that records every call the meter makes.

import type { Rate, UsageHost, Window, WindowKey } from '../../../src/hub/usage/usage.ts'

export type RecordCall = {
  window: WindowKey
  pct: number
  resetsAt: number
  observedAt: number
  forced: boolean
}
export type RateCall = { working: boolean; fiveHour: Window | null; sevenDay: Window | null; now: number }

export type FakeHost = UsageHost & {
  isStale: boolean
  limited: { five_hour: boolean; seven_day: boolean }
  isWorking: boolean
  /** What rate() returns; a function gets the call's arguments. */
  rateValue: Rate | null | ((c: RateCall) => Rate | null)
  records: RecordCall[]
  rateCalls: RateCall[]
  limitedCalls: string[]
  messages: any[]
  /** Every host method called, in order. */
  calls: string[]
}

export function fakeHost(init: Partial<Pick<FakeHost, 'isStale' | 'isWorking' | 'rateValue'>> = {}): FakeHost {
  const h: FakeHost = {
    isStale: init.isStale ?? false,
    limited: { five_hour: false, seven_day: false },
    isWorking: init.isWorking ?? false,
    rateValue: init.rateValue === undefined ? { perHour: 1 } : init.rateValue,
    records: [],
    rateCalls: [],
    limitedCalls: [],
    messages: [],
    calls: [],
    stale() {
      h.calls.push('stale')
      return h.isStale
    },
    limitedAt(window) {
      h.calls.push('limitedAt')
      h.limitedCalls.push(window)
      return h.limited[window]
    },
    working() {
      h.calls.push('working')
      return h.isWorking
    },
    recordReading(window, pct, resetsAt, observedAt, forced) {
      h.calls.push('recordReading')
      h.records.push({ window, pct, resetsAt, observedAt, forced })
    },
    rate(working, fiveHour, sevenDay, now) {
      h.calls.push('rate')
      const c = { working, fiveHour, sevenDay, now }
      h.rateCalls.push(c)
      return typeof h.rateValue === 'function' ? h.rateValue(c) : h.rateValue
    },
    broadcast(msg) {
      h.calls.push('broadcast')
      h.messages.push(JSON.parse(JSON.stringify(msg)))
    },
  }
  return h
}

/** Run fn with Date.now replaced to return the given time (which may be changed via the setter). */
export function withClock<T>(start: number, fn: (clock: { now: number }) => T): T {
  const real = Date.now
  const clock = { now: start }
  Date.now = () => clock.now
  try {
    return fn(clock)
  } finally {
    Date.now = real
  }
}

export const H = 60 * 60 * 1000
export const DAY = 24 * H
