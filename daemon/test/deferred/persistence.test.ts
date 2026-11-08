import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { harness, only, tmpFile, MIN, HOUR, DAY } from './helpers.ts'

test('items, their state and pause survive a restart', async () => {
  const h = harness()
  h.store.start()
  const a = h.store.add({ sessionId: 's', text: 'later', when: { kind: 'at', at: h.clock.t + HOUR } })
  const b = h.store.add({ sessionId: 's', text: 'weekly', when: { kind: 'repeat', days: [2], time: '10:00' } })
  h.store.pauseAll(true)
  h.store.stop()

  const h2 = h.reopen()
  assert.equal(h2.store.paused(), true)
  const list = h2.store.list()
  assert.deepEqual(list, h.store.list())
  assert.deepEqual(list.map(d => d.id), [a.id, b.id])
  h2.store.start()
  h2.store.pauseAll(false)
  await h2.advance(HOUR)
  assert.deepEqual(h2.delivered.map(d => d.text), ['later'])
})

test('the store is written atomically and leaves no temp files', () => {
  const h = harness()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  h.store.flush()
  const files = fs.readdirSync(path.dirname(h.storeFile))
  assert.deepEqual(files, ['deferred.json'])
  JSON.parse(fs.readFileSync(h.storeFile, 'utf8'))
})

test('a missing file starts empty quietly', () => {
  const h = harness()
  h.store.start()
  assert.deepEqual(h.store.list(), [])
  assert.equal(h.warnings.length, 0)
})

test('a corrupt file is set aside with a warning, and the store starts empty', () => {
  const file = tmpFile()
  fs.writeFileSync(file, '{"items": [ this is not json')
  const h = harness({ storeFile: file })
  h.store.start()
  assert.deepEqual(h.store.list(), [])
  assert.equal(h.warnings.length, 1)
  const aside = fs.readdirSync(path.dirname(file)).filter(f => f.includes('corrupt'))
  assert.equal(aside.length, 1)
  assert.equal(fs.readFileSync(path.join(path.dirname(file), aside[0]), 'utf8'), '{"items": [ this is not json')
  h.store.add({ sessionId: 's', text: 'fresh', when: { kind: 'at', at: h.clock.t + HOUR } })
  h.store.stop()
  assert.equal(h.reopen().store.list().length, 1)
})

test('a well-formed file with a bad item keeps the good ones', () => {
  const file = tmpFile()
  const h0 = harness({ storeFile: file })
  h0.store.add({ sessionId: 's', text: 'good', when: { kind: 'at', at: h0.clock.t + HOUR } })
  h0.store.flush()
  const data = JSON.parse(fs.readFileSync(file, 'utf8'))
  data.items.push({ id: 'x', sessionId: 's', text: 'bad', when: { kind: 'nope' }, status: 'waiting', createdAt: 1 })
  fs.writeFileSync(file, JSON.stringify(data))
  const h = harness({ storeFile: file, clock: h0.clock })
  assert.deepEqual(h.store.list().map(d => d.text), ['good'])
  assert.equal(h.warnings.length, 1)
})

test('in flight is recorded in the store before deliver is called', async () => {
  const h = harness()
  let seen: unknown = null
  h.options.deliver = async () => {
    seen = JSON.parse(fs.readFileSync(h.storeFile, 'utf8')).items[0].inFlight
    return { ok: true }
  }
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(seen, true)
  assert.equal(JSON.parse(fs.readFileSync(h.storeFile, 'utf8')).items[0].inFlight, false)
})

test('crash during delivery: a one-time item comes back held as unknown_delivery, not resent', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'maybe sent', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(h.pending.length, 1)
  // the process dies here: nothing else is written

  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(HOUR)
  const d = only(h2, r.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'unknown_delivery')
  assert.equal(h2.delivered.length, 0)
  assert.deepEqual(h2.held.map(x => x.id), [r.id])
  // the person checks and asks for it again
  h2.store.retry(r.id)
  await h2.advance(0)
  assert.equal(only(h2, r.id).status, 'sent')
})

test('crash during delivery: a repeat just waits for its next occurrence', async () => {
  const h = harness({ start: new Date(2026, 0, 5, 8, 0).getTime() })
  h.defaultResult = 'pending'
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h.advance(HOUR)
  assert.equal(h.pending.length, 1)

  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  let d = only(h2, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.nextAt, new Date(2026, 0, 6, 9, 0).getTime())
  assert.equal(h2.delivered.length, 0)
  await h2.advance(DAY)
  d = only(h2, r.id)
  assert.equal(d.timesSent, 1)
})

