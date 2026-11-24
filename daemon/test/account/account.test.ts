import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import type { AccountState, Blocker, Limit, LimitWindow } from '../../src/account/contract.ts'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor } from './host.ts'

const S = 1000
const M = 60 * S
const H = 60 * M

function lim(window: LimitWindow, resetsAt: number | null, more: Partial<Limit> = {}): Limit {
  const label = window === 'five_hour' ? 'session limit' : window === 'seven_day' ? 'weekly limit' : window === 'model' ? 'Opus limit' : 'credits'
  return { window, label, resetsAt, autoResumeAt: null, usingCredits: false, ...more }
}

function acct(state: AccountState, limit: Limit | null, more: Partial<Blocker> = {}): Blocker {
  const reason = state === 'logged_out' ? 'expired' : state === 'no_credit' ? 'out_of_credits' : null
  return { kind: state === 'limited' ? 'limit' : state, text: `Claude says ${state}`, account: { state, reason, limit }, provider: null, resetsAt: limit?.resetsAt ?? null, check: false, ...more }
}

function prov(state: 'no_credit' | 'bad_key' | 'limited' | 'down', resetsAt: number | null = null, more: Partial<Blocker> = {}): Blocker {
  return { kind: 'provider', text: `provider ${state}`, account: null, provider: state, resetsAt, check: false, ...more }
}

const builtIn = { sessionId: 's1', providerId: 'anthropic' }

test('one episode for many sessions, one broadcast', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  assert.equal(t.broadcasts.length, 0, 'opening sends nothing')
  const now = Date.now()
  const reset = now + 2 * H
  a.sawBlocker(acct('limited', lim('five_hour', reset)), { ...builtIn, at: now - 3 * S })
  a.sawBlocker(acct('limited', lim('five_hour', reset + 30 * S)), { at: now - 2 * S, sessionId: 's2', providerId: 'anthropic' })
  a.sawBlocker(acct('limited', lim('five_hour', null)), { at: now - 1 * S, sessionId: 's3', providerId: 'anthropic' })
  const v = a.view()
  assert.equal(v.condition, 'capped')
  assert.equal(v.beganTime, now - 3 * S)
  assert.equal(v.chatRef, 's1')
  assert.equal(v.cap!.refillTime, reset)
  assert.equal(v.content, 'Claude says limited')
  assert.equal(t.accountBroadcasts().length, 1)
  assert.equal(t.count('reviewBlocks'), 1)
  assert.deepEqual(t.callsOf('fillWindow')[0], ['five_hour', reset, now - 3 * S])
  assert.equal(t.file().account.state, 'limited')
  // a different window, or a reset far apart, is a new episode
  a.sawBlocker(acct('limited', lim('five_hour', reset + 3 * M)), { ...builtIn, at: now })
  assert.equal(a.view().beganTime, now)
  assert.equal(t.accountBroadcasts().length, 2)
  // a model limit with a different label is another episode
  a.sawBlocker(acct('limited', lim('model', null, { label: 'Opus limit' })), { ...builtIn, at: now + 1 })
  a.sawBlocker(acct('limited', lim('model', null, { label: 'Opus limit' })), { ...builtIn, at: now + 2 })
  assert.equal(t.accountBroadcasts().length, 3)
  a.sawBlocker(acct('limited', lim('model', null, { label: 'Sonnet limit' })), { ...builtIn, at: now + 3 })
  assert.equal(t.accountBroadcasts().length, 4)
  // view() is fresh each call
  const v1 = a.view()
  v1.cap!.caption = 'changed'
  assert.equal(a.view().cap!.caption, 'Sonnet limit')
  // the log carries words, not Claude Code's text
  assert.ok(!t.logText().includes('Claude says'))
})

test('a running episode takes a known reset; a blocker at or before okAt is ignored', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('seven_day', null)), { ...builtIn, at: now - 10 * S })
  a.sawBlocker(acct('limited', lim('seven_day', now + H)), { ...builtIn, at: now - 5 * S })
  assert.equal(a.view().cap!.refillTime, now + H)
  assert.equal(a.view().beganTime, now - 10 * S)
  assert.equal(t.accountBroadcasts().length, 2)
  // a reply ends it, after which a blocker older than the reply is ignored
  a.sawReply('anthropic', now - 1 * S, 'claude-opus-4')
  assert.equal(a.view().condition, 'fine')
  a.sawBlocker(acct('limited', lim('seven_day', now + H)), { ...builtIn, at: now - 2 * S })
  assert.equal(a.view().condition, 'fine')
})

test('a reply to an earlier request proves nothing', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('five_hour', now + H)), { ...builtIn, at: now - 10 * S })
  a.sawReply('anthropic', now - 20 * S, 'claude-sonnet-4-5') // sent before the limit
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().beganTime, now - 10 * S)
  a.sawReply('anthropic', now - 10 * S, 'claude-sonnet-4-5') // at since: not later
  assert.equal(a.view().condition, 'capped')
  a.sawReply('anthropic', now - 5 * S, 'claude-sonnet-4-5')
  assert.equal(a.view().condition, 'fine')
  assert.equal(a.view().cap, null)
  const f = t.file()
  assert.equal(f.okAt, now - 5 * S)
  assert.equal(f.replyAt, now - 5 * S)
  assert.equal(f.clearedAt, now - 5 * S)
})

