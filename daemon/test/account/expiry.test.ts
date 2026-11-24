import './sandbox.ts'
import assert from 'node:assert/strict'
import { mock, test } from 'node:test'
import type { Limit } from '../../src/account/contract.ts'
import { openAccount } from '../../src/account/core.ts'
import { readLoginExpiry } from '../../src/account/status-expiry.ts'
import { makeHost, waitFor } from './host.ts'

const S = 1000
const M = 60 * S
const H = 60 * M
const DAY = 24 * H

const ISO = '2026-12-04T17:21:09.000Z'
const ISO_MS = Date.parse(ISO)

const fiveHour = (resetsAt: number): Limit => ({ window: 'five_hour', label: 'session limit', resetsAt, autoResumeAt: null, usingCredits: false })

// ---- reading ----

test('readLoginExpiry: only loginExpiresAt, a date or a positive number', () => {
  const signedIn = (v: unknown) => JSON.stringify({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', loginExpiresAt: v, email: 'a@b.c', orgName: 'Org' })
  assert.equal(readLoginExpiry(signedIn(ISO)), ISO_MS, 'with milliseconds')
  assert.equal(readLoginExpiry(signedIn('2026-12-04T17:21:09Z')), ISO_MS, 'without')
  assert.equal(readLoginExpiry(signedIn(ISO_MS)), ISO_MS, 'a number')
  assert.equal(readLoginExpiry(signedIn(null)), null)
  assert.equal(readLoginExpiry(JSON.stringify({ loggedIn: true, authMethod: 'claude.ai' })), null, 'missing (an older program)')
  assert.equal(readLoginExpiry(signedIn('next tuesday-ish')), null, 'not a date')
  assert.equal(readLoginExpiry(signedIn('')), null)
  assert.equal(readLoginExpiry(signedIn(0)), null)
  assert.equal(readLoginExpiry(signedIn(-5)), null)
  assert.equal(readLoginExpiry(signedIn('1969-12-31T00:00:00.000Z')), null, 'a date at or before 1970 is not greater than 0')
  assert.equal(readLoginExpiry(signedIn(true)), null)
  assert.equal(readLoginExpiry(signedIn({ at: ISO })), null)
  assert.equal(readLoginExpiry(JSON.stringify([{ loginExpiresAt: ISO }])), null, 'an array at the top')
  assert.equal(readLoginExpiry('null'), null)
  assert.equal(readLoginExpiry('not json'), null)
  assert.equal(readLoginExpiry(''), null)
  assert.equal(readLoginExpiry(`{"loginExpiresAt":"${ISO}"`), null, 'cut short')
  // the signed-out answer of a real 2.1.323
  assert.equal(readLoginExpiry('{"loggedIn":false,"authMethod":"none","apiProvider":"firstParty","analyticsDisabled":true,"loginExpiresAt":null}'), null)
  // dates (or anything) in other fields are never looked at
  const elsewhere = JSON.stringify({ loggedIn: true, email: ISO, orgName: '2026-01-01T00:00:00Z', orgId: 1234567890, expiresAt: ISO, subscriptionType: ISO })
  assert.equal(readLoginExpiry(elsewhere), null)
  assert.equal(readLoginExpiry(JSON.stringify({ email: 'person@example.com', orgName: 'Org', loginExpiresAt: 'person@example.com' })), null)
})

// ---- through the fake ----

test('signed in with a date: in the view, one {topic:"identity.changed"} carries it, in the file, read back by a new piece', async () => {
  const t = makeHost({ fakeEnv: { FAKE_CLAUDE_LOGIN_EXPIRES: ISO } })
  t.fake.signIn()
  const a = openAccount(t.host, { checkGapMs: 0 })
  const v = await a.check()
  assert.equal(v.condition, 'fine')
  assert.equal(v.accessLapseTime, ISO_MS)
  const sent = t.accountBroadcasts()
  assert.equal(sent.length, 1)
  assert.equal(sent[0].identity.accessLapseTime, ISO_MS)
  assert.equal(t.file().account.loginExpiresAt, ISO_MS)
  assert.deepEqual(Object.keys(t.file().account).slice(-2), ['checkedAt', 'loginExpiresAt'], 'after checkedAt')
  assert.deepEqual(Object.keys(v).slice(-3), ['verifiedTime', 'accessLapseTime', 'signinFlow'])
  const t2 = makeHost({ noClaude: true, file: t.file() })
  assert.equal(openAccount(t2.host).view().accessLapseTime, ISO_MS)
  assert.ok(!t.logText().includes(ISO) && !t.logText().includes(String(ISO_MS)), 'never logged')
})

test('the fake with no date given: one about 30 days ahead', async () => {
  const t = makeHost()
  t.fake.signIn()
  const a = openAccount(t.host)
  const now = Date.now()
  const v = await a.check()
  assert.ok(v.accessLapseTime! > now + 29 * DAY && v.accessLapseTime! < now + 31 * DAY)
})

test('signed in with null, with the field absent, signed out, not first-party, another method: null', async () => {
  for (const [what, env] of [
    ['null', { FAKE_CLAUDE_LOGIN_EXPIRES: 'null' }],
    ['absent (an older program)', { FAKE_CLAUDE_LOGIN_EXPIRES: 'absent' }],
  ] as const) {
    const t = makeHost({ fakeEnv: env })
    t.fake.signIn()
    const v = await openAccount(t.host).check()
    assert.equal(v.condition, 'fine', what)
    assert.equal(v.accessLapseTime, null, what)
  }

  // known before, then each of these clears it
  for (const [what, env, signedIn] of [
    ['signed out', {}, false],
    ['not first-party', { FAKE_CLAUDE_API_PROVIDER: 'bedrock' }, true],
    ['another authMethod', { FAKE_CLAUDE_AUTH_METHOD: 'console' }, true],
  ] as const) {
    const t = makeHost({ fakeEnv: { FAKE_CLAUDE_LOGIN_EXPIRES: ISO } })
    t.fake.signIn()
    const a = openAccount(t.host, { checkGapMs: 0 })
    assert.equal((await a.check()).accessLapseTime, ISO_MS, what)
    Object.assign(t.fake.env, env)
    if (!signedIn) t.fake.signOut()
    const v = await a.check()
    assert.equal(v.accessLapseTime, null, what)
    assert.equal(t.file().account.loginExpiresAt, null, what)
  }
})

test('a check that fails keeps the date: no claude, unreadable output', async () => {
  const t = makeHost({ noClaude: true, file: { account: { state: 'ok', loginExpiresAt: ISO_MS } } })
  const a = openAccount(t.host)
  const v = await a.check()
  assert.ok(v.verifiedTime != null)
  assert.equal(v.accessLapseTime, ISO_MS)

  const t2 = makeHost({ fakeEnv: { FAKE_CLAUDE_LOGIN_EXPIRES: ISO } })
  t2.fake.signIn()
  const b = openAccount(t2.host, { checkGapMs: 0 })
  assert.equal((await b.check()).accessLapseTime, ISO_MS)
  t2.fake.env.FAKE_CLAUDE_STATUS_GARBLED = '1'
  const v2 = await b.check()
  assert.equal(t2.fake.statusCalls(), 2)
  assert.equal(v2.accessLapseTime, ISO_MS)
  assert.equal(t2.file().account.loginExpiresAt, ISO_MS)
})

test('a different date sends {topic:"identity.changed"} once more; the same date sends nothing', async (tc) => {
  const t = makeHost({ fakeEnv: { FAKE_CLAUDE_LOGIN_EXPIRES: ISO } })
  t.fake.signIn()
  // The clock stands still, so checkedAt doesn't change between checks: only the date can.
  mock.timers.enable({ apis: ['Date'], now: Date.now() })
  tc.after(() => mock.timers.reset())
  const a = openAccount(t.host, { checkGapMs: 0 })
  await a.check()
  assert.equal(t.accountBroadcasts().length, 1)
  await a.check()
  assert.equal(t.fake.statusCalls(), 2)
  assert.equal(t.accountBroadcasts().length, 1, 'the same date: nothing')
  const later = '2027-01-04T17:21:09.000Z'
  t.fake.env.FAKE_CLAUDE_LOGIN_EXPIRES = later
  await a.check()
  assert.equal(t.accountBroadcasts().length, 2, 'a new date: once')
  assert.equal(t.accountBroadcasts()[1].identity.accessLapseTime, Date.parse(later))
  await a.check()
  assert.equal(t.fake.statusCalls(), 4)
  assert.equal(t.accountBroadcasts().length, 2)
})

test('applyCheckResult: a StatusResult without the field means null; a null result keeps it', () => {
  const t = makeHost({ noClaude: true, file: { account: { state: 'ok', loginExpiresAt: ISO_MS } } })
  const a = openAccount(t.host)
  const now = Date.now()
  a.applyCheckResult(null, false, now)
  assert.equal(a.view().accessLapseTime, ISO_MS)
  a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max', loginExpiresAt: ISO_MS + 1 }, false, now)
  assert.equal(a.view().accessLapseTime, ISO_MS + 1)
  const n = t.accountBroadcasts().length
  a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max', loginExpiresAt: ISO_MS + 1 }, false, now)
  assert.equal(t.accountBroadcasts().length, n, 'the same view: nothing sent')
  a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: null, subscriptionType: 'max' }, false, now)
  assert.equal(a.view().accessLapseTime, null, 'missing field: null (apiProvider absent is first-party)')
  // sawLoginSuccess, a blocker, a reply never change it
  a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: 'max', loginExpiresAt: ISO_MS }, false, now)
  a.sawLoginSuccess(now - 20 * M)
  a.sawPlan('pro')
  a.sawReply('anthropic', now + 1, 'claude-opus')
  assert.equal(a.view().accessLapseTime, ISO_MS)
})

