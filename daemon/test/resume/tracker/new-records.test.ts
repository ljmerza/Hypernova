import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, block, HOUR, makeHost, MIN, OTHER, open, rec, SEC, SUB, T0 } from './helpers.ts'

// ---- Subscription, terminal ----

test('subscription terminal: Claude Code already armed', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'sess-0001' })
  const tr = open(h)
  tr.onBlockChange('sess-0001', block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + HOUR + 2 * MIN }), T0 - 3 * SEC)
  const r = rec(h, 'sess-0001')!
  assert.equal(r.state, 'armed')
  assert.equal(r.by, 'claude')
  assert.equal(r.at, T0 + HOUR + 2 * MIN)
  assert.equal(r.noticed, true)
  assert.equal(r.noticeAt, T0 - 3 * SEC)
  assert.equal(r.since, T0 - 3 * SEC)
  assert.equal(r.createdAt, T0)
  assert.equal(r.resetsAt, T0 + HOUR)
  assert.equal(r.providerId, SUB)
  assert.equal(r.rearms, 0)
  assert.equal(r.firedAt, null)
  assert.equal(r.liftedAt, null)
  assert.equal(r.why, null)
  assert.equal(r.kind, 'limit')
  assert.equal(r.text, block('limit').text)
  assert.equal(r.login, undefined)
  assert.deepEqual(h.publishes, ['sess-0001'])
  assert.ok(h.logs.some((l) => l.includes('armed') && l.includes('claude') && l.includes('sess-000')))
})

test('subscription terminal: off, waiting for Claude Code to say (no why)', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1' })
  const tr = open(h)
  tr.onBlockChange('s1', block('model', { resetsAt: T0 + HOUR }), T0)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.by, 'claude')
  assert.equal(r.why, null)
  assert.equal(r.at, T0 + HOUR, 'at starts as the block’s reset')
  assert.equal(r.noticed, false)
  assert.equal(r.noticeAt, 0)
})

test('subscription terminal: far when the reset is more than 24 hours ahead (even with the setting off)', (t) => {
  const h = makeHost(t)
  h.setSettings('{"autoContinueAtUsageLimit": false}')
  addSession(h, { id: 's1' })
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 24 * HOUR + 1 }), T0)
  assert.equal(rec(h, 's1')!.why, 'far')
  assert.equal(rec(h, 's1')!.by, 'claude')
  // exactly 24 hours is not far
  addSession(h, { id: 's2' })
  h.setSettings(null)
  tr.onBlockChange('s2', block('limit', { resetsAt: T0 + 24 * HOUR }), T0)
  assert.equal(rec(h, 's2')!.why, null)
})

test('subscription terminal: setting, only a strict false in valid JSON counts', (t) => {
  const cases: [string | null, 'setting' | null][] = [
    ['{"autoContinueAtUsageLimit": false}', 'setting'],
    ['{"autoContinueAtUsageLimit": false, "other": 1}', 'setting'],
    ['{"autoContinueAtUsageLimit": true}', null],
    ['{"autoContinueAtUsageLimit": "false"}', null],
    ['{"autoContinueAtUsageLimit": 0}', null],
    ['{"autoContinueAtUsageLimit": null}', null],
    ['{}', null],
    ['[false]', null],
    ['false', null],
    ['{"autoContinueAtUsageLimit": false', null],
    ['', null],
    [null, null],
  ]
  for (const [content, why] of cases) {
    const h = makeHost(t)
    h.setSettings(content)
    addSession(h, { id: 's1' })
    const tr = open(h)
    tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
    assert.equal(rec(h, 's1')!.why, why, String(content))
  }
})

test('subscription terminal: the settings path being a folder counts as on', (t) => {
  const h = makeHost(t)
  h.claudeSettingsPath = h.dir
  addSession(h, { id: 's1' })
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(rec(h, 's1')!.why, null)
})

// ---- Subscription, SDK ----

test('subscription SDK: model has no reset', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('model', { resetsAt: T0 + HOUR }), T0)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'no_reset')
  assert.equal(r.by, 'hypernova')
})

