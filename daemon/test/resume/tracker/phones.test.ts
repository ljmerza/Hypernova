import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Entry, SessionFacts } from '../../../src/resume/contract.ts'
import { addSession, block, entry, HOUR, makeHost, MIN, OTHER, open, SEC, T0 } from './helpers.ts'

function one(t: Parameters<typeof makeHost>[0], e: Entry | null, s: Partial<SessionFacts> = {}) {
  const h = makeHost(t, { stored: e ? [e] : [] })
  const session = addSession(h, { id: 's1', providerId: e?.providerId, ...s })
  const tr = open(h)
  return { h, tr, session }
}

test('blockForClients: no record', (t) => {
  {
    const { tr, session } = one(t, null, { blocked: null })
    assert.equal(tr.blockForClients(session), null)
  }
  for (const kind of ['limit', 'model', 'provider'] as const) {
    const b = block(kind, { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR })
    const { tr, session } = one(t, null, { blocked: b })
    assert.deepEqual(tr.blockForClients(session), { ...b, resume: null })
  }
  for (const kind of ['no_credit', 'logged_out', 'no_subscription', 'on_hold', 'signed_in'] as const) {
    const b = block(kind)
    const { tr, session } = one(t, null, { blocked: b })
    const out = tr.blockForClients(session)
    assert.deepEqual(out, b)
    assert.equal(Object.hasOwn(out!, 'resume'), false)
  }
})

test('blockForClients: a record and a block of another kind: the block as it is', (t) => {
  const b = block('on_hold')
  const { tr, session } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR }), { blocked: b })
  assert.deepEqual(tr.blockForClients(session), b)
})

test('blockForClients: a record and a limit block: resume and autoResumeAt', (t) => {
  const b = block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + 2 * HOUR })
  {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR + MIN, resetsAt: T0 + HOUR }), { blocked: b })
    const out = tr.blockForClients(session)!
    assert.equal(out.autoResumeAt, T0 + HOUR + MIN)
    assert.deepEqual(out.resume, { state: 'armed', at: T0 + HOUR + MIN, by: 'hypernova', canCancel: true, canArm: false, why: null })
    assert.equal(out.text, b.text)
    assert.equal(out.resetsAt, T0 + HOUR)
  }
  {
    // Claude Code's record in its notice window: no view, the block's own autoResumeAt
    const { tr, session } = one(t, entry({ sid: 's1', by: 'claude', state: 'off', createdAt: T0 - 4 * SEC }), { blocked: b })
    const out = tr.blockForClients(session)!
    assert.equal(out.resume, null)
    assert.equal(out.autoResumeAt, T0 + 2 * HOUR)
  }
  {
    // Claude Code's record not yet noticed, after the window: a view, still the block's own autoResumeAt (or null)
    const { tr, session } = one(t, entry({ sid: 's1', by: 'claude', state: 'off', createdAt: T0 - 5 * SEC }), { blocked: { ...b, autoResumeAt: null } })
    const out = tr.blockForClients(session)!
    assert.equal(out.resume!.state, 'off')
    assert.equal(out.autoResumeAt, null)
  }
  {
    const { tr, session } = one(t, entry({ sid: 's1', by: 'claude', noticed: true, state: 'off', why: 'setting' }), { blocked: b })
    const out = tr.blockForClients(session)!
    assert.equal(out.resume!.why, 'setting')
    assert.equal(out.autoResumeAt, null)
  }
  for (const state of ['hidden', 'fired'] as const) {
    const { tr, session } = one(t, entry({ sid: 's1', state, at: T0 }), { blocked: b })
    const out = tr.blockForClients(session)!
    assert.equal(out.resume, null)
    assert.equal(out.autoResumeAt, null)
  }
  {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'ready', at: T0 }), { blocked: block('model') })
    assert.equal(tr.blockForClients(session)!.resume!.state, 'ready')
  }
})