test('missed while off: at overdue up to 12 hours goes late; longer is held as missed', async () => {
  const h = harness()
  const t0 = h.clock.t
  const a = h.store.add({ sessionId: 's', text: 'a bit late', when: { kind: 'at', at: t0 + HOUR } })
  const b = h.store.add({ sessionId: 's2', text: 'very late', when: { kind: 'at', at: t0 + 2 * MIN } })
  h.store.stop()
  h.jump(t0 + 2 * MIN + 12 * HOUR + 1) // b is 12h+1ms overdue, a is ~11h overdue

  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(only(h2, a.id).status, 'sent')
  assert.equal(only(h2, b.id).status, 'held')
  assert.equal(only(h2, b.id).why, 'missed')
  assert.deepEqual(h2.held.map(x => x.id), [b.id])
  assert.deepEqual(h2.delivered.map(d => d.text), ['a bit late'])
  h2.store.retry(b.id)
  await h2.advance(0)
  assert.deepEqual(h2.delivered.map(d => d.text), ['a bit late', 'very late'])
})

test('missed while off: a repeat does not catch up', async () => {
  const h = harness({ start: new Date(2026, 0, 5, 8, 0).getTime() })
  const r = h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  h.store.stop()
  h.jump(new Date(2026, 0, 8, 12, 0).getTime())
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(h2.delivered.length, 0)
  assert.equal(only(h2, r.id).nextAt, new Date(2026, 0, 9, 9, 0).getTime())
  await h2.advance(DAY)
  assert.equal(h2.delivered.length, 1)
})

test('missed while off: idle goes at start if the session is not busy, else waits', async () => {
  const h = harness()
  h.setSession('free', { busy: true })
  h.setSession('busy', { busy: true })
  const a = h.store.add({ sessionId: 'free', text: 'a', when: { kind: 'idle' } })
  const b = h.store.add({ sessionId: 'busy', text: 'b', when: { kind: 'idle' } })
  h.store.stop()
  h.setSession('free', { busy: false })
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(only(h2, a.id).status, 'sent')
  assert.equal(only(h2, b.id).status, 'waiting')
  h2.setSession('busy', { busy: false })
  h2.store.sessionWentIdle('busy')
  await h2.advance(0)
  assert.equal(only(h2, b.id).status, 'sent')
})

test('missed while off: limit is re-checked at start', async () => {
  const h = harness()
  h.setSession('s', { limitedUntil: h.clock.t + HOUR })
  const r = h.store.add({ sessionId: 's', text: 'x', when: { kind: 'limit' } })
  assert.equal(r.status, 'waiting')
  h.store.stop()
  h.jump(h.clock.t + 2 * HOUR)
  h.setSession('s', { limitedUntil: null })
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(only(h2, r.id).status, 'sent')
})

test('a retry wait survives a restart', async () => {
  const h = harness()
  h.results.push({ ok: false, code: 'error' })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(0)
  h.store.stop()
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(only(h2, r.id).status, 'waiting')
  assert.equal(only(h2, r.id).failuresInARow, 1)
  await h2.advance(MIN)
  assert.equal(only(h2, r.id).status, 'sent')
})

test('sent items older than 24 hours are removed at start', async () => {
  const h = harness()
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(0)
  h.store.stop()
  h.jump(h.clock.t + DAY + 1)
  const h2 = h.reopen()
  h2.store.start()
  assert.equal(h2.store.list().length, 0)
})

test('onHeld is not repeated for an item already told about, across a restart', async () => {
  const h = harness()
  h.setSession('s', { needsPerson: true })
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(h.held.length, 1)
  h.store.stop()
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(HOUR)
  assert.equal(h2.held.length, 0)
})

test('nothing is delivered before start or after stop', async () => {
  const h = harness()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(HOUR)
  assert.equal(h.delivered.length, 0)
  h.store.start()
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  h.store.stop()
  h.store.add({ sessionId: 's', text: 'y', when: { kind: 'at', at: h.clock.t + MIN } })
  await h.advance(HOUR)
  assert.equal(h.delivered.length, 1)
  assert.equal(h.timers.filter(t => !t.cancelled).length, 0)
})

test('if the in-flight mark cannot be written, nothing is delivered', async () => {
  const blocker = tmpFile()
  fs.writeFileSync(blocker, 'a file, not a directory')
  const h = harness({ storeFile: path.join(blocker, 'deferred.json') })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'x', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(h.delivered.length, 0)
  assert.equal(only(h, r.id).status, 'ready')
  assert.ok(h.warnings.some(w => w.includes('in flight')))
})
