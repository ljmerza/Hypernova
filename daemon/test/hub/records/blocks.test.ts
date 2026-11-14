// What stops Claude: setBlocked, reviewBlocked, blockSession, sessionHealthy, applyAccount and the resume hooks.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf } from './host.ts'
import type { Blocked, ResumeHooks } from '../../../src/hub/records/records.ts'

const limit: Blocked = { kind: 'usage_limit', text: 'Usage limit reached', resetsAt: 99_000_000, autoResumeAt: null }

function hooksLog() {
  const log: unknown[][] = []
  const h: ResumeHooks = {
    blocked: (...a) => { log.push(['blocked', ...a]) },
    replied: (...a) => { log.push(['replied', ...a]) },
    noticed: (...a) => { log.push(['noticed', ...a]) },
    view: (s) => s.blocked,
  }
  return { h, log }
}

test('setBlocked: unknown id does nothing', () => {
  const { s, recs, sent } = setup()
  recs.setBlocked('nope', limit)
  assert.equal(sent.length, 0)
  assert.equal(s.calls.length, 0)
})

test('setBlocked: a block that holds is set and the hooks hear it; one that no longer holds is not', (t) => {
  const clock = fakeClock(t)
  const { s, recs, sessionMsgs } = setup()
  const { h, log } = hooksLog()
  recs.resumeWith(h)
  const r = recs.upsertSession('s1', {})
  recs.setBlocked('s1', limit, clock.now - 10)
  assert.deepEqual(r.blocked, limit)
  assert.deepEqual(log, [['blocked', 's1', limit, clock.now - 10]])
  assert.deepEqual(s.calls.find((c) => c.fn === 'stillBlocks')!.args, [limit, 'anthropic', clock.now - 10])
  assert.deepEqual(sessionMsgs().at(-1).session.blocked, limit)
  // The same again: no change, no hook, no message.
  const n = sessionMsgs().length
  recs.setBlocked('s1', { ...limit })
  assert.equal(log.length, 1)
  assert.equal(sessionMsgs().length, n)
  // One that no longer holds clears it.
  s.stillBlocks = () => false
  recs.setBlocked('s1', { ...limit, text: 'other' })
  assert.equal(r.blocked, null)
  assert.deepEqual(log[1], ['blocked', 's1', null, clock.now])
})

test('setBlocked: a working session blocked just now is stopped: idle, no activity, lastActivityAt now', (t) => {
  const clock = fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.setState('s1', 'working', 'Thinking')
  clock.now += 5000
  const n = sessionMsgs().length
  recs.setBlocked('s1', limit, clock.now - 1000)
  assert.equal(r.state, 'idle')
  assert.equal(r.activity, null)
  assert.equal(r.lastActivityAt, clock.now)
  assert.equal(r.turnStartedAt, null)
  assert.equal(sessionMsgs().length, n + 1, 'one upsert for all of it')
  assert.equal(sessionMsgs().at(-1).session.state, 'idle')
})

test('setBlocked: the "stopped just now" rule\'s 120-second edge', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const a = recs.upsertSession('a', { state: 'working' })
  const b = recs.upsertSession('b', { state: 'working' })
  recs.setBlocked('a', limit, clock.now - 119_999)
  recs.setBlocked('b', limit, clock.now - 120_000)
  assert.equal(a.state, 'idle')
  assert.equal(b.state, 'working', 'an old block doesn\'t stop a session working now')
  assert.deepEqual(b.blocked, limit)
  // Not working (needs_you): not stopped.
  const c = recs.upsertSession('c', { state: 'needs_you' })
  recs.setBlocked('c', limit)
  assert.equal(c.state, 'needs_you')
})

test('setBlocked: the stop applies even when the block was already shown', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.setBlocked('s1', limit)
  recs.setState('s1', 'working')
  recs.setBlocked('s1', limit)
  assert.equal(r.state, 'idle')
  assert.ok(clock.now)
})

test('reviewBlocked: a block that no longer holds at its remembered time is cleared', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  const a = recs.upsertSession('a', {})
  const b = recs.upsertSession('b', { providerId: 'other' })
  recs.upsertSession('c', {})
  recs.setBlocked('a', limit, clock.now - 50)
  recs.setBlocked('b', { ...limit, kind: 'auth' }, clock.now - 70)
  const asked: unknown[][] = []
  s.stillBlocks = (bl, p, at) => { asked.push([bl.kind, p, at]); return bl.kind === 'auth' }
  recs.reviewBlocked()
  assert.equal(a.blocked, null)
  assert.deepEqual(b.blocked, { ...limit, kind: 'auth' })
  assert.deepEqual(asked.slice(0, 2), [['usage_limit', 'anthropic', clock.now - 50], ['auth', 'other', clock.now - 70]])
  // A block set by hand (no remembered time) is asked about at 0.
  recs.upsertSession('c', { blocked: limit })
  asked.length = 0
  recs.reviewBlocked()
  assert.deepEqual(asked.find((x) => x[0] === 'usage_limit'), ['usage_limit', 'anthropic', 0])
})

