import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openUsage, type UsageMeter } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, H, DAY, type FakeHost } from './host.ts'

const T = 1_800_000_000_000
const R5 = T + 3 * H
const R7 = T + 3 * DAY

/** A meter at clock T holding five {50, R5} and seven {50, R7}, both true as of T, not forced; host logs cleared. */
function setup(): { h: FakeHost; m: UsageMeter } {
  const h = fakeHost()
  const m = openUsage(h)
  withClock(T, () => m.offerUsage({ percentUsed: 50, refillTime: R5 }, { percentUsed: 50, refillTime: R7 }, T))
  clear(h)
  return { h, m }
}
function clear(h: FakeHost) {
  h.records.length = 0
  h.messages.length = 0
  h.limitedCalls.length = 0
  h.rateCalls.length = 0
  h.calls.length = 0
}
function at<X>(fn: () => X): X {
  return withClock(T, fn)
}
function five(m: UsageMeter) {
  return at(() => m.getUsage().shortWindow)
}
function seven(m: UsageMeter) {
  return at(() => m.getUsage().weeklyWindow)
}

// ---- row 1 ----

test('row 1: nothing offered for a window keeps it', () => {
  const { h, m } = setup()
  at(() => m.offerUsage(null, { percentUsed: 60, refillTime: R7 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(h.records.map((r) => r.window), ['seven'])
})

test('row 1: an offered pct that is NaN keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: NaN, refillTime: R5 }, { percentUsed: NaN, refillTime: R7 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
  assert.equal(h.messages.length, 0)
})

test('row 1: an offered pct that is Infinity keeps, even on an empty meter', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: Infinity, refillTime: R5 }, { percentUsed: -Infinity, refillTime: R7 }, T))
  assert.equal(five(m), null)
  assert.equal(seven(m), null)
  assert.equal(h.records.length, 0)
  assert.equal(h.messages.length, 0)
})

test('row 1: an offered pct that is not a number at all keeps', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: '50' as unknown as number, refillTime: R5 }, null, T))
  assert.equal(five(m), null)
  assert.equal(h.records.length, 0)
})

// ---- row 2 ----

function noFiveAtT(): { h: FakeHost; m: UsageMeter } {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage(null, { percentUsed: 10, refillTime: R7 }, T, false, true))
  clear(h)
  return { h, m }
}

test('row 2: a 5-hour reading observed at the same time as "no 5-hour window" keeps', () => {
  const { h, m } = noFiveAtT()
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, null, T))
  assert.equal(five(m), null)
  assert.equal(h.records.length, 0)
})

test('row 2: a 5-hour reading observed before "no 5-hour window" keeps', () => {
  const { h, m } = noFiveAtT()
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, null, T - 1))
  assert.equal(five(m), null)
  assert.equal(h.records.length, 0)
})

test('row 2: a 5-hour reading observed 1 ms after "no 5-hour window" takes', () => {
  const { h, m } = noFiveAtT()
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, null, T + 1))
  assert.deepEqual(five(m), { percentUsed: 20, refillTime: R5 })
  assert.equal(h.records.length, 1)
})

test('row 2: a forced 5-hour reading is not held back by "no 5-hour window"', () => {
  const { m } = noFiveAtT()
  at(() => m.offerUsage({ percentUsed: 100, refillTime: R5 }, null, T - 5000, true))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
})

test('row 2: applies to the 5-hour window only, not the week', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage(null, null, T, false, true))
  at(() => m.offerUsage(null, { percentUsed: 10, refillTime: R7 }, T - 10))
  assert.deepEqual(seven(m), { percentUsed: 10, refillTime: R7 })
})

// ---- row 3 ----

test('row 3: nothing held for the window takes, whatever the time', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 5, refillTime: R5 }, { percentUsed: 7, refillTime: R7 }, 1))
  assert.deepEqual(five(m), { percentUsed: 5, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 7, refillTime: R7 })
  assert.equal(h.records.length, 2)
})

// ---- row 4 ----

