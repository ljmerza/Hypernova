// Change 1: a stamp from before the last turn ended is not the new turn's start.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, SESSION_KEYS } from './host.ts'

/** A record that was in a turn and went out of it (idle) at the returned time T. */
function inThenOut(clock: { now: number }) {
  const env = setup()
  const r = env.recs.upsertSession('s1', { condition: 'busy' })
  clock.now += 20_000
  env.recs.upsertSession('s1', { condition: 'resting' })
  return { ...env, r, T: clock.now }
}

test('change 1: a stamp earlier than when the last turn ended starts the new turn at now', (t) => {
  const clock = fakeClock(t)
  const { recs, r, T } = inThenOut(clock)
  clock.now += 300
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T - 20_000 })
  assert.equal(r.roundLaunchTime, clock.now)
})

test('change 1: a stamp equal to when the last turn ended starts the new turn at now', (t) => {
  const clock = fakeClock(t)
  const { recs, r, T } = inThenOut(clock)
  clock.now += 300
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T })
  assert.equal(r.roundLaunchTime, clock.now)
})

test('change 1: a stamp later than when the last turn ended is taken', (t) => {
  const clock = fakeClock(t)
  const { recs, r, T } = inThenOut(clock)
  clock.now += 300
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T + 100 })
  assert.equal(r.roundLaunchTime, T + 100)
  // ... including one stamped exactly now.
  recs.upsertSession('s1', { condition: 'resting' })
  clock.now += 500
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: clock.now })
  assert.equal(r.roundLaunchTime, clock.now)
})

test('change 1: a record never in a turn takes a stamp from long before, as today', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.upsertSession('s1', { condition: 'resting' })
  clock.now += 1000
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: clock.now - 600_000 })
  assert.equal(r.roundLaunchTime, clock.now - 600_000)
})

test('change 1: after "now" was used, a stamp while in the turn and a later turn with no stamp behave as today', (t) => {
  const clock = fakeClock(t)
  const { recs, r, T } = inThenOut(clock)
  clock.now += 300
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T - 5000 })
  const began = clock.now
  assert.equal(r.roundLaunchTime, began)
  // Already in the turn: the patch's stamp is taken as it is today, even an old one.
  clock.now += 1000
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T - 5000 })
  assert.equal(r.roundLaunchTime, T - 5000)
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: began + 200 })
  assert.equal(r.roundLaunchTime, began + 200)
  recs.upsertSession('s1', { condition: 'busy' })
  assert.equal(r.roundLaunchTime, began + 200, 'kept with no stamp')
  // Out and back in with no stamp: now.
  recs.upsertSession('s1', { condition: 'resting' })
  clock.now += 2000
  recs.upsertSession('s1', { condition: 'busy' })
  assert.equal(r.roundLaunchTime, clock.now)
})

test('change 1: a record removed and made again has no "last went out of a turn"', (t) => {
  const clock = fakeClock(t)
  const { recs, T } = inThenOut(clock)
  recs.removeRecord('s1')
  clock.now += 1000
  const r = recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T - 10_000 })
  assert.equal(r.roundLaunchTime, T - 10_000)
})

test('change 1: when it last went out of a turn never reaches a phone', (t) => {
  const clock = fakeClock(t)
  const { recs, r, T, sent } = inThenOut(clock)
  clock.now += 300
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: T - 1 })
  const views = [recs.view(r), ...sent.filter((m) => m.topic === 'chat.changed').map((m) => m.chat)]
  for (const v of views) {
    for (const k of Object.keys(v)) assert.ok(SESSION_KEYS.has(k), `unexpected key ${k} reached a phone`)
    assert.ok(!JSON.stringify(v).includes(String(T)), 'the moment it went out of a turn is in a view')
  }
  for (const k of Object.keys(r)) assert.ok(!/out/i.test(k), `record carries ${k}`)
})
