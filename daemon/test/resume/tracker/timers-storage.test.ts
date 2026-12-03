import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Stoppage } from '../../../src/resume/contract.ts'
import { addSession, block, entry, fire, HOUR, makeHost, MIN, OTHER, open, rec, SECRET, SEC, SUB, T0 } from './helpers.ts'

// ---- Timers ----

test('timers: nothing before start()', async (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 'x', state: 'armed', at: T0 + MIN })] })
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  await tr.check()
  assert.equal(h.timers.length, 0)
  assert.equal(h.everys.length, 0)
  tr.start()
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeEverys().length, 1)
  assert.equal(h.activeEverys()[0]!.ms, 15 * SEC)
})

test('timers: one only, at the nearest moment, planned again after every change', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'a', term: null })
  addSession(h, { id: 'b', term: null })
  h.sdk.add('a')
  h.sdk.add('b')
  const tr = open(h)
  tr.start()
  assert.equal(h.timers.length, 0, 'no records: no timer')
  assert.equal(h.everys.length, 0)
  tr.onBlockChange('a', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeTimers()[0]!.ms, HOUR + 60 * SEC)
  tr.onBlockChange('b', block('limit', { resetsAt: T0 + 10 * MIN }), T0)
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeTimers()[0]!.ms, 10 * MIN + 60 * SEC)
  h.time = T0 + MIN
  tr.onReply('b', T0 + MIN)
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeTimers()[0]!.ms, HOUR, 'from now')
  assert.equal(h.activeEverys().length, 1)
  assert.equal(h.everys.length, 1, 'the regular look is made once')
  tr.onReply('a', T0 + MIN)
  assert.equal(h.activeTimers().length, 0)
  assert.equal(h.activeEverys().length, 0, 'no records: the regular look is cancelled')
})

test('timers: only armed daemon records and Claude Code’s notice window count', (t) => {
  const h = makeHost(t, {
    stored: [
      entry({ sid: 'c', state: 'armed', by: 'claude', noticed: true, at: T0 + MIN }),
      entry({ sid: 'o', state: 'off', at: T0 + MIN }),
      entry({ sid: 'r', state: 'ready', at: T0 + MIN }),
      entry({ sid: 'w', state: 'off', by: 'claude', createdAt: T0 - 2 * SEC }),
    ],
  })
  const tr = open(h)
  tr.start()
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeTimers()[0]!.ms, 3050)
  assert.equal(h.activeEverys().length, 1)
})

test('timers: the delay is capped and never below 0 outside a look', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 'a', state: 'armed', at: T0 + 30 * 24 * HOUR })] })
  const tr = open(h)
  tr.start()
  assert.equal(h.activeTimers()[0]!.ms, 2_147_483_647)
  const h2 = makeHost(t, { stored: [entry({ sid: 'a', state: 'armed', at: T0 - MIN })] })
  const tr2 = open(h2)
  tr2.start()
  assert.equal(h2.activeTimers()[0]!.ms, 0)
})

test('timers: a moment already due at the end of a look gets 1,000 ms', async (t) => {
  // an armed record of a session not known yet stays due
  const h = makeHost(t, { stored: [entry({ sid: 'a', state: 'armed', at: T0 - MIN })] })
  const tr = open(h)
  tr.start()
  await tr.check()
  assert.equal(h.activeTimers().length, 1)
  assert.equal(h.activeTimers()[0]!.ms, 1000)
})

test('timers: the timer runs a look that carries on', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'a', term: null })
  h.sdk.add('a')
  const tr = open(h)
  tr.start()
  tr.onBlockChange('a', block('limit', { resetsAt: T0 }), T0)
  const tm = h.activeTimers()[0]!
  h.time = T0 + tm.ms
  await fire(tm)
  assert.equal(rec(h, 'a')!.state, 'fired')
  assert.equal(h.activeTimers().length, 0)
  // the regular look runs a look too, and removes it after 15 min
  h.time += 16 * MIN
  await fire(h.activeEverys()[0]!, true)
  assert.equal(rec(h, 'a'), undefined)
  assert.equal(h.activeEverys().length, 0)
})

// ---- forgetAll ----

