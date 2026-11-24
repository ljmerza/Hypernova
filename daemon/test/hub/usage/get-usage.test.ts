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
      shortWindow: null,
      weeklyWindow: null,
      pace: { perHour: 3, eta: 'x' },
      perLlm: [],
      perModelSeenTime: null,
      perModelOld: false,
      sampler: { success: true, beganTime: null },
      comesFrom: 'nothing',
      seenTime: null,
    })
    assert.deepEqual(h.rateCalls, [{ working: true, fiveHour: null, sevenDay: null, now: T }])
  })
})

test('rate null from the host is passed through as null', () => {
  withClock(T, () => {
    const h = fakeHost({ rateValue: null })
    assert.equal(openUsage(h).getUsage().pace, null)
  })
})

test('rate object is passed through untouched (same object)', () => {
  withClock(T, () => {
    const r = { anything: [1, 2], nested: { a: 1 } }
    const h = fakeHost({ rateValue: r })
    assert.equal(openUsage(h).getUsage().pace, r)
  })
})

test('each openUsage is independent', () => {
  withClock(T, () => {
    const a = openUsage(fakeHost())
    const b = openUsage(fakeHost())
    a.offerUsage({ percentUsed: 10, refillTime: T + H }, null, T)
    assert.deepEqual(a.getUsage().shortWindow, { percentUsed: 10, refillTime: T + H })
    assert.equal(b.getUsage().shortWindow, null)
    assert.equal(b.getUsage().comesFrom, 'nothing')
  })
})

test('signed out: what is held with source stale, not rolled, no rate key; rolled again once not stale', () => {
  withClock(T, (clock) => {
    const h = fakeHost()
    const m = openUsage(h)
    m.offerUsage({ percentUsed: 40, refillTime: T + H }, { percentUsed: 20, refillTime: T + DAY }, T)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 30, refillTime: T + DAY }], T)
    clock.now = T + 2 * H // past the 5-hour reset
    h.isStale = true
    h.rateCalls.length = 0
    const u = m.getUsage()
    assert.deepEqual(u, {
      shortWindow: { percentUsed: 40, refillTime: T + H },
      weeklyWindow: { percentUsed: 20, refillTime: T + DAY },
      perLlm: [{ caption: 'Opus', percentUsed: 30, refillTime: T + DAY }],
      perModelSeenTime: T,
      perModelOld: false,
      sampler: { success: true, beganTime: null },
      comesFrom: 'outdated',
      seenTime: T,
    })
    assert.equal('pace' in u, false)
    assert.equal(h.rateCalls.length, 0)
    h.isStale = false
    const v = m.getUsage()
    assert.equal(v.comesFrom, 'from_anthropic')
    assert.deepEqual(v.shortWindow, { percentUsed: 0, refillTime: T + 6 * H })
    assert.deepEqual(v.weeklyWindow, { percentUsed: 20, refillTime: T + DAY })
    assert.ok('pace' in v)
  })
})

test('signed out on a fresh meter: source stale, nulls, no rate', () => {
  const h = fakeHost({ isStale: true })
  const u = openUsage(h).getUsage()
  assert.equal(u.comesFrom, 'outdated')
  assert.equal(u.shortWindow, null)
  assert.equal(u.weeklyWindow, null)
  assert.equal('pace' in u, false)
})

function heldAt(resetsAt5: number, resetsAt7: number) {
  const h = fakeHost()
  const m = openUsage(h)
  withClock(T, () => m.offerUsage({ percentUsed: 60, refillTime: resetsAt5 }, { percentUsed: 70, refillTime: resetsAt7 }, T))
  return { h, m }
}

test('rolling: a 5-hour window whose reset passed 1 ms ago resets 5 h later with pct 0', () => {
  const R = T + H
  const { m } = heldAt(R, T + 6 * DAY)
  withClock(R + 1, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 0, refillTime: R + 5 * H }))
})

test('rolling: a 5-hour window whose reset passed 4 hours ago resets 5 h later', () => {
  const R = T + H
  const { m } = heldAt(R, T + 6 * DAY)
  withClock(R + 4 * H, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 0, refillTime: R + 5 * H }))
})

test('rolling: a 5-hour window whose reset passed 11 hours ago resets 15 h later', () => {
  const R = T + H
  const { m } = heldAt(R, T + 30 * DAY)
  withClock(R + 11 * H, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 0, refillTime: R + 15 * H }))
})

