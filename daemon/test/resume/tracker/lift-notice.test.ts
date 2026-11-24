import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Entry, LimitNotice } from '../../../src/resume/contract.ts'
import { addSession, block, entry, HOUR, makeHost, MIN, OTHER, open, rec, SEC, SUB, T0 } from './helpers.ts'

// ---- Lifting (the block is gone) ----

test('lifting: an armed record stays armed with liftedAt; logged as lifted', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  h.time = T0 + MIN
  tr.onBlockChange('s1', null, h.time)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.liftedAt, T0 + MIN)
  assert.equal(r.at, T0 + HOUR + 60 * SEC)
  assert.ok(h.logs.some((l) => l.includes('lifted') && l.includes('s1')))
})

test('lifting: the others become ready at now, keeping cancelled, repeated, exited and dropping other whys', (t) => {
  const whys: [Entry['why'], Entry['why']][] = [
    ['cancelled', 'cancelled'],
    ['repeated', 'repeated'],
    ['exited', 'exited'],
    ['setting', null],
    ['far', null],
    ['no_reset', null],
    ['slept', null],
    [null, null],
  ]
  for (const [why, kept] of whys) {
    const h = makeHost(t, { stored: [entry({ sid: 's1', state: 'off', why, at: T0 + HOUR, resetsAt: T0 + HOUR })] })
    addSession(h, { id: 's1' })
    const tr = open(h)
    h.time = T0 + MIN
    tr.onBlockChange('s1', null, h.time)
    const r = rec(h, 's1')!
    assert.equal(r.state, 'ready', String(why))
    assert.equal(r.at, T0 + MIN)
    assert.equal(r.liftedAt, T0 + MIN)
    assert.equal(r.why, kept, String(why))
  }
})

test('lifting: a provider record becomes ready with back; a hidden provider record too', (t) => {
  for (const state of ['off', 'hidden'] as const) {
    const h = makeHost(t, { stored: [entry({ sid: 'p1', providerId: OTHER, kind: 'provider', state, why: 'no_reset' })] })
    addSession(h, { id: 'p1', providerId: OTHER })
    const tr = open(h)
    tr.onBlockChange('p1', null, T0)
    assert.equal(rec(h, 'p1')!.state, 'ready')
    assert.equal(rec(h, 'p1')!.why, 'back')
  }
})

test('the block gone: no record, fired or ready changes nothing; busy removes it', (t) => {
  const h = makeHost(t, {
    stored: [entry({ sid: 'f', state: 'fired', firedAt: T0 }), entry({ sid: 'r', state: 'ready', at: T0 }), entry({ sid: 'b', state: 'off' })],
  })
  addSession(h, { id: 'f' })
  addSession(h, { id: 'r' })
  addSession(h, { id: 'b', state: 'working' })
  addSession(h, { id: 'none' })
  const tr = open(h)
  tr.onBlockChange('f', null, T0)
  tr.onBlockChange('r', null, T0)
  tr.onBlockChange('none', null, T0)
  assert.equal(h.saves.length, 0)
  tr.onBlockChange('b', null, T0)
  assert.deepEqual(h.lastSaved().map((e) => e.sid), ['f', 'r'])
  assert.deepEqual(h.publishes, ['b'])
})

test('the block gone while starting removes the record too', (t) => {
  const h = makeHost(t, { stored: [entry({ sid: 'b', state: 'armed', at: T0 + HOUR })] })
  addSession(h, { id: 'b', state: 'starting' })
  const tr = open(h)
  tr.onBlockChange('b', null, T0)
  assert.equal(rec(h, 'b'), undefined)
})

// ---- Replies ----

test('a reply after the block removes the record; one from before or at it does not', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1' })
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  const saves = h.saves.length
  tr.onReply('s1', T0 - SEC)
  tr.onReply('s1', T0)
  assert.equal(h.saves.length, saves)
  tr.onReply('s1', T0 + 1)
  assert.equal(rec(h, 's1'), undefined)
  tr.onReply('nobody', T0 + 1)
})

// ---- Notices ----

