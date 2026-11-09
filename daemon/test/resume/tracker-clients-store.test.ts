import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { block, storedEntry, T0, SEC, MIN, HOUR, OTHER } from './fakes.ts'
import type { Entry } from '../../src/resume/contract.ts'

test('blockForClients: no entry', () => {
  const x = setup()
  const s = x.addSession('s1')
  assert.equal(x.t.blockForClients(s), null)
  s.blocked = block('no_credit')
  assert.equal(x.t.blockForClients(s), s.blocked, 'not limit-like: as it is')
  for (const kind of ['limit', 'model', 'provider'] as const) {
    s.blocked = block(kind, { resetsAt: T0 + HOUR })
    assert.deepEqual(x.t.blockForClients(s), { ...s.blocked, resume: null })
  }
})

test('blockForClients: with a raw block, armed by the daemon', () => {
  const x = setup()
  const raw = block('limit', { resetsAt: T0 + HOUR, autoResumeAt: null })
  const s = x.addSession('s1', { blocked: raw })
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', raw, T0)
  assert.deepEqual(x.t.blockForClients(s), {
    ...raw,
    autoResumeAt: T0 + HOUR + 60 * SEC,
    resume: { state: 'armed', at: T0 + HOUR + 60 * SEC, by: 'hypernova', canCancel: true, canArm: false, why: null },
  })
  // a non-limit-like raw block is returned as it is
  s.blocked = block('on_hold')
  assert.equal(x.t.blockForClients(s), s.blocked)
})

test('blockForClients: a Claude Code entry before and after the 5 s window', () => {
  const x = setup()
  const raw = block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR + 3 })
  const s = x.addSession('s1', { term: { id: 't1' }, blocked: raw })
  // not noticed (no autoResumeAt in what it was told), but the raw block now carries one
  x.t.onBlockChange('s1', { ...raw, autoResumeAt: null }, T0)
  assert.deepEqual(x.t.blockForClients(s), { ...raw, resume: null, autoResumeAt: T0 + HOUR + 3 })
  x.w.now = T0 + 5 * SEC
  assert.deepEqual(x.t.blockForClients(s), {
    ...raw,
    autoResumeAt: T0 + HOUR + 3,
    resume: { state: 'off', at: T0 + HOUR, by: 'claude', canCancel: false, canArm: true, why: null },
  })
  x.t.onNotice('s1', { kind: 'cancelled', text: '' }, T0 + SEC)
  assert.equal(x.t.blockForClients(s)!.autoResumeAt, null, 'noticed and not armed: null')
  x.t.onNotice('s1', { kind: 'armed', autoResumeAt: T0 + HOUR + 9, text: '' }, T0 + 2 * SEC)
  assert.deepEqual(x.t.blockForClients(s)!.resume, { state: 'armed', at: T0 + HOUR + 9, by: 'claude', canCancel: true, canArm: false, why: null })
  assert.equal(x.t.blockForClients(s)!.autoResumeAt, T0 + HOUR + 9)
  s.term = null
  assert.equal(x.t.blockForClients(s)!.resume!.canCancel, false, 'no terminal: cannot cancel')
})

test('blockForClients: with no raw block', () => {
  const x = setup()
  const s = x.addSession('s1', { blocked: null })
  x.w.sdk.add('s1')
  // armed stays shown
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR, text: 'the limit' }), T0)
  assert.deepEqual(x.t.blockForClients(s), {
    kind: 'limit', text: 'the limit', resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR + 60 * SEC,
    resume: { state: 'armed', at: T0 + HOUR + 60 * SEC, by: 'hypernova', canCancel: true, canArm: false, why: null },
  })
  // off: nothing
  x.t.onBlockChange('s1', block('model', { resetsAt: T0 + HOUR }), T0 + 1)
  assert.equal(x.t.blockForClients(s), null)
  // ready: shown, no autoResumeAt
  x.t.onBlockChange('s1', null, T0 + 1)
  assert.deepEqual(x.t.blockForClients(s), {
    kind: 'model', text: 'You hit a limit', resetsAt: T0 + HOUR, autoResumeAt: null,
    resume: { state: 'ready', at: T0, by: 'hypernova', canCancel: false, canArm: false, why: null },
  })
  // hidden or fired: nothing
  x.addSession('p1', { providerId: OTHER })
  x.t.onBlockChange('p1', block('provider'), T0)
  assert.equal(x.entry('p1')!.state, 'hidden')
  assert.equal(x.t.blockForClients(x.w.sessions.get('p1')!), null)
  assert.equal(x.t.resumeFor('p1'), null)
})