test('episodes keep the date: a limit, a sign-out an API error reported, a set-aside limit coming back; a check finding a sign-out clears it', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true, file: { account: { state: 'ok', loginExpiresAt: ISO_MS } } })
  const a = openAccount(t.host)
  const at = { sessionId: 's1', providerId: 'anthropic' }
  a.sawBlocker({ kind: 'limit', text: 'limit', account: { state: 'limited', reason: null, limit: fiveHour(now + H) }, provider: null, resetsAt: now + H, check: false }, { ...at, at: now - 3 * S })
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().accessLapseTime, ISO_MS)
  // a sign-out an API error reported, under the limit: the limit is set aside
  a.sawBlocker({ kind: 'logged_out', text: 'out', account: { state: 'logged_out', reason: 'rejected', limit: null }, provider: null, resetsAt: null, check: false }, { ...at, at: now - 2 * S })
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(a.view().accessLapseTime, ISO_MS)
  assert.equal(t.file().account.loginExpiresAt, ISO_MS)
  // signing in brings the limit back, date kept
  a.sawLoginSuccess(now - S)
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().beganTime, now - 3 * S)
  assert.equal(a.view().accessLapseTime, ISO_MS)
  // the limit ends by the clock
  a.tick(now + 2 * H)
  assert.equal(a.view().condition, 'fine')
  assert.equal(a.view().accessLapseTime, ISO_MS)
  // a limit ended by a reply
  a.sawBlocker({ kind: 'limit', text: 'limit', account: { state: 'limited', reason: null, limit: fiveHour(now + H) }, provider: null, resetsAt: now + H, check: false }, { ...at, at: now + 5 * S })
  a.sawReply('anthropic', now + 6 * S, 'claude')
  assert.equal(a.view().condition, 'fine')
  assert.equal(a.view().accessLapseTime, ISO_MS)
  // a sign-out found by a check clears it
  a.applyCheckResult({ loggedIn: false, authMethod: 'none', apiProvider: 'firstParty', subscriptionType: null, loginExpiresAt: null }, false, now + 7 * S)
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(a.view().cause, 'signed_out')
  assert.equal(a.view().accessLapseTime, null)
  assert.equal(t.file().account.loginExpiresAt, null)
})

