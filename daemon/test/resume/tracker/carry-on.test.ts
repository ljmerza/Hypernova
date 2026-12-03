import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { DeliveryOutcome, Stoppage } from '../../../src/resume/contract.ts'
import { addSession, block, entry, HOUR, makeHost, MIN, OTHER, open, rec, SEC, SUB, T0, WORDS_FOR } from './helpers.ts'

/** A daemon record armed for `at`, its session known, the clock at `at`. */
function armed(t: Parameters<typeof makeHost>[0], over: Partial<Stoppage> = {}, session: Parameters<typeof addSession>[1] = { id: 's1' }) {
  const e = entry({ sid: session.id, state: 'armed', by: 'hypernova', at: T0, resetsAt: T0 - MIN, createdAt: T0 - HOUR, since: T0 - HOUR, ...over })
  const h = makeHost(t, { stored: [e] })
  addSession(h, { providerId: e.providerId, ...session })
  h.time = T0
  const tr = open(h)
  return { h, tr }
}

test('carrying on: the words by kind, fired once only, logged with who', async (t) => {
  const cases: [Partial<Stoppage>, string][] = [
    [{ providerId: SUB, kind: 'limit' }, WORDS_FOR.afterSubscription],
    [{ providerId: OTHER, kind: 'provider' }, WORDS_FOR.afterProvider],
    [{ providerId: SUB, kind: 'logged_out', login: true }, WORDS_FOR.afterLogin],
  ]
  for (const [over, words] of cases) {
    const { h, tr } = armed(t, over)
    await tr.check()
    assert.deepEqual(h.delivered, [{ sid: 's1', text: words }])
    const r = rec(h, 's1')!
    assert.equal(r.state, 'fired')
    assert.equal(r.firedAt, T0)
    assert.ok(h.logs.some((l) => l.includes('carried_on') && l.includes('hypernova') && l.includes('s1')))
    h.time += 5 * SEC
    await tr.check()
    h.time += 5 * MIN
    await tr.check()
    assert.equal(h.delivered.length, 1, 'fired once only')
  }
})

test('carrying on: not before at', async (t) => {
  const { h, tr } = armed(t, { at: T0 + 1 })
  await tr.check()
  assert.equal(h.delivered.length, 0)
  assert.equal(h.saves.length, 0)
})

test('carrying on: too late (more than 30 minutes past at) is made ready, slept', async (t) => {
  const { h, tr } = armed(t, { at: T0 - 30 * MIN - 1 })
  await tr.check()
  const r = rec(h, 's1')!
  assert.equal(r.state, 'ready')
  assert.equal(r.why, 'slept')
  assert.equal(r.at, T0)
  assert.equal(r.liftedAt, T0)
  assert.equal(h.delivered.length, 0)
  const ok = armed(t, { at: T0 - 30 * MIN })
  await ok.tr.check()
  assert.equal(rec(ok.h, 's1')!.state, 'fired')
})

test('carrying on: too late keeps an earlier liftedAt', async (t) => {
  const { h, tr } = armed(t, { at: T0 - HOUR, liftedAt: T0 - 2 * HOUR })
  await tr.check()
  assert.equal(rec(h, 's1')!.liftedAt, T0 - 2 * HOUR)
})

test('carrying on: the subscription still limited moves at to its reset plus the spread', async (t) => {
  const { h, tr } = armed(t)
  h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + 5 * SEC + 1, onCredits: false } }
  await tr.check()
  const r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.at, T0 + 5 * SEC + 1 + 60 * SEC)
  assert.equal(h.delivered.length, 0)
})

test('carrying on: the subscription limit within 5 s, on credits, or with no reset: delivers', async (t) => {
  for (const limit of [
    { refillTime: T0 + 5 * SEC, onCredits: false },
    { refillTime: T0 + HOUR, onCredits: true },
    { refillTime: null, onCredits: false },
  ]) {
    const { h, tr } = armed(t)
    h.acct = { condition: 'capped', beganTime: null, cap: limit }
    await tr.check()
    assert.equal(h.delivered.length, 1)
  }
})