test('subscription SDK: setting off', (t) => {
  const h = makeHost(t)
  h.setSettings('{"autoContinueAtUsageLimit":false}')
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'setting')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.at, T0 + HOUR)
})

test('subscription SDK: armed with the spread (30 to 90 s after the reset, rounded)', (t) => {
  for (const [dice, spread] of [
    [0, 30 * SEC],
    [0.5, 60 * SEC],
    [0.123456789, 30 * SEC + 7407],
    [1, 90 * SEC],
  ] as const) {
    const h = makeHost(t)
    h.dice = dice
    addSession(h, { id: 's1', term: null })
    h.sdk.add('s1')
    const tr = open(h)
    tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
    const r = rec(h, 's1')!
    assert.equal(r.state, 'armed')
    assert.equal(r.by, 'hypernova')
    assert.equal(r.at, T0 + HOUR + spread)
    assert.equal(r.why, null)
    assert.ok(h.logs.some((l) => l.includes('armed') && l.includes('hypernova') && l.includes(Math.round((HOUR + spread) / 1000))))
  }
})

test('subscription SDK: a reset in the past arms from now', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 - HOUR }), T0)
  assert.equal(rec(h, 's1')!.at, T0 + 60 * SEC)
})

test('subscription SDK: no reset known', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit'), T0)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.at, null)
  assert.equal(r.why, 'no_reset')
})

test('subscription SDK: far', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 25 * HOUR }), T0)
  const r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.at, T0 + 25 * HOUR)
  assert.equal(r.why, 'far')
})

test('subscription: kinds other than limit or model make no record and drop an earlier one', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.ok(rec(h, 's1'))
  tr.onBlockChange('s1', block('provider', { resetsAt: T0 + HOUR }), T0 + SEC)
  assert.equal(rec(h, 's1'), undefined)
  assert.equal(h.publishes.length, 2)
})

// ---- Another provider ----

test('another provider limited: takes the provider’s reset and the provider spread', (t) => {
  const h = makeHost(t)
  h.dice = 0.123456789
  addSession(h, { id: 'p1', providerId: OTHER })
  h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 10 * MIN })
  const tr = open(h)
  tr.onBlockChange('p1', block('provider', { resetsAt: T0 + 50 * MIN }), T0)
  const r = rec(h, 'p1')!
  assert.equal(r.resetsAt, T0 + 10 * MIN)
  assert.equal(r.state, 'armed')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.at, T0 + 10 * MIN + 5 * SEC + 1852)
})

test('another provider limited without its own reset: the block’s', (t) => {
  for (const [dice, spread] of [[0, 5 * SEC], [1, 20 * SEC]] as const) {
    const h = makeHost(t)
    h.dice = dice
    addSession(h, { id: 'p1', providerId: OTHER })
    h.troubles.set(OTHER, { state: 'limited', resetsAt: null })
    const tr = open(h)
    tr.onBlockChange('p1', block('provider', { resetsAt: T0 + 50 * MIN }), T0)
    const r = rec(h, 'p1')!
    assert.equal(r.resetsAt, T0 + 50 * MIN)
    assert.equal(r.at, T0 + 50 * MIN + spread)
  }
})

test('another provider limited: no reset at all, or far', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'p1', providerId: OTHER })
  addSession(h, { id: 'p2', providerId: OTHER })
  h.troubles.set(OTHER, { state: 'limited', resetsAt: null })
  const tr = open(h)
  tr.onBlockChange('p1', block('provider'), T0)
  assert.equal(rec(h, 'p1')!.why, 'no_reset')
  assert.equal(rec(h, 'p1')!.state, 'off')
  tr.onBlockChange('p2', block('provider', { resetsAt: T0 + 30 * HOUR }), T0)
  assert.equal(rec(h, 'p2')!.why, 'far')
  assert.equal(rec(h, 'p2')!.at, T0 + 30 * HOUR)
})