test('replies while ok move okAt, writing the file at most once a minute', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawReply('anthropic', now - 3 * S, 'm')
  assert.equal(t.writes.length, 1)
  a.sawReply('anthropic', now - 2 * S, 'm')
  a.sawReply('anthropic', now - 1 * S, 'm')
  assert.equal(t.writes.length, 1)
  assert.equal(t.file().okAt, now - 3 * S)
  assert.equal(t.accountBroadcasts().length, 0)
  // a blocker from before the latest reply is old
  a.sawBlocker(acct('limited', lim('five_hour', now + H)), { ...builtIn, at: now - 1500 })
  assert.equal(a.view().condition, 'fine')
})

test('usage credits: a reply on credits proves nothing; a stopping blocker takes credits away', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('five_hour', now + H, { usingCredits: true }), { kind: null }), { ...builtIn, at: now - 10 * S })
  a.sawReply('anthropic', now - 5 * S, 'claude-opus-4')
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().cap!.onCredits, true)
  // a notice (kind null) without credits keeps the running one's
  a.sawBlocker(acct('limited', lim('five_hour', now + H), { kind: null }), { ...builtIn, at: now - 4 * S })
  assert.equal(a.view().cap!.onCredits, true)
  const before = t.accountBroadcasts().length
  // a session stopped by it: credits no longer carry Claude on
  a.sawBlocker(acct('limited', lim('five_hour', now + H)), { ...builtIn, at: now - 3 * S })
  assert.equal(a.view().cap!.onCredits, false)
  assert.equal(t.accountBroadcasts().length, before + 1)
  // now a reply ends it
  a.sawReply('anthropic', now - 1 * S, 'claude-opus-4')
  assert.equal(a.view().condition, 'fine')
})

test('a model limit needs a reply from its family', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('model', now + H, { label: 'Opus limit' })), { ...builtIn, at: now - 10 * S })
  a.sawReply('anthropic', now - 8 * S, 'claude-sonnet-4-5')
  assert.equal(a.view().condition, 'capped')
  a.sawReply('anthropic', now - 6 * S, 'CLAUDE-OPUS-4-1')
  assert.equal(a.view().condition, 'fine')

  // a label not of the "<word> limit" form: any reply counts
  const t2 = makeHost({ noClaude: true })
  const b = openAccount(t2.host)
  b.sawBlocker(acct('limited', lim('model', now + H, { label: 'limit for the big model' })), { ...builtIn, at: now - 10 * S })
  b.sawReply('anthropic', now - 8 * S, 'claude-sonnet-4-5')
  assert.equal(b.view().condition, 'fine')
})

test('a model family is one word of letters, digits or underscores', () => {
  const now = Date.now()
  const run = (label: string, model: string) => {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.sawBlocker(acct('limited', lim('model', now + H, { label })), { ...builtIn, at: now - 10 * S })
    a.sawReply('anthropic', now - 8 * S, model)
    return a.view().condition
  }
  assert.equal(run('claude-3 limit', 'claude-sonnet-4-5'), 'fine', 'a hyphen: no family, any reply counts')
  assert.equal(run('Opus.4 limit', 'claude-sonnet-4-5'), 'fine', 'a dot: no family')
  assert.equal(run('opus_4 LIMIT', 'claude-sonnet-4-5'), 'capped', 'underscore and digits name a family, any case')
  assert.equal(run('opus_4 LIMIT', 'claude-OPUS_4-x'), 'fine')
  assert.equal(run('Sonnet4 limit', 'claude-sonnet4'), 'fine')
  assert.equal(run('Sonnet4 limit', 'claude-opus-4'), 'capped')
  assert.equal(run('Opus  limit', 'claude-sonnet-4-5'), 'fine', 'not exactly "<word> limit"')
})

test('tick ends a limit at its reset, or 6 hours after it began when the reset is unknown', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('five_hour', now + M)), { ...builtIn, at: now - 10 * S })
  a.tick(now + 30 * S)
  assert.equal(a.view().condition, 'capped')
  a.tick(now + M)
  assert.equal(a.view().condition, 'fine')
  const cleared = t.file().clearedAt
  assert.ok(cleared >= now && cleared <= Date.now() && cleared < now + M, 'cleared at the real now, not the later tick time')

  const t2 = makeHost({ noClaude: true, file: { account: { state: 'no_credit', limit: lim('credits', null), since: now - 6 * H + M } } })
  const b = openAccount(t2.host)
  b.tick(now)
  assert.equal(b.view().condition, 'credit_out')
  b.tick(now + 2 * M)
  assert.equal(b.view().condition, 'fine')
})

