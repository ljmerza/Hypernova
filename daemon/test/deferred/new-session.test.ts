// Change 1: a deferred message can start a new session.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { DeferredError, LIMITS, nextOccurrence } from '../../src/deferred/deferred.ts'
import type { NewSession, SessionView } from '../../src/deferred/deferred.ts'
import { harness, only, MIN, HOUR, DAY } from './helpers.ts'

function code(fn: () => unknown, c: string) {
  assert.throws(fn, (e: unknown) => e instanceof DeferredError && e.code === c)
}

const NS: NewSession = { folder: '/home/me/project', agent: 'claude', permissionMode: null, title: null }
const ns = (over: Partial<NewSession> = {}): NewSession => ({ ...NS, ...over })

/** A harness whose session() records every call. */
function watched(extra = {}) {
  const calls: string[] = []
  const h = harness({
    extra: {
      session: (id: string): SessionView => { calls.push(id); return { exists: true, busy: false, needsPerson: false, limitedUntil: null } },
      ...extra,
    },
  })
  return { h, calls }
}

// ----- validation ------------------------------------------------------------

test('add: exactly one target, or bad_target', () => {
  const h = harness()
  code(() => h.store.add({ text: 'hi', when: { kind: 'limit' } }), 'bad_target')
  code(() => h.store.add({ sessionId: 's', newSession: NS, text: 'hi', when: { kind: 'limit' } }), 'bad_target')
  // An empty sessionId on its own keeps its old code.
  code(() => h.store.add({ sessionId: '', text: 'hi', when: { kind: 'limit' } }), 'not_found')
  assert.equal(h.store.list().length, 0)
})

test('add: folder must be a non-empty absolute path, agent one of the two', () => {
  const h = harness()
  const at = { kind: 'at' as const, at: h.clock.t + HOUR }
  code(() => h.store.add({ newSession: ns({ folder: '' }), text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: ns({ folder: '   ' }), text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: ns({ folder: 'relative/dir' }), text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: ns({ agent: 'gpt' as never }), text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: ns({ title: 5 as never }), text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: 'x' as never, text: 'hi', when: at }), 'bad_target')
  code(() => h.store.add({ newSession: NS, text: '   ', when: at }), 'bad_text')
  code(() => h.store.add({ newSession: NS, text: 'hi', when: { kind: 'idle' } }), 'bad_when')
  code(() => h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t - 2 * MIN } }), 'in_the_past')
  assert.equal(h.store.list().length, 0)
})

test('add: at, repeat and limit are allowed, and the item has the new fields', () => {
  const h = harness()
  const a = h.store.add({ newSession: ns({ agent: 'codex', permissionMode: 'plan', title: 'Daily' }), text: ' standup ', when: { kind: 'at', at: h.clock.t + HOUR } })
  h.store.add({ newSession: NS, text: 'hi', when: { kind: 'repeat', days: [1, 2, 3, 4, 5], time: '10:00' } })
  h.store.add({ newSession: NS, text: 'hi', when: { kind: 'limit' } })
  assert.equal(a.sessionId, null)
  assert.deepEqual(a.newSession, { folder: '/home/me/project', agent: 'codex', permissionMode: 'plan', title: 'Daily' })
  assert.equal(a.lastSessionId, null)
  assert.equal(a.text, 'standup')
  assert.equal(h.store.list().length, 3)
  // Session items have the new fields too.
  const s = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'idle' } })
  assert.equal(s.newSession, null)
  assert.equal(s.lastSessionId, null)
})

test('add: permissionMode and title may be left out (stored as null)', () => {
  const h = harness()
  const a = h.store.add({ newSession: { folder: '/p', agent: 'claude' } as never, text: 'hi', when: { kind: 'at', at: h.clock.t + HOUR } })
  assert.deepEqual(a.newSession, { folder: '/p', agent: 'claude', permissionMode: null, title: null })
})

