process.env.TZ = 'America/New_York'

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { nextOccurrence } from '../../src/deferred/deferred.ts'
import { harness, only, HOUR, DAY } from './helpers.ts'

test('the TZ for this process is New York', () => {
  assert.equal(new Date(Date.UTC(2026, 0, 5, 17, 0)).getHours(), 12) // EST = UTC-5
})

test('occurrences across a week', async () => {
  // Monday 5 Jan 2026, 08:00 local
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'standup', when: { kind: 'repeat', days: [1, 3, 5], time: '09:30' } })
  assert.equal(r.nextAt, new Date(2026, 0, 5, 9, 30).getTime())
  await h.advance(7 * DAY)
  const at = h.delivered.map(d => new Date(d.at))
  assert.deepEqual(at.map(d => [d.getDate(), d.getHours(), d.getMinutes()]), [[5, 9, 30], [7, 9, 30], [9, 9, 30]])
  const d = only(h, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.timesSent, 3)
  assert.equal(d.nextAt, new Date(2026, 0, 12, 9, 30).getTime())
  assert.equal(h.maxTimerMs() <= DAY, true)
})

test('nextOccurrence: strictly after, same day later, and wraps the week', () => {
  const mon9 = new Date(2026, 0, 5, 9, 0).getTime()
  assert.equal(nextOccurrence([1], '09:00', mon9 - 1), mon9)
  assert.equal(nextOccurrence([1], '09:00', mon9), new Date(2026, 0, 12, 9, 0).getTime())
  assert.equal(nextOccurrence([0], '00:00', mon9), new Date(2026, 0, 11, 0, 0).getTime())
  assert.equal(nextOccurrence([6], '23:59', mon9), new Date(2026, 0, 10, 23, 59).getTime())
})

test('spring forward: a time that does not exist goes at the first valid moment after it', () => {
  // Sunday 8 March 2026: 02:00 EST -> 03:00 EDT (07:00Z)
  const sat = new Date(2026, 2, 7, 12, 0).getTime()
  assert.equal(new Date(nextOccurrence([0], '02:30', sat)!).toISOString(), '2026-03-08T07:00:00.000Z')
  assert.equal(new Date(nextOccurrence([0], '02:00', sat)!).toISOString(), '2026-03-08T07:00:00.000Z')
  // times either side are normal
  assert.equal(new Date(nextOccurrence([0], '01:59', sat)!).toISOString(), '2026-03-08T06:59:00.000Z')
  assert.equal(new Date(nextOccurrence([0], '03:00', sat)!).toISOString(), '2026-03-08T07:00:00.000Z')
  // the next week it's back to 02:30 EDT
  const after = nextOccurrence([0], '02:30', Date.parse('2026-03-08T07:00:00Z'))!
  assert.equal(new Date(after).toISOString(), '2026-03-15T06:30:00.000Z')
})

test('fall back: a time that happens twice goes once, the first time', async () => {
  // Sunday 1 Nov 2026: 02:00 EDT -> 01:00 EST. 01:30 happens at 05:30Z and 06:30Z.
  const start = Date.parse('2026-11-01T04:00:00Z') // 00:00 EDT
  const h = harness({ start })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'nightly', when: { kind: 'repeat', days: [0, 1], time: '01:30' } })
  assert.equal(new Date(r.nextAt!).toISOString(), '2026-11-01T05:30:00.000Z')
  await h.advance(DAY + 3 * HOUR)
  assert.deepEqual(h.delivered.map(d => new Date(d.at).toISOString()), [
    '2026-11-01T05:30:00.000Z',
    '2026-11-02T06:30:00.000Z', // Monday 01:30 EST
  ])
})

test('spring forward, end to end', async () => {
  const start = Date.parse('2026-03-08T05:00:00Z') // 00:00 EST
  const h = harness({ start })
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'repeat', days: [0], time: '02:15' } })
  await h.advance(6 * HOUR)
  assert.deepEqual(h.delivered.map(d => new Date(d.at).toISOString()), ['2026-03-08T07:00:00.000Z'])
})

test('occurrences that come due while held merge into one', async () => {
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.setSession('s', { needsPerson: true })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h.advance(3 * DAY)
  let d = only(h, r.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'needs_person')
  assert.equal(d.nextAt, new Date(2026, 0, 8, 9, 0).getTime())
  assert.equal(h.held.length, 1)
  h.setSession('s', { needsPerson: false })
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  d = only(h, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.timesSent, 1)
  assert.equal(d.nextAt, new Date(2026, 0, 8, 9, 0).getTime())
})

test('occurrences that come due while ready (busy session) merge into one', async () => {
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.setSession('s', { busy: true })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'hourly-ish', when: { kind: 'repeat', days: [1, 2], time: '09:00' } })
  await h.advance(2 * DAY)
  assert.equal(only(h, r.id).status, 'ready')
  h.setSession('s', { busy: false })
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
})

test('a repeat stops itself after three failures in a row; retry resumes it', async () => {
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.defaultResult = { ok: false, code: 'refused' }
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h.advance(DAY + 2 * HOUR) // Mon 9:00 and Tue 9:00 fail
  let d = only(h, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.failuresInARow, 2)
  assert.equal(d.nextAt, new Date(2026, 0, 7, 9, 0).getTime()) // waits for the next occurrence, no quick retry
  await h.advance(DAY) // Wed fails: stopped
  d = only(h, r.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'repeat_stopped')
  assert.equal(d.failuresInARow, 3)
  assert.deepEqual(h.held.map(x => x.why), ['repeat_stopped'])
  const before = h.warnings.length
  await h.advance(3 * DAY)
  assert.equal(h.warnings.length, before, 'no more attempts while stopped')
  h.defaultResult = { ok: true }
  const back = h.store.retry(r.id)
  assert.equal(back.status, 'waiting')
  assert.equal(back.failuresInARow, 0)
  await h.advance(DAY)
  d = only(h, r.id)
  assert.equal(d.timesSent, 1)
  assert.equal(d.failuresInARow, 0)
})

test('a success resets the failure count of a repeat', async () => {
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.results.push({ ok: false, code: 'error' }, { ok: false, code: 'error' }, { ok: true }, { ok: false, code: 'error' })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h.advance(4 * DAY)
  const d = only(h, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.failuresInARow, 1)
  assert.equal(d.timesSent, 1)
})

test('a sent repeat never shows as sent', async () => {
  const start = new Date(2026, 0, 5, 8, 0).getTime()
  const h = harness({ start })
  h.store.start()
  h.store.add({ sessionId: 's', text: 'daily', when: { kind: 'repeat', days: [1], time: '09:00' } })
  await h.advance(2 * HOUR)
  assert.ok(h.changes.every(list => list.every(d => d.status !== 'sent')))
})