test('old news: a reset already past, an error first read long after', async () => {
  const t = makeHost()
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(acct('limited', lim('five_hour', now - 1)), { ...builtIn, at: now - H })
  assert.equal(a.view().condition, 'fine')
  a.sawBlocker(acct('limited', lim('five_hour', null)), { ...builtIn, at: now - 7 * H })
  assert.equal(a.view().condition, 'fine')
  a.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 31 * M })
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.broadcasts.length, 0)
  // even old news asks for a check when it says so
  a.sawBlocker(acct('logged_out', null, { check: true }), { ...builtIn, at: now - 31 * M })
  await waitFor(() => t.fake.statusCalls() === 1, 5000, 'a status check')
  await waitFor(() => a.view().verifiedTime != null)
  assert.equal(a.view().condition, 'signed_out', 'the check found no token')
  // fresh enough
  const t2 = makeHost({ noClaude: true })
  const b = openAccount(t2.host)
  b.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 29 * M })
  assert.equal(b.view().condition, 'signed_out')
  assert.equal(b.usageStale(), true)
})

test('a sign-out in the middle of a limit keeps the limit; signing in brings it back with its first since', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  const reset = now + 2 * H
  a.sawBlocker(acct('limited', lim('five_hour', reset)), { ...builtIn, at: now - 10 * M })
  assert.equal(t.count('pushUsage'), 0)
  a.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 5 * M, sessionId: 's9' })
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(t.count('pushUsage'), 1, 'usage went stale')
  assert.equal(t.file().under.since, now - 10 * M)
  assert.equal(t.file().under.limit.resetsAt, reset)
  const fills = t.count('fillWindow')
  a.sawLoginSuccess(now - M)
  const v = a.view()
  assert.equal(v.condition, 'capped')
  assert.equal(v.beganTime, now - 10 * M)
  assert.equal(v.chatRef, 's1')
  assert.equal(v.cap!.refillTime, reset)
  assert.equal(t.file().under, null)
  assert.equal(t.count('fillWindow'), fills + 1)
  assert.deepEqual(t.callsOf('fillWindow').at(-1), ['five_hour', reset, now - 10 * M])
  assert.equal(t.count('pushUsage'), 2)
  assert.ok(t.file().okAt >= now - M)
})

test('a sign-in after the set-aside limit reset leaves nothing to bring back', () => {
  const now = Date.now()
  const t = makeHost({
    noClaude: true,
    file: {
      account: { state: 'logged_out', reason: 'expired', since: now - H },
      under: { state: 'limited', reason: null, limit: lim('five_hour', now - M), text: 'x', since: now - 3 * H, sessionId: 's1' },
    },
  })
  const a = openAccount(t.host)
  a.sawLoginSuccess(now - 10 * S)
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.file().under, null)
  // tick forgets an ended set-aside episode
  const t2 = makeHost({
    noClaude: true,
    file: {
      account: { state: 'logged_out', reason: 'expired', since: now - H },
      under: { state: 'limited', reason: null, limit: lim('five_hour', now - M), text: 'x', since: now - 3 * H, sessionId: 's1' },
    },
  })
  const b = openAccount(t2.host)
  b.tick(now)
  assert.equal(t2.file().under, null)
  assert.equal(b.view().condition, 'signed_out')
})

test('a limit from before a sign-out, read late, is set aside and shows nothing', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'not_logged_in', since: now - 5 * M } } })
  const a = openAccount(t.host)
  a.sawBlocker(acct('limited', lim('seven_day', now + 3 * H)), { ...builtIn, at: now - 8 * M })
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(t.broadcasts.length, 0)
  assert.equal(t.file().under.since, now - 8 * M)
  assert.equal(t.file().under.text, 'Claude says limited')
  // a second one doesn't replace it
  a.sawBlocker(acct('limited', lim('five_hour', now + 1 * H)), { ...builtIn, at: now - 7 * M })
  assert.equal(t.file().under.limit.window, 'seven_day')
  a.sawLoginSuccess(now - M)
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().beganTime, now - 8 * M)
})