test('canArm for the daemon: deliverable, a known reset within 24 h, not no_reset', () => {
  const x = setup()
  x.addSession('p1', { providerId: OTHER })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
  x.t.onBlockChange('p1', block('provider'), T0)
  assert.equal(x.t.resumeFor('p1')!.canArm, false, 'not deliverable')
  x.w.sessions.get('p1')!.term = { id: 't' }
  assert.equal(x.t.resumeFor('p1')!.canArm, true)
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + 25 * HOUR })
  assert.equal(x.t.resumeFor('p1')!.canArm, false, 'the current reset is far')
  x.w.trouble.set(OTHER, { state: 'down', resetsAt: null })
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0 + 1)
  assert.equal(x.entry('p1')!.why, 'no_reset')
  assert.equal(x.t.resumeFor('p1')!.canArm, false, 'no_reset')
  assert.equal(x.t.resumeFor('nobody'), null)
})

test('the timer: only ever one, at the nearest moment; the sweep only while there are entries', async () => {
  const x = setup()
  assert.equal(x.w.timers.length, 0)
  x.addSession('a')
  x.addSession('b')
  x.addSession('c', { term: { id: 't' } })
  x.w.sdk.add('a')
  x.w.sdk.add('b')
  x.t.onBlockChange('a', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  assert.deepEqual(x.onceTimers().map((t) => t.ms), [2 * HOUR + 60 * SEC])
  assert.equal(x.sweeps().length, 1)
  assert.equal(x.sweeps()[0]!.ms, 15 * SEC)
  x.t.onBlockChange('b', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + HOUR + 60 * SEC])
  x.t.onBlockChange('c', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + 5050])
  assert.equal(x.sweeps().length, 1)
  x.w.now = T0 + 5050
  x.onceTimers()[0]!.fn()
  await new Promise((r) => setImmediate(r))
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + HOUR + 60 * SEC])
  x.t.forgetAll()
  assert.equal(x.onceTimers().length, 0)
  assert.equal(x.sweeps().length, 0)
  assert.deepEqual(x.lastSaved(), [])
})

test('a very far moment is capped', () => {
  const x = setup({ stored: [storedEntry({ sid: 's1', state: 'armed', at: T0 + 40 * 24 * HOUR })] })
  assert.deepEqual(x.onceTimers().map((t) => t.ms), [2147483647])
})

test('nothing but start() arms timers', () => {
  const x = setup({ noStart: true, stored: [storedEntry({ sid: 's1', state: 'armed', at: T0 + HOUR })] })
  x.addSession('s2')
  x.w.sdk.add('s2')
  x.t.onBlockChange('s2', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(x.w.timers.length, 0)
  x.t.start()
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + HOUR])
  assert.equal(x.sweeps().length, 1)
})

