import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, start, end, T0 } from './host.ts'

const H = 3600_000

test('absent while 0; published only on change', () => {
  const t = makeHost()
  t.shells.recount('S')
  assert.equal(t.counts.length, 0, 'never called while 0 from the start')
  t.shells.started('S', start('b1'), T0)
  assert.equal(t.counts.length, 0, 'started publishes nothing')
  t.shells.recount('S')
  t.shells.recount('S')
  assert.deepEqual(t.counts, [{ sessionId: 'S', counts: { shellsRunning: 1, monitorsRunning: undefined } }])
  t.shells.notified('S', end('b1', 'completed', null), T0 + 1)
  assert.equal(t.counts.length, 1, 'notified publishes nothing')
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: undefined, monitorsRunning: undefined })
  assert.ok(!('x' in t.counts.at(-1)!.counts))
  assert.equal(t.counts.length, 2)
})

test('0 for an ended session', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.recount('S')
  assert.equal(t.shells.running('S'), 1)
  t.states.set('S', 'ended')
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: undefined, monitorsRunning: undefined })
  assert.equal(t.shells.running('S'), 0)
})

test('no call for a missing session, yet its counts (0) count as published', () => {
  const t = makeHost({})
  t.shells.started('S', start('b1'), T0)
  t.shells.recount('S')
  assert.equal(t.counts.length, 0)
  assert.equal(t.shells.running('S'), 0)
  t.states.set('S', 'working')
  t.shells.recount('S')
  assert.deepEqual(t.counts, [{ sessionId: 'S', counts: { shellsRunning: 1, monitorsRunning: undefined } }])
  t.states.delete('S')
  t.shells.recount('S')
  assert.equal(t.counts.length, 1)
  assert.equal(t.shells.running('S'), 0)
  t.states.set('S', 'idle')
  t.shells.recount('S')
  assert.equal(t.counts.length, 2, 'published again since 0 was last published')
})

test('a timed Monitor holds the session at work', () => {
  const t = makeHost()
  t.shells.started('S', start('bmon', { monitor: true, until: T0 + 48 * H }), T0)
  t.clock.now = T0 + 13 * H
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 1, monitorsRunning: 1 })
})

test('a persistent Monitor holds up to 12 hours, then only counts as a shell', () => {
  const t = makeHost()
  t.shells.started('S', start('bpers', { monitor: true, until: Infinity }), T0)
  t.shells.started('S', start('bnone', { monitor: true, until: 0 }), T0 + 1)
  t.shells.started('S', start('bsh'), T0)
  t.clock.now = T0 + 12 * H - 1
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 3, monitorsRunning: 2 })
  t.clock.now = T0 + 12 * H
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 3, monitorsRunning: 1 })
  t.clock.now = T0 + 12 * H + 1
  t.shells.recount('S')
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: 3, monitorsRunning: undefined })
  assert.equal(t.shells.running('S'), 3)
})

test('running is shellsRunning as last published, 0 when never', () => {
  const t = makeHost()
  assert.equal(t.shells.running('S'), 0)
  t.shells.started('S', start('b1'), T0)
  t.shells.started('S', start('b2', { monitor: true, until: Infinity }), T0)
  assert.equal(t.shells.running('S'), 0, 'not yet published')
  t.shells.recount('S')
  assert.equal(t.shells.running('S'), 2)
})

test('settle and listed publish the counts', () => {
  const t = makeHost()
  t.shells.started('S', start('b1'), T0)
  t.shells.settle('S', true)
  assert.equal(t.counts.length, 1)
  t.shells.listed('S', [], T0 + 5000)
  assert.equal(t.counts.length, 2)
  assert.deepEqual(t.counts.at(-1)!.counts, { shellsRunning: undefined, monitorsRunning: undefined })
})