test('rolling: a reset exactly a whole number of lengths ago lands on now (not before now)', () => {
  const R = T + H
  const { m } = heldAt(R, T + 30 * DAY)
  withClock(R + 10 * H, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 0, refillTime: R + 10 * H }))
})

test('rolling: a window whose reset is exactly now is as held (not past)', () => {
  const R = T + H
  const { m } = heldAt(R, T + DAY)
  withClock(R, () => assert.deepEqual(m.getUsage().shortWindow, { percentUsed: 60, refillTime: R }))
})

test('rolling: a week whose reset passed 1 ms ago resets 7 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 1, () => assert.deepEqual(m.getUsage().weeklyWindow, { percentUsed: 0, refillTime: R + 7 * DAY }))
})

test('rolling: a week whose reset passed 4 days ago resets 7 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 4 * DAY, () => assert.deepEqual(m.getUsage().weeklyWindow, { percentUsed: 0, refillTime: R + 7 * DAY }))
})

test('rolling: a week whose reset passed 11 days ago resets 14 days later', () => {
  const R = T + DAY
  const { m } = heldAt(T + 100 * DAY, R)
  withClock(R + 11 * DAY, () => assert.deepEqual(m.getUsage().weeklyWindow, { percentUsed: 0, refillTime: R + 14 * DAY }))
})

test('rolling: the rate is asked with the rolled windows and now', () => {
  const R = T + H
  const { h, m } = heldAt(R, T + DAY)
  h.rateCalls.length = 0
  withClock(R + 1, () => m.getUsage())
  assert.deepEqual(h.rateCalls, [
    { working: false, fiveHour: { percentUsed: 0, refillTime: R + 5 * H }, sevenDay: { percentUsed: 70, refillTime: T + DAY }, now: R + 1 },
  ])
})

test('rolling: a per-model week with resetsAt rolls by 7 days; one with resetsAt null is as it is', () => {
  const h = fakeHost()
  const m = openUsage(h)
  const R = T + DAY
  m.offerModelUsage(
    [
      { caption: 'Opus', percentUsed: 50, refillTime: R },
      { caption: 'Sonnet', percentUsed: 25, refillTime: null },
      { caption: 'Later', percentUsed: 5, refillTime: R + 20 * DAY },
    ],
    T,
  )
  withClock(R + 8 * DAY, () => {
    assert.deepEqual(m.getUsage().perLlm, [
      { caption: 'Opus', percentUsed: 0, refillTime: R + 14 * DAY },
      { caption: 'Sonnet', percentUsed: 25, refillTime: null },
      { caption: 'Later', percentUsed: 5, refillTime: R + 20 * DAY },
    ])
  })
})

test('rolling: nothing held changes (moving time back shows the held numbers again)', () => {
  const h = fakeHost()
  const m = openUsage(h)
  withClock(T, (clock) => {
    m.offerUsage({ percentUsed: 60, refillTime: T + H }, { percentUsed: 70, refillTime: T + DAY }, T)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 50, refillTime: T + DAY }], T)
    clock.now = T + 20 * DAY
    const rolled = m.getUsage()
    assert.equal(rolled.shortWindow?.percentUsed, 0)
    assert.equal(rolled.weeklyWindow?.percentUsed, 0)
    assert.equal(rolled.perLlm?.[0]?.percentUsed, 0)
    clock.now = T
    const back = m.getUsage()
    assert.deepEqual(back.shortWindow, { percentUsed: 60, refillTime: T + H })
    assert.deepEqual(back.weeklyWindow, { percentUsed: 70, refillTime: T + DAY })
    assert.deepEqual(back.perLlm, [{ caption: 'Opus', percentUsed: 50, refillTime: T + DAY }])
    assert.equal(back.seenTime, T)
  })
})

test('changing a returned usage does not change what is held', () => {
  withClock(T, () => {
    const m = openUsage(fakeHost())
    m.offerUsage({ percentUsed: 60, refillTime: T + H }, null, T)
    m.offerModelUsage([{ caption: 'Opus', percentUsed: 50, refillTime: null }], T)
    const u = m.getUsage()
    u.shortWindow!.percentUsed = 1
    u.perLlm![0]!.percentUsed = 1
    u.sampler!.success = false
    const v = m.getUsage()
    assert.equal(v.shortWindow?.percentUsed, 60)
    assert.equal(v.perLlm?.[0]?.percentUsed, 50)
    assert.equal(v.sampler?.success, true)
  })
})
