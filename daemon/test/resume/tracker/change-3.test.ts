// Change 3: the names clients see. Expectations are written out here, not read from anywhere.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Stoppage, SessionFacts } from '../../../src/resume/contract.ts'
import { addSession, block, entry, fakeTty, HOUR, makeHost, MIN, open, rec, rejects, SEC, SUB, T0 } from './helpers.ts'

function one(t: Parameters<typeof makeHost>[0], e: Stoppage | null, s: Partial<SessionFacts> = {}) {
  const h = makeHost(t, { stored: e ? [e] : [] })
  const session = addSession(h, { id: 's1', ...s })
  const tr = open(h)
  return { h, tr, session }
}

const BLOCK_KEYS = ['cause', 'content', 'refillTime', 'wakeTime', 'pickUp']
const PICKUP_KEYS = ['condition', 'moment', 'actor', 'canAbort', 'canSchedule', 'because']

test('change 3: blockForClients gives exactly the new keys in order, pickUp exactly its keys in order', (t) => {
  // a record and a limit block
  {
    const b = block('limit', { resetsAt: T0 + HOUR, autoResumeAt: T0 + 2 * HOUR })
    const { tr, session } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR + MIN, resetsAt: T0 + HOUR }), { blocked: b })
    const out = tr.blockForClients(session)!
    assert.deepEqual(Object.keys(out), BLOCK_KEYS)
    assert.deepEqual(Object.keys(out.pickUp!), PICKUP_KEYS)
    assert.deepEqual(out, {
      cause: 'cap_hit',
      content: b.text,
      refillTime: T0 + HOUR,
      wakeTime: T0 + HOUR + MIN,
      pickUp: { condition: 'scheduled', moment: T0 + HOUR + MIN, actor: 'this_app', canAbort: true, canSchedule: false, because: null },
    })
  }
  // a record and no block
  {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'ready', at: T0, kind: 'provider', providerId: SUB, why: 'back' }), { blocked: null })
    const out = tr.blockForClients(session)!
    assert.deepEqual(Object.keys(out), BLOCK_KEYS)
    assert.deepEqual(Object.keys(out.pickUp!), PICKUP_KEYS)
    assert.equal(out.cause, 'backend')
    assert.equal(out.pickUp!.because, 'returned_here')
  }
  // a login record shown as signed in
  {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'ready', at: T0, login: true, kind: 'logged_out' }), { blocked: null })
    const out = tr.blockForClients(session)!
    assert.deepEqual(Object.keys(out), BLOCK_KEYS)
    assert.equal(out.cause, 'signed_in')
  }
  // no record: a limit block and a block of another kind; host-side extra fields are not passed on
  for (const b of [block('model'), block('on_hold', { resetsAt: T0 + HOUR })]) {
    const { tr, session } = one(t, null, { blocked: { ...b, extra: 'x' } as typeof b })
    const out = tr.blockForClients(session)!
    assert.deepEqual(Object.keys(out), BLOCK_KEYS)
    assert.equal(out.pickUp, null)
  }
  // resumeFor gives the same view
  {
    const { tr } = one(t, entry({ sid: 's1', state: 'off', resetsAt: T0 + HOUR, why: 'cancelled' }))
    const v = tr.resumeFor('s1')!
    assert.deepEqual(Object.keys(v), PICKUP_KEYS)
    assert.deepEqual(v, { condition: 'inactive', moment: null, actor: 'this_app', canAbort: false, canSchedule: true, because: 'called_off' })
  }
})

test('change 3: each kind word', (t) => {
  const cases: [Parameters<typeof block>[0], string][] = [
    ['limit', 'cap_hit'],
    ['model', 'llm_capped'], // Change 5
    ['provider', 'backend'],
    ['no_credit', 'credit_out'],
    ['logged_out', 'signed_out'],
    ['no_subscription', 'plan_absent'],
    ['on_hold', 'paused_now'],
    ['signed_in', 'signed_in'],
  ]
  for (const [kind, cause] of cases) {
    const { tr, session } = one(t, null, { blocked: block(kind) })
    assert.equal(tr.blockForClients(session)!.cause, cause, kind)
  }
  // with a record too
  const { tr, session } = one(t, entry({ sid: 's1', state: 'armed', at: T0 + HOUR }), { blocked: block('no_credit') })
  assert.equal(tr.blockForClients(session)!.cause, 'credit_out')
})