test('blockSession: notes the blocker, then shows a block when it has a kind', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  recs.blockSession('nope', { kind: 'x', text: 't', resetsAt: null })
  assert.equal(s.calls.length, 0)
  const r = recs.upsertSession('s1', { providerId: 'anthropic' })
  recs.blockSession('s1', { kind: null, text: 'overloaded', resetsAt: null, extra: 1 }, 500)
  assert.deepEqual(s.calls.at(-1), { fn: 'noteBlocker', args: [{ kind: null, text: 'overloaded', resetsAt: null, extra: 1 }, { at: 500, sessionId: 's1', providerId: 'anthropic' }] })
  assert.equal(r.blocked, null)
  recs.blockSession('s1', { kind: 'usage_limit', text: 'Limit', resetsAt: 42, extra: 1 })
  assert.deepEqual(r.blocked, { kind: 'usage_limit', text: 'Limit', resetsAt: 42, autoResumeAt: null })
  assert.equal(s.calls.find((c) => c.fn === 'noteBlocker' && (c.args[1] as any).at === clock.now) !== undefined, true)
})

test('sessionHealthy: notes it, tells the hooks, clears a block', () => {
  const { s, recs } = setup()
  const { h, log } = hooksLog()
  recs.resumeWith(h)
  recs.sessionHealthy('nope', 1, 'm')
  assert.equal(s.calls.length + log.length, 0)
  const r = recs.upsertSession('s1', {})
  recs.sessionHealthy('s1', 10, 'opus')
  assert.deepEqual(s.calls.filter((c) => c.fn === 'noteHealthy').map((c) => c.args), [['anthropic', 10, 'opus']])
  assert.deepEqual(log, [['replied', 's1', 10]])
  recs.setBlocked('s1', limit)
  recs.sessionHealthy('s1', 20, 'opus')
  assert.equal(r.blocked, null)
  assert.deepEqual(log.at(-1), ['blocked', 's1', null, log.at(-1)![3]])
})

test('applyAccount: every note in order, the account emptied, notices to the hooks after the block', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  const order: string[] = []
  const hl: ResumeHooks = {
    blocked: (id, b) => order.push(`hook.blocked ${b ? b.kind : null}`),
    replied: (id, at) => order.push(`hook.replied ${at}`),
    noticed: (id, n, at) => order.push(`hook.noticed ${n.kind} ${at} blocked=${recs.getSession(id)!.blocked?.kind ?? null}`),
    view: (x) => x.blocked,
  }
  recs.resumeWith(hl)
  const blk = { kind: 'usage_limit', text: 'Limit', resetsAt: 7 }
  const parse = parseOf({
    account: [
      { kind: 'notice', at: 1, notice: { kind: 'approaching' } },
      { kind: 'blocker', at: 2, blocker: blk },
      { kind: 'login', at: 3 },
      { kind: 'healthy', at: 4, model: 'opus' },
    ],
    blocker: { id: 'b1', at: clock.now - 10, blocked: limit },
  })
  const account = parse.account
  const r = recs.upsertSession('s1', { parse })
  recs.applyAccount(r)
  assert.equal(parse.account.length, 0)
  assert.equal(account, parse.account, 'emptied in place')
  assert.deepEqual(s.calls.filter((c) => c.fn !== 'stillBlocks').map((c) => [c.fn, ...c.args]), [
    ['noteLimitNotice', { kind: 'approaching' }, 1],
    ['noteBlocker', blk, { at: 2, sessionId: 's1', providerId: 'anthropic' }],
    ['noteLogin', 3],
    ['noteHealthy', 'anthropic', 4, 'opus'],
  ])
  assert.deepEqual(order, ['hook.replied 4', 'hook.blocked usage_limit', 'hook.noticed approaching 1 blocked=usage_limit'])
  assert.deepEqual(r.blocked, limit)
  // Nothing new: the transcript's blocker is the same, so nothing is applied again.
  order.length = 0
  recs.applyAccount(r)
  assert.deepEqual(order, [])
  // The transcript's blocker goes: the block is cleared.
  r.parse!.blocker = null
  recs.applyAccount(r)
  assert.equal(r.blocked, null)
})

test('applyAccount: a healthy reply clears only a block that began before it', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', { parse: parseOf() })
  recs.setBlocked('s1', limit, 1000)        // a StopFailure hook's block
  r.parse!.account.push({ kind: 'healthy', at: 900, model: 'opus' })
  recs.applyAccount(r)
  assert.deepEqual(r.blocked, limit, 'the reply was older than the block')
  r.parse!.account.push({ kind: 'healthy', at: 1001, model: 'opus' })
  recs.applyAccount(r)
  assert.equal(r.blocked, null)
  assert.ok(clock.now)
})

test('applyAccount: a transcript blocker with no parse does nothing; a first null blocker leaves a hook\'s block', (t) => {
  fakeClock(t)
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.applyAccount(r)
  assert.equal(s.calls.length, 0)
  recs.setBlocked('s1', limit)
  recs.upsertSession('s1', { parse: parseOf() })
  recs.applyAccount(r)
  assert.deepEqual(r.blocked, limit)
})

test('applyAccount: the transcript blocker\'s time is used, now with none', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const { h, log } = hooksLog()
  recs.resumeWith(h)
  const r = recs.upsertSession('s1', { parse: parseOf({ blocker: { id: 'x', at: 555, blocked: limit } }) })
  recs.applyAccount(r)
  assert.deepEqual(log.at(-1), ['blocked', 's1', limit, 555])
  r.parse!.blocker = null
  recs.applyAccount(r)
  assert.deepEqual(log.at(-1), ['blocked', 's1', null, clock.now])
})

test('the resume hooks: before any, they do nothing and view gives the session\'s own blocked', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.setBlocked('s1', limit)
  recs.sessionHealthy('s1', 1, 'm')
  r.parse = parseOf({ account: [{ kind: 'notice', at: 1, notice: { kind: 'n' } }] })
  recs.applyAccount(r)
  recs.upsertSession('s1', { blocked: limit })
  assert.deepEqual(recs.view(r).blocked, limit)
})
