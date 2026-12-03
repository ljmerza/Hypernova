// Change 6: a session can carry how many pull requests wait for review.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, SESSION_KEYS } from './host.ts'
import type { ChatRecord } from '../../../src/hub/records/records.ts'

test('change 6: a record patched with 2 shows reviewPrCount: 2 in view and in the message phones get', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', {})
  const before = sessionMsgs().length
  recs.upsertSession('s1', { reviewPrCount: 2 })
  assert.equal(r.reviewPrCount, 2)
  const v = recs.view(r)
  assert.equal(v.reviewPrCount, 2)
  const msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.equal(msgs[0].chat.reviewPrCount, 2)
  // Nothing else new reaches a phone.
  for (const k of Object.keys(msgs[0].chat)) assert.ok(SESSION_KEYS.has(k) || k === 'reviewPrCount', `unexpected key ${k}`)
  assert.deepEqual(recs.listSessions()[0].reviewPrCount, 2)
})

test('change 6: patched with undefined afterwards, the key is gone and a message is sent', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', { reviewPrCount: 3 })
  const before = sessionMsgs().length
  recs.upsertSession('s1', { reviewPrCount: undefined })
  assert.ok(!('reviewPrCount' in recs.view(r)))
  const msgs = sessionMsgs().slice(before)
  assert.equal(msgs.length, 1)
  assert.ok(!('reviewPrCount' in msgs[0].chat))
})

test('change 6: 0, -1, 1.5, NaN, Infinity, "2" and null leave the key absent from the view', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', {})
  for (const bad of [0, -1, 1.5, NaN, Infinity, '2', null] as unknown[]) {
    recs.upsertSession('s1', { reviewPrCount: bad } as Partial<ChatRecord>)
    const v = recs.view(r)
    assert.ok(!('reviewPrCount' in v), `${String(bad)} should leave no key`)
  }
  for (const m of sessionMsgs()) assert.ok(!('reviewPrCount' in m.chat))
})

test('change 6: an absent-showing value after a number takes the key off with one message', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', { reviewPrCount: 1 })
  assert.equal(recs.view(r).reviewPrCount, 1)
  const before = sessionMsgs().length
  recs.upsertSession('s1', { reviewPrCount: 0 })
  assert.ok(!('reviewPrCount' in recs.view(r)))
  assert.equal(sessionMsgs().length - before, 1)
})

test('change 6: patching the same number twice sends one message, not two', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  recs.upsertSession('s1', {})
  const before = sessionMsgs().length
  recs.upsertSession('s1', { reviewPrCount: 4 })
  recs.upsertSession('s1', { reviewPrCount: 4 })
  assert.equal(sessionMsgs().length - before, 1)
})

test('change 6: a record never patched has no such key', (t) => {
  fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', { condition: 'busy' })
  assert.ok(!('reviewPrCount' in r))
  assert.ok(!('reviewPrCount' in recs.view(r)))
  for (const m of sessionMsgs()) assert.ok(!('reviewPrCount' in m.chat))
})