test('applyCheckResult table', () => {
  const now = Date.now()
  const signedIn = { loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max' }
  const noPlan = { loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: null }
  const out = { loggedIn: false, authMethod: 'none', apiProvider: 'firstParty', subscriptionType: null }

  // 1-2: null result only stamps checkedAt
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.applyCheckResult(null, false, now)
    assert.equal(a.view().verifiedTime, now)
    assert.equal(a.view().condition, 'fine')
    assert.equal(t.accountBroadcasts().length, 1)
    assert.equal(t.file().account.checkedAt, now)
  }
  // 3-4: not signed in
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.applyCheckResult({ ...out, subscriptionType: 'max' }, false, now)
    const v = a.view()
    assert.equal(v.condition, 'signed_out')
    assert.equal(v.cause, 'signed_out')
    assert.equal(v.beganTime, now)
    assert.equal(v.tier, null, 'no plan unless signed in')
    assert.equal(t.file().byCheck, true)
    a.applyCheckResult(out, false, now + 5)
    assert.equal(a.view().beganTime, now, 'already logged out')
    assert.equal(a.view().verifiedTime, now + 5)
    // 8: a check that finds a token ends a sign-out a check found
    a.applyCheckResult(signedIn, false, now + 10)
    assert.equal(a.view().condition, 'fine')
    assert.equal(a.view().tier, 'max')
    assert.equal(t.file().byCheck, false)
  }
  // 8: a sign-out an API error reported isn't ended by a check that finds a token
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.sawBlocker(acct('logged_out', null, { account: { state: 'logged_out', reason: 'expired', limit: null } }), { ...builtIn, at: now - S })
    a.applyCheckResult(signedIn, false, now)
    assert.equal(a.view().condition, 'signed_out')
    assert.equal(a.view().tier, 'max')
    // ...but an after-sign-in check does
    a.applyCheckResult(signedIn, true, now + 1)
    assert.equal(a.view().condition, 'fine')
  }
  // 8: reason not_logged_in from the file (not byCheck) also ends
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'not_logged_in', since: now - H } } })
    const a = openAccount(t.host)
    a.applyCheckResult(signedIn, false, now)
    assert.equal(a.view().condition, 'fine')
  }
  // 5-7: no plan on a claude.ai login
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.applyCheckResult(noPlan, false, now)
    assert.equal(a.view().condition, 'fine', 'not suspect: ok stays ok')
    a.applyCheckResult(noPlan, true, now + 1)
    assert.equal(a.view().condition, 'plan_absent')
    assert.equal(a.view().cause, 'over')
    assert.equal(a.view().beganTime, now + 1)
    a.applyCheckResult(noPlan, false, now + 2)
    assert.equal(a.view().beganTime, now + 1, 'already ended')
    // a plan again ends it (byCheck)
    a.applyCheckResult(signedIn, false, now + 3)
    assert.equal(a.view().condition, 'fine')
  }
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'rejected', since: now - H, sessionId: 'sx' } } })
    const a = openAccount(t.host)
    a.applyCheckResult(noPlan, false, now)
    assert.equal(a.view().condition, 'plan_absent')
    assert.equal(a.view().cause, 'over')
    assert.equal(a.view().chatRef, 'sx')
  }
  // a trial that ended (no check) and a check with no plan: the view says 'over'
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.sawTrialEnded(now - M, 's3')
    a.applyCheckResult(noPlan, false, now)
    assert.equal(a.view().cause, 'over')
    assert.equal(a.view().chatRef, 's3')
  }
  // a trial that ended, then a check with a plan, not after sign-in: stays
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.sawTrialEnded(now - M, 's3')
    a.applyCheckResult(signedIn, false, now)
    assert.equal(a.view().condition, 'plan_absent')
    assert.equal(a.view().cause, 'trial_over')
  }
  // not first-party: no plan read, and not "no plan"
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'not_logged_in', since: now - H } } })
    const a = openAccount(t.host)
    a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'bedrock', subscriptionType: 'max' }, true, now)
    assert.equal(a.view().condition, 'fine')
    assert.equal(a.view().tier, null)
  }
  // an API-key login (not claude.ai) has no plan and that's fine
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'not_logged_in', since: now - H } } })
    const a = openAccount(t.host)
    a.applyCheckResult({ loggedIn: true, authMethod: 'console', apiProvider: null, subscriptionType: null }, true, now)
    assert.equal(a.view().condition, 'fine')
  }
  // signed in, limited: the check changes nothing but plan and checkedAt
  {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    a.sawBlocker(acct('limited', lim('five_hour', now + H)), { ...builtIn, at: now - S })
    a.applyCheckResult({ ...signedIn, subscriptionType: '  PRO ' }, true, now)
    assert.equal(a.view().condition, 'capped')
    assert.equal(a.view().tier, 'pro')
  }
})

test('sawLimitNotice, sawTrialEnded, sawPlan', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawLimitNotice({ kind: 'armed', autoResumeAt: now + H, text: 'x' }, now)
  assert.equal(a.view().condition, 'fine')
  a.sawBlocker(acct('limited', lim('five_hour', now + 2 * H)), { ...builtIn, at: now - 10 * S })
  a.sawLimitNotice({ kind: 'armed', autoResumeAt: now + H, text: 'x' }, now - 2 * M) // too early
  assert.equal(a.view().cap!.wakeTime, null)
  a.sawLimitNotice({ kind: 'armed', autoResumeAt: now + H, text: 'x' }, now - 10 * S - 50 * S)
  assert.equal(a.view().cap!.wakeTime, now + H)
  a.sawLimitNotice({ kind: 'armed', autoResumeAt: null, text: 'x' }, now)
  assert.equal(a.view().cap!.wakeTime, now + 2 * H)
  a.sawLimitNotice({ kind: 'off', why: 'w', text: 'x' }, now)
  assert.equal(a.view().cap!.wakeTime, null)
  const n = t.accountBroadcasts().length
  a.sawLimitNotice({ kind: 'cancelled', text: 'x' }, now)
  assert.equal(t.accountBroadcasts().length, n)
  a.sawLimitNotice({ kind: 'reset', text: 'x' }, now)
  assert.equal(a.view().condition, 'fine')
  assert.equal(t.file().okAt, 0, 'a reset is no proof the account works')

  a.sawTrialEnded(now, 's5')
  assert.equal(a.view().condition, 'plan_absent')
  assert.equal(a.view().content, 'Your Claude Code trial has ended.')
  const b = t.accountBroadcasts().length
  a.sawTrialEnded(now + 1, 's6')
  assert.equal(a.view().chatRef, 's5')
  assert.equal(t.accountBroadcasts().length, b)

  a.sawPlan('  Max_20x ')
  assert.equal(a.view().tier, 'max_20x')
  a.sawPlan('')
  a.sawPlan(5)
  a.sawPlan('9lives')
  a.sawPlan('a'.repeat(25))
  a.sawPlan('pro plan')
  assert.equal(a.view().tier, 'max_20x')
  a.sawPlan('a'.repeat(24))
  assert.equal(a.view().tier, 'a'.repeat(24))
  assert.equal(t.file().account.plan, 'a'.repeat(24))
})