test('another provider limited, not deliverable: off at the reset', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'p1', providerId: OTHER, term: null })
  h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 10 * MIN })
  const tr = open(h)
  tr.onBlockChange('p1', block('provider'), T0)
  const r = rec(h, 'p1')!
  assert.equal(r.state, 'off')
  assert.equal(r.at, T0 + 10 * MIN)
  assert.equal(r.why, null)
  assert.equal(r.by, 'hypernova')
})

test('another provider: deliverable as SDK or ended', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'p1', providerId: OTHER, term: null })
  addSession(h, { id: 'p2', providerId: OTHER, term: null, state: 'ended' })
  h.sdk.add('p1')
  h.troubles.set(OTHER, { state: 'limited', resetsAt: T0 + 10 * MIN })
  const tr = open(h)
  tr.onBlockChange('p1', block('provider'), T0)
  tr.onBlockChange('p2', block('provider'), T0)
  assert.equal(rec(h, 'p1')!.state, 'armed')
  assert.equal(rec(h, 'p2')!.state, 'armed')
})

test('another provider down; other trouble or none: hidden; not provider kind: none', (t) => {
  const h = makeHost(t)
  for (const id of ['d', 'c', 'k', 'n', 'x']) addSession(h, { id, providerId: OTHER })
  const tr = open(h)
  h.troubles.set(OTHER, { state: 'down', resetsAt: T0 + MIN })
  tr.onBlockChange('d', block('provider', { resetsAt: T0 + MIN }), T0)
  assert.equal(rec(h, 'd')!.state, 'off')
  assert.equal(rec(h, 'd')!.at, null)
  assert.equal(rec(h, 'd')!.why, 'no_reset')
  h.troubles.set(OTHER, { state: 'no_credit', resetsAt: null })
  tr.onBlockChange('c', block('provider', { resetsAt: T0 + MIN }), T0)
  assert.equal(rec(h, 'c')!.state, 'hidden')
  assert.equal(rec(h, 'c')!.at, null)
  h.troubles.set(OTHER, { state: 'bad_key', resetsAt: null })
  tr.onBlockChange('k', block('provider'), T0)
  assert.equal(rec(h, 'k')!.state, 'hidden')
  h.troubles.delete(OTHER)
  tr.onBlockChange('n', block('provider'), T0)
  assert.equal(rec(h, 'n')!.state, 'hidden')
  assert.equal(rec(h, 'n')!.why, null)
  tr.onBlockChange('x', block('limit', { resetsAt: T0 + MIN }), T0)
  assert.equal(rec(h, 'x'), undefined)
})

// ---- Other kinds and unknown sessions ----

test('other kinds drop any record; unknown sessions change nothing', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1' })
  const tr = open(h)
  tr.onBlockChange('nobody', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(h.saves.length, 0)
  for (const kind of ['no_credit', 'no_subscription', 'on_hold', 'signed_in'] as const) {
    tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
    assert.ok(rec(h, 's1'))
    tr.onBlockChange('s1', block(kind), T0 + SEC)
    assert.equal(rec(h, 's1'), undefined, kind)
  }
  const before = h.saves.length
  tr.onBlockChange('s1', block('on_hold'), T0 + 2 * SEC)
  assert.equal(h.saves.length, before, 'nothing to drop: nothing saved')
})

// ---- The same block again ----

test('the same block again with a new reset: kept, and a daemon armed record rescheduled', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  const saves = h.saves.length
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(h.saves.length, saves, 'the same block with the same reset: nothing')
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  const r = rec(h, 's1')!
  assert.equal(r.resetsAt, T0 + 2 * HOUR)
  assert.equal(r.at, T0 + 2 * HOUR + 60 * SEC)
  assert.equal(r.createdAt, T0)
})

test('the same block again: a no_reset daemon record gets a schedule; Claude Code’s just keeps the reset', (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  addSession(h, { id: 's2' })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit'), T0)
  assert.equal(rec(h, 's1')!.why, 'no_reset')
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  assert.equal(rec(h, 's1')!.state, 'armed')
  assert.equal(rec(h, 's1')!.at, T0 + HOUR + 60 * SEC)

  tr.onBlockChange('s2', block('limit'), T0)
  tr.onBlockChange('s2', block('limit', { resetsAt: T0 + HOUR }), T0)
  const r2 = rec(h, 's2')!
  assert.equal(r2.resetsAt, T0 + HOUR)
  assert.equal(r2.state, 'off')
  assert.equal(r2.by, 'claude')
})