test('limits: 20 unfinished per folder, and they count toward the 200', () => {
  const h = harness()
  const when = { kind: 'at' as const, at: h.clock.t + HOUR }
  for (let i = 0; i < LIMITS.perSession; i++) h.store.add({ newSession: ns({ folder: '/a' }), text: `n${i}`, when })
  code(() => h.store.add({ newSession: ns({ folder: '/a' }), text: 'one more', when }), 'too_many')
  code(() => h.store.add({ newSession: ns({ folder: '/a/' }), text: 'same folder', when }), 'too_many')
  // A different folder, and sessions, are separate.
  h.store.add({ newSession: ns({ folder: '/b' }), text: 'b', when })
  h.store.add({ sessionId: 's', text: 's', when })
  // Fill up to 200 altogether.
  let n = h.store.list().length
  let f = 0
  while (n < LIMITS.total) {
    for (let i = 0; i < LIMITS.perSession && n < LIMITS.total; i++, n++) h.store.add({ newSession: ns({ folder: `/f${f}` }), text: 'x', when })
    f++
  }
  code(() => h.store.add({ newSession: ns({ folder: '/fresh' }), text: 'x', when }), 'too_many')
  code(() => h.store.add({ sessionId: 'fresh', text: 'x', when }), 'too_many')
})

// ----- edit ------------------------------------------------------------------

test('edit: newSession can change on a new-session item, but kinds cannot switch', () => {
  const h = harness()
  const when = { kind: 'at' as const, at: h.clock.t + HOUR }
  const a = h.store.add({ newSession: NS, text: 'hi', when })
  const e = h.store.edit(a.id, { newSession: ns({ folder: '/other', agent: 'codex' }) })
  assert.equal(e.newSession!.folder, '/other')
  assert.equal(e.newSession!.agent, 'codex')
  assert.equal(e.sessionId, null)
  code(() => h.store.edit(a.id, { newSession: ns({ folder: 'rel' }) }), 'bad_target')
  code(() => h.store.edit(a.id, { when: { kind: 'idle' } }), 'bad_when')
  assert.equal(only(h, a.id).newSession!.folder, '/other')
  const s = h.store.add({ sessionId: 's', text: 'hi', when })
  code(() => h.store.edit(s.id, { newSession: NS }), 'bad_target')
  assert.equal(only(h, s.id).newSession, null)
  // Text and when edit as usual.
  const e2 = h.store.edit(a.id, { text: 'new words', when: { kind: 'repeat', days: [1], time: '10:00' } })
  assert.equal(e2.text, 'new words')
  assert.equal(e2.when.kind, 'repeat')
})

test('edit: moving to a full folder is too_many', () => {
  const h = harness()
  const when = { kind: 'at' as const, at: h.clock.t + HOUR }
  for (let i = 0; i < LIMITS.perSession; i++) h.store.add({ newSession: ns({ folder: '/full' }), text: 'x', when })
  const a = h.store.add({ newSession: ns({ folder: '/other' }), text: 'x', when })
  code(() => h.store.edit(a.id, { newSession: ns({ folder: '/full' }) }), 'too_many')
  // Changing other fields while staying in a full folder is fine.
  const first = h.store.list()[0]
  h.store.edit(first.id, { newSession: ns({ folder: '/full', title: 'T' }) })
})

test('edit while being delivered is in_flight', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(h.pending.length, 1)
  code(() => h.store.edit(a.id, { newSession: ns({ title: 'x' }) }), 'in_flight')
  h.pending[0].resolve({ ok: true })
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
})

// ----- delivery --------------------------------------------------------------

test('deliver gets the new session, and ok with sessionId is stored as lastSessionId', async () => {
  const { h, calls } = watched()
  h.store.start()
  h.results.push({ ok: true, sessionId: 'started-1' })
  const a = h.store.add({ newSession: ns({ title: 'T', permissionMode: 'acceptEdits' }), text: 'go', when: { kind: 'at', at: h.clock.t + MIN } })
  await h.advance(MIN)
  assert.equal(h.delivered.length, 1)
  assert.deepEqual(
    { id: h.delivered[0].id, sessionId: h.delivered[0].sessionId, newSession: h.delivered[0].newSession, text: h.delivered[0].text },
    { id: a.id, sessionId: null, newSession: { folder: '/home/me/project', agent: 'claude', permissionMode: 'acceptEdits', title: 'T' }, text: 'go' },
  )
  const d = only(h, a.id)
  assert.equal(d.status, 'sent')
  assert.equal(d.lastSessionId, 'started-1')
  assert.equal(d.timesSent, 1)
  assert.deepEqual(calls, [], 'session() is never consulted for a new-session item')
  await h.advance(DAY)
  assert.equal(h.store.list().length, 0)
})