test('row 4: an offered reset 120,001 ms later is a different window and takes, even older and lower', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 + 120_001 }, { percentUsed: 10, refillTime: R7 + 120_001 }, T - 60_000))
  assert.deepEqual(five(m), { percentUsed: 10, refillTime: R5 + 120_001 })
  assert.deepEqual(seven(m), { percentUsed: 10, refillTime: R7 + 120_001 })
})

test('row 4: an offered reset exactly 120,000 ms later is the same window (older lower reading keeps)', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 + 120_000 }, { percentUsed: 10, refillTime: R7 + 120_000 }, T - 60_000))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

test('row 4: an offered reset 120,001 ms earlier is a different, older window and keeps, even newer and forced', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 99, refillTime: R5 - 120_001 }, { percentUsed: 99, refillTime: R7 - 120_001 }, T + 60_000))
  at(() => m.offerUsage({ percentUsed: 100, refillTime: R5 - 120_001 }, null, T + 60_000, true))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

test('row 4: an offered reset exactly 120,000 ms earlier is the same window (newer reading takes by row 7)', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 30, refillTime: R5 - 120_000 }, { percentUsed: 30, refillTime: R7 - 120_000 }, T + 60_000))
  assert.deepEqual(five(m), { percentUsed: 30, refillTime: R5 - 120_000 })
  assert.deepEqual(seven(m), { percentUsed: 30, refillTime: R7 - 120_000 })
})

// ---- row 5 ----

test('row 5: forced with a pct equal to the held one takes, even when older', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 50, refillTime: R5 }, { percentUsed: 50, refillTime: R7 }, T - 60_000, true))
  assert.equal(h.records.length, 2)
  assert.ok(h.records.every((r) => r.forced))
})

test('row 5: forced with a higher pct takes, even when older', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 100, refillTime: R5 }, { percentUsed: 100, refillTime: R7 }, T - 60_000, true))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 100, refillTime: R7 })
})

test('row 5: forced with a lower pct observed 1 ms later takes', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, { percentUsed: 40, refillTime: R7 }, T + 1, true))
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 40, refillTime: R7 })
})

test('row 5: forced with a lower pct observed at the same time keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, { percentUsed: 40, refillTime: R7 }, T, true))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

test('row 5: a forced reading is decided before row 6 (the account being stopped does not hold it back)', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  h.limited.five_hour = true
  clear(h)
  at(() => m.offerUsage({ percentUsed: 100, refillTime: R5 }, null, T + 10, true))
  assert.equal(h.records.length, 1)
  assert.deepEqual(h.limitedCalls, [])
})

// ---- row 6 ----

test('row 6: a forced window keeps while the host says the account is stopped at the 5-hour limit', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  h.limited.five_hour = true
  clear(h)
  at(() => m.offerUsage({ percentUsed: 30, refillTime: R5 }, null, T + 60_000))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
  assert.deepEqual(h.limitedCalls, ['five_hour'])
  assert.equal(h.records.length, 0)
  assert.equal(h.messages.length, 0)
})

test('row 6: a forced week keeps while the host says the account is stopped at the 7-day limit', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('seven_day', R7, T))
  h.limited.seven_day = true
  clear(h)
  at(() => m.offerUsage(null, { percentUsed: 30, refillTime: R7 }, T + 60_000))
  assert.deepEqual(seven(m), { percentUsed: 100, refillTime: R7 })
  assert.deepEqual(h.limitedCalls, ['seven_day'])
})

test('row 6: a forced window asks about its own limit only (stopped at the other one does not hold it)', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  h.limited.seven_day = true
  at(() => m.offerUsage({ percentUsed: 30, refillTime: R5 }, null, T + 60_000))
  assert.deepEqual(five(m), { percentUsed: 30, refillTime: R5 })
})

test('row 6: a window that was not forced does not ask the host whether it is stopped', () => {
  const { h, m } = setup()
  h.limited.five_hour = true
  h.limited.seven_day = true
  at(() => m.offerUsage({ percentUsed: 30, refillTime: R5 }, { percentUsed: 30, refillTime: R7 }, T + 60_000))
  assert.deepEqual(h.limitedCalls, [])
  assert.deepEqual(five(m), { percentUsed: 30, refillTime: R5 })
})

