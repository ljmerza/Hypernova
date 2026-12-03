import { test } from 'node:test'
import assert from 'node:assert/strict'
import { harness, only, MIN, HOUR } from './helpers.ts'

test('idle: met at once when the session is not busy', async () => {
  const h = harness()
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  assert.equal(only(h, r.id).status, 'sent')
  assert.equal(only(h, r.id).timesSent, 1)
  assert.equal(only(h, r.id).lastSentAt, h.clock.t)
})

test('idle: waits while busy, goes on sessionWentIdle', async () => {
  const h = harness()
  h.setSession('s', { busy: true })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'idle' } })
  assert.equal(r.status, 'waiting')
  h.store.sessionChanged('s') // anything else changing doesn't meet an idle condition
  await h.advance(HOUR)
  assert.equal(h.delivered.length, 0)
  h.setSession('s', { busy: false })
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  assert.equal(only(h, r.id).status, 'sent')
})

test('idle: only idles after it was added count; other sessions do not', async () => {
  const h = harness()
  h.setSession('s', { busy: true })
  h.store.start()
  h.store.sessionWentIdle('s')
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'idle' } })
  h.store.sessionWentIdle('other')
  await h.advance(0)
  assert.equal(only(h, r.id).status, 'waiting')
})

test('at: met at that time; while busy it waits for the session to be free', async () => {
  const h = harness()
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'later', when: { kind: 'at', at: h.clock.t + 10 * MIN } })
  assert.equal(r.nextAt, h.clock.t + 10 * MIN)
  await h.advance(9 * MIN)
  assert.equal(h.delivered.length, 0)
  h.setSession('s', { busy: true })
  await h.advance(2 * MIN)
  assert.equal(only(h, r.id).status, 'ready')
  assert.equal(h.delivered.length, 0)
  h.setSession('s', { busy: false })
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
})

test('limit: met at once when there is no limit and no known reset', async () => {
  const h = harness()
  h.store.start()
  h.store.add({ sessionId: 's', text: 'go', when: { kind: 'limit' } })
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
})

test('limit: met on limitReset when the reset time is unknown', async () => {
  const h = harness()
  h.setSession('s', { limitedUntil: Infinity })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'limit' } })
  assert.equal(r.status, 'waiting')
  assert.equal(r.nextAt, null)
  await h.advance(DATE_SPAN(3))
  assert.equal(h.delivered.length, 0)
  h.store.limitReset()
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
})

test('limit: met at the session\'s known reset time, shown in nextAt', async () => {
  const h = harness()
  const reset = h.clock.t + 2 * HOUR
  h.setSession('s', { limitedUntil: reset })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'limit' } })
  assert.equal(r.nextAt, reset)
  await h.advance(2 * HOUR - 1)
  assert.equal(h.delivered.length, 0)
  await h.advance(1)
  // the view still says limited (host lagging), but the limit kind isn't held by it
  assert.equal(h.delivered.length, 1)
})

test('limit: uses nextLimitReset() when the session gives no time', async () => {
  const h = harness()
  h.limitReset.value = h.clock.t + HOUR
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'limit' } })
  assert.equal(r.nextAt, h.clock.t + HOUR)
  await h.advance(HOUR)
  assert.equal(h.delivered.length, 1)
})

test('limit: met while busy waits for the session', async () => {
  const h = harness()
  h.setSession('s', { limitedUntil: Infinity })
  h.store.start()
  const r = h.store.add({ sessionId: 's', text: 'go', when: { kind: 'limit' } })
  h.setSession('s', { limitedUntil: null, busy: true })
  h.store.limitReset()
  await h.advance(0)
  assert.equal(only(h, r.id).status, 'ready')
  assert.equal(h.delivered.length, 0)
  h.setSession('s', { busy: false })
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
})

test('limit: an item of kind limit is not held by the session\'s limit', async () => {
  const h = harness()
  h.limitReset.value = h.clock.t + HOUR
  h.store.start()
  const lim = h.store.add({ sessionId: 's', text: 'lim', when: { kind: 'limit' } })
  h.clock.t += 1
  const other = h.store.add({ sessionId: 's', text: 'at', when: { kind: 'at', at: h.limitReset.value! } })
  // the session's view still says limited (reset time unknown) when the account's reset comes
  h.setSession('s', { limitedUntil: Infinity })
  await h.advance(HOUR)
  assert.equal(only(h, other.id).status, 'held')
  assert.equal(only(h, other.id).why, 'limited')
  assert.deepEqual(h.delivered.map(d => d.text), ['lim'])
  assert.equal(only(h, lim.id).status, 'sent')
  // the person is told once about the held one
  assert.deepEqual(h.held.map(d => d.id), [other.id])
  // a stale check while still limited doesn't send it or tell again
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.equal(only(h, other.id).status, 'held')
  assert.equal(h.held.length, 1)
  // the limit resets: it goes
  h.setSession('s', { limitedUntil: null })
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.deepEqual(h.delivered.map(d => d.text), ['lim', 'at'])
})

