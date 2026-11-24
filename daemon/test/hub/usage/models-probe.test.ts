import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openUsage, type ModelWindow } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, DAY } from './host.ts'

const T = 1_800_000_000_000

test('offerModelUsage replaces the per-model weeks whole, copies just label/pct/resetsAt, sets the time and sends', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([
      { caption: 'Opus', percentUsed: 30, refillTime: T + DAY },
      { caption: 'Sonnet', percentUsed: 10, refillTime: null },
    ], T - 5)
    const extra = { caption: 'Sonnet', percentUsed: 12, refillTime: T + 2 * DAY, junk: 1 } as ModelWindow
    m.offerModelUsage([extra], T - 1)
    const u = m.getUsage()
    assert.deepEqual(u.perLlm, [{ caption: 'Sonnet', percentUsed: 12, refillTime: T + 2 * DAY }])
    assert.equal(u.perModelSeenTime, T - 1)
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].allowance.perLlm, [{ caption: 'Sonnet', percentUsed: 12, refillTime: T + 2 * DAY }])
    // the caller's array changing later doesn't change what's held
    extra.percentUsed = 99
    assert.equal(m.getUsage().perLlm?.[0]?.percentUsed, 12)
  })
})

test('offerModelUsage with no now uses Date.now()', () => {
  withClock(T + 42, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([])
    assert.equal(m.getUsage().perModelSeenTime, T + 42)
  })
})

test('offerModelUsage with an empty list clears the per-model weeks', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 30, refillTime: null }], T)
    m.offerModelUsage([], T + 1)
    assert.deepEqual(m.getUsage().perLlm, [])
  })
})

test('offerModelUsage clears stale', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.markModelUsageStale()
    assert.equal(m.getUsage().perModelOld, true)
    m.offerModelUsage([], T)
    assert.equal(m.getUsage().perModelOld, false)
  })
})

test('offerModelUsage does not change the source or observedAt', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([], T)
    assert.equal(m.getUsage().comesFrom, 'nothing')
    assert.equal(m.getUsage().seenTime, null)
  })
})

test('markModelUsageStale marks stale, keeps the rows and their time, and sends once', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 30, refillTime: null }], T - 9)
    h.messages.length = 0
    m.markModelUsageStale()
    m.markModelUsageStale()
    assert.equal(h.messages.length, 1)
    const u = h.messages[0].allowance
    assert.equal(u.perModelOld, true)
    assert.deepEqual(u.perLlm, [{ caption: 'Opus', percentUsed: 30, refillTime: null }])
    assert.equal(u.perModelSeenTime, T - 9)
  })
})

test('setProbeHealth sends nothing when ok and since are as held', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.setProbeHealth(true, null)
    assert.equal(h.messages.length, 0)
    m.setProbeHealth(false, T)
    m.setProbeHealth(false, T)
    assert.equal(h.messages.length, 1)
  })
})

test('setProbeHealth sends on a change of ok or of since', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.setProbeHealth(true, T)
    assert.equal(h.messages.length, 1)
    assert.deepEqual(h.messages[0].allowance.sampler, { success: true, beganTime: T })
    assert.equal(h.messages[0].allowance.perModelOld, false)
    m.setProbeHealth(true, T + 1)
    assert.equal(h.messages.length, 2)
    assert.deepEqual(m.getUsage().sampler, { success: true, beganTime: T + 1 })
  })
})

test('setProbeHealth not ok marks the models stale; ok again does not unmark them', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 1, refillTime: null }], T)
    m.setProbeHealth(false, T)
    let u = m.getUsage()
    assert.deepEqual(u.sampler, { success: false, beganTime: T })
    assert.equal(u.perModelOld, true)
    assert.deepEqual(u.perLlm, [{ caption: 'Opus', percentUsed: 1, refillTime: null }])
    m.setProbeHealth(true, null)
    u = m.getUsage()
    assert.deepEqual(u.sampler, { success: true, beganTime: null })
    assert.equal(u.perModelOld, true)
  })
})

test('setProbeHealth not ok while the models are already stale still sends (the probe changed)', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.markModelUsageStale()
    m.setProbeHealth(false, T)
    assert.equal(h.messages.length, 2)
  })
})