test('ok without sessionId leaves lastSessionId alone; a session item never gets one', async () => {
  const h = harness()
  h.store.start()
  h.results.push({ ok: true, sessionId: 'x' })
  const s = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(only(h, s.id).lastSessionId, null)
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
  assert.equal(only(h, a.id).lastSessionId, null)
})

test('every weekday at 10:00: each delivery starts its own session', async () => {
  const { h, calls } = watched()
  // Sunday 4 Jan 2026, local noon.
  h.clock.t = new Date(2026, 0, 4, 12, 0).getTime()
  let n = 0
  h.options.deliver = async item => { h.delivered.push({ ...item, at: h.clock.t }); return { ok: true, sessionId: `run-${++n}` } }
  h.store.start()
  const r = h.store.add({ newSession: NS, text: 'standup', when: { kind: 'repeat', days: [1, 2, 3, 4, 5], time: '10:00' } })
  assert.equal(r.nextAt, new Date(2026, 0, 5, 10, 0).getTime())
  await h.advance(7 * DAY)
  assert.equal(h.delivered.length, 5)
  const days = h.delivered.map(d => new Date(d.at).getDay())
  assert.deepEqual(days, [1, 2, 3, 4, 5])
  for (const d of h.delivered) assert.equal(new Date(d.at).getHours(), 10)
  const d = only(h, r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.timesSent, 5)
  assert.equal(d.lastSessionId, 'run-5')
  assert.equal(d.nextAt, nextOccurrence([1, 2, 3, 4, 5], '10:00', h.clock.t))
  assert.deepEqual(calls, [])
})

test('several due at once go one at a time, oldest first, across folders', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  const at = h.clock.t + MIN
  const a = h.store.add({ newSession: ns({ folder: '/a' }), text: 'a', when: { kind: 'at', at } })
  h.clock.t += 1
  const b = h.store.add({ newSession: ns({ folder: '/b' }), text: 'b', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '00:00' } })
  h.store.edit(b.id, { when: { kind: 'at', at } })
  h.clock.t += 1
  const c = h.store.add({ newSession: ns({ folder: '/a' }), text: 'c', when: { kind: 'at', at } })
  // A session item due at the same time goes in its own lane, unaffected.
  const s = h.store.add({ sessionId: 's', text: 's', when: { kind: 'at', at } })
  await h.advance(MIN)
  assert.deepEqual(h.pending.map(p => p.id).sort(), [a.id, s.id].sort())
  assert.equal(only(h, b.id).status, 'ready')
  assert.equal(only(h, c.id).status, 'ready')
  h.pending.find(p => p.id === a.id)!.resolve({ ok: true })
  await h.advance(0)
  assert.deepEqual(h.pending.slice(2).map(p => p.id), [b.id])
  h.pending[2].resolve({ ok: false, code: 'error' })
  await h.advance(0)
  assert.deepEqual(h.pending.slice(3).map(p => p.id), [c.id])
  h.pending[3].resolve({ ok: true })
  await h.advance(0)
  assert.equal(h.pending.length, 4)
})

test('paused: a ready new-session item stays ready until unpaused', async () => {
  const h = harness()
  h.store.start()
  h.store.pauseAll(true)
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t + MIN } })
  await h.advance(MIN)
  assert.equal(only(h, a.id).status, 'ready')
  assert.equal(h.delivered.length, 0)
  h.store.pauseAll(false)
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
})