test('blockForClients: a record and no block', (t) => {
  {
    const e = entry({ sid: 's1', state: 'armed', at: T0 + MIN, resetsAt: T0, kind: 'model' })
    const { tr, session } = one(t, e, { blocked: null })
    assert.deepEqual(tr.blockForClients(session), {
      kind: 'model',
      text: e.text,
      resetsAt: T0,
      autoResumeAt: T0 + MIN,
      resume: { state: 'armed', at: T0 + MIN, by: 'hypernova', canCancel: true, canArm: false, why: null },
    })
  }
  {
    const e = entry({ sid: 's1', state: 'ready', at: T0, resetsAt: T0 - MIN, why: 'slept', by: 'claude', noticed: true })
    const { tr, session } = one(t, e, { blocked: null })
    assert.deepEqual(tr.blockForClients(session), {
      kind: 'limit',
      text: e.text,
      resetsAt: T0 - MIN,
      autoResumeAt: null,
      resume: { state: 'ready', at: T0, by: 'claude', canCancel: false, canArm: false, why: 'slept' },
    })
  }
  for (const e of [
    entry({ sid: 's1', state: 'off' }),
    entry({ sid: 's1', state: 'hidden' }),
    entry({ sid: 's1', state: 'fired', firedAt: T0 }),
    entry({ sid: 's1', state: 'armed', by: 'claude', at: T0 + HOUR }),
    entry({ sid: 's1', state: 'armed', login: true, kind: 'logged_out', at: T0 + SEC }),
    entry({ sid: 's1', state: 'hidden', login: true, kind: 'logged_out' }),
  ]) {
    const { tr, session } = one(t, e, { blocked: null })
    assert.equal(tr.blockForClients(session), null, `${e.state} ${e.by}`)
  }
  {
    const e = entry({ sid: 's1', state: 'ready', at: T0, login: true, kind: 'logged_out', liftedAt: T0 })
    const { tr, session } = one(t, e, { blocked: null })
    assert.deepEqual(tr.blockForClients(session), {
      kind: 'signed_in',
      text: e.text,
      resetsAt: null,
      autoResumeAt: null,
      resume: { state: 'ready', at: T0, by: 'hypernova', canCancel: false, canArm: false, why: null },
    })
  }
})

test('resumeFor: the view when both the record and the session are known', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'armed', at: T0 + HOUR })] })
  const tr = open(h)
  assert.equal(tr.resumeFor('s1'), null, 'session unknown')
  assert.equal(tr.resumeFor('nobody'), null)
  addSession(h, { id: 's1' })
  assert.deepEqual(tr.resumeFor('s1'), { state: 'armed', at: T0 + HOUR, by: 'hypernova', canCancel: true, canArm: false, why: null })
})

test('canCancel: armed and either the daemon’s or the session has a shared terminal', (t) => {
  const cases: [Partial<Entry>, Partial<SessionFacts>, boolean][] = [
    [{ by: 'hypernova' }, { term: null }, true],
    [{ by: 'claude', noticed: true }, { term: { id: 'tty1' } }, true],
    [{ by: 'claude', noticed: true }, { term: null }, false],
    [{ by: 'claude', noticed: true }, { term: { id: '' } }, false],
  ]
  for (const [over, s, want] of cases) {
    const { tr } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR, ...over }), s)
    assert.equal(tr.resumeFor('s1')!.canCancel, want, JSON.stringify([over, s]))
    assert.equal(tr.resumeFor('s1')!.canArm, false)
  }
  for (const state of ['off', 'ready'] as const) {
    const { tr } = one(t, entry({ sid: 's1', state, at: T0 }))
    assert.equal(tr.resumeFor('s1')!.canCancel, false)
  }
})

test('canCancel and canArm: a Claude Code record with only host.terminalOf can be neither', (t) => {
  for (const state of ['armed', 'off'] as const) {
    const { h, tr } = one(t, entry({ sid: 's1', by: 'claude', noticed: true, state, at: T0 + HOUR }), { term: null })
    h.terminalFor.set('s1', 'tty-elsewhere')
    const v = tr.resumeFor('s1')!
    assert.equal(v.canCancel, false)
    assert.equal(v.canArm, false)
  }
})