function withRecord(t: Parameters<typeof makeHost>[0], over: Partial<Entry> = {}) {
  const h = makeHost(t, { stored: [entry({ sid: 's1', by: 'claude', resetsAt: T0 + HOUR, at: T0 + HOUR, ...over })] })
  addSession(h, { id: 's1', blocked: block('limit', { resetsAt: T0 + HOUR }) })
  const tr = open(h)
  return { h, tr }
}

const N = {
  armed: (autoResumeAt: number | null): LimitNotice => ({ kind: 'armed', autoResumeAt, text: 'notice words' }),
  cancelled: { kind: 'cancelled', text: 'notice words' } as LimitNotice,
  off: (why: 'setting' | 'far' | 'repeated' | 'exited'): LimitNotice => ({ kind: 'off', why, text: 'notice words' }),
  ready: (why: 'slept' | 'dropped'): LimitNotice => ({ kind: 'ready', why, text: 'notice words' }),
  reset: { kind: 'reset', text: 'notice words' } as LimitNotice,
}

const STATES: Entry['state'][] = ['armed', 'off', 'ready', 'fired', 'hidden']

test('notice reset: the record goes, in every state', (t) => {
  for (const state of STATES) {
    const { h, tr } = withRecord(t, { state })
    tr.onNotice('s1', N.reset, T0 + SEC)
    assert.equal(rec(h, 's1'), undefined, state)
    assert.deepEqual(h.publishes, ['s1'])
  }
})

test('notice armed: armed by Claude Code at its moment or else the reset', (t) => {
  for (const state of STATES) {
    const { h, tr } = withRecord(t, { state, by: 'hypernova', why: 'setting' })
    tr.onNotice('s1', N.armed(T0 + 2 * HOUR), T0 + SEC)
    const r = rec(h, 's1')!
    assert.equal(r.state, 'armed', state)
    assert.equal(r.by, 'claude')
    assert.equal(r.at, T0 + 2 * HOUR)
    assert.equal(r.why, null)
    assert.equal(r.noticed, true)
    assert.equal(r.noticeAt, T0 + SEC)
  }
  const { h, tr } = withRecord(t)
  tr.onNotice('s1', N.armed(null), T0 + SEC)
  assert.equal(rec(h, 's1')!.at, T0 + HOUR)
})

test('notice cancelled: ready if ever lifted (at liftedAt), else off at the reset', (t) => {
  for (const state of STATES) {
    const { h, tr } = withRecord(t, { state, by: 'hypernova' })
    tr.onNotice('s1', N.cancelled, T0 + SEC)
    const r = rec(h, 's1')!
    assert.equal(r.state, 'off', state)
    assert.equal(r.at, T0 + HOUR)
    assert.equal(r.why, 'cancelled')
    assert.equal(r.by, 'claude')
  }
  const { h, tr } = withRecord(t, { state: 'armed', liftedAt: T0 + 30 * SEC })
  tr.onNotice('s1', N.cancelled, T0 + MIN)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.at, T0 + 30 * SEC)
  assert.equal(r.why, 'cancelled')
})

test('notice off: off at the record’s own reset, the notice’s why; exited is the daemon’s', (t) => {
  for (const why of ['setting', 'far', 'repeated', 'exited'] as const) {
    for (const state of STATES) {
      const { h, tr } = withRecord(t, { state, at: T0 + 5 * HOUR })
      tr.onNotice('s1', N.off(why), T0 + SEC)
      const r = rec(h, 's1')!
      assert.equal(r.state, 'off')
      assert.equal(r.at, T0 + HOUR, 'the record’s own resetsAt')
      assert.equal(r.why, why)
      assert.equal(r.by, why === 'exited' ? 'hypernova' : 'claude')
    }
  }
})

test('notice ready: ready at the notice’s moment, liftedAt kept or set', (t) => {
  for (const why of ['slept', 'dropped'] as const) {
    for (const state of STATES) {
      const { h, tr } = withRecord(t, { state, by: 'hypernova' })
      tr.onNotice('s1', N.ready(why), T0 + SEC)
      const r = rec(h, 's1')!
      assert.equal(r.state, 'ready')
      assert.equal(r.at, T0 + SEC)
      assert.equal(r.why, why)
      assert.equal(r.by, 'claude')
      assert.equal(r.liftedAt, T0 + SEC)
    }
  }
  const { h, tr } = withRecord(t, { liftedAt: T0 - SEC })
  tr.onNotice('s1', N.ready('slept'), T0 + SEC)
  assert.equal(rec(h, 's1')!.liftedAt, T0 - SEC)
})

