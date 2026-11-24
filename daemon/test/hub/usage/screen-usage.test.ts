import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openUsage, type UsageMeter } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, H, DAY, type FakeHost } from './host.ts'

const T = 1_800_000_000_000
const R5 = T + 3 * H + 17_123 // a status line gives the reset to the millisecond
const R7 = T + 3 * DAY + 17_123
const MIN = 60_000

function at<X>(fn: () => X): X {
  return withClock(T, fn)
}
function held(p5: number | null, p7: number | null, r5 = R5, r7 = R7): { h: FakeHost; m: UsageMeter } {
  const h = fakeHost()
  const m = openUsage(h)
  at(() =>
    m.offerUsage(p5 === null ? null : { percentUsed: p5, refillTime: r5 }, p7 === null ? null : { percentUsed: p7, refillTime: r7 }, T),
  )
  h.records.length = 0
  h.messages.length = 0
  return { h, m }
}
const five = (m: UsageMeter) => at(() => m.getUsage().shortWindow)
const seven = (m: UsageMeter) => at(() => m.getUsage().weeklyWindow)

test('screen: a reset within two minutes of the held one keeps the held one\'s', () => {
  const { h, m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: 45, resetsAt: R5 + MIN }, { pct: 45, resetsAt: R7 - MIN }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 45, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 45, refillTime: R7 })
  assert.deepEqual(h.records.map((r) => r.resetsAt), [R5, R7])
})

test('screen: a reset exactly 120,000 ms from the held one keeps the held one\'s', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: 45, resetsAt: R5 - 120_000 }, { pct: 45, resetsAt: R7 + 120_000 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 45, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 45, refillTime: R7 })
})

test('screen: a reset 120,001 ms later than the held one is its own (a new window)', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: 5, resetsAt: R5 + 120_001 }, { pct: 5, resetsAt: R7 + 120_001 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 5, refillTime: R5 + 120_001 })
  assert.deepEqual(seven(m), { percentUsed: 5, refillTime: R7 + 120_001 })
})

test('screen: with nothing held, the screen\'s reset is used as given', () => {
  const { h, m } = held(null, null)
  at(() => m.offerScreenUsage({ pct: 12, resetsAt: T + 2 * H }, { pct: 34, resetsAt: T + 2 * DAY }, T))
  assert.deepEqual(five(m), { percentUsed: 12, refillTime: T + 2 * H })
  assert.deepEqual(seven(m), { percentUsed: 34, refillTime: T + 2 * DAY })
  assert.deepEqual(h.records.map((r) => r.pct), [12.5, 34.5])
})

test('screen: a reset exactly L + 5 min after observedAt is accepted', () => {
  const { m } = held(null, null)
  const obs = T
  at(() => m.offerScreenUsage({ pct: 1, resetsAt: obs + 5 * H + 5 * MIN }, { pct: 1, resetsAt: obs + 7 * DAY + 5 * MIN }, obs))
  assert.deepEqual(five(m), { percentUsed: 1, refillTime: obs + 5 * H + 5 * MIN })
  assert.deepEqual(seven(m), { percentUsed: 1, refillTime: obs + 7 * DAY + 5 * MIN })
})

test('screen: a reset beyond L + 5 min takes the held window\'s while it has not ended', () => {
  const { m } = held(40, 40)
  const obs = T + 5000
  at(() => m.offerScreenUsage({ pct: 47, resetsAt: obs + 5 * H + 5 * MIN + 1 }, { pct: 47, resetsAt: obs + 7 * DAY + 5 * MIN + 1 }, obs))
  assert.deepEqual(five(m), { percentUsed: 47, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 47, refillTime: R7 })
})

test('screen: a reset beyond L + 5 min with nothing held offers nothing', () => {
  const { h, m } = held(null, null)
  at(() => m.offerScreenUsage({ pct: 47, resetsAt: T + 5 * H + 5 * MIN + 1 }, { pct: 47, resetsAt: T + 7 * DAY + 5 * MIN + 1 }, T))
  assert.equal(five(m), null)
  assert.equal(seven(m), null)
  assert.equal(h.records.length, 0)
  assert.equal(h.messages.length, 0)
})

test('screen: no reset takes the held window\'s while it has not ended', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: 48, resetsAt: null }, { pct: 48, resetsAt: null }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 48, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 48, refillTime: R7 })
})

test('screen: a reset of 0 or below counts as none', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: 48, resetsAt: 0 }, { pct: 48, resetsAt: -5 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 48, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 48, refillTime: R7 })
})

test('screen: no reset offers nothing once the held window has ended (reset at observedAt)', () => {
  const { h, m } = held(40, 40, T + H, T + DAY)
  at(() => m.offerScreenUsage({ pct: 3, resetsAt: null }, null, T + H))
  at(() => m.offerScreenUsage(null, { pct: 3, resetsAt: null }, T + DAY + 1))
  assert.equal(h.records.length, 0)
  assert.equal(h.messages.length, 0)
})

test('screen: no reset and nothing held offers nothing', () => {
  const { h, m } = held(null, null)
  at(() => m.offerScreenUsage({ pct: 3, resetsAt: null }, { pct: 3, resetsAt: null }, T))
  assert.equal(h.records.length, 0)
  assert.equal(five(m), null)
})

test('screen: a pct that is not finite offers nothing', () => {
  const { h, m } = held(40, 40)
  at(() => m.offerScreenUsage({ pct: NaN, resetsAt: R5 }, { pct: Infinity, resetsAt: R7 }, T + 5000))
  assert.equal(h.records.length, 0)
})

