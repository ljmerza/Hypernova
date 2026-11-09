import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup } from './setup.ts'
import { block, T0, SEC, MIN, HOUR, OTHER } from './fakes.ts'

test('an unknown session: nothing', () => {
  const x = setup()
  x.t.onBlockChange('nobody', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(x.w.saves.length, 0)
})

test('subscription, terminal, Claude Code armed: armed by claude, noticed', () => {
  const x = setup()
  x.addSession('s1', { term: { id: 't1' } })
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR + 5 * SEC }), T0 - SEC)
  const e = x.entry('s1')!
  assert.equal(e.state, 'armed')
  assert.equal(e.by, 'claude')
  assert.equal(e.at, T0 + HOUR + 5 * SEC)
  assert.equal(e.noticed, true)
  assert.equal(e.noticeAt, T0 - SEC)
  assert.equal(e.since, T0 - SEC)
  assert.equal(e.createdAt, T0)
  assert.deepEqual(x.w.published, ['s1'])
})

test('subscription, terminal, not armed: off by claude; far; setting', () => {
  const x = setup()
  x.addSession('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  let e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.at, e.noticed], ['off', 'claude', null, T0 + HOUR, false])

  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 25 * HOUR }), T0 + 1)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why], ['off', 'claude', 'far'])

  x.settings(JSON.stringify({ autoContinueAtUsageLimit: false, other: 1 }))
  x.t.onBlockChange('s1', block('model', { resetsAt: T0 + HOUR }), T0 + 2)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.kind], ['off', 'claude', 'setting', 'model'])
})

test("Claude Code's setting: only a strict false in valid JSON is off", () => {
  const x = setup()
  x.addSession('s1')
  const cases: [string | null, string | null][] = [
    [null, null],
    ['{bad json', null],
    ['{"autoContinueAtUsageLimit": "false"}', null],
    ['{"autoContinueAtUsageLimit": 0}', null],
    ['{"autoContinueAtUsageLimit": true}', null],
    ['{"autoContinueAtUsageLimit": false}', 'setting'],
  ]
  let at = T0
  for (const [content, why] of cases) {
    if (content !== null) x.settings(content)
    x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), ++at)
    assert.equal(x.entry('s1')!.why, why, String(content))
  }
})

test('subscription, other kinds: no entry, and an existing one goes', () => {
  const x = setup()
  x.addSession('s1')
  x.t.onBlockChange('s1', block('no_credit'), T0)
  assert.equal(x.w.saves.length, 0)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.t.onBlockChange('s1', block('no_subscription'), T0 + 1)
  assert.equal(x.entry('s1'), undefined)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 + 2)
  x.t.onBlockChange('s1', block('provider', { resetsAt: T0 + HOUR }), T0 + 3)
  assert.equal(x.entry('s1'), undefined, 'a provider block on the subscription is no entry')
})

test('subscription, SDK: model, setting, no reset, far, armed', () => {
  const x = setup()
  x.addSession('s1')
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', block('model', { resetsAt: T0 + HOUR }), T0)
  let e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.at], ['off', 'hypernova', 'no_reset', T0 + HOUR])

  x.t.onBlockChange('s1', block('limit', { resetsAt: null }), T0 + 1)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.at], ['off', 'hypernova', 'no_reset', null])

  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 25 * HOUR }), T0 + 2)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.why, e.at], ['off', 'far', T0 + 25 * HOUR])

  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 + 3)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why, e.at], ['armed', 'hypernova', null, T0 + HOUR + 60 * SEC])

  // a reset already past: the jitter counts from now
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 - HOUR }), T0 + 4)
  assert.equal(x.entry('s1')!.at, T0 + 60 * SEC)

  x.settings('{"autoContinueAtUsageLimit": false}')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0 + 5)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.by, e.why], ['off', 'hypernova', 'setting'])
})