test('a forced reading stands against later lower status lines while limitedAt is true, and a newer reading takes over once false', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  h.limited.five_hour = true
  for (let i = 1; i <= 5; i++) at(() => m.offerUsage({ percentUsed: 20 + i, refillTime: R5 }, null, T + i * 60_000))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
  h.limited.five_hour = false
  at(() => m.offerUsage({ percentUsed: 3, refillTime: R5 }, null, T + 10 * 60_000))
  assert.deepEqual(five(m), { percentUsed: 3, refillTime: R5 })
})

// ---- row 7 ----

test('row 7: a reading observed 1001 ms later takes, even when lower', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, { percentUsed: 20, refillTime: R7 }, T + 1001))
  assert.deepEqual(five(m), { percentUsed: 20, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 20, refillTime: R7 })
})

test('row 7: a lower reading observed exactly 1000 ms later keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, { percentUsed: 20, refillTime: R7 }, T + 1000))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

test('row 7: after a forced limit is lifted (limitedAt false), a newer lower reading takes', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('seven_day', R7, T))
  h.limited.seven_day = false
  at(() => m.offerUsage(null, { percentUsed: 1, refillTime: R7 }, T + 1001))
  assert.deepEqual(seven(m), { percentUsed: 1, refillTime: R7 })
})

// ---- row 8 ----

test('row 8: a higher reading observed exactly 1000 ms earlier takes', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, { percentUsed: 60, refillTime: R7 }, T - 1000))
  assert.deepEqual(five(m), { percentUsed: 60, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 60, refillTime: R7 })
})

test('row 8: a higher reading observed 1001 ms earlier keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, { percentUsed: 60, refillTime: R7 }, T - 1001))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

test('row 8: a higher reading observed exactly 1000 ms later takes', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, null, T + 1000))
  assert.deepEqual(five(m), { percentUsed: 60, refillTime: R5 })
})

test('row 8: an equal reading within a second keeps (only a higher one takes)', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 50, refillTime: R5 }, { percentUsed: 50, refillTime: R7 }, T + 500))
  assert.equal(h.records.length, 0)
})

test('row 8: a higher reading within a second keeps when the held one was forced', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, null, T, true))
  clear(h)
  at(() => m.offerUsage({ percentUsed: 70, refillTime: R5 }, null, T + 500))
  assert.deepEqual(five(m), { percentUsed: 60, refillTime: R5 })
  assert.equal(h.records.length, 0)
})

// ---- row 9 ----

test('row 9: a lower reading within a second keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, { percentUsed: 40, refillTime: R7 }, T + 500))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.equal(h.records.length, 0)
})

test('row 9: an older lower reading keeps', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, { percentUsed: 40, refillTime: R7 }, T - 60_000))
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.records.length, 0)
})

// ---- taking ----

test('taking calls recordReading with the pace when given, and holds pct without the pace', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5, pace: 40.5 }, { percentUsed: 12, refillTime: R7, pace: 12.75 }, T))
  assert.deepEqual(h.records, [
    { window: 'five', pct: 40.5, resetsAt: R5, observedAt: T, forced: false },
    { window: 'seven', pct: 12.75, resetsAt: R7, observedAt: T, forced: false },
  ])
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 12, refillTime: R7 })
  assert.equal('pace' in h.messages[0].allowance.shortWindow, false)
})

test('taking calls recordReading with pct when no pace, and with the forced flag', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 100, refillTime: R5 }, { percentUsed: 80, refillTime: R7 }, T, true))
  assert.deepEqual(h.records, [
    { window: 'five', pct: 100, resetsAt: R5, observedAt: T, forced: true },
    { window: 'seven', pct: 80, resetsAt: R7, observedAt: T, forced: true },
  ])
})

test('keeping calls nothing on the host', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, { percentUsed: 40, refillTime: R7 }, T - 60_000))
  assert.deepEqual(h.calls, [])
})

test('taking the same numbers still records the reading and moves the time, but sends nothing', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 50, refillTime: R5 }, null, T + 5000))
  assert.equal(h.records.length, 1)
  assert.equal(h.messages.length, 0)
  // the 5-hour time is now T+5000: a lower reading at T+5500 is within a second and keeps
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 }, null, T + 5500))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
})

