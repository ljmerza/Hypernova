import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openUsage } from '../../../src/hub/usage/usage.ts'
import { fakeHost, withClock, H, DAY } from './host.ts'

const T = 1_800_000_000_000

test('opening calls nothing on the host', () => {
  const h = fakeHost()
  openUsage(h)
  assert.deepEqual(h.calls, [])
})

test('a fresh meter: source none, both windows null, models [], probe ok, rate is the host\'s', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: { perHour: 3, eta: 'x' }, isWorking: true })
    const m = openUsage(h)
    assert.deepEqual(m.getUsage(), {
      fiveHour: null,
      sevenDay: null,
      rate: { perHour: 3, eta: 'x' },
      models: [],
      modelsObservedAt: null,
      modelsStale: false,
      probe: { ok: true, since: null },
      source: 'none',
      observedAt: null,
    })
    assert.deepEqual(h.rateCalls, [{ working: true, fiveHour: null, sevenDay: null, now: T }])
  })
})

test('rate null from the host is passed through as null', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: null })
    assert.equal(openUsage(h).getUsage().rate, null)
  })
})

test('rate object is passed through untouched (same object)', () => {
  withClock(T, () => {
    const r = { anything: [1, 2], nested: { a: 1 } }
    const h = fakeHost({ rateValue: r })
    assert.equal(openUsage(h).getUsage().rate, r)
  })
})

test('each openUsage is independent', () => {
  withClock(T, () => {
    const a = openUsage(fakeHost())
    const b = openUsage(fakeHost())
    a.offerUsage({ pct: 10, resetsAt: T + H }, null, T)
    assert.deepEqual(a.getUsage().fiveHour, { pct: 10, resetsAt: T + H })
    assert.equal(b.getUsage().fiveHour, null)
    assert.equal(b.getUsage().source, 'none')
  })
})

test('signed out: what is held with source stale, not rolled, no rate key; rolled again once not stale', () => {
  withClock(T, (clock) => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerUsage({ pct: 40, resetsAt: T + H }, { pct: 20, resetsAt: T + DAY }, T)
    m.offerModelUsage([{ label: 'Opus', pct: 30, resetsAt: T + DAY }], T)
    clock.now = T + 2 * H // past the 5-hour reset
    h.isStale = true
    h.rateCalls.length = 0
    const u = m.getUsage()
    assert.deepEqual(u, {
      fiveHour: { pct: 40, resetsAt: T + H },
      sevenDay: { pct: 20, resetsAt: T + DAY },
      models: [{ label: 'Opus', pct: 30, resetsAt: T + DAY }],
      modelsObservedAt: T,
      modelsStale: false,
      probe: { ok: true, since: null },
      source: 'stale',
      observedAt: T,
    })
    assert.equal('rate' in u, false)
    assert.equal(h.rateCalls.length, 0)
    h.isStale = false
    const v = m.getUsage()
    assert.equal(v.source, 'official')
    assert.deepEqual(v.fiveHour, { pct: 0, resetsAt: T + 6 * H })
    assert.deepEqual(v.sevenDay, { pct: 20, resetsAt: T + DAY })
    assert.ok('rate' in v)
  })
})

test('signed out on a fresh meter: source stale, nulls, no rate', () => {
  const h = fakeHost({ isStale: true })
  const u = openUsage(h).getUsage()
  assert.equal(u.source, 'stale')
  assert.equal(u.fiveHour, null)
  assert.equal(u.sevenDay, null)
  assert.equal('rate' in u, false)
})

function heldAt(resetsAt5: number, resetsAt7: number) {
  const h = fakeHost()
  const m = openUsage(h)
  withClock(T, () => m.offerUsage({ pct: 60, resetsAt: resetsAt5 }, { pct: 70, resetsAt: resetsAt7 }, T))
  return { h, m }
}

test('rolling: a 5-hour window whose reset passed 1 ms ago resets 5 h later with pct 0', () => {
  const R = T + H
  const { m } = heldAt(R, T + 6 * DAY)
  withClock(R + 1, () => assert.deepEqual(m.getUsage().fiveHour, { pct: 0, resetsAt: R + 5 * H }))
})

test('rolling: a 5-hour window whose reset passed 4 hours ago resets 5 h later', () => {
  const R = T + H
  const { m } = heldAt(R, T + 6 * DAY)
  withClock(R + 4 * H, () => assert.deepEqual(m.getUsage().fiveHour, { pct: 0, resetsAt: R + 5 * H }))
})

