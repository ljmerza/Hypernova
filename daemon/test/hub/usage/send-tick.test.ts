import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setTimeout as sleep } from 'node:timers/promises'
import { openUsage } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, H, DAY, type RateCall } from './host.ts'

const T = 1_800_000_000_000

test('sendUsage always sends {topic: "allowance.changed", allowance: getUsage()}', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: { k: 1 } })
    const m = openUsage(h)
    m.sendUsage()
    m.sendUsage()
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[0], { topic: 'allowance.changed', allowance: m.getUsage() })
    assert.deepEqual(Object.keys(h.messages[0]), ['topic', 'allowance'])
  })
})

test('tickUsage before anything was sent sends', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.tickUsage()
    assert.equal(h.messages.length, 1)
  })
})

test('tickUsage sends nothing when nothing changed since the last send', () => {
  withClock(T, (clock) => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerUsage({ percentUsed: 10, refillTime: T + H }, { percentUsed: 10, refillTime: T + DAY }, T)
    clock.now = T + 30 * 60_000
    m.tickUsage()
    m.tickUsage()
    assert.equal(h.messages.length, 1)
  })
})

test('tickUsage sends when a window rolled over since the last send, then not again', () => {
  withClock(T, (clock) => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerUsage({ percentUsed: 80, refillTime: T + H }, { percentUsed: 10, refillTime: T + DAY }, T)
    clock.now = T + H
    m.tickUsage()
    assert.equal(h.messages.length, 1)
    clock.now = T + H + 1
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].allowance.shortWindow, { percentUsed: 0, refillTime: T + 6 * H })
    clock.now = T + H + 1000
    m.tickUsage()
    assert.equal(h.messages.length, 2)
  })
})

test('tickUsage sends when a per-model week rolled over', () => {
  withClock(T, (clock) => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 50, refillTime: T + DAY }], T)
    clock.now = T + DAY + 1
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].allowance.perLlm, [{ caption: 'Opus', percentUsed: 0, refillTime: T + 8 * DAY }])
  })
})

test('tickUsage sends when the host\'s rate changes, appears or goes', () => {
  withClock(T, () => {
    let rate: Record<string, unknown> | null = null
    const h = fakeHost({ rateValue: () => rate })
    const m = openUsage(h)
    m.sendUsage()
    m.tickUsage()
    assert.equal(h.messages.length, 1)
    rate = { perHour: 2 }
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].allowance.pace, { perHour: 2 })
    rate = { perHour: 3 }
    m.tickUsage()
    assert.equal(h.messages.length, 3)
    rate = null
    m.tickUsage()
    assert.equal(h.messages.length, 4)
    assert.equal(h.messages[3].allowance.pace, null)
  })
})

test('tickUsage passes working() through to the rate, and sends when that makes it change', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: (c: RateCall) => (c.working ? { w: true } : null) })
    const m = openUsage(h)
    m.sendUsage()
    h.isWorking = true
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].allowance.pace, { w: true })
  })
})

test('tickUsage sends when the account goes stale and when it comes back', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.sendUsage()
    h.isStale = true
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    assert.equal(h.messages[1].allowance.comesFrom, 'outdated')
    m.tickUsage()
    assert.equal(h.messages.length, 2)
    h.isStale = false
    m.tickUsage()
    assert.equal(h.messages.length, 3)
  })
})

test('tickUsage sends the same usage it compared (the host is asked for the rate once)', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.sendUsage()
    h.isWorking = true
    h.rateCalls.length = 0
    m.tickUsage()
    assert.equal(h.rateCalls.length, 1)
  })
})

test('the meter reads Date.now at each use (replaced after opening)', () => {
  const h = fakeHost()
  const m = openUsage(h) // opened with the real Date.now in place
  withClock(T, () => m.offerUsage({ percentUsed: 50, refillTime: T + H }, null, T))
  withClock(T + H + 1, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 0, refillTime: T + 6 * H }))
  withClock(T, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 50, refillTime: T + H }))
})

test('time moved by replacing Date.now gives the same results as real waiting', async () => {
  const realNow = Date.now()
  const reset = realNow + 40
  const waited = fakeHost()
  const a = openUsage(waited)
  a.offerUsage({ percentUsed: 70, refillTime: reset }, { percentUsed: 20, refillTime: reset + DAY }, realNow)
  const moved = fakeHost()
  const b = openUsage(moved)
  b.offerUsage({ percentUsed: 70, refillTime: reset }, { percentUsed: 20, refillTime: reset + DAY }, realNow)

  while (Date.now() <= reset + 5) await sleep(10)
  a.tickUsage()
  const fromWaiting = a.getUsage()

  const real = Date.now
  Date.now = () => reset + 5
  let fromMoving
  try {
    b.tickUsage()
    fromMoving = b.getUsage()
  } finally {
    Date.now = real
  }
  assert.equal(Date.now, real)
  assert.deepEqual(fromWaiting.shortWindow, { percentUsed: 0, refillTime: reset + 5 * H })
  assert.deepEqual(fromMoving.shortWindow, fromWaiting.shortWindow)
  assert.deepEqual(fromMoving.weeklyWindow, fromWaiting.weeklyWindow)
  assert.equal(waited.messages.length, 2)
  assert.equal(moved.messages.length, 2)
  assert.deepEqual(moved.messages[1].allowance.shortWindow, waited.messages[1].allowance.shortWindow)
})