test('taking an older reading leaves the window time at the later of the two', () => {
  const { h, m } = setup()
  // forced, equal pct, older: takes (row 5), time stays T, forced flag true
  at(() => m.offerUsage({ percentUsed: 50, refillTime: R5 }, null, T - 60_000, true))
  assert.equal(h.records.length, 1)
  // if the time had become T-60000, this would take by row 7
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 }, null, T + 500))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
})

test('taking sets the forced flag to the reading\'s: a later non-forced take clears it', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  at(() => m.offerUsage({ percentUsed: 20, refillTime: R5 }, null, T + 2000)) // takes by row 7 (limited false)
  h.limited.five_hour = true
  clear(h)
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 }, null, T + 4000)) // not forced now: no limitedAt asked
  assert.deepEqual(h.limitedCalls, [])
  assert.deepEqual(five(m), { percentUsed: 10, refillTime: R5 })
})

// ---- the message ----

test('no message when nothing changed', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 50, refillTime: R5 }, { percentUsed: 50, refillTime: R7 }, T + 5000))
  at(() => m.offerUsage(null, null, T + 6000))
  assert.equal(h.messages.length, 0)
})

test('one usage message with source official and observedAt when a window changed', () => {
  const h = fakeHost({ rateValue: { r: 1 } })
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 5, refillTime: R5 }, { percentUsed: 6, refillTime: R7 }, T - 10))
  assert.equal(h.messages.length, 1)
  assert.deepEqual(h.messages[0], {
    topic: 'allowance.changed',
    allowance: {
      shortWindow: { percentUsed: 5, refillTime: R5 },
      weeklyWindow: { percentUsed: 6, refillTime: R7 },
      pace: { r: 1 },
      perLlm: [],
      perModelSeenTime: null,
      perModelOld: false,
      sampler: { success: true, beganTime: null },
      comesFrom: 'from_anthropic',
      seenTime: T - 10,
    },
  })
})

test('observedAt becomes the later of the held one and the reading\'s (an older reading that changes a window does not move it back)', () => {
  const { h, m } = setup()
  at(() => m.offerUsage({ percentUsed: 10, refillTime: R5 + 5 * H }, null, T - 60_000)) // row 4 takes
  assert.equal(h.messages.length, 1)
  assert.equal(h.messages[0].allowance.seenTime, T)
  at(() => m.offerUsage({ percentUsed: 11, refillTime: R5 + 5 * H }, null, T + 60_000))
  assert.equal(h.messages[1].allowance.seenTime, T + 60_000)
})

// ---- no 5-hour window ----

test('no 5-hour window: a newer reading listing no 5-hour window sets it to null and sends', () => {
  const { h, m } = setup()
  at(() => m.offerUsage(null, { percentUsed: 50, refillTime: R7 }, T + 5000, false, true))
  assert.equal(five(m), null)
  assert.equal(h.messages.length, 1)
  assert.equal(h.messages[0].allowance.shortWindow, null)
  assert.equal(h.messages[0].allowance.seenTime, T + 5000)
})

test('no 5-hour window: not when the reading is not later than the 5-hour window\'s time', () => {
  const { h, m } = setup()
  at(() => m.offerUsage(null, null, T, false, true))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
  assert.equal(h.messages.length, 0)
})

test('no 5-hour window: not when a 5-hour reading was offered', () => {
  const { m } = setup()
  at(() => m.offerUsage({ percentUsed: 40, refillTime: R5 }, null, T + 500, false, true))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
})

test('no 5-hour window: not without noFive', () => {
  const { m } = setup()
  at(() => m.offerUsage(null, { percentUsed: 50, refillTime: R7 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
})

test('no 5-hour window: an older 5-hour reading after that does not bring it back; a newer one does', () => {
  const { m } = setup()
  at(() => m.offerUsage(null, null, T + 5000, false, true))
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, null, T + 4000))
  assert.equal(five(m), null)
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, null, T + 5000))
  assert.equal(five(m), null)
  at(() => m.offerUsage({ percentUsed: 60, refillTime: R5 }, null, T + 5001))
  assert.deepEqual(five(m), { percentUsed: 60, refillTime: R5 })
})