test('the same block again: a daemon off record with another why keeps its state', (t) => {
  const h = makeHost(t)
  h.setSettings('{"autoContinueAtUsageLimit":false}')
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + 2 * HOUR }), T0)
  assert.equal(rec(h, 's1')!.why, 'setting')
  assert.equal(rec(h, 's1')!.state, 'off')
  assert.equal(rec(h, 's1')!.resetsAt, T0 + 2 * HOUR)
})

// ---- Again ----

async function fireOnce(h: ReturnType<typeof makeHost>, tr: ReturnType<typeof open>, sid: string, since: number): Promise<number> {
  tr.onBlockChange(sid, block('limit', { resetsAt: since }), since)
  const r = rec(h, sid)!
  assert.equal(r.state, 'armed', 'armed before firing')
  h.time = r.at!
  await tr.check()
  assert.equal(rec(h, sid)!.state, 'fired')
  return h.time
}

test('again within 15 minutes counts up to repeated on the third', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  let firedAt = await fireOnce(h, tr, 's1', T0)
  assert.equal(rec(h, 's1')!.rearms, 0)
  for (const n of [1, 2]) {
    h.time = firedAt + 2 * MIN
    firedAt = await fireOnce(h, tr, 's1', firedAt + MIN)
    assert.equal(rec(h, 's1')!.rearms, n)
  }
  h.time = firedAt + 14 * MIN
  tr.onBlockChange('s1', block('limit', { resetsAt: h.time + MIN }), firedAt - SEC)
  const r = rec(h, 's1')!
  assert.equal(r.rearms, 3)
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'repeated')
})

test('a block long after carrying on, or from before it, starts the count again', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  const firedAt = await fireOnce(h, tr, 's1', T0)
  // 15 minutes later: not again
  h.time = firedAt + 15 * MIN
  tr.onBlockChange('s1', block('limit', { resetsAt: h.time }), firedAt + MIN)
  assert.equal(rec(h, 's1')!.rearms, 0)

  const h2 = makeHost(t)
  addSession(h2, { id: 's1', term: null })
  h2.sdk.add('s1')
  const tr2 = open(h2)
  const f2 = await fireOnce(h2, tr2, 's1', T0)
  h2.time = f2 + MIN
  // a block from more than a second before the carry-on
  tr2.onBlockChange('s1', block('limit', { resetsAt: h2.time }), f2 - SEC - 1)
  assert.equal(rec(h2, 's1')!.rearms, 0)
})

test('the same since as a fired record makes a new record (counting as again)', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 's1', term: null })
  h.sdk.add('s1')
  const tr = open(h)
  const firedAt = await fireOnce(h, tr, 's1', T0 + HOUR)
  h.time = firedAt + MIN
  tr.onBlockChange('s1', block('limit', { resetsAt: firedAt }), firedAt)
  assert.equal(rec(h, 's1')!.state, 'armed')
  assert.equal(rec(h, 's1')!.rearms, 1)
})

test('another provider: again three times is repeated', async (t) => {
  const h = makeHost(t)
  addSession(h, { id: 'p1', providerId: OTHER })
  h.troubles.set(OTHER, { state: 'limited', resetsAt: null })
  const tr = open(h)
  let since = T0
  for (const n of [0, 1, 2]) {
    tr.onBlockChange('p1', block('provider', { resetsAt: since }), since)
    const r = rec(h, 'p1')!
    assert.equal(r.rearms, n)
    assert.equal(r.state, 'armed')
    h.time = r.at!
    await tr.check()
    since = h.time
    h.time += MIN
  }
  tr.onBlockChange('p1', block('provider', { resetsAt: h.time + MIN }), since)
  const r = rec(h, 'p1')!
  assert.equal(r.rearms, 3)
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'repeated')
  assert.equal(r.at, h.time + MIN)
})
