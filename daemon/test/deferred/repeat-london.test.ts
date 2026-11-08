process.env.TZ = 'Europe/London'

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { nextOccurrence } from '../../src/deferred/deferred.ts'
import { harness, HOUR, DAY } from './helpers.ts'

test('the TZ for this process is London', () => {
  assert.equal(new Date(Date.UTC(2026, 6, 1, 12, 0)).getHours(), 13) // BST = UTC+1
})

test('spring forward (29 March 2026, 01:00 GMT -> 02:00 BST)', () => {
  const sat = new Date(2026, 2, 28, 12, 0).getTime()
  assert.equal(new Date(nextOccurrence([0], '01:30', sat)!).toISOString(), '2026-03-29T01:00:00.000Z')
  assert.equal(new Date(nextOccurrence([0], '00:59', sat)!).toISOString(), '2026-03-29T00:59:00.000Z')
  assert.equal(new Date(nextOccurrence([0], '02:00', sat)!).toISOString(), '2026-03-29T01:00:00.000Z')
  assert.equal(new Date(nextOccurrence([0], '09:00', sat)!).toISOString(), '2026-03-29T08:00:00.000Z')
})

test('fall back (25 October 2026, 02:00 BST -> 01:00 GMT): goes once, the first time', async () => {
  const start = Date.parse('2026-10-24T23:00:00Z') // Sunday 00:00 BST
  const h = harness({ start })
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'repeat', days: [0], time: '01:15' } })
  await h.advance(4 * HOUR)
  assert.deepEqual(h.delivered.map(d => new Date(d.at).toISOString()), ['2026-10-25T00:15:00.000Z'])
  await h.advance(7 * DAY)
  assert.deepEqual(h.delivered.map(d => new Date(d.at).toISOString()), ['2026-10-25T00:15:00.000Z', '2026-11-01T01:15:00.000Z'])
})

test('a weekday schedule across the spring change keeps local time', async () => {
  const start = new Date(2026, 2, 23, 0, 0).getTime() // Monday before the change
  const h = harness({ start })
  h.store.start()
  h.store.add({ sessionId: 's', text: 'x', when: { kind: 'repeat', days: [1, 2, 3, 4, 5], time: '09:00' } })
  await h.advance(14 * DAY)
  assert.equal(h.delivered.length, 10)
  for (const d of h.delivered) {
    const local = new Date(d.at)
    assert.equal(local.getHours(), 9)
    assert.equal(local.getMinutes(), 0)
    assert.ok(local.getDay() >= 1 && local.getDay() <= 5)
  }
})