test('forgetAll: nothing with no records; otherwise saved once, every one announced, timers planned', (t) => {
  {
    const h = makeHost(t)
    const tr = open(h)
    tr.forgetAll()
    assert.equal(h.saves.length, 0)
    assert.deepEqual(h.publishes, [])
  }
  const h = makeHost(t, { stored: [entry({ sid: 'a', state: 'armed', at: T0 + MIN }), entry({ sid: 'b' })] })
  const tr = open(h)
  tr.start()
  tr.forgetAll()
  assert.equal(h.saves.length, 1)
  assert.deepEqual(h.lastSaved(), [])
  assert.deepEqual(h.publishes, ['a', 'b'])
  assert.equal(h.activeTimers().length, 0)
  assert.equal(h.activeEverys().length, 0)
})

// ---- Storage ----

test('storage: loadStored is asked once; a non-array or a throw is ignored and opening never throws', (t) => {
  for (const stored of [null, undefined, {}, 'x', 7, { sid: 'a' }, true]) {
    const h = makeHost(t, { stored })
    let asked = 0
    const load = h.loadStored
    h.loadStored = () => { asked++; return load() }
    const tr = open(h)
    assert.equal(asked, 1)
    addSession(h, { id: 'a' })
    assert.equal(tr.resumeFor('a'), null)
  }
  const h = makeHost(t)
  h.loadThrows = true
  assert.doesNotThrow(() => open(h))
})

test('storage: only objects with a string sid become records, field for field', async (t) => {
  const kept = entry({ sid: 'k', state: 'armed', at: T0 + HOUR })
  const odd = { ...entry({ sid: 'o', state: 'off', resetsAt: T0 + HOUR }), future: { x: 1 } }
  const stored = [null, 3, 'k', [kept], { sid: 5 }, { nosid: true }, kept, odd]
  const h = makeHost(t, { stored })
  addSession(h, { id: 'k' })
  addSession(h, { id: 'o' })
  addSession(h, { id: 'n' })
  const tr = open(h)
  assert.equal(tr.resumeFor('k')!.condition, 'scheduled')
  assert.equal(tr.resumeFor('o')!.condition, 'inactive')
  // a change elsewhere saves the stored ones as they were
  tr.onBlockChange('n', block('on_hold'), T0)
  assert.equal(h.saves.length, 0)
  addSession(h, { id: 'n', term: null })
  h.sdk.add('n')
  tr.onBlockChange('n', block('limit', { resetsAt: T0 + HOUR }), T0)
  const saved = h.lastSaved()
  assert.deepEqual(saved.slice(0, 2), [kept, odd])
  assert.equal(saved[2]!.sid, 'n')
})

test('storage: a record written by an earlier version, missing newer fields, loads and behaves the same', async (t) => {
  const old = {
    sid: 'old-session-1234',
    providerId: SUB,
    since: T0 - HOUR,
    kind: 'limit',
    text: `limit text ${SECRET}`,
    resetsAt: T0,
    state: 'armed',
    at: T0,
    by: 'hypernova',
    why: null,
    rearms: 1,
    createdAt: T0 - HOUR,
    noticed: false,
  }
  const h = makeHost(t, { stored: [old] })
  addSession(h, { id: old.sid })
  const tr = open(h)
  assert.equal(tr.continueWords(old.sid), h.words.manual)
  assert.equal(tr.resumeFor(old.sid)!.condition, 'scheduled')
  tr.onNotice(old.sid, { kind: 'armed', autoResumeAt: null, text: 'x' }, T0 - HOUR)
  assert.equal(rec(h, old.sid)!.noticeAt, T0 - HOUR)
  assert.equal(rec(h, old.sid)!.by, 'claude')
})

test('storage: a record without noticeAt or rearms counts again from 0', async (t) => {
  const old = entry({ sid: 's1', state: 'fired', firedAt: T0 }) as Partial<Stoppage>
  delete old.rearms
  delete old.noticeAt
  const h = makeHost(t, { stored: [old] })
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  h.time = T0 + MIN
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + MIN }), T0 + SEC)
  assert.equal(rec(h, 's1')!.rearms, 1)
})

test('storage: two records of one session: the later one is kept', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'off' }), entry({ sid: 's1', state: 'armed', at: T0 + HOUR })] })
  addSession(h, { id: 's1' })
  const tr = open(h)
  assert.equal(tr.resumeFor('s1')!.condition, 'scheduled')
})