test('persistence: every stored shape loads and behaves as after a restart', async () => {
  const stored: Entry[] = [
    storedEntry({ sid: 'armed-1', state: 'armed', at: T0 + 30 * SEC, rearms: 1 }),
    storedEntry({ sid: 'off-1', state: 'off', why: 'cancelled', resetsAt: T0 + HOUR, at: T0 + HOUR }),
    storedEntry({ sid: 'ready-1', state: 'ready', at: T0 - HOUR, why: 'back', kind: 'provider', providerId: OTHER, liftedAt: T0 - HOUR }),
    storedEntry({ sid: 'fired-1', state: 'fired', at: T0 - MIN, firedAt: T0 - MIN }),
    storedEntry({ sid: 'hidden-1', state: 'hidden', at: null, kind: 'provider', providerId: OTHER, resetsAt: null }),
    storedEntry({ sid: 'login-1', state: 'hidden', at: null, kind: 'logged_out', resetsAt: null, login: true }),
    storedEntry({ sid: 'claude-1', state: 'armed', by: 'claude', noticed: true, noticeAt: T0 - 9 * MIN, at: T0 + HOUR }),
  ]
  const junk = [null, 3, 'x', [], { sid: 7 }, { nosid: 'a' }]
  const x = setup({ stored: [...junk, ...stored], noStart: true })
  for (const e of stored) x.addSession(e.sid, { providerId: e.providerId, blocked: block(e.kind) })
  x.w.sdk.add('armed-1')
  x.w.sessions.get('claude-1')!.term = { id: 't' }
  x.w.account = { state: 'logged_out', since: T0 - HOUR, limit: null }
  x.w.trouble.set(OTHER, { state: 'no_credit', resetsAt: null })
  x.t.start()
  assert.deepEqual(x.onceTimers().map((t) => t.due), [T0 + 30 * SEC])
  assert.deepEqual(x.t.resumeFor('off-1'), { state: 'off', at: T0 + HOUR, by: 'hypernova', canCancel: false, canArm: false, why: 'cancelled' })
  assert.equal(x.t.resumeFor('ready-1')!.why, 'back')
  assert.equal(x.t.resumeFor('fired-1'), null)
  assert.equal(x.t.resumeFor('hidden-1'), null)
  assert.equal(x.t.resumeFor('login-1'), null)
  assert.equal(x.t.continueWords('login-1'), x.host.words.manualAfterLogin)
  assert.deepEqual(x.t.resumeFor('claude-1'), { state: 'armed', at: T0 + HOUR, by: 'claude', canCancel: true, canArm: false, why: null })
  x.w.now = T0 + 30 * SEC
  await x.t.check()
  assert.deepEqual(x.w.delivered.map((d) => d.sid), ['armed-1'])
  assert.equal(x.entry('armed-1')!.state, 'fired')
  // the saved list holds the junk-free entries with exactly the A1 fields
  const fields = ['sid', 'providerId', 'since', 'kind', 'text', 'resetsAt', 'state', 'at', 'by', 'why', 'rearms', 'createdAt', 'noticed', 'noticeAt', 'firedAt', 'liftedAt']
  for (const e of x.lastSaved()) {
    const keys = Object.keys(e).filter((k) => k !== 'login').sort()
    assert.deepEqual(keys, [...fields].sort(), e.sid)
  }
  assert.deepEqual(x.lastSaved().map((e) => e.sid).sort(), stored.map((e) => e.sid).sort())
})

test('persistence: a non-array is ignored; loading never throws; saved after every change', () => {
  for (const stored of [{}, 'x', null, 42, { 0: { sid: 'a' } }]) {
    const x = setup({ stored })
    assert.equal(x.onceTimers().length + x.sweeps().length, 0)
    assert.equal(x.t.resumeFor('a'), null)
  }
  const x = setup()
  x.host.loadStored = () => {
    throw new Error('corrupt')
  }
  x.addSession('s1')
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(x.w.saves.length, 1)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  assert.equal(x.w.saves.length, 2)
  assert.equal(x.lastSaved()[0]!.resetsAt, T0 + 2 * HOUR)
  x.t.onReply('s1', T0 + 1)
  assert.equal(x.w.saves.length, 3)
  assert.deepEqual(x.lastSaved(), [])
  assert.deepEqual(x.w.published, ['s1', 's1', 's1'])
})
