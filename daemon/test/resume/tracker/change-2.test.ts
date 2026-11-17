// Change 2: every 12-hour bound means strictly more than 12 hours.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { LimitNotice } from '../../../src/resume/contract.ts'
import { addSession, entry, HOUR, makeHost, open, rec, T0 } from './helpers.ts'

const ready: LimitNotice = { kind: 'ready', why: 'slept', text: 'notice words' }

test('change 2: a record whose session isn’t known stays at exactly 12 h and goes at 12 h and 1 ms', async (t) => {
  const h = makeHost(t, {
    stored: [
      entry({ sid: 'a', createdAt: T0, liftedAt: null }),
      entry({ sid: 'b', createdAt: T0 - HOUR, liftedAt: T0 }),
    ],
  })
  const tr = open(h)
  h.time = T0 + 12 * HOUR
  await tr.check()
  assert.equal(h.saves.length, 0, 'both kept at exactly 12 hours')
  h.time = T0 + 12 * HOUR + 1
  await tr.check()
  assert.deepEqual(h.lastSaved(), [], 'both gone at 12 hours and 1 ms')
})

test('change 2: a ready notice with no record is taken at exactly 12 h old, not at 12 h and 1 ms', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'edge' })
  addSession(h, { id: 'past' })
  const tr = open(h)
  h.time = T0 + 12 * HOUR
  tr.onNotice('edge', ready, T0)
  const r = rec(h, 'edge')
  assert.ok(r, 'a notice exactly 12 hours old is taken')
  assert.equal(r.state, 'ready')
  assert.equal(r.at, T0)
  h.time = T0 + 12 * HOUR + 1
  const saves = h.saves.length
  tr.onNotice('past', ready, T0)
  assert.equal(rec(h, 'past'), undefined, 'a notice 12 hours and 1 ms old is ignored')
  assert.equal(h.saves.length, saves)
})