test('no 5-hour window: a forced 5-hour reading brings it back even when older', () => {
  const { m } = setup()
  at(() => m.offerUsage(null, null, T + 5000, false, true))
  at(() => m.forceUsage('five_hour', R5, T + 4000))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
})

test('no 5-hour window: it does not go while the account is stopped at a forced 5-hour limit', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  h.limited.five_hour = true
  clear(h)
  at(() => m.offerUsage(null, null, T + 5000, false, true))
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
  assert.equal(h.messages.length, 0)
  // once the account is no longer stopped, the next such reading does remove it
  h.limited.five_hour = false
  at(() => m.offerUsage(null, null, T + 6000, false, true))
  assert.equal(five(m), null)
})

test('no 5-hour window: it goes for a forced window once the account is no longer stopped, and clears the forced flag', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T))
  at(() => m.offerUsage(null, null, T + 5000, false, true))
  assert.equal(five(m), null)
  h.limited.five_hour = true
  clear(h)
  // forced flag is now false: the next "no 5-hour window" does not ask whether stopped
  at(() => m.offerUsage(null, null, T + 9000, false, true))
  assert.deepEqual(h.limitedCalls, [])
  // and it moved the "no 5-hour window" time on to T+9000
  at(() => m.offerUsage({ percentUsed: 1, refillTime: R5 }, null, T + 8000))
  assert.equal(five(m), null)
})

test('no 5-hour window: when nothing was held it sends nothing but still holds back older 5-hour readings', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage(null, null, T, false, true))
  assert.equal(h.messages.length, 0)
  at(() => m.offerUsage({ percentUsed: 1, refillTime: R5 }, null, T))
  assert.equal(five(m), null)
})

test('no 5-hour window: the week still decides by its own rows in the same reading', () => {
  const { m } = setup()
  at(() => m.offerUsage(null, { percentUsed: 70, refillTime: R7 }, T + 5000, false, true))
  assert.equal(five(m), null)
  assert.deepEqual(seven(m), { percentUsed: 70, refillTime: R7 })
})

// ---- forceUsage ----

test('forceUsage five_hour: offers pct 100 at that reset, forced, for the 5-hour window only', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('five_hour', R5, T + 10))
  assert.deepEqual(h.records, [{ window: 'five', pct: 100, resetsAt: R5, observedAt: T + 10, forced: true }])
  assert.deepEqual(five(m), { percentUsed: 100, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 50, refillTime: R7 })
  assert.equal(h.messages.length, 1)
})

test('forceUsage seven_day: offers pct 100 at that reset, forced, for the week only', () => {
  const { h, m } = setup()
  at(() => m.forceUsage('seven_day', R7, T + 10))
  assert.deepEqual(h.records, [{ window: 'seven', pct: 100, resetsAt: R7, observedAt: T + 10, forced: true }])
  assert.deepEqual(seven(m), { percentUsed: 100, refillTime: R7 })
  assert.deepEqual(five(m), { percentUsed: 50, refillTime: R5 })
})

test('forceUsage on an empty meter fills that window', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.forceUsage('seven_day', R7, T))
  assert.deepEqual(seven(m), { percentUsed: 100, refillTime: R7 })
  assert.equal(five(m), null)
  assert.equal(at(() => m.getUsage().comesFrom), 'from_anthropic')
})

test('offerUsage while signed out still merges, and the message says stale', () => {
  const h = fakeHost({ isStale: true })
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 5, refillTime: R5 }, null, T))
  assert.equal(h.messages.length, 1)
  assert.equal(h.messages[0].allowance.comesFrom, 'outdated')
  h.isStale = false
  assert.equal(at(() => m.getUsage().comesFrom), 'from_anthropic')
})

test('pct beyond 100 and fractions are held as given (no clamping)', () => {
  const h = fakeHost()
  const m = openUsage(h)
  at(() => m.offerUsage({ percentUsed: 101.25, refillTime: R5 }, null, T))
  assert.deepEqual(five(m), { percentUsed: 101.25, refillTime: R5 })
})