test('blockHolds table', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true, removed: (id) => id === 'gone' })
  const a = openAccount(t.host)
  const bl = (kind: string, resetsAt: number | null = null) => ({ kind, text: 'x', resetsAt, autoResumeAt: null })
  // 1. provider
  assert.equal(a.blockHolds(bl('provider'), 'other', now - M), false)
  assert.equal(a.blockHolds(bl('provider'), 'gone', now - M), true)
  a.keyRefused('other', 'bad key', now - M)
  assert.equal(a.blockHolds(bl('provider'), 'other', now - M), true)
  // 3. a known reset
  assert.equal(a.blockHolds(bl('limit', now + M), 'anthropic', now - M, now), true)
  assert.equal(a.blockHolds(bl('limit', now), 'anthropic', now - M, now), false)
  assert.equal(a.blockHolds(bl('whatever', now + M), 'other', now - M, now), true)
  // 4. limit/model without a reset: 6 hours
  assert.equal(a.blockHolds(bl('model'), 'anthropic', now - 5 * H, now), true)
  assert.equal(a.blockHolds(bl('model'), 'anthropic', now - 7 * H, now), false)
  assert.equal(a.blockHolds(bl('limit'), 'other', now - 5 * H, now), true)
  assert.equal(a.blockHolds(bl('limit'), 'anthropic', now - 6 * H + 1, now), true, 'just under 6 hours')
  assert.equal(a.blockHolds(bl('limit'), 'anthropic', now - 6 * H, now), false, 'exactly 6 hours: over')
  assert.equal(a.blockHolds(bl('model'), 'other', now - 6 * H, now), false)
  // 5. other providers otherwise
  assert.equal(a.blockHolds(bl('logged_out'), 'other', now - M, now), false)
  // 6. account state matches and after okAt
  assert.equal(a.blockHolds(bl('logged_out'), 'anthropic', now - M, now), false)
  a.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 2 * M })
  assert.equal(a.blockHolds(bl('logged_out'), 'anthropic', now - M, now), true)
  assert.equal(a.blockHolds(bl('no_credit'), 'anthropic', now - M, now), false)
  // 2. a reply after the block ends a limit; ok and cleared after it ends limit/no_credit
  a.sawLoginSuccess(now - 30 * S) // ok again, clearedAt now - 30s
  assert.equal(a.view().condition, 'fine')
  assert.equal(a.blockHolds(bl('limit', now + H), 'anthropic', now - M, now), false)
  assert.equal(a.blockHolds(bl('no_credit', now + H), 'anthropic', now - M, now), false)
  assert.equal(a.blockHolds(bl('no_credit', now + H), 'anthropic', now - 10 * S, now), true)
  assert.equal(a.blockHolds(bl('no_credit', now + H), 'other', now - M, now), true, 'built-in rules only for built-in sessions')
  // replyAt later than the block's time
  a.sawBlocker(acct('limited', lim('five_hour', now + H)), { ...builtIn, at: now - 20 * S })
  assert.equal(a.blockHolds(bl('limit', now + H), 'anthropic', now - 20 * S, now), true)
  a.sawReply('anthropic', now - 25 * S, 'm') // before the episode: proves nothing about it, but replyAt moves
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.blockHolds(bl('limit', now + H), 'anthropic', now - 26 * S, now), false)
  assert.equal(a.blockHolds(bl('limit', now + H), 'anthropic', now - 20 * S, now), true)
  // 6 again: the account state equals the kind and the block is after okAt
  assert.equal(a.blockHolds(bl('limited'), 'anthropic', now - 10 * S, now), true)
  assert.equal(a.blockHolds(bl('limited'), 'anthropic', now - 26 * S, now), false)
})