test('storage: every shape survives a restart and behaves the same', async (t) => {
  const h = makeHost(t)
  h.setSettings('{"autoContinueAtUsageLimit": true}')
  addSession(h, { id: 'sdk', term: null })
  h.sdk.add('sdk')
  addSession(h, { id: 'cc' })
  addSession(h, { id: 'pv', providerId: OTHER })
  addSession(h, { id: 'lo' })
  addSession(h, { id: 'rd' })
  h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 30 * MIN })
  const tr = open(h)
  tr.start()
  tr.onBlockChange('sdk', block('limit', { resetsAt: T0 + HOUR }), T0)
  tr.onBlockChange('cc', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR }), T0)
  tr.onBlockChange('pv', block('provider'), T0)
  h.acct = { condition: 'signed_out', beganTime: T0, cap: null }
  tr.onBlockChange('lo', block('logged_out'), T0)
  h.acct = { condition: 'fine', beganTime: null, cap: null }
  tr.onNotice('rd', { kind: 'ready', why: 'dropped', text: 'x' }, T0)
  const ids = ['sdk', 'cc', 'pv', 'lo', 'rd']
  const views = ids.map((id) => tr.resumeFor(id))
  const saved = h.lastSaved()
  assert.equal(saved.length, 5)
  // restart
  const h2 = makeHost(t, { stored: JSON.parse(JSON.stringify(saved)) })
  h2.sessions = h.sessions
  h2.sdk = h.sdk
  h2.troubles = h.troubles
  h2.acct = h.acct
  const tr2 = open(h2)
  assert.deepEqual(ids.map((id) => tr2.resumeFor(id)), views)
  assert.equal(tr2.continueWords('lo'), h.words.manualAfterLogin)
  tr2.start()
  assert.equal(h2.activeTimers()[0]!.ms, 30 * MIN + 12_500)
  h2.time = T0 + 30 * MIN + 12_500
  await tr2.check()
  assert.equal(rec(h2, 'pv')!.state, 'fired')
  assert.equal(rec(h2, 'lo')!.state, 'armed')
})

test('storage: saved and announced after every change', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  const steps: (() => unknown)[] = [
    () => tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0),
    () => tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0),
    () => tr.setAutoContinue('s1', false),
    () => tr.setAutoContinue('s1', true),
    () => tr.onBlockChange('s1', null, T0 + SEC),
    () => tr.onReply('s1', T0 + 2 * SEC),
  ]
  for (const [i, step] of steps.entries()) {
    await step()
    assert.equal(h.saves.length, i + 1)
    assert.equal(h.publishes.length, i + 1)
  }
  assert.deepEqual(h.lastSaved(), [])
})

test('storage: a failing save does not break the tracker', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  h.saveStored = () => { throw new Error('disk full') }
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(tr.resumeFor('s1')!.condition, 'scheduled')
  assert.deepEqual(h.publishes, ['s1'])
})

// ---- Logs ----

test('logs: ids only as their first 8 characters, parts are words or numbers, never a session’s words', async (t) => {
  const sid = 'abcdefgh-ijkl-mnop'
  const h = makeHost(t)
  addSession(h, { id: sid, term: null })
  h.sdk.add(sid)
  const tr = open(h)
  tr.start()
  tr.onBlockChange(sid, block('limit', { resetsAt: T0 }), T0)
  h.time = rec(h, sid)!.at!
  await tr.check()
  h.time += MIN
  tr.onBlockChange(sid, block('limit', { resetsAt: h.time }), h.time)
  tr.onBlockChange(sid, null, h.time)
  tr.onNotice(sid, { kind: 'cancelled', text: `notice ${SECRET}` }, h.time)
  tr.setLoginContinue(false)
  tr.forgetAll()
  assert.ok(h.logs.length > 3)
  assert.ok(h.logs.some((l) => l.includes('abcdefgh')))
  for (const parts of h.logs) {
    for (const p of parts) {
      assert.ok(typeof p === 'string' || typeof p === 'number')
      assert.ok(!String(p).includes(sid))
      assert.ok(!String(p).includes(SECRET))
      assert.ok(!String(p).includes(' '), 'each part is one word')
    }
  }
})

test('a host whose log, publish or isSubscription throw does not break the tracker', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null, providerId: 'weird' })
  h.sdk.add('s1')
  h.troubles.set('weird', { state: 'limited', resetsAt: T0 + MIN })
  h.isSubscription = () => { throw new Error('no idea') }
  h.publish = () => { throw new Error('no phones') }
  h.log = () => { throw new Error('no logs') }
  const tr = open(h)
  tr.onBlockChange('s1', block('provider'), T0)
  assert.equal(rec(h, 's1')!.state, 'armed', 'treated as another provider')
  assert.equal(rec(h, 's1')!.at, T0 + MIN + 12_500)
})