test('change 3: each state, who and why word, in resumeFor and in pickUp', (t) => {
  const states: [Stoppage['state'], string][] = [
    ['armed', 'scheduled'],
    ['off', 'inactive'],
    ['ready', 'due'],
  ]
  for (const [state, condition] of states) {
    const { tr, session } = one(t, entry({ sid: 's1', state, at: T0 + HOUR }), { blocked: block('limit') })
    assert.equal(tr.resumeFor('s1')!.condition, condition, state)
    assert.equal(tr.blockForClients(session)!.pickUp!.condition, condition, state)
  }
  const whos: [Stoppage['by'], string][] = [
    ['claude', 'claude'],
    ['hypernova', 'this_app'],
  ]
  for (const [by, actor] of whos) {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'off', by, noticed: true }), { blocked: block('limit') })
    assert.equal(tr.resumeFor('s1')!.actor, actor, by)
    assert.equal(tr.blockForClients(session)!.pickUp!.actor, actor, by)
  }
  const whys: [NonNullable<Stoppage['why']>, string][] = [
    ['cancelled', 'called_off'],
    ['setting', 'preference'],
    ['far', 'way_off'],
    ['repeated', 'again_said'],
    ['exited', 'quit'],
    ['slept', 'suspended'],
    ['dropped', 'discarded'],
    ['no_reset', 'no_refill'],
    ['back', 'returned_here'],
  ]
  for (const [why, because] of whys) {
    const { tr, session } = one(t, entry({ sid: 's1', state: 'ready', at: T0, why }), { blocked: block('limit') })
    assert.equal(tr.resumeFor('s1')!.because, because, why)
    assert.equal(tr.blockForClients(session)!.pickUp!.because, because, why)
  }
})

test('change 3: each renamed code where it is thrown (statuses and words unchanged)', async (t) => {
  {
    const { tr } = one(t, null)
    await rejects(tr.setAutoContinue('nobody', true), 404, 'chat_missing', 'That session no longer exists.')
    await rejects(tr.setAutoContinue('s1', true), 409, 'cap_not_hit', 'This session isn’t waiting on a limit.')
  }
  {
    const { tr } = one(t, entry({ sid: 's1', state: 'off', resetsAt: null }))
    await rejects(tr.setAutoContinue('s1', true), 409, 'cannot_carry_on', 'This session can’t carry on by itself from here.')
  }
  const claudeOff = () => entry({ sid: 's1', by: 'claude', noticed: true, state: 'off', resetsAt: T0 + HOUR, at: T0 + HOUR })
  {
    const { h, tr } = one(t, claudeOff(), { state: 'working' })
    await rejects(tr.setAutoContinue('s1', true, fakeTty()), 409, 'cap_not_hit', 'Claude is working again: the limit is over.')
    h.sessions.get('s1')!.state = 'idle'
    h.approvals.add('s1')
    await rejects(tr.setAutoContinue('s1', true, fakeTty()), 409, 'permit_open', 'Claude is waiting for your answer above. Answer it first.')
  }
  {
    // the session's term disappears between the view and the terminal lookup (see switch.test.ts)
    const { h, tr } = one(t, claudeOff())
    const s = h.sessions.get('s1')!
    let reads = 0
    Object.defineProperty(s, 'term', { get: () => (reads++ === 0 ? { id: 'tty1' } : null) })
    await rejects(tr.setAutoContinue('s1', true), 409, 'tty_missing', 'This session isn’t running in a shared terminal.')
  }
  {
    // one at a time: the second switch while the first runs
    const { tr } = one(t, claudeOff())
    const first = fakeTty()
    let release!: () => void
    const gate = new Promise<void>((r) => { release = r })
    first.sleep = () => gate
    const p = tr.setAutoContinue('s1', true, first)
    await new Promise((r) => setImmediate(r))
    await rejects(tr.setAutoContinue('s1', true, fakeTty()), 409, 'dialog_open', 'The terminal is still being changed. Try again in a moment.')
    release()
    await p.catch(() => undefined)
  }
  const failures: [string, (ft: ReturnType<typeof fakeTty>) => void, string, string, unknown][] = [
    ['working', (ft) => { ft.busy = true }, 'cap_not_hit', 'Claude is working again: the limit is over.', undefined],
    ['waiting', (ft) => { ft.menu = { title: 'Allow this?', options: ['Yes'] } }, 'dialog_open', 'Claude is showing something in the terminal. Open it to answer.', undefined],
    ['typing', (ft) => { ft.box = 'half' }, 'unsent_text', 'There’s unsent text in the terminal. Open it to finish.', { pending: 'half' }],
    ['not_available', (ft) => { ft.offerArm = false; ft.offerCancel = false }, 'cannot_carry_on', 'Claude Code doesn’t offer that for this limit.', undefined],
    ['terminal_busy', (ft) => { ft.silent = true }, 'tty_occupied', 'The terminal didn’t answer. Try again in a moment.', undefined],
    ['not_confirmed', (ft) => { ft.deaf = true }, 'ok_missing', 'Didn’t go through. Open the terminal to check.', undefined],
  ]
  for (const [name, setup, code, words, extra] of failures) {
    const { h, tr } = one(t, claudeOff())
    const ft = fakeTty()
    setup(ft)
    await rejects(tr.setAutoContinue('s1', true, ft), 409, code, words, extra)
    // the log keeps the switch's own result word
    assert.ok(h.logs.some((l) => l.includes('switch') && l.includes(name)), name)
  }
})