test("other providers' statuses: set, deduplicated, expiring", () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true, removed: (id) => id === 'gone' })
  const a = openAccount(t.host)
  const o = (at: number, providerId = 'p1') => ({ at, sessionId: 's', providerId })

  a.sawBlocker(prov('limited', now + H), o(now - M))
  assert.deepEqual(a.providerStatus('p1'), { state: 'limited', text: 'provider limited', since: now - M, resetsAt: now + H, budget: false })
  assert.equal(t.providerBroadcasts().length, 1)
  assert.deepEqual(t.providerBroadcasts()[0], { topic: 'backends.changed', backends: ['provider-list'] })
  assert.equal(t.file().providers.p1.until, now + H)
  assert.equal(a.view().condition, 'fine', 'the account is untouched')
  // same state, later reset: until and resetsAt update, text stays
  a.sawBlocker(prov('limited', now + 2 * H, { text: 'new words' }), o(now - 30 * S))
  assert.equal(a.providerStatus('p1')!.resetsAt, now + 2 * H)
  assert.equal(a.providerStatus('p1')!.text, 'provider limited')
  assert.equal(a.providerStatus('p1')!.since, now - M)
  assert.equal(t.providerBroadcasts().length, 2)
  // same state, earlier: nothing
  const w = t.writes.length
  a.sawBlocker(prov('limited', now + H), o(now - 20 * S))
  assert.equal(t.writes.length, w)
  assert.equal(t.providerBroadcasts().length, 2)
  // a limited without a reset given: until moves, no broadcast
  a.sawBlocker(prov('limited', null), o(now - 10 * S))
  assert.equal(t.writes.length, w + 1)
  assert.equal(t.file().providers.p1.until, now - 10 * S + 3 * H)
  assert.equal(a.providerStatus('p1')!.resetsAt, now + 2 * H)
  assert.equal(t.providerBroadcasts().length, 2)

  // a reply from that provider after its since clears it
  a.sawReply('p1', now - 2 * M, 'm')
  assert.ok(a.providerStatus('p1'))
  a.sawReply('p1', now, 'm')
  assert.equal(a.providerStatus('p1'), null)
  assert.equal(t.providerBroadcasts().length, 3)
  assert.equal(t.file().providers.p1, undefined)

  // stale (30 minutes), a reset already past, a deleted provider: nothing
  a.sawBlocker(prov('down'), o(now - 31 * M))
  a.sawBlocker(prov('limited', now - 1), o(now - M))
  a.sawBlocker(prov('down'), o(now - M, 'gone'))
  a.sawBlocker({ ...prov('down'), provider: null }, o(now - M))
  assert.equal(a.providerStatus('p1'), null)
  assert.equal(a.providerStatus('gone'), null)

  // no_credit with a budget
  a.sawBlocker(prov('no_credit', null, { budget: true, check: true }), o(now - M, 'p2'))
  assert.deepEqual(a.providerStatus('p2'), { state: 'no_credit', text: 'provider no_credit', since: now - M, resetsAt: null, budget: true })
  assert.deepEqual(t.callsOf('noteNoCredit'), [['p2', true]])
  assert.equal(t.file().providers.p2.budget, true)
  assert.equal(t.file().providers.p2.until, null)
  a.sawBlocker(prov('no_credit', null, { text: 'again' }), o(now, 'p2'))
  assert.equal(t.count('noteNoCredit'), 1, 'deduplicated')
  // a different state replaces it
  a.keyRefused('p2', 'Invalid API key', now)
  assert.deepEqual(a.providerStatus('p2'), { state: 'bad_key', text: 'Invalid API key', since: now, resetsAt: null, budget: false })
  assert.equal('budget' in t.file().providers.p2, false)
  const b = t.providerBroadcasts().length
  a.keyRefused('p2', 'Invalid API key again', now + 1)
  assert.equal(t.providerBroadcasts().length, b)
  assert.equal(a.providerStatus('p2')!.text, 'Invalid API key')

  // clearProvider
  a.clearProvider('nobody')
  assert.equal(t.providerBroadcasts().length, b)
  a.clearProvider('p2')
  assert.equal(a.providerStatus('p2'), null)
  assert.equal(t.providerBroadcasts().length, b + 1)

  // down: expires by until (10 minutes) in tick
  a.sawBlocker(prov('down'), o(now - M, 'p3'))
  a.tick(now + 8 * M)
  assert.ok(a.providerStatus('p3'))
  a.tick(now + 9 * M)
  assert.equal(a.providerStatus('p3'), null)
  // limited with reset: expires at it
  a.sawBlocker(prov('limited', now + 5 * M), o(now - M, 'p4'))
  a.tick(now + 5 * M - 1)
  assert.ok(a.providerStatus('p4'))
  a.tick(now + 5 * M)
  assert.equal(a.providerStatus('p4'), null)
  // built-in replies don't touch providers; no checks ever on this path
  assert.equal(t.count('traceProcess'), 0)
})

test('provider statuses kept without until expire by the legacy rule', () => {
  const now = Date.now()
  const t = makeHost({
    noClaude: true,
    file: {
      providers: {
        lim: { state: 'limited', text: 'l', since: now - 3 * H - S },
        lim2: { state: 'limited', text: 'l', since: now - 2 * H },
        down: { state: 'down', text: 'd', since: now - 11 * M },
        down2: { state: 'down', text: 'd', since: now - 9 * M },
        cred: { state: 'no_credit', text: 'c', since: now - 300 * H },
        key: { state: 'bad_key', text: 'k', since: now - 300 * H, until: null },
        zero: { state: 'down', text: 'z', since: now - M, until: 0 },
      },
    },
  })
  const a = openAccount(t.host)
  assert.deepEqual(a.providerStatus('lim'), { state: 'limited', text: 'l', since: now - 3 * H - S, resetsAt: null, budget: false })
  a.tick(now)
  assert.equal(a.providerStatus('lim'), null)
  assert.ok(a.providerStatus('lim2'))
  assert.equal(a.providerStatus('down'), null)
  assert.ok(a.providerStatus('down2'))
  assert.ok(a.providerStatus('cred'))
  assert.ok(a.providerStatus('key'))
  assert.ok(a.providerStatus('zero'), 'an until of 0 is read as none')
  assert.deepEqual(Object.keys(t.file().providers).sort(), ['cred', 'down2', 'key', 'lim2', 'zero'])
})