test('old notices are ignored: older than the latest taken, or more than 60 s before the record', (t) => {
  const { h, tr } = withRecord(t)
  tr.onNotice('s1', N.armed(T0 + 2 * HOUR), T0 + 10 * SEC)
  const saves = h.saves.length
  tr.onNotice('s1', N.cancelled, T0 + 9 * SEC)
  assert.equal(h.saves.length, saves)
  // the same moment again is taken
  tr.onNotice('s1', N.cancelled, T0 + 10 * SEC)
  assert.equal(rec(h, 's1')!.why, 'cancelled')

  const b = withRecord(t)
  b.tr.onNotice('s1', N.armed(null), T0 - 60 * SEC - 1)
  assert.equal(b.h.saves.length, 0)
  b.tr.onNotice('s1', N.armed(null), T0 - 60 * SEC)
  assert.equal(rec(b.h, 's1')!.state, 'armed')
})

test('login records ignore notices', (t) => {
  const { h, tr } = withRecord(t, { login: true, kind: 'logged_out', state: 'hidden', by: 'hypernova' })
  for (const n of [N.reset, N.armed(null), N.cancelled, N.off('setting'), N.ready('slept')]) tr.onNotice('s1', n, T0 + SEC)
  assert.equal(h.saves.length, 0)
})

test('a notice with no record: only a recent ready one makes a record', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', providerId: SUB })
  const tr = open(h)
  h.time = T0 + HOUR
  for (const n of [N.reset, N.armed(T0), N.cancelled, N.off('setting')]) tr.onNotice('s1', n, T0)
  assert.equal(h.saves.length, 0)
  tr.onNotice('nobody', N.ready('slept'), T0)
  assert.equal(h.saves.length, 0)
  tr.onNotice('s1', N.ready('dropped'), T0)
  assert.deepEqual(rec(h, 's1'), {
    sid: 's1',
    providerId: SUB,
    since: T0,
    kind: 'limit',
    text: 'notice words',
    resetsAt: null,
    state: 'ready',
    at: T0,
    by: 'claude',
    why: 'dropped',
    rearms: 0,
    createdAt: T0 + HOUR,
    noticed: true,
    noticeAt: T0,
    firedAt: null,
    liftedAt: T0,
  })
})

test('a ready notice with no record: not 12 hours old, not working, no later message', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'old' })
  addSession(h, { id: 'work', state: 'working' })
  addSession(h, { id: 'msg' })
  addSession(h, { id: 'msg-before' })
  addSession(h, { id: 'starting', state: 'starting' })
  h.timelines.set('msg', [{ ts: T0 + SEC, isUser: true, commandName: null }])
  h.timelines.set('msg-before', [
    { ts: T0 + 5 * SEC, isUser: false, commandName: null },
    { ts: T0, isUser: true, commandName: null },
  ])
  const tr = open(h)
  h.time = T0 + 12 * HOUR + 1
  tr.onNotice('old', N.ready('slept'), T0)
  h.time = T0 + MIN
  tr.onNotice('work', N.ready('slept'), T0)
  tr.onNotice('msg', N.ready('slept'), T0)
  assert.equal(h.saves.length, 0)
  tr.onNotice('msg-before', N.ready('slept'), T0)
  assert.ok(rec(h, 'msg-before'))
  tr.onNotice('starting', N.ready('slept'), T0)
  assert.ok(rec(h, 'starting'), 'only working counts')
  h.time = T0 + 12 * HOUR
  addSession(h, { id: 'old2' })
  tr.onNotice('old2', N.ready('slept'), T0)
  assert.ok(rec(h, 'old2'))
})

test('a notice on a Claude Code record ends its notice window', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', blocked: block('limit', { resetsAt: T0 + HOUR }) })
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(tr.resumeFor('s1'), null)
  tr.onNotice('s1', N.off('setting'), T0 + SEC)
  assert.equal(tr.resumeFor('s1')!.condition, 'inactive')
  assert.equal(tr.resumeFor('s1')!.because, 'preference')
})
