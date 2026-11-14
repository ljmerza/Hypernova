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
      { label: 'Opus', pct: 30, resetsAt: T + DAY },
      { label: 'Sonnet', pct: 10, resetsAt: null },
    ], T - 5)
    const extra = { label: 'Sonnet', pct: 12, resetsAt: T + 2 * DAY, junk: 1 } as ModelWindow
    m.offerModelUsage([extra], T - 1)
    const u = m.getUsage()
    assert.deepEqual(u.models, [{ label: 'Sonnet', pct: 12, resetsAt: T + 2 * DAY }])
    assert.equal(u.modelsObservedAt, T - 1)
    assert.equal(h.messages.length, 2)
    assert.deepEqual(h.messages[1].usage.models, [{ label: 'Sonnet', pct: 12, resetsAt: T + 2 * DAY }])
    // the caller's array changing later doesn't change what's held
    extra.pct = 99
    assert.equal(m.getUsage().models?.[0]?.pct, 12)
  })
})

test('offerModelUsage with no now uses Date.now()', () => {
  withClock(T + 42, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([])
    assert.equal(m.getUsage().modelsObservedAt, T + 42)
  })
})

test('offerModelUsage with an empty list clears the per-model weeks', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([{ label: 'Opus', pct: 30, resetsAt: null }], T)
    m.offerModelUsage([], T + 1)
    assert.deepEqual(m.getUsage().models, [])
  })
})

test('offerModelUsage clears stale', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.markModelUsageStale()
    assert.equal(m.getUsage().modelsStale, true)
    m.offerModelUsage([], T)
    assert.equal(m.getUsage().modelsStale, false)
  })
})

test('offerModelUsage does not change the source or observedAt', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerModelUsage([], T)
    assert.equal(m.getUsage().source, 'none')
    assert.equal(m.getUsage().observedAt, null)
  })
})

test('markModelUsageStale marks stale, keeps the rows and their time, and sends once', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([{ label: 'Opus', pct: 30, resetsAt: null }], T - 9)
    h.messages.length = 0
    m.markModelUsageStale()
    m.markModelUsageStale()
    assert.equal(h.messages.length, 1)
    const u = h.messages[0].usage
    assert.equal(u.modelsStale, true)
    assert.deepEqual(u.models, [{ label: 'Opus', pct: 30, resetsAt: null }])
    assert.equal(u.modelsObservedAt, T - 9)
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
    assert.deepEqual(h.messages[0].usage.probe, { ok: true, since: T })
    assert.equal(h.messages[0].usage.modelsStale, false)
    m.setProbeHealth(true, T + 1)
    assert.equal(h.messages.length, 2)
    assert.deepEqual(m.getUsage().probe, { ok: true, since: T + 1 })
  })
})

test('setProbeHealth not ok marks the models stale; ok again does not unmark them', () => {
  withClock(T, () => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerModelUsage([{ label: 'Opus', pct: 1, resetsAt: null }], T)
    m.setProbeHealth(false, T)
    let u = m.getUsage()
    assert.deepEqual(u.probe, { ok: false, since: T })
    assert.equal(u.modelsStale, true)
    assert.deepEqual(u.models, [{ label: 'Opus', pct: 1, resetsAt: null }])
    m.setProbeHealth(true, null)
    u = m.getUsage()
    assert.deepEqual(u.probe, { ok: true, since: null })
    assert.equal(u.modelsStale, true)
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