test('deleting a provider', () => {
  const now = Date.now()
  const sessions = [
    { id: 'sdk-idle', providerId: 'p1', blocked: null, state: 'idle' },
    { id: 'sdk-working', providerId: 'p1', blocked: null, state: 'working' },
    { id: 'sdk-blocked', providerId: 'p1', blocked: { kind: 'limit' }, state: 'idle' },
    { id: 'term-ended', providerId: 'p1', blocked: null, state: 'ended' },
    { id: 'term-running', providerId: 'p1', blocked: null, state: 'running' },
    { id: 'other', providerId: 'p2', blocked: null, state: 'idle' },
  ]
  const t = makeHost({ noClaude: true, sessions, sdk: (id) => id.startsWith('sdk') || id === 'other' })
  const a = openAccount(t.host)
  a.keyRefused('p1', 'bad', now - M)
  const w = t.writes.length
  const b = t.broadcasts.length
  a.providerDeleted('p1', now)
  assert.equal(a.providerStatus('p1'), null)
  assert.equal(t.writes.length, w, 'no write')
  assert.equal(t.broadcasts.length, b, 'no broadcast')
  const blocked = t.callsOf('blockSession')
  assert.deepEqual(blocked.map((c) => c[0]), ['sdk-idle', 'term-ended'])
  assert.deepEqual(blocked[0][1], { kind: 'provider', text: 'This provider was removed.', resetsAt: null, autoResumeAt: null })
  assert.equal(blocked[0][2], now)
})

test('opening an old file: missing fields, legacy providers, invalid state, under shapes', () => {
  const now = Date.now()
  // nothing at all, and a broken file
  for (const o of [{}, { rawFile: '{not json' }, { file: [] }, { file: null }, { file: 'x' }] as const) {
    const t = makeHost({ noClaude: true, ...(o as object) })
    const a = openAccount(t.host)
    assert.deepEqual(a.view(), { condition: 'fine', backendRef: 'anthropic', tier: null, cap: null, cause: null, content: null, beganTime: null, chatRef: null, verifiedTime: null, accessLapseTime: null, signinFlow: null })
    assert.equal(t.writes.length, 0, 'opening writes nothing')
  }
  // fields present override; providerId forced
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', providerId: 'other', reason: 'expired', since: now - H, plan: 'max', login: { state: 'starting' } }, okAt: now - 2 * H } })
    const a = openAccount(t.host)
    const v = a.view()
    assert.equal(v.condition, 'signed_out')
    assert.equal(v.backendRef, 'anthropic')
    assert.equal(v.tier, 'max')
    assert.equal(v.signinFlow, null)
    assert.equal(a.usageStale(), true)
    // replyAt falls back to okAt
    a.applyCheckResult(null, false, now)
    assert.equal(t.file().replyAt, now - 2 * H)
    assert.equal(t.file().okAt, now - 2 * H)
    assert.equal(t.file().clearedAt, 0)
    assert.equal(t.file().byCheck, false)
  }
  // an invalid state: the whole record is the default
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'sleepy', plan: 'max', since: 5 }, okAt: 'x', replyAt: null, clearedAt: Infinity, byCheck: 'true' } })
    const a = openAccount(t.host)
    assert.equal(a.view().condition, 'fine')
    assert.equal(a.view().tier, null)
    a.applyCheckResult(null, false, now)
    const f = t.file()
    assert.equal(f.okAt, 0)
    assert.equal(f.replyAt, 0)
    assert.equal(f.clearedAt, 0)
    assert.equal(f.byCheck, false)
  }
  // byCheck true only if strictly true
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'expired', since: now - H }, byCheck: true } })
    const a = openAccount(t.host)
    a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'pro' }, false, now)
    assert.equal(a.view().condition, 'fine', 'byCheck from the file lets a check end it')
  }
  // under shapes
  const lim5 = lim('five_hour', now + H)
  for (const [under, kept] of [
    [null, false], ['x', false], [[], false], [{ state: 'limited' }, false], [{ state: 'limited', limit: null }, false],
    [{ state: 'nope', limit: lim5 }, false], [{ state: 'limited', limit: lim5, since: now - M }, true],
  ] as const) {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'expired', since: now - 30 * S }, under } })
    const a = openAccount(t.host)
    a.sawLoginSuccess(now - S)
    assert.equal(a.view().condition, kept ? 'capped' : 'fine', JSON.stringify(under))
  }
  // a set-aside episode in the file fills the usage meter at start
  {
    const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'expired', since: now - 30 * S }, under: { state: 'limited', limit: lim5, since: now - M } } })
    const a = openAccount(t.host)
    a.start()
    assert.deepEqual(t.callsOf('fillWindow'), [['five_hour', now + H, now - M]])
  }
})