test('the file: no field (an old file), a string, a negative number, zero: null; a positive number kept; the default record has null', () => {
  const read = (file: unknown) => openAccount(makeHost({ noClaude: true, file }).host).view().accessLapseTime
  assert.equal(read({ account: { state: 'limited', since: 5, checkedAt: 7 } }), null)
  assert.equal(read({ account: { state: 'ok', loginExpiresAt: ISO } }), null)
  assert.equal(read({ account: { state: 'ok', loginExpiresAt: -1 } }), null)
  assert.equal(read({ account: { state: 'ok', loginExpiresAt: 0 } }), null)
  assert.equal(read({ account: { state: 'ok', loginExpiresAt: null } }), null)
  assert.equal(read({ account: { state: 'ok', loginExpiresAt: ISO_MS } }), ISO_MS)
  assert.equal(read({ account: { state: 'bogus', loginExpiresAt: ISO_MS } }), null, 'an invalid state: the default record')
  assert.equal(read({}), null)
})

// ---- tick ----

test('tick: with the account ok, a check once dailyMs has passed since the last one began, not before', async () => {
  const t = makeHost({ fakeEnv: { FAKE_CLAUDE_LOGIN_EXPIRES: ISO } })
  t.fake.signIn()
  const a = openAccount(t.host, { checkGapMs: 0, dailyMs: 300 })
  a.tick()
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(t.fake.statusCalls(), 0, 'counted from opening before any check')
  await a.check()
  assert.equal(t.fake.statusCalls(), 1)
  a.tick()
  a.tick()
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(t.fake.statusCalls(), 1, 'not before dailyMs')
  await new Promise((r) => setTimeout(r, 300))
  a.tick()
  await waitFor(() => t.fake.statusCalls() === 2, 5000, 'the daily check')
  await waitFor(() => a.view().verifiedTime != null && t.count('traceDone') === 2)
  a.tick()
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(t.fake.statusCalls(), 2, 'its start counts as the last check')
  assert.equal(a.view().condition, 'fine')
})