test('canArm: only when off, for each case', (t) => {
  const cases: [Partial<Entry>, Partial<SessionFacts>, boolean, string][] = [
    [{ by: 'claude', noticed: true, why: null }, {}, true, 'claude with a terminal'],
    [{ by: 'claude', noticed: true, why: 'setting' }, {}, true, 'claude, setting'],
    [{ by: 'claude', noticed: true, why: 'cancelled' }, {}, true, 'claude, cancelled'],
    [{ by: 'claude', noticed: true, why: 'far' }, {}, false, 'claude far'],
    [{ by: 'claude', noticed: true }, { term: null }, false, 'claude with no terminal'],
    [{ why: 'exited', resetsAt: null }, { term: null, state: 'ended' }, true, 'exited'],
    [{ why: 'exited', resetsAt: T0 + 48 * HOUR }, { term: null }, true, 'exited, far, not deliverable'],
    [{ resetsAt: T0 + HOUR }, {}, true, 'daemon, terminal'],
    [{ resetsAt: T0 + HOUR }, { term: null }, false, 'daemon, not deliverable'],
    [{ resetsAt: T0 + HOUR }, { term: null, state: 'ended' }, true, 'daemon, ended'],
    [{ resetsAt: T0 - HOUR }, {}, true, 'daemon, reset passed'],
    [{ resetsAt: T0 + 24 * HOUR }, {}, true, 'daemon, exactly 24 h'],
    [{ resetsAt: T0 + 24 * HOUR + 1 }, {}, false, 'daemon, far'],
    [{ resetsAt: null }, {}, false, 'daemon, no reset'],
    [{ resetsAt: T0 + HOUR, why: 'no_reset' }, {}, false, 'daemon, why no_reset'],
    [{ resetsAt: T0 + HOUR, why: 'cancelled' }, {}, true, 'daemon, cancelled'],
    [{ resetsAt: T0 + HOUR, why: 'repeated' }, {}, true, 'daemon, repeated'],
  ]
  for (const [over, s, want, name] of cases) {
    const { tr } = one(t, entry({ sid: 's1', state: 'off', at: null, ...over }), s)
    assert.equal(tr.resumeFor('s1')!.canArm, want, name)
  }
  {
    // SDK sessions are deliverable
    const { h, tr } = one(t, entry({ sid: 's1', state: 'off', resetsAt: T0 + HOUR }), { term: null })
    h.sdk.add('s1')
    assert.equal(tr.resumeFor('s1')!.canArm, true)
  }
  {
    // another provider: the provider's own reset counts
    const e = entry({ sid: 's1', providerId: OTHER, kind: 'provider', state: 'off', resetsAt: null })
    const { h, tr } = one(t, e)
    assert.equal(tr.resumeFor('s1')!.canArm, false)
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + HOUR })
    assert.equal(tr.resumeFor('s1')!.canArm, true)
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 25 * HOUR })
    assert.equal(tr.resumeFor('s1')!.canArm, false)
  }
})

test('the view: hidden, fired, and Claude Code’s not noticed in the first 5 s show nothing', (t) => {
  for (const e of [
    entry({ sid: 's1', state: 'hidden' }),
    entry({ sid: 's1', state: 'fired', firedAt: T0 }),
    entry({ sid: 's1', by: 'claude', state: 'off', createdAt: T0 - 4999 }),
    entry({ sid: 's1', by: 'claude', state: 'armed', at: T0 + HOUR, createdAt: T0 }),
  ]) {
    const { tr } = one(t, e)
    assert.equal(tr.resumeFor('s1'), null)
  }
  const { tr } = one(t, entry({ sid: 's1', by: 'claude', state: 'off', createdAt: T0 - 5000 }))
  assert.equal(tr.resumeFor('s1')!.state, 'off')
})