test('carrying on: another provider still limited, down, credit gone or bad key', async (t) => {
  // A `provider` record still limited is rescheduled by the look's own row before carrying on is reached
  // (its reset is then later than `at`); a record of another kind on another provider reaches these rows.
  const p = { providerId: OTHER, kind: 'limit' as const }
  for (const kind of ['limit', 'provider'] as const) {
    const { h, tr } = armed(t, { ...p, kind })
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + SEC + 1 })
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'armed')
    assert.equal(r.at, T0 + SEC + 1 + 12_500)
    assert.equal(h.delivered.length, 0)
  }
  {
    const { h, tr } = armed(t, { ...p, at: T0 - MIN })
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 - 2 * MIN })
    await tr.check()
    assert.equal(h.delivered.length, 1, 'a reset that has passed: delivers')
  }
  {
    const { h, tr } = armed(t, p)
    h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + SEC })
    await tr.check()
    assert.equal(rec(h, 's1')!.state, 'fired')
    assert.equal(h.delivered.length, 1, 'within a second: delivers')
  }
  {
    const { h, tr } = armed(t, p)
    h.troubles.set(OTHER, { state: 'down', resetsAt: null })
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'off')
    assert.equal(r.why, 'no_reset')
    assert.equal(r.at, null)
  }
  for (const state of ['no_credit', 'bad_key'] as const) {
    // the look's own provider row hides it first
    const { h, tr } = armed(t, p)
    h.troubles.set(OTHER, { state, resetsAt: null })
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'hidden')
    assert.equal(r.at, null)
    assert.equal(r.why, null)
    assert.equal(h.delivered.length, 0)
  }
})

test('carrying on: a provider record by Claude Code is not reached by the provider look row, but carrying on hides it', async (t) => {
  // a daemon record of another kind on another provider (e.g. a model block stored by an older version)
  const { h, tr } = armed(t, { providerId: OTHER, kind: 'limit' })
  h.troubles.set(OTHER, { state: 'no_credit', resetsAt: null })
  await tr.check()
  assert.equal(rec(h, 's1')!.state, 'hidden')
  assert.equal(h.delivered.length, 0)
})

test('carrying on: an approval, a menu or needs_you waits 20 s', async (t) => {
  const setups: ((h: ReturnType<typeof makeHost>) => void)[] = [
    (h) => h.approvals.add('s1'),
    (h) => { h.sessions.get('s1')!.menu = { id: 'm' } },
    (h) => { h.sessions.get('s1')!.state = 'needs_you' },
  ]
  for (const setup of setups) {
    const { h, tr } = armed(t)
    setup(h)
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.state, 'armed')
    assert.equal(r.at, T0 + 20 * SEC)
    assert.equal(h.delivered.length, 0)
  }
})

test('carrying on: each delivery outcome', async (t) => {
  const cases: [DeliveryOutcome | 'boom', (r: Stoppage | undefined) => void][] = [
    ['later', (r) => { assert.equal(r!.state, 'armed'); assert.equal(r!.at, T0 + 20 * SEC) }],
    ['owner_text', (r) => { assert.equal(r!.state, 'ready'); assert.equal(r!.why, 'dropped'); assert.equal(r!.at, T0); assert.equal(r!.liftedAt, T0) }],
    ['nowhere', (r) => { assert.equal(r!.state, 'ready'); assert.equal(r!.why, 'repeated'); assert.equal(r!.at, T0) }],
    ['strange' as DeliveryOutcome, (r) => { assert.equal(r!.state, 'armed'); assert.equal(r!.at, T0 + 20 * SEC) }],
    ['boom', (r) => { assert.equal(r!.state, 'armed'); assert.equal(r!.at, T0 + 20 * SEC) }],
  ]
  for (const [outcome, expect] of cases) {
    const { h, tr } = armed(t, { why: 'repeated' })
    h.deliverScript.push(outcome === 'boom' ? () => Promise.reject(new Error('x')) : outcome)
    await tr.check()
    expect(rec(h, 's1'))
  }
})

test('carrying on: nowhere with an earlier liftedAt keeps it', async (t) => {
  const { h, tr } = armed(t, { liftedAt: T0 - MIN })
  h.deliverScript.push('nowhere')
  await tr.check()
  assert.equal(rec(h, 's1')!.liftedAt, T0 - MIN)
  assert.equal(rec(h, 's1')!.why, null)
})

test('carrying on: a record replaced or removed during delivery is left alone', async (t) => {
  {
    const { h, tr } = armed(t)
    h.deliverScript.push(async () => {
      tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 + SEC)
      return 'sent'
    })
    await tr.check()
    const r = rec(h, 's1')!
    assert.equal(r.since, T0 + SEC)
    assert.notEqual(r.state, 'fired')
  }
  {
    const { h, tr } = armed(t)
    h.deliverScript.push(async () => {
      tr.onReply('s1', T0)
      return 'sent'
    })
    await tr.check()
    assert.equal(rec(h, 's1'), undefined)
  }
})

test('carrying on: the delivered session is the host’s session', async (t) => {
  const { h, tr } = armed(t, {}, { id: 's1', term: null, state: 'ended' })
  await tr.check()
  assert.equal(h.delivered[0]!.sid, 's1')
})