test('tick: the default dailyMs is 24 hours', async () => {
  const t = makeHost()
  t.fake.signIn()
  const a = openAccount(t.host, { checkGapMs: 0 })
  await a.check()
  a.tick(Date.now() + DAY - M)
  await new Promise((r) => setTimeout(r, 150))
  assert.equal(t.fake.statusCalls(), 1)
  a.tick(Date.now() + DAY + M)
  await waitFor(() => t.fake.statusCalls() === 2, 5000, 'the daily check')
})

test('tick: one check soon after the date passes, then none; none while the date is ahead', async () => {
  const t = makeHost()
  t.fake.signIn()
  const exp = Date.now() + 400
  t.fake.env.FAKE_CLAUDE_LOGIN_EXPIRES = new Date(exp).toISOString()
  const a = openAccount(t.host, { checkGapMs: 0 })
  await a.check()
  assert.equal(a.view().accessLapseTime, exp)
  a.tick()
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(t.fake.statusCalls(), 1, 'the date is ahead: none')
  await waitFor(() => Date.now() > exp + 20, 2000, 'the date to pass')
  a.tick()
  a.tick()
  await waitFor(() => t.count('traceDone') === 2, 5000, 'the check after the date')
  assert.equal(t.fake.statusCalls(), 2, 'one request')
  // the program still reports the same, past, date; the check began after it
  assert.equal(a.view().accessLapseTime, exp)
  a.tick()
  await new Promise((r) => setTimeout(r, 150))
  assert.equal(t.fake.statusCalls(), 2, 'not each tick')
})

test('tick: a date in the future asks nothing', async () => {
  const now = Date.now()
  const t = makeHost({ file: { account: { state: 'ok', loginExpiresAt: now + H } } })
  const a = openAccount(t.host, { checkGapMs: 0 })
  a.tick()
  a.tick(now + H - S)
  await new Promise((r) => setTimeout(r, 150))
  assert.equal(t.fake.statusCalls(), 0)
  // the date read from the file, already past, no check yet: one
  const t2 = makeHost({ file: { account: { state: 'ok', loginExpiresAt: now - M } } })
  const b = openAccount(t2.host, { checkGapMs: 0 })
  b.tick()
  await waitFor(() => t2.fake.statusCalls() === 1, 5000, 'a check')
})