test('another provider: limited takes the provider’s real reset; deliverable or not', () => {
  const x = setup()
  x.addSession('p1', { providerId: OTHER, term: { id: 't1' } })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + 30 * MIN })
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0)
  let e = x.entry('p1')!
  assert.deepEqual([e.state, e.by, e.resetsAt, e.at], ['armed', 'hypernova', T0 + 30 * MIN, T0 + 30 * MIN + 12500])

  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: null })
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0 + 1)
  e = x.entry('p1')!
  assert.deepEqual([e.state, e.resetsAt, e.at], ['armed', T0 + HOUR, T0 + HOUR + 12500])

  x.addSession('p2', { providerId: OTHER })
  x.t.onBlockChange('p2', block('provider', { resetsAt: T0 + HOUR }), T0)
  e = x.entry('p2')!
  assert.deepEqual([e.state, e.by, e.why, e.at], ['off', 'hypernova', null, T0 + HOUR])

  // Change 1: a terminal the host links (terminalOf) doesn't make it deliverable; only its own `term` does
  x.w.termOf.set('p2', 'shared-2')
  x.t.onBlockChange('p2', block('provider', { resetsAt: T0 + HOUR }), T0 + 1)
  assert.deepEqual([x.entry('p2')!.state, x.entry('p2')!.at], ['off', T0 + HOUR])
  x.w.sessions.get('p2')!.term = { id: 'shared-2' }
  x.t.onBlockChange('p2', block('provider', { resetsAt: T0 + HOUR }), T0 + 2)
  assert.equal(x.entry('p2')!.state, 'armed')

  x.addSession('p3', { providerId: OTHER, state: 'ended' })
  x.t.onBlockChange('p3', block('provider', { resetsAt: T0 + HOUR }), T0)
  assert.equal(x.entry('p3')!.state, 'armed')
})

test('another provider: down, credit gone, no trouble, other kinds', () => {
  const x = setup()
  x.addSession('p1', { providerId: OTHER, term: { id: 't1' } })
  x.w.trouble.set(OTHER, { state: 'down', resetsAt: T0 })
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0)
  let e = x.entry('p1')!
  assert.deepEqual([e.state, e.why, e.at], ['off', 'no_reset', null])

  for (const state of ['no_credit', 'bad_key'] as const) {
    x.w.trouble.set(OTHER, { state, resetsAt: null })
    x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0 + 1 + (state === 'bad_key' ? 1 : 0))
    e = x.entry('p1')!
    assert.deepEqual([e.state, e.at, e.why], ['hidden', null, null])
  }
  x.w.trouble.delete(OTHER)
  x.t.onBlockChange('p1', block('provider', { resetsAt: T0 + HOUR }), T0 + 5)
  assert.equal(x.entry('p1')!.state, 'hidden')

  x.t.onBlockChange('p1', block('limit', { resetsAt: T0 + HOUR }), T0 + 6)
  assert.equal(x.entry('p1'), undefined)
})

test('another provider limited, rearms over 2: repeated', async () => {
  const x = setup()
  x.addSession('p1', { providerId: OTHER, term: { id: 't1' } })
  x.w.trouble.set(OTHER, { state: 'limited', resetsAt: T0 + MIN })
  let at = T0
  const states: string[] = []
  for (let i = 0; i < 4; i++) {
    x.w.trouble.set(OTHER, { state: 'limited', resetsAt: x.w.now + MIN })
    x.t.onBlockChange('p1', block('provider', { resetsAt: x.w.now + MIN }), at)
    const e = x.entry('p1')!
    states.push(`${e.state}/${e.rearms}/${e.why}`)
    if (e.state !== 'armed') break
    x.w.now = e.at!
    x.w.trouble.set(OTHER, null)
    await x.t.check()
    assert.equal(x.entry('p1')!.state, 'fired')
    x.w.now += 2 * MIN
    at = x.w.now
  }
  assert.deepEqual(states, ['armed/0/null', 'armed/1/null', 'armed/2/null', 'off/3/repeated'])
  assert.equal(x.entry('p1')!.at, x.w.now + MIN)
})

test('the same block told more', () => {
  const x = setup()
  x.addSession('s1')
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: null }), T0)
  assert.equal(x.entry('s1')!.why, 'no_reset')
  const saves = x.w.saves.length
  x.t.onBlockChange('s1', block('limit', { resetsAt: null }), T0)
  assert.equal(x.w.saves.length, saves, 'nothing new: nothing saved')

  x.w.now += 10 * SEC
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  let e = x.entry('s1')!
  assert.deepEqual([e.state, e.at, e.resetsAt, e.createdAt], ['armed', T0 + HOUR + 60 * SEC, T0 + HOUR, T0])

  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  e = x.entry('s1')!
  assert.deepEqual([e.state, e.at], ['armed', T0 + 2 * HOUR + 60 * SEC])

  // a Claude Code entry only takes the new reset
  x.addSession('s2')
  x.t.onBlockChange('s2', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.t.onBlockChange('s2', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  e = x.entry('s2')!
  assert.deepEqual([e.state, e.by, e.resetsAt, e.at], ['off', 'claude', T0 + 2 * HOUR, T0 + HOUR])
})

