import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { block, T0, SEC, MIN, HOUR, OTHER } from './fakes.ts'
import type { LimitNotice } from '../../src/resume/contract.ts'

const RESET = T0 + HOUR

/** A Claude Code entry in the given state: 'armed', 'off', or 'ready' (lifted). */
function entryIn(state: 'armed' | 'off' | 'ready') {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: RESET, autoResumeAt: state === 'armed' ? RESET + 30 * SEC : null }), T0)
  if (state === 'ready') {
    x.w.now += MIN
    x.t.onBlockChange('s1', null, T0)
    assert.equal(x.entry('s1')!.state, 'ready')
  }
  return x
}

const AT = T0 + 2 * MIN
const notices: [string, LimitNotice][] = [
  ['armed', { kind: 'armed', autoResumeAt: RESET + 45 * SEC, text: 'n' }],
  ['armed-no-time', { kind: 'armed', autoResumeAt: null, text: 'n' }],
  ['cancelled', { kind: 'cancelled', text: 'n' }],
  ['off-setting', { kind: 'off', why: 'setting', text: 'n' }],
  ['off-far', { kind: 'off', why: 'far', text: 'n' }],
  ['off-repeated', { kind: 'off', why: 'repeated', text: 'n' }],
  ['off-exited', { kind: 'off', why: 'exited', text: 'n' }],
  ['ready-slept', { kind: 'ready', why: 'slept', text: 'n' }],
  ['ready-dropped', { kind: 'ready', why: 'dropped', text: 'n' }],
  ['reset', { kind: 'reset', text: 'n' }],
]

test('every kind of notice, in each entry state', () => {
  for (const st of ['armed', 'off', 'ready'] as const) {
    for (const [name, n] of notices) {
      const x = entryIn(st)
      const lifted = st === 'ready' ? T0 + MIN : null
      x.t.onNotice('s1', n, AT)
      const e = x.entry('s1')
      const label = `${st} + ${name}`
      if (n.kind === 'reset') {
        assert.equal(e, undefined, label)
        continue
      }
      assert.ok(e, label)
      assert.equal(e.noticed, true, label)
      assert.equal(e.noticeAt, AT, label)
      const got = [e.state, e.by, e.at, e.why]
      switch (n.kind) {
        case 'armed':
          assert.deepEqual(got, ['armed', 'claude', n.autoResumeAt ?? RESET, null], label)
          break
        case 'cancelled':
          assert.deepEqual(got, lifted ? ['ready', 'claude', lifted, 'cancelled'] : ['off', 'claude', RESET, 'cancelled'], label)
          break
        case 'off':
          assert.deepEqual(got, ['off', n.why === 'exited' ? 'hypernova' : 'claude', RESET, n.why], label)
          break
        case 'ready':
          assert.deepEqual(got, ['ready', 'claude', AT, n.why], label)
          assert.equal(e.liftedAt, lifted ?? AT, label)
          break
      }
      assert.equal(x.w.published.at(-1), 's1', label)
    }
  }
})

test('old notices are ignored', () => {
  const x = entryIn('off')
  x.t.onNotice('s1', { kind: 'armed', autoResumeAt: null, text: '' }, T0 + MIN)
  const saves = x.w.saves.length
  x.t.onNotice('s1', { kind: 'cancelled', text: '' }, T0 + MIN - 1)
  assert.equal(x.w.saves.length, saves, 'older than the last notice')
  x.t.onNotice('s1', { kind: 'cancelled', text: '' }, T0 + MIN)
  assert.equal(x.entry('s1')!.why, 'cancelled', 'the same moment counts')

  const y = entryIn('off')
  y.t.onNotice('s1', { kind: 'armed', autoResumeAt: null, text: '' }, T0 - 61 * SEC)
  assert.equal(y.entry('s1')!.state, 'off', 'more than 60 s before the block')
  y.t.onNotice('s1', { kind: 'armed', autoResumeAt: null, text: '' }, T0 - 59 * SEC)
  assert.equal(y.entry('s1')!.state, 'armed', 'within 60 s before the block')
})

test('a notice for a session with no entry: only a recent ready one', () => {
  const x = setup()
  x.addSession('s1', { providerId: 'claude' })
  for (const [, n] of notices.filter(([, n]) => n.kind !== 'ready')) x.t.onNotice('s1', n, T0)
  assert.equal(x.w.saves.length, 0)

  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: 'Usage limit has reset' }, T0 - 13 * HOUR)
  assert.equal(x.w.saves.length, 0, 'over 12 hours old')
  x.t.onNotice('nobody', { kind: 'ready', why: 'slept', text: '' }, T0)
  assert.equal(x.w.saves.length, 0, 'unknown session')

  x.w.sessions.get('s1')!.state = 'working'
  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: '' }, T0)
  assert.equal(x.w.saves.length, 0, 'working')
  x.w.sessions.get('s1')!.state = 'idle'

  x.w.timelines.set('s1', [{ ts: T0 + 1, isUser: true, commandName: null }])
  x.t.onNotice('s1', { kind: 'ready', why: 'slept', text: '' }, T0)
  assert.equal(x.w.saves.length, 0, 'the person wrote after it')

  x.w.timelines.set('s1', [
    { ts: T0 + 5, isUser: false, commandName: null },
    { ts: T0 - 2 * HOUR, isUser: true, commandName: null },
  ])
  x.t.onNotice('s1', { kind: 'ready', why: 'dropped', text: 'Usage limit has reset' }, T0 - HOUR)
  assert.deepEqual(x.entry('s1'), {
    sid: 's1', providerId: 'claude', since: T0 - HOUR, kind: 'limit', text: 'Usage limit has reset', resetsAt: null,
    state: 'ready', at: T0 - HOUR, by: 'claude', why: 'dropped', rearms: 0, createdAt: T0, noticed: true,
    noticeAt: T0 - HOUR, firedAt: null, liftedAt: T0 - HOUR,
  })
  assert.equal(x.t.resumeFor('s1')!.state, 'ready')
})

test('a login entry ignores notices', () => {
  const x = setup()
  x.addSession('s1')
  x.w.account = { state: 'logged_out', since: T0 - MIN, limit: null }
  x.t.onBlockChange('s1', block('logged_out'), T0)
  const saves = x.w.saves.length
  x.t.onNotice('s1', { kind: 'reset', text: '' }, T0 + SEC)
  x.t.onNotice('s1', { kind: 'armed', autoResumeAt: null, text: '' }, T0 + SEC)
  assert.equal(x.w.saves.length, saves)
  assert.equal(x.entry('s1')!.state, 'hidden')
})

test('Change 1: an `off` notice sets `at` to the entry’s own resetsAt, not a provider limit’s current reset', () => {
  for (const why of ['setting', 'far', 'repeated', 'exited'] as const) {
    const x = setup()
    x.addSession('p1', { providerId: OTHER, term: { id: 't1' } })
    x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + 30 * MIN })
    x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0)
    assert.equal(x.entry('p1')!.resetsAt, T0 + 30 * MIN)
    // the provider's limit now says a different, later reset
    x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + 3 * HOUR })
    x.t.onNotice('p1', { kind: 'off', why, text: 'n' }, T0 + SEC)
    const e = x.entry('p1')!
    assert.deepEqual([e.state, e.at, e.why], ['off', T0 + 30 * MIN, why], why)
  }
})