test('account limited with a known reset: held limited, onHeld once, goes after the reset', async () => {
  const h = harness()
  h.store.start()
  const reset = h.clock.t + 3 * HOUR
  h.accountLimited.value = reset
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t + MIN } })
  await h.advance(MIN)
  let d = only(h, a.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'limited')
  assert.equal(h.held.length, 1)
  await h.advance(HOUR)
  assert.equal(h.held.length, 1, 'onHeld is not repeated by later checks')
  assert.equal(h.delivered.length, 0)
  await h.advance(2 * HOUR - MIN)
  d = only(h, a.id)
  assert.equal(d.status, 'sent')
  assert.equal(h.delivered[0].at, reset)
})

test('account limited with no known reset: limitReset() releases it', async () => {
  const h = harness()
  h.store.start()
  h.accountLimited.value = Infinity
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t } })
  await h.advance(DAY)
  assert.equal(only(h, a.id).why, 'limited')
  h.accountLimited.value = null
  h.store.limitReset()
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
})

test('a limit item is not held by the account limit; it goes at the reset', async () => {
  const h = harness()
  h.store.start()
  const reset = h.clock.t + 2 * HOUR
  h.accountLimited.value = reset
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'limit' } })
  assert.equal(a.status, 'waiting')
  assert.equal(a.nextAt, reset)
  await h.advance(2 * HOUR)
  assert.equal(only(h, a.id).status, 'sent')
  assert.equal(h.held.length, 0)
})

test('a limit item with no limit goes at once; with only nextLimitReset it waits for that', async () => {
  const h = harness()
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'now', when: { kind: 'limit' } })
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
  h.limitReset.value = h.clock.t + HOUR
  const b = h.store.add({ newSession: NS, text: 'later', when: { kind: 'limit' } })
  assert.equal(b.nextAt, h.clock.t + HOUR)
  await h.advance(HOUR)
  assert.equal(only(h, b.id).status, 'sent')
})

test('a limit item with an unknown account reset waits for limitReset()', async () => {
  const h = harness()
  h.store.start()
  h.accountLimited.value = Infinity
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'limit' } })
  await h.advance(DAY)
  assert.equal(only(h, a.id).status, 'waiting')
  h.store.limitReset()
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
})

test('the account limit does not affect items for existing sessions', async () => {
  const h = harness()
  h.store.start()
  h.accountLimited.value = h.clock.t + HOUR
  const s = h.store.add({ sessionId: 's', text: 'hi', when: { kind: 'idle' } })
  await h.advance(0)
  assert.equal(only(h, s.id).status, 'sent')
})

test('result gone: one-time failed folder_gone; repeat held folder_gone, retry resumes the schedule', async () => {
  const h = harness()
  h.defaultResult = { ok: false, code: 'gone' }
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'one', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'failed')
  assert.equal(only(h, a.id).why, 'folder_gone')
  const r = h.store.add({ newSession: NS, text: 'rep', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '23:00' } })
  const first = r.nextAt!
  await h.advance(first - h.clock.t)
  let d = only(h, r.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'folder_gone')
  assert.equal(d.nextAt, nextOccurrence([0, 1, 2, 3, 4, 5, 6], '23:00', first))
  assert.equal(h.held.length, 2)
  // It doesn't go again by itself.
  const tries = h.delivered.length
  await h.advance(3 * DAY)
  assert.equal(only(h, r.id).status, 'held')
  assert.equal(h.held.length, 2)
  h.defaultResult = { ok: true }
  d = h.store.retry(r.id)
  assert.equal(d.status, 'waiting')
  assert.equal(d.nextAt, nextOccurrence([0, 1, 2, 3, 4, 5, 6], '23:00', h.clock.t))
  assert.equal(h.delivered.length, tries)
  await h.advance(DAY)
  assert.equal(only(h, r.id).timesSent, 1)
})

for (const c of ['busy', 'needs_person', 'error', 'refused'] as const) {
  test(`result ${c} on a one-time new-session item: retries after 1, 5, 30 minutes, then fails`, async () => {
    const h = harness()
    h.defaultResult = { ok: false, code: c }
    h.store.start()
    const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t } })
    await h.advance(0)
    const t0 = h.clock.t
    let d = only(h, a.id)
    assert.equal(d.status, 'waiting')
    assert.equal(d.failuresInARow, 1)
    assert.equal(d.nextAt, t0 + MIN)
    await h.advance(MIN)
    assert.equal(only(h, a.id).nextAt, t0 + 6 * MIN)
    await h.advance(5 * MIN)
    assert.equal(only(h, a.id).nextAt, t0 + 36 * MIN)
    await h.advance(30 * MIN)
    d = only(h, a.id)
    assert.equal(d.status, 'failed')
    assert.equal(d.why, 'delivery_failed')
    assert.equal(d.failuresInARow, 4)
  })
}