test('a new block after carrying on: again within 15 minutes counts, third time repeated', async () => {
  const x = setup()
  x.addSession('s1')
  x.w.sdk.add('s1')
  const seen: string[] = []
  for (let i = 0; i < 4; i++) {
    x.t.onBlockChange('s1', block('limit', { resetsAt: x.w.now + MIN }), x.w.now)
    const e = x.entry('s1')!
    seen.push(`${e.state}/${e.rearms}/${e.why}`)
    if (e.state !== 'armed') break
    x.w.now = e.at!
    await x.t.check()
    assert.equal(x.entry('s1')!.state, 'fired')
    x.w.now += 5 * MIN
  }
  assert.deepEqual(seen, ['armed/0/null', 'armed/1/null', 'armed/2/null', 'off/3/repeated'])
  assert.equal(x.w.delivered.length, 3)
})

test('a block long after carrying on, or from before it, starts the count again', async () => {
  const x = setup()
  x.addSession('s1')
  x.w.sdk.add('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + MIN }), T0)
  x.w.now = x.entry('s1')!.at!
  await x.t.check()
  const firedAt = x.w.now
  x.w.now = firedAt + 16 * MIN
  x.t.onBlockChange('s1', block('limit', { resetsAt: x.w.now + MIN }), x.w.now)
  assert.equal(x.entry('s1')!.rearms, 0)

  x.w.now = x.entry('s1')!.at!
  await x.t.check()
  const fired2 = x.w.now
  x.w.now += MIN
  x.t.onBlockChange('s1', block('limit', { resetsAt: x.w.now + MIN }), fired2 - 2000)
  assert.equal(x.entry('s1')!.rearms, 0, 'a block from before carrying on is not "again"')
})

test('lifting: armed stays, others ready with the right why, back for a provider', () => {
  const x = setup()
  // armed stays armed
  x.addSession('a')
  x.w.sdk.add('a')
  x.t.onBlockChange('a', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.w.now += MIN
  x.t.onBlockChange('a', null, T0)
  let e = x.entry('a')!
  assert.deepEqual([e.state, e.at, e.liftedAt], ['armed', T0 + HOUR + 60 * SEC, T0 + MIN])

  // off with why setting: ready, why null
  x.addSession('b')
  x.settings('{"autoContinueAtUsageLimit": false}')
  x.t.onBlockChange('b', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.t.onBlockChange('b', null, T0)
  e = x.entry('b')!
  assert.deepEqual([e.state, e.at, e.why, e.liftedAt], ['ready', x.w.now, null, x.w.now])

  // a provider: back
  x.addSession('c', { providerId: OTHER })
  x.w.trouble.set(OTHER, { state: 'down', resetsAt: null })
  x.t.onBlockChange('c', block('provider'), T0)
  x.t.onBlockChange('c', null, T0)
  e = x.entry('c')!
  assert.deepEqual([e.state, e.why], ['ready', 'back'])

  // cancelled, repeated and exited stay
  for (const why of ['cancelled', 'repeated', 'exited'] as const) {
    x.addSession('d-' + why)
    x.t.onBlockChange('d-' + why, block('limit', { resetsAt: T0 + HOUR }), T0)
    x.t.onNotice('d-' + why, why === 'cancelled' ? { kind: 'cancelled', text: '' } : { kind: 'off', why, text: '' }, T0 + SEC)
    x.t.onBlockChange('d-' + why, null, T0)
    e = x.entry('d-' + why)!
    assert.deepEqual([e.state, e.why], ['ready', why])
  }
  assert.ok(x.w.logs.some((l) => l.includes('lifted')))
})

test('a block that no longer holds: no entry, fired or ready, or working', async () => {
  const x = setup()
  x.addSession('s1', { state: 'working' })
  x.t.onBlockChange('s1', null, T0)
  assert.equal(x.w.saves.length, 0)
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.t.onBlockChange('s1', null, T0)
  assert.equal(x.entry('s1'), undefined, 'working: the entry goes')

  x.addSession('s2')
  x.t.onNotice('s2', { kind: 'ready', why: 'slept', text: '' }, T0)
  const saves = x.w.saves.length
  x.t.onBlockChange('s2', null, T0)
  assert.equal(x.w.saves.length, saves)
})

test('a reply after the block removes the entry; one from before does not', () => {
  const x = setup()
  x.addSession('s1')
  x.t.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  x.t.onReply('s1', T0)
  assert.ok(x.entry('s1'))
  x.t.onReply('s1', T0 + 1)
  assert.equal(x.entry('s1'), undefined)
  const saves = x.w.saves.length
  x.t.onReply('s1', T0 + 2)
  x.t.onReply('nobody', T0 + 2)
  assert.equal(x.w.saves.length, saves, 'removing what is not there does nothing')
})