test('several ready for one session go one at a time, oldest first', async () => {
  const h = harness()
  h.setSession('s', { busy: true })
  h.store.start()
  const a = h.store.add({ sessionId: 's', text: 'a', when: { kind: 'idle' } })
  h.clock.t += 1
  const b = h.store.add({ sessionId: 's', text: 'b', when: { kind: 'at', at: h.clock.t } })
  h.clock.t += 1
  const c = h.store.add({ sessionId: 's', text: 'c', when: { kind: 'idle' } })
  h.store.add({ sessionId: 't', text: 'other session', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(only(h, b.id).status, 'ready')
  assert.deepEqual(h.delivered.map(d => d.text), ['other session'])

  h.setSession('s', { busy: false })
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.deepEqual(h.delivered.map(d => d.text), ['other session', 'a'])
  // the session is now working on 'a'; a stale "not busy" change doesn't release the next
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 2)
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.deepEqual(h.delivered.map(d => d.text), ['other session', 'a', 'b'])
  h.store.sessionWentIdle('s')
  await h.advance(0)
  assert.deepEqual(h.delivered.map(d => d.text), ['other session', 'a', 'b', 'c'])
  assert.equal(only(h, a.id).status, 'sent')
  assert.equal(only(h, c.id).status, 'sent')
})

test('after a send, seeing the session busy then free releases the next one', async () => {
  const h = harness()
  h.store.start()
  h.store.pauseAll(true)
  h.store.add({ sessionId: 's', text: 'a', when: { kind: 'idle' } })
  h.store.add({ sessionId: 's', text: 'b', when: { kind: 'idle' } })
  h.store.pauseAll(false)
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  h.setSession('s', { busy: true }); h.store.sessionChanged('s')
  h.setSession('s', { busy: false }); h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 2)
})

test('deliver is called once at a time per session and never twice for one item', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  h.store.add({ sessionId: 's', text: 'a', when: { kind: 'at', at: h.clock.t } })
  h.store.add({ sessionId: 's', text: 'b', when: { kind: 'at', at: h.clock.t } })
  h.store.add({ sessionId: 't', text: 'c', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.deepEqual(h.pending.map(p => p.text), ['a', 'c'])
  h.store.sessionWentIdle('s')
  h.store.sessionChanged('s')
  h.store.limitReset()
  h.store.pauseAll(true); h.store.pauseAll(false)
  await h.advance(HOUR)
  assert.deepEqual(h.pending.map(p => p.text), ['a', 'c'])
  h.pending[0].resolve({ ok: false, code: 'error' })
  await h.advance(0)
  assert.deepEqual(h.pending.map(p => p.text), ['a', 'c', 'b'])
})

test('pause: ready items stay ready; unpausing sends them', async () => {
  const h = harness()
  h.store.start()
  h.store.pauseAll(true)
  assert.equal(h.store.paused(), true)
  const a = h.store.add({ sessionId: 's', text: 'a', when: { kind: 'idle' } })
  const b = h.store.add({ sessionId: 't', text: 'b', when: { kind: 'at', at: h.clock.t + MIN } })
  await h.advance(2 * MIN)
  assert.equal(only(h, a.id).status, 'ready')
  assert.equal(only(h, b.id).status, 'ready')
  assert.equal(h.delivered.length, 0)
  h.store.pauseAll(false)
  assert.equal(h.store.paused(), false)
  await h.advance(0)
  assert.equal(h.delivered.length, 2)
})

test('a session that is gone fails its items', async () => {
  const h = harness()
  h.setSession('s', { busy: true })
  h.store.start()
  const a = h.store.add({ sessionId: 's', text: 'a', when: { kind: 'idle' } })
  const b = h.store.add({ sessionId: 's', text: 'b', when: { kind: 'at', at: h.clock.t + HOUR } })
  h.setSession('s', { exists: false })
  h.store.sessionChanged('s')
  await h.advance(0)
  for (const id of [a.id, b.id]) {
    assert.equal(only(h, id).status, 'failed')
    assert.equal(only(h, id).why, 'session_gone')
  }
  assert.equal(h.held.length, 2)
  // adding to a gone session fails it straight away
  const c = h.store.add({ sessionId: 's', text: 'c', when: { kind: 'idle' } })
  assert.equal(c.status, 'failed')
  assert.equal(h.delivered.length, 0)
})

function DATE_SPAN(n: number) { return n * 24 * HOUR }

test('if the host never reports idle after a send, a not-busy view a while later lets the next go', async () => {
  const h = harness()
  h.store.start()
  h.store.pauseAll(true)
  h.store.add({ sessionId: 's', text: 'a', when: { kind: 'idle' } })
  h.store.add({ sessionId: 's', text: 'b', when: { kind: 'idle' } })
  h.store.pauseAll(false)
  await h.advance(0)
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 1)
  await h.advance(5 * MIN)
  h.store.sessionChanged('s')
  await h.advance(0)
  assert.equal(h.delivered.length, 2)
})