test('repeat new-session item: three failures in a row stop it (repeat_stopped)', async () => {
  const h = harness()
  h.defaultResult = { ok: false, code: 'needs_person' }
  h.store.start()
  const r = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h.advance(2 * DAY + HOUR)
  assert.equal(only(h, r.id).failuresInARow, 2)
  assert.equal(only(h, r.id).status, 'waiting')
  await h.advance(DAY)
  const d = only(h, r.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'repeat_stopped')
  assert.equal(d.failuresInARow, 3)
})

test('result limited: held limited, and released by limitReset()', async () => {
  const h = harness()
  h.results.push({ ok: false, code: 'limited' })
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'held')
  assert.equal(only(h, a.id).why, 'limited')
  assert.equal(only(h, a.id).failuresInARow, 0)
  await h.advance(HOUR)
  assert.equal(only(h, a.id).status, 'held')
  h.store.limitReset()
  await h.advance(0)
  assert.equal(only(h, a.id).status, 'sent')
})

test('cancel during delivery: the result is ignored and the next item goes', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'a', when: { kind: 'at', at: h.clock.t } })
  const b = h.store.add({ newSession: NS, text: 'b', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(h.pending.length, 1)
  assert.equal(h.store.cancel(a.id), true)
  h.pending[0].resolve({ ok: false, code: 'error' })
  await h.advance(0)
  assert.equal(h.store.list().length, 1)
  assert.equal(h.pending[1].id, b.id)
})

test('onChange fires for new-session changes', async () => {
  const h = harness()
  h.store.start()
  const n0 = h.changes.length
  const a = h.store.add({ newSession: NS, text: 'hi', when: { kind: 'at', at: h.clock.t + MIN } })
  assert.equal(h.changes.length, n0 + 1)
  h.store.edit(a.id, { newSession: ns({ title: 'x' }) })
  assert.equal(h.changes.length, n0 + 2)
  assert.equal(h.changes.at(-1)![0].newSession!.title, 'x')
  h.results.push({ ok: true, sessionId: 'z' })
  await h.advance(MIN)
  assert.equal(h.changes.at(-1)![0].lastSessionId, 'z')
})

// ----- list ------------------------------------------------------------------

test('list(sessionId) returns only that session; list() returns everything', () => {
  const h = harness()
  const when = { kind: 'at' as const, at: h.clock.t + HOUR }
  const s1 = h.store.add({ sessionId: 's1', text: 'a', when })
  const n = h.store.add({ newSession: NS, text: 'b', when })
  const s2 = h.store.add({ sessionId: 's2', text: 'c', when })
  assert.deepEqual(h.store.list('s1').map(d => d.id), [s1.id])
  assert.deepEqual(h.store.list('s2').map(d => d.id), [s2.id])
  assert.deepEqual(h.store.list().map(d => d.id), [s1.id, n.id, s2.id])
})

// ----- persistence and restarts -------------------------------------------------

test('persistence: newSession and lastSessionId survive a restart', async () => {
  const h = harness()
  h.store.start()
  h.results.push({ ok: true, sessionId: 'abc' })
  const r = h.store.add({ newSession: ns({ title: 'T' }), text: 'hi', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '13:00' } })
  await h.advance(DAY)
  h.store.stop()
  const h2 = h.reopen()
  const d = only(h2, r.id)
  assert.deepEqual(d.newSession, ns({ title: 'T' }))
  assert.equal(d.lastSessionId, 'abc')
  assert.equal(d.sessionId, null)
})