test('rolling: a 5-hour window whose reset passed 11 hours ago resets 15 h later', () => {
  const R = T + H
  const { m } = heldAt(R, T + 30 * DAY)
  withClock(R + 11 * H, () => assert.deepEqual(m.getUsage().fiveHour, { pct: 0, resetsAt: R + 15 * H }))
})

test('rolling: a reset exactly a whole number of lengths ago lands on now (not before now)', () => {
  const R = T + H
  const { m } = heldAt(R, T + 30 * DAY)
  withClock(R + 10 * H, () => assert.deepEqual(m.getUsage().fiveHour, { pct: 0, resetsAt: R + 10 * H }))
})

test('rolling: a window whose reset is exactly now is as held (not past)', () => {
  const R = T + H
  const { m } = heldAt(R, T + DAY)
  withClock(R, () => assert.deepEqual(m.getUsage().fiveHour, { pct: 60, resetsAt: R }))
})

test('rolling: a week whose reset passed 1 ms ago resets 7 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 1, () => assert.deepEqual(m.getUsage().sevenDay, { pct: 0, resetsAt: R + 7 * DAY }))
})

test('rolling: a week whose reset passed 4 days ago resets 7 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 4 * DAY, () => assert.deepEqual(m.getUsage().sevenDay, { pct: 0, resetsAt: R + 7 * DAY }))
})

test('rolling: a week whose reset passed 11 days ago resets 14 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 11 * DAY, () => assert.deepEqual(m.getUsage().sevenDay, { pct: 0, resetsAt: R + 14 * DAY }))
})

test('rolling: the rate is asked with the rolled windows and now', () => {
  const R = T + H
  const { h, m } = heldAt(R, T + DAY)
  h.rateCalls.length = 0
  withClock(R + 1, () => m.getUsage())
  assert.deepEqual(h.rateCalls, [
    { working: false, fiveHour: { pct: 0, resetsAt: R + 5 * H }, sevenDay: { pct: 70, resetsAt: T + DAY }, now: R + 1 },
  ])
})

test('rolling: a per-model week with resetsAt rolls by 7 days; one with resetsAt null is as it is', () => {
  const h = fakeHost()
  const m = openUsage(h)
  const R = T + DAY
  m.offerModelUsage(
    [
      { label: 'Opus', pct: 50, resetsAt: R },
      { label: 'Sonnet', pct: 25, resetsAt: null },
      { label: 'Later', pct: 5, resetsAt: R + 20 * DAY },
    ],
    T,
  )
  withClock(R + 8 * DAY, () => {
    assert.deepEqual(m.getUsage().models, [
      { label: 'Opus', pct: 0, resetsAt: R + 14 * DAY },
      { label: 'Sonnet', pct: 25, resetsAt: null },
      { label: 'Later', pct: 5, resetsAt: R + 20 * DAY },
    ])
  })
})

test('rolling: nothing held changes (moving time back shows the held numbers again)', () => {
  const h = fakeHost()
  const m = openUsage(h)
  withClock(T, (clock) => {
    m.offerUsage({ pct: 60, resetsAt: T + H }, { pct: 70, resetsAt: T + DAY }, T)
    m.offerModelUsage([{ label: 'Opus', pct: 50, resetsAt: T + DAY }], T)
    clock.now = T + 20 * DAY
    const rolled = m.getUsage()
    assert.equal(rolled.fiveHour?.pct, 0)
    assert.equal(rolled.sevenDay?.pct, 0)
    assert.equal(rolled.models?.[0]?.pct, 0)
    clock.now = T
    const back = m.getUsage()
    assert.deepEqual(back.fiveHour, { pct: 60, resetsAt: T + H })
    assert.deepEqual(back.sevenDay, { pct: 70, resetsAt: T + DAY })
    assert.deepEqual(back.models, [{ label: 'Opus', pct: 50, resetsAt: T + DAY }])
    assert.equal(back.observedAt, T)
  })
})

test('changing a returned usage does not change what is held', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerUsage({ pct: 60, resetsAt: T + H }, null, T)
    m.offerModelUsage([{ label: 'Opus', pct: 50, resetsAt: null }], T)
    const u = m.getUsage()
    u.fiveHour!.pct = 1
    u.models![0]!.pct = 1
    u.probe!.ok = false
    const v = m.getUsage()
    assert.equal(v.fiveHour?.pct, 60)
    assert.equal(v.models?.[0]?.pct, 50)
    assert.equal(v.probe?.ok, true)
  })
})