test('a restart keeps an episode, and a file written by this piece reads back the same', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  a.sawPlan('max')
  a.sawBlocker(acct('limited', lim('five_hour', now + 2 * H)), { ...builtIn, at: now - 10 * M })
  a.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 5 * M })
  a.keyRefused('p1', 'bad key', now - M)
  a.sawBlocker(prov('limited', now + H, { budget: true }), { at: now - M, sessionId: 's', providerId: 'p2' })
  a.applyCheckResult(null, false, now)
  const written = t.file()
  assert.deepEqual(Object.keys(written).sort(), ['account', 'byCheck', 'clearedAt', 'okAt', 'providers', 'replyAt', 'under'])
  assert.equal('login' in written.account, false)

  const t2 = makeHost({ noClaude: true, file: written })
  const b = openAccount(t2.host)
  assert.deepEqual(b.view(), a.view())
  assert.deepEqual(b.providerStatus('p1'), a.providerStatus('p1'))
  assert.deepEqual(b.providerStatus('p2'), a.providerStatus('p2'))
  b.applyCheckResult(null, false, now)
  assert.deepEqual(t2.file(), written)
  // the episode set aside comes back after the restart
  b.sawLoginSuccess(now - S)
  assert.equal(b.view().condition, 'capped')
  assert.equal(b.view().beganTime, now - 10 * M)
  assert.equal(b.view().tier, 'max')
})

test('publishing: a broadcast only when the view changed; pushUsage only when staleness changed', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: 'expired', since: now - H } } })
  const a = openAccount(t.host)
  a.sawPlan('max')
  assert.equal(t.accountBroadcasts().length, 1)
  assert.equal(t.accountBroadcasts()[0].identity.tier, 'max')
  assert.equal(t.count('pushUsage'), 0, 'still stale, as at open')
  a.sawPlan('max')
  assert.equal(t.accountBroadcasts().length, 1)
  a.sawLoginSuccess(now)
  assert.equal(t.count('pushUsage'), 1)
  assert.equal(a.usageStale(), false)
})

test('usageStale() only reads: a host asking inside fillWindow still gets pushUsage at the publish', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true })
  let a: ReturnType<typeof openAccount>
  const asked: boolean[] = []
  const fill = t.host.fillWindow
  t.host.fillWindow = (w, r, o) => {
    asked.push(a.usageStale())
    fill(w, r, o)
  }
  a = openAccount(t.host)
  const reset = now + 2 * H
  a.sawBlocker(acct('limited', lim('five_hour', reset)), { ...builtIn, at: now - 10 * M })
  a.sawBlocker(acct('logged_out', null), { ...builtIn, at: now - 5 * M })
  assert.equal(t.count('pushUsage'), 1)
  assert.equal(a.usageStale(), true)
  assert.equal(a.usageStale(), true)
  asked.length = 0
  a.sawLoginSuccess(now - M) // the limit underneath comes back; fillWindow runs before the publish
  assert.equal(a.view().condition, 'capped')
  assert.deepEqual(asked, [false], 'the host read the new staleness inside fillWindow')
  assert.equal(t.count('pushUsage'), 2, 'pushUsage still called once at the publish')
})

test('a write that throws is logged and otherwise ignored', () => {
  const t = makeHost({ noClaude: true, writeThrows: true })
  const a = openAccount(t.host)
  a.sawTrialEnded(Date.now(), 's1')
  assert.equal(a.view().condition, 'plan_absent')
  assert.equal(t.accountBroadcasts().length, 1)
  assert.ok(t.logText().includes('could not write'))
})

test('start(): fills usage, ends leftover sign-ins, checks once, ticks; only once', async () => {
  const now = Date.now()
  const t = makeHost({ file: { account: { state: 'limited', limit: lim('seven_day', now + H), since: now - M } } })
  const a = openAccount(t.host, { tickMs: 20 })
  assert.equal(t.calls.length, 0, 'opening starts nothing')
  a.start()
  assert.deepEqual(t.callsOf('fillWindow'), [['seven_day', now + H, now - M]])
  assert.equal(t.count('endLeftoverSignIns'), 1)
  assert.ok(t.count('reviewBlocks') >= 1, 'ticked once now')
  await waitFor(() => t.count('reviewBlocks') >= 3, 2000, 'ticks')
  a.start()
  assert.equal(t.count('endLeftoverSignIns'), 1)
  await waitFor(() => a.view().verifiedTime != null, 5000, 'the check')
  assert.equal(t.fake.statusCalls(), 1)
  // the check found no token: logged out
  assert.equal(a.view().condition, 'signed_out')
})

test('tick rechecks only while neither ok nor limited, every recheckMs', async () => {
  const now = Date.now()
  const t = makeHost({ file: { account: { state: 'on_hold', reason: 'org_disabled', since: now - H } } })
  const a = openAccount(t.host, { recheckMs: 300, checkGapMs: 0 })
  a.tick()
  await waitFor(() => t.fake.statusCalls() === 1)
  await waitFor(() => a.view().verifiedTime != null)
  a.tick()
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(t.fake.statusCalls(), 1, 'not again before recheckMs')
  await new Promise((r) => setTimeout(r, 300))
  a.tick()
  await waitFor(() => t.fake.statusCalls() === 2)

  const t2 = makeHost({ file: { account: { state: 'limited', limit: lim('five_hour', now + H), since: now - H } } })
  const b = openAccount(t2.host, { recheckMs: 0 })
  b.tick()
  const t3 = makeHost({})
  const c = openAccount(t3.host, { recheckMs: 0 })
  c.tick()
  await new Promise((r) => setTimeout(r, 300))
  assert.equal(t2.fake.statusCalls(), 0)
  assert.equal(t3.fake.statusCalls(), 0)
})