test('screen: the pace is pct + 0.5 below 100', () => {
  const { h, m } = held(null, null)
  at(() => m.offerScreenUsage({ pct: 0, resetsAt: R5 }, { pct: 99, resetsAt: R7 }, T))
  assert.deepEqual(h.records.map((r) => r.pct), [0.5, 99.5])
  assert.deepEqual(five(m), { percentUsed: 0, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 99, refillTime: R7 })
})

test('screen: the pace is 100 at 100', () => {
  const { h } = (() => {
    const r = held(null, null)
    at(() => r.m.offerScreenUsage({ pct: 100, resetsAt: R5 }, { pct: 100, resetsAt: R7 }, T))
    return r
  })()
  assert.deepEqual(h.records.map((r) => r.pct), [100, 100])
})

test('screen: a reading less than a point below the held one in the same window is the held one, its pace the larger (held higher)', () => {
  const { h, m } = held(40.7, 40.7)
  at(() => m.offerScreenUsage({ pct: 40, resetsAt: R5 + MIN }, { pct: 40, resetsAt: null }, T + 5000))
  assert.deepEqual(h.records, [
    { window: 'five', pct: 40.7, resetsAt: R5, observedAt: T + 5000, forced: false },
    { window: 'seven', pct: 40.7, resetsAt: R7, observedAt: T + 5000, forced: false },
  ])
  assert.deepEqual(five(m), { percentUsed: 40.7, refillTime: R5 })
  assert.equal(h.messages.length, 0)
})

test('screen: a reading less than a point below the held one is the held one, its pace the larger (screen pace higher)', () => {
  const { h, m } = held(40.2, null)
  at(() => m.offerScreenUsage({ pct: 40, resetsAt: R5 }, null, T + 5000))
  assert.deepEqual(h.records.map((r) => r.pct), [40.5])
  assert.deepEqual(five(m), { percentUsed: 40.2, refillTime: R5 })
})

test('screen: a reading exactly a point below the held one is taken as given when newer', () => {
  const { h, m } = held(41, 41)
  at(() => m.offerScreenUsage({ pct: 40, resetsAt: R5 }, { pct: 40, resetsAt: R7 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 })
  assert.deepEqual(seven(m), { percentUsed: 40, refillTime: R7 })
  assert.deepEqual(h.records.map((r) => r.pct), [40.5, 40.5])
})

test('screen: a reading several points below the held one is taken as given when newer, kept when not', () => {
  const { m } = held(60, null)
  at(() => m.offerScreenUsage({ pct: 10, resetsAt: R5 }, null, T + 500))
  assert.deepEqual(five(m), { percentUsed: 60, refillTime: R5 })
  at(() => m.offerScreenUsage({ pct: 10, resetsAt: R5 }, null, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 10, refillTime: R5 })
})

test('screen: a reading less than a point below but in a different window is taken as given', () => {
  const { m } = held(40.7, null)
  at(() => m.offerScreenUsage({ pct: 40, resetsAt: R5 + 5 * MIN }, null, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 + 5 * MIN })
})

test('screen: a reading equal to the held whole percent is taken as given with pace + 0.5', () => {
  const { h, m } = held(40, null)
  at(() => m.offerScreenUsage({ pct: 40, resetsAt: R5 }, null, T + 5000))
  assert.deepEqual(h.records.map((r) => r.pct), [40.5])
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 })
})

test('screen: is offered as not forced, at observedAt', () => {
  const { h, m } = held(null, null)
  at(() => m.offerScreenUsage({ pct: 5, resetsAt: R5 }, null, T + 77))
  assert.deepEqual(h.records, [{ window: 'five', pct: 5.5, resetsAt: R5, observedAt: T + 77, forced: false }])
  assert.equal(h.messages[0].allowance.seenTime, T + 77)
})

test('screen: noFive is passed on when no 5-hour screen window was given', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage(null, { pct: 41, resetsAt: R7 }, T + 5000, true))
  assert.equal(five(m), null)
})

test('screen: noFive is not passed on when a 5-hour screen window was given, even if it offers nothing', () => {
  const { h, m } = held(40, 40, T + H)
  // the held 5-hour window ended at T+H; a screen window with no reset offers nothing
  at(() => m.offerScreenUsage({ pct: 7, resetsAt: null }, { pct: 41, resetsAt: R7 }, T + 2 * H, true))
  assert.equal(h.records.filter((r) => r.window === 'five').length, 0)
  assert.notEqual(withClock(T + 2 * H, () => m.getUsage().shortWindow), null)
})

test('screen: without noFive, no 5-hour screen window leaves it as it is', () => {
  const { m } = held(40, 40)
  at(() => m.offerScreenUsage(null, { pct: 41, resetsAt: R7 }, T + 5000))
  assert.deepEqual(five(m), { percentUsed: 40, refillTime: R5 })
})

test('screen: the held window used is the one held, not the rolled one', () => {
  // held 5-hour window ended at T+H; at T+2H, a screen window with no reset offers nothing,
  // rather than taking the rolled window's reset (T+6H)
  const { h, m } = held(40, null, T + H)
  withClock(T + 2 * H, () => m.offerScreenUsage({ pct: 7, resetsAt: null }, null, T + 2 * H))
  assert.equal(h.records.length, 0)
})