test('an older store without the new fields loads with newSession and lastSessionId null', () => {
  const h = harness()
  const t = h.clock.t
  fs.writeFileSync(h.storeFile, JSON.stringify({
    version: 1, paused: false,
    items: [{
      id: 'old', sessionId: 's', text: 'hi', when: { kind: 'at', at: t + HOUR }, status: 'waiting', why: null,
      createdAt: t, updatedAt: t, nextAt: t + HOUR, lastSentAt: null, timesSent: 0, failuresInARow: 0,
    }],
  }))
  const h2 = h.reopen()
  const d = only(h2, 'old')
  assert.equal(d.sessionId, 's')
  assert.equal(d.newSession, null)
  assert.equal(d.lastSessionId, null)
  assert.equal(h2.warnings.length, 0)
})

test('a stored item with both or neither target, or idle for a new session, is dropped with a warning', () => {
  const h = harness()
  const t = h.clock.t
  const base = { text: 'hi', when: { kind: 'at', at: t + HOUR }, status: 'waiting', why: null, createdAt: t, updatedAt: t, nextAt: t + HOUR, lastSentAt: null, timesSent: 0, failuresInARow: 0 }
  fs.writeFileSync(h.storeFile, JSON.stringify({
    version: 1,
    items: [
      { ...base, id: 'both', sessionId: 's', newSession: NS },
      { ...base, id: 'neither', sessionId: null, newSession: null },
      { ...base, id: 'idle', sessionId: null, newSession: NS, when: { kind: 'idle' } },
      { ...base, id: 'good', sessionId: null, newSession: NS, lastSessionId: 'q' },
    ],
  }))
  const h2 = h.reopen()
  assert.deepEqual(h2.store.list().map(d => d.id), ['good'])
  assert.equal(only(h2, 'good').lastSessionId, 'q')
  assert.equal(h2.warnings.length, 3)
})

test('in-flight recovery: one-time held unknown_delivery (no second session); repeat waits', async () => {
  const h = harness()
  h.defaultResult = 'pending'
  h.store.start()
  const a = h.store.add({ newSession: NS, text: 'one', when: { kind: 'at', at: h.clock.t } })
  await h.advance(0)
  assert.equal(h.pending.length, 1)
  // Crash: never resolved. Restart.
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  const d = only(h2, a.id)
  assert.equal(d.status, 'held')
  assert.equal(d.why, 'unknown_delivery')
  assert.equal(h2.delivered.length + h2.pending.length, 0)
  assert.equal(h2.held.length, 1)

  const h3 = harness()
  h3.clock.t = new Date(2026, 0, 5, 8, 59).getTime()
  h3.defaultResult = 'pending'
  h3.store.start()
  const r = h3.store.add({ newSession: NS, text: 'rep', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '09:00' } })
  await h3.advance(MIN)
  assert.equal(h3.pending.length, 1)
  const h4 = h3.reopen()
  h4.store.start()
  await h4.advance(0)
  const e = only(h4, r.id)
  assert.equal(e.status, 'waiting')
  assert.equal(e.nextAt, new Date(2026, 0, 6, 9, 0).getTime())
  assert.equal(h4.pending.length, 0)
})

test('missed while off: an at up to 12 hours late goes; longer is held missed; a repeat does not catch up', async () => {
  const h = harness()
  const late = h.store.add({ newSession: NS, text: 'late', when: { kind: 'at', at: h.clock.t + HOUR } })
  const old = h.store.add({ newSession: NS, text: 'old', when: { kind: 'at', at: h.clock.t + MIN } })
  const rep = h.store.add({ newSession: NS, text: 'rep', when: { kind: 'repeat', days: [0, 1, 2, 3, 4, 5, 6], time: '00:00' } })
  h.store.flush()
  h.jump(h.clock.t + 13 * HOUR)
  const h2 = h.reopen()
  h2.store.start()
  await h2.advance(0)
  assert.equal(only(h2, late.id).status, 'sent')
  assert.equal(only(h2, old.id).status, 'held')
  assert.equal(only(h2, old.id).why, 'missed')
  assert.equal(only(h2, rep.id).status, 'waiting')
  assert.ok(only(h2, rep.id).nextAt! > h2.clock.t)
  assert.deepEqual(h2.delivered.map(d => d.id), [late.id])
})