test('change 3: the stored file still holds today’s words after a change that saves', async (t) => {
  const { h, tr } = one(t, null, { blocked: block('limit', { resetsAt: T0 + HOUR }) })
  h.sdk.add('s1')
  tr.onBlockChange('s1', block('limit', { resetsAt: T0 + HOUR }), T0)
  let r = rec(h, 's1')!
  assert.equal(r.state, 'armed')
  assert.equal(r.by, 'hypernova')
  assert.equal(r.kind, 'limit')
  await tr.setAutoContinue('s1', false)
  r = rec(h, 's1')!
  assert.equal(r.state, 'off')
  assert.equal(r.why, 'cancelled')
  assert.deepEqual(Object.keys(r).slice(0, 4), ['sid', 'providerId', 'since', 'kind'])
  const saved = JSON.stringify(h.saves)
  for (const word of ['scheduled', 'inactive', 'this_app', 'called_off', 'cap_hit', 'condition', 'actor', 'because', 'pickUp']) {
    assert.ok(!saved.includes(word), word)
  }
})

test('change 3: the account is read in its new names', async (t) => {
  // beganTime is the sign-out moment: a block more than 60 s before it makes no login record
  {
    const { h, tr } = one(t, null)
    h.acct = { condition: 'signed_out', beganTime: T0 + MIN + 1, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0)
    assert.equal(rec(h, 's1'), undefined)
    h.acct = { condition: 'signed_out', beganTime: T0 + MIN, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0)
    assert.equal(rec(h, 's1')!.login, true)
    // capped, not on credits: the pass waits; on credits: it arms
    h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + HOUR, onCredits: false } }
    h.time = T0 + SEC
    await tr.check()
    assert.equal(rec(h, 's1')!.state, 'hidden')
    h.acct = { condition: 'capped', beganTime: null, cap: { refillTime: T0 + HOUR, onCredits: true } }
    await tr.check()
    assert.equal(rec(h, 's1')!.state, 'armed')
  }
  // today's names are no longer read: an account given as { state: 'ok' } is not known to be fine
  {
    const { h, tr } = one(t, null)
    h.acct = { condition: 'signed_out', beganTime: null, cap: null }
    tr.onBlockChange('s1', block('logged_out'), T0)
    h.acct = { state: 'ok', since: null, limit: null } as unknown as typeof h.acct
    const saves = h.saves.length
    await tr.check()
    assert.equal(h.saves.length, saves)
    assert.equal(rec(h, 's1')!.state, 'hidden')
  }
})
