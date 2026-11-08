import { test } from 'node:test'
import assert from 'node:assert/strict'
import { harness, only, MIN, HOUR, DAY } from './helpers.ts'

test('no single timer is armed beyond a day; long waits re-arm', async () => {
  const h = harness()
  h.store.start()
  const far = h.clock.t + 10 * DAY + 5 * MIN
  const r = h.store.add({ sessionId: 's', text: 'far', when: { kind: 'at', at: far } })
  assert.ok(h.maxTimerMs() <= DAY)
  const before = h.timers.length
  await h.advance(10 * DAY)
  assert.ok(h.timers.length - before >= 10, 're-armed at least daily')
  assert.ok(h.maxTimerMs() <= DAY)
  assert.equal(only(h, r.id).status, 'waiting')
  await h.advance(5 * MIN)
  assert.equal(only(h, r.id).status, 'sent')
})

test('with nothing waiting there is still a daily re-check', () => {
  const h = harness()
  h.store.start()
  const live = h.timers.filter(t => !t.cancelled)
  assert.equal(live.length, 1)
  assert.equal(live[0].ms, DAY)
})

test('a wall-clock jump back is corrected at the next check', async () => {
  const h = harness()
  h.store.start()
  const t0 = h.clock.t
  const r = h.store.add({ sessionId: 's', text: 'x', when: { kind: 'at', at: t0 + HOUR } })
  h.jumpWall(-2 * HOUR)
  await h.advance(HOUR) // the timer fires; wall time is t0 - 1h, not due: re-armed
  assert.equal(only(h, r.id).status, 'waiting')
  assert.ok(h.timers.some(t => !t.cancelled && t.at === t0 + HOUR))
  await h.advance(2 * HOUR)
  assert.equal(only(h, r.id).status, 'sent')
  assert.equal(h.delivered[0].at, t0 + HOUR)
})

test('a wall-clock jump forward is corrected at the next check', async () => {
  const h = harness()
  h.store.start()
  const t0 = h.clock.t
  const other = h.store.add({ sessionId: 't', text: 'soon', when: { kind: 'at', at: t0 + 10 * MIN } })
  const r = h.store.add({ sessionId: 's', text: 'x', when: { kind: 'at', at: t0 + 3 * HOUR } })
  h.jumpWall(4 * HOUR)
  await h.advance(10 * MIN) // the next check (armed for 'soon') sees both are due
  assert.equal(only(h, other.id).status, 'sent')
  assert.equal(only(h, r.id).status, 'sent')
})

test('a timer firing very late (sleep) treats a long-overdue at as missed and skips a repeat', async () => {
  const h = harness({ start: new Date(2026, 0, 5, 8, 0).getTime() })
  h.store.start()
  const a = h.store.add({ sessionId: 's', text: 'at', when: { kind: 'at', at: h.clock.t + HOUR } })
  const r = h.store.add({ sessionId: 't', text: 'rep', when: { kind: 'repeat', days: [1], time: '09:00' } })
  h.jump(h.clock.t + 14 * HOUR)
  await h.fireDue()
  await h.advance(0)
  assert.equal(only(h, a.id).why, 'missed')
  assert.equal(only(h, r.id).status, 'waiting')
  assert.equal(only(h, r.id).nextAt, new Date(2026, 0, 12, 9, 0).getTime())
  assert.equal(h.delivered.length, 0)
})

test('the default timer does not keep the process alive', async () => {
  // Uses the real default setTimer: an armed far-off timer must not hold the event loop.
  const { openDeferred } = await import('../../src/deferred/deferred.ts')
  const { tmpFile } = await import('./helpers.ts')
  const s = openDeferred({
    storeFile: tmpFile(),
    deliver: async () => ({ ok: true }),
    session: () => ({ exists: true, busy: true, needsPerson: false, limitedUntil: null }),
    warn: () => {},
  })
  s.start()
  s.add({ sessionId: 's', text: 'x', when: { kind: 'at', at: Date.now() + HOUR } })
  const handles = (process as unknown as { getActiveResourcesInfo(): string[] }).getActiveResourcesInfo()
  // Timeout handles that are unref'd aren't listed as active resources that keep the loop alive.
  assert.ok(!handles.includes('Timeout'), `active: ${handles.join(',')}`)
  s.stop()
})
