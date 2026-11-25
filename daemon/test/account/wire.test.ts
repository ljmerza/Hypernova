// Change 5: the names clients see. The view and the messages use the wire's names, shaped as the protocol's
// examples show; the state file and everything the host gives or gets keep today's.
// Change 7: the rest of the view's words (unknown, ended, org_disabled, out_of_credits, spend_cap, api_credit,
// the sign-in's failed) are renamed too; the file still holds today's.
// Change 6: the tests stand on their own. Nothing here reads a file outside work/: the key lists of the
// protocol's examples, the renamed words and the renamed error codes are written below.
import './sandbox.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import type { AccountReason, AccountState, Blocker, Limit } from '../../src/account/contract.ts'
import { openAccount } from '../../src/account/core.ts'
import { makeHost, waitFor } from './host.ts'
import { FAST, H, rejects, signedOut, waitForCode } from './signin-helpers.ts'

const S = 1000
const M = 60 * S

/** Every key, at every level, in order, as paths: what "the same keys in the same order" compares. Arrays' items too. */
function keyPaths(v: unknown, at = ''): string[] {
  if (Array.isArray(v)) return v.flatMap((x, i) => keyPaths(x, `${at}[${i}]`))
  if (typeof v !== 'object' || v === null) return []
  return Object.entries(v).flatMap(([k, x]) => [`${at}.${k}`, ...keyPaths(x, `${at}.${k}`)])
}

// ---- the protocol's examples, as key lists: every key, at every level, in order ----

/** A key list: a key, or a key and the key list of the object it holds. */
type Shape = readonly (string | readonly [string, Shape])[]
/** The same paths keyPaths gives for an object of that shape. */
function shapePaths(s: Shape, at = ''): string[] {
  return s.flatMap((k) => (typeof k === 'string' ? [`${at}.${k}`] : [`${at}.${k[0]}`, ...shapePaths(k[1], `${at}.${k[0]}`)]))
}
const CAP_KEYS: Shape = ['bucket', 'caption', 'refillTime', 'wakeTime', 'onCredits']
const SIGNIN_FLOW_KEYS: Shape = ['condition', 'link', 'place', 'signinWay', 'trouble']
/** The view's keys; `cap` and `signinFlow` hold an object or null, as the example in question has them. */
const identityKeys = (o: { cap?: boolean; signinFlow?: boolean }): Shape => [
  'condition', 'backendRef', 'tier', o.cap ? ['cap', CAP_KEYS] : 'cap', 'cause', 'content', 'beganTime', 'chatRef',
  'verifiedTime', 'accessLapseTime', o.signinFlow ? ['signinFlow', SIGNIN_FLOW_KEYS] : 'signinFlow',
]
const WS_ACCOUNT: Shape = ['topic', ['identity', identityKeys({ cap: true })]]               // a limit
const WS_ACCOUNT_SIGNED_IN: Shape = ['topic', ['identity', identityKeys({})]]                // signed in
const WS_ACCOUNT_SIGN_IN: Shape = ['topic', ['identity', identityKeys({ signinFlow: true })]] // signing in, address shown
const REST_ACCOUNT_CHECK_IDENTITY: Shape = identityKeys({})                                  // a check's answer, signed out
const REST_ACCOUNT_LOGIN_IDENTITY: Shape = identityKeys({ signinFlow: true })                // beginSignIn's answer
const WS_PROVIDERS_TOP = ['topic', 'backends']

test('the key lists written here are the protocol examples\' shapes', () => {
  assert.deepEqual(shapePaths(WS_ACCOUNT).slice(0, 6), ['.topic', '.identity', '.identity.condition', '.identity.backendRef', '.identity.tier', '.identity.cap'])
  assert.deepEqual(shapePaths(WS_ACCOUNT).slice(6, 11), ['.identity.cap.bucket', '.identity.cap.caption', '.identity.cap.refillTime', '.identity.cap.wakeTime', '.identity.cap.onCredits'])
  assert.equal(shapePaths(WS_ACCOUNT).length, 2 + 11 + 5)
  assert.equal(shapePaths(WS_ACCOUNT_SIGN_IN).at(-1), '.identity.signinFlow.trouble')
  assert.equal(shapePaths(REST_ACCOUNT_CHECK_IDENTITY).length, 11)
})

const fiveHour = (resetsAt: number | null): Limit => ({ window: 'five_hour', label: 'session limit', resetsAt, autoResumeAt: null, usingCredits: false })
const limited = (limit: Limit): Blocker => ({ kind: 'limit', text: 'You’ve hit your session limit · resets 2am', account: { state: 'limited', reason: null, limit }, provider: null, resetsAt: limit.resetsAt, check: false })
const loggedOut: Blocker = { kind: 'logged_out', text: 'Please run /login', account: { state: 'logged_out', reason: 'expired', limit: null }, provider: null, resetsAt: null, check: false }

// ---- the fixtures ----

test('ws-account: a limit, as the message carries it', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker(limited(fiveHour(now + 2 * H)), { at: now - S, sessionId: 'c0ffee00-0000-4000-8000-00000000beef', providerId: 'anthropic' })
  const msg = t.accountBroadcasts().at(-1)
  assert.deepEqual(keyPaths(msg), shapePaths(WS_ACCOUNT))
  assert.deepEqual(keyPaths(a.view()), shapePaths(WS_ACCOUNT[1][1] as Shape))
  // the words, as the example has them
  assert.equal(msg.topic, 'identity.changed')
  assert.equal(msg.identity.condition, 'capped')
  assert.equal(msg.identity.backendRef, 'anthropic')
  assert.deepEqual({ ...msg.identity.cap, refillTime: 0 }, { bucket: 'short_window', caption: 'session limit', refillTime: 0, wakeTime: null, onCredits: false })
})

test('ws-account-signed-in: signed in, with a plan and a date', async () => {
  const t = makeHost()
  t.fake.signIn()
  const a = openAccount(t.host)
  await a.check()
  const msg = t.accountBroadcasts().at(-1)
  assert.deepEqual(keyPaths(msg), shapePaths(WS_ACCOUNT_SIGNED_IN))
  assert.equal(msg.identity.condition, 'fine')
  assert.equal(msg.identity.tier, 'max')
  assert.equal(typeof msg.identity.accessLapseTime, 'number')
})

test('ws-account-sign-in and the rest-account-* identities: signed out, and signing in from the phone', async () => {
  const t = makeHost()
  const a = openAccount(t.host, FAST)
  // rest-account-check: the answer of a check that finds no sign-in
  const checked = await a.check()
  assert.deepEqual(keyPaths(checked), shapePaths(REST_ACCOUNT_CHECK_IDENTITY))
  assert.equal(checked.condition, 'signed_out')
  assert.equal(checked.cause, 'signed_out')
  // rest-account-login: what beginSignIn returns
  const begun = a.beginSignIn('handset')
  assert.deepEqual(keyPaths(begun), shapePaths(REST_ACCOUNT_LOGIN_IDENTITY))
  assert.deepEqual(begun.signinFlow, { condition: 'launching', link: null, place: 'handset', signinWay: 'plan_signin', trouble: null })
  // ws-account-sign-in: the message once the address shows
  const l = await waitForCode(a, t, 1)
  const msg = t.accountBroadcasts().at(-1)
  assert.deepEqual(keyPaths(msg), shapePaths(WS_ACCOUNT_SIGN_IN))
  assert.deepEqual({ ...msg.identity.signinFlow, link: 'x' }, { condition: 'code_awaited', link: 'x', place: 'handset', signinWay: 'plan_signin', trouble: null })
  assert.equal(msg.identity.signinFlow.link, l.url)
  a.cancelSignIn()
})

test('the messages: exactly topic and identity, exactly topic and backends; the providers list as the host gives it', () => {
  const t = makeHost({ noClaude: true })
  const list = [{ ref: 'anthropic', handle: 'Claude (your subscription)', category: 'anthropic' }]
  t.host.listProviders = () => list
  const a = openAccount(t.host)
  a.sawTrialEnded(Date.now(), 's1')
  a.keyRefused('p1', 'Invalid API key')
  assert.equal(t.broadcasts.length, 2)
  const [identity, backends] = t.broadcasts
  assert.deepEqual(Object.keys(identity), ['topic', 'identity'])
  assert.deepEqual(Object.keys(identity), WS_ACCOUNT.map((k) => (typeof k === 'string' ? k : k[0])))
  assert.equal(identity.topic, 'identity.changed')
  assert.deepEqual(Object.keys(backends), ['topic', 'backends'])
  assert.deepEqual(Object.keys(backends), WS_PROVIDERS_TOP)
  assert.equal(backends.topic, 'backends.changed')
  assert.deepEqual(backends.backends, list, 'passed on as it is')
  for (const m of t.broadcasts) assert.ok(!('t' in m), 'no old `t`')
})

// ---- the words ----

test('a state file in today\'s shape is read and shown with the new words and names', () => {
  const now = Date.now()
  // the example of Change 5
  {
    const file = {
      account: { state: 'limited', providerId: 'anthropic', plan: 'max', limit: { window: 'five_hour', label: 'session limit', resetsAt: now + H, autoResumeAt: now + H + M, usingCredits: true }, reason: null, text: 'limit text', since: now - M, sessionId: 's1', checkedAt: now - 2 * M, loginExpiresAt: now + 30 * H },
      okAt: now - H, replyAt: now - H, clearedAt: 0, byCheck: false, under: null, providers: {},
    }
    const v = openAccount(makeHost({ noClaude: true, file }).host).view()
    assert.deepEqual(v, {
      condition: 'capped', backendRef: 'anthropic', tier: 'max',
      cap: { bucket: 'short_window', caption: 'session limit', refillTime: now + H, wakeTime: now + H + M, onCredits: true },
      cause: null, content: 'limit text', beganTime: now - M, chatRef: 's1', verifiedTime: now - 2 * M, accessLapseTime: now + 30 * H, signinFlow: null,
    })
  }
  // every renamed state, reason and window word: [the file's word, the view's word]
  for (const [old, nw] of [['ok', 'fine'], ['limited', 'capped'], ['no_credit', 'credit_out'], ['logged_out', 'signed_out'], ['no_subscription', 'plan_absent'], ['on_hold', 'paused_now']]) {
    const v = openAccount(makeHost({ noClaude: true, file: { account: { state: old } } }).host).view()
    assert.equal(v.condition, nw, old)
  }
  assert.equal(openAccount(makeHost({ noClaude: true, file: { account: { state: 'unknown' } } }).host).view().condition, 'unclear', 'unknown (Change 7)')
  for (const [old, nw] of [['expired', 'lapsed'], ['revoked', 'withdrawn'], ['not_logged_in', 'signed_out'], ['rejected', 'turned_down'], ['trial_ended', 'trial_over'], ['downgraded', 'lowered']]) {
    const v = openAccount(makeHost({ noClaude: true, file: { account: { state: 'logged_out', reason: old } } }).host).view()
    assert.equal(v.cause, nw, old)
  }
  // Change 7
  for (const [old, nw] of [['ended', 'over'], ['org_disabled', 'org_blocked'], ['out_of_credits', 'credit_spent'], ['spend_cap', 'spend_limit'], ['api_credit', 'prepaid_credit']]) {
    const v = openAccount(makeHost({ noClaude: true, file: { account: { state: 'on_hold', reason: old } } }).host).view()
    assert.equal(v.cause, nw, old)
  }
  for (const [old, nw] of [['five_hour', 'short_window'], ['seven_day', 'weekly_window'], ['credits', 'prepaid']]) {
    const v = openAccount(makeHost({ noClaude: true, file: { account: { state: 'limited', limit: { ...fiveHour(now + H), window: old }, since: now } } }).host).view()
    assert.equal(v.cap!.bucket, nw, old)
  }
  // Change 8
  const model = openAccount(makeHost({ noClaude: true, file: { account: { state: 'limited', limit: { ...fiveHour(now + H), window: 'model', label: 'Opus limit' }, since: now } } }).host).view()
  assert.equal(model.cap!.bucket, 'llm_window', 'model (Change 8)')
  // a set-aside episode in today's shape comes back with the new words
  {
    const file = { account: { state: 'logged_out', reason: 'rejected', since: now - M }, under: { state: 'limited', reason: null, limit: { ...fiveHour(now + H), window: 'seven_day', label: 'weekly limit' }, text: 'x', since: now - H, sessionId: 's2' } }
    const a = openAccount(makeHost({ noClaude: true, file }).host)
    assert.equal(a.view().condition, 'signed_out')
    assert.equal(a.view().cause, 'turned_down')
    a.sawLoginSuccess(now - S)
    assert.equal(a.view().condition, 'capped')
    assert.equal(a.view().cap!.bucket, 'weekly_window')
    assert.equal(a.view().beganTime, now - H)
  }
})

// The new names and words: every renamed key of the account view, its limit and its sign-in, and the messages';
// every renamed word.
const NEW_KEYS = [
  'identity', 'wakeTime', 'verifiedTime', 'trouble', 'caption', 'cap', 'signinFlow', 'accessLapseTime', 'signinWay', 'tier',
  'backendRef', 'backends', 'cause', 'refillTime', 'chatRef', 'beganTime', 'condition', 'topic', 'content', 'link', 'onCredits',
  'place', 'bucket',
]
const NEW_WORDS = [
  'prepaid', 'lowered', 'lapsed', 'wrapping_up', 'short_window', 'capped', 'signed_out', 'computer', 'credit_out', 'plan_absent',
  'fine', 'paused_now', 'handset', 'turned_down', 'withdrawn', 'weekly_window', 'launching', 'plan_signin', 'trial_over', 'code_awaited',
  // Change 7
  'unclear', 'over', 'org_blocked', 'credit_spent', 'spend_limit', 'prepaid_credit', 'broke',
  // Change 8
  'llm_window',
]
const TODAY_ACCOUNT_KEYS = ['state', 'providerId', 'plan', 'limit', 'reason', 'text', 'since', 'sessionId', 'checkedAt', 'loginExpiresAt']
const TODAY_LIMIT_KEYS = ['window', 'label', 'resetsAt', 'autoResumeAt', 'usingCredits']

/** The file holds only today's keys and words. */
function assertTodaysFile(written: any, what: string): void {
  const keys = new Set(keyPaths(written).map((p) => p.split('.').at(-1)!.replace(/\[\d+\]$/, '')))
  for (const k of NEW_KEYS) assert.ok(!keys.has(k), `${what}: new key ${k} in the file`)
  const json = JSON.stringify(written)
  for (const w of NEW_WORDS) assert.ok(!json.includes(`"${w}"`), `${what}: new word ${w} in the file`)
  assert.deepEqual(Object.keys(written), ['account', 'okAt', 'replyAt', 'clearedAt', 'byCheck', 'under', 'providers'], what)
  assert.deepEqual(Object.keys(written.account), TODAY_ACCOUNT_KEYS, what)
  if (written.account.limit) assert.deepEqual(Object.keys(written.account.limit), TODAY_LIMIT_KEYS, what)
  if (written.under) assert.deepEqual(Object.keys(written.under.limit), TODAY_LIMIT_KEYS, what)
}

test('after changes that persist (a limit, a sign-out, a sign-in), the file holds only today\'s keys and words', async () => {
  assert.ok(NEW_KEYS.includes('condition') && NEW_KEYS.includes('cap') && NEW_KEYS.includes('bucket') && NEW_KEYS.includes('refillTime') && NEW_KEYS.includes('signinFlow'))
  assert.ok(NEW_WORDS.includes('capped') && NEW_WORDS.includes('short_window') && NEW_WORDS.includes('signed_out'))
  const now = Date.now()
  const t = makeHost()
  t.fake.signIn() // the token on disk reads as signed in: the sign-out below is an API error's
  const a = openAccount(t.host, FAST)
  // a limit
  a.sawBlocker(limited(fiveHour(now + 2 * H)), { at: now - 2 * M, sessionId: 's1', providerId: 'anthropic' })
  assert.equal(a.view().condition, 'capped')
  let f = t.file()
  assertTodaysFile(f, 'a limit')
  assert.equal(f.account.state, 'limited')
  assert.equal(f.account.limit.window, 'five_hour')
  assert.equal(f.account.limit.resetsAt, now + 2 * H)
  // a sign-out under it
  a.sawBlocker(loggedOut, { at: now - M, sessionId: 's2', providerId: 'anthropic' })
  assert.equal(a.view().condition, 'signed_out')
  f = t.file()
  assertTodaysFile(f, 'a sign-out')
  assert.equal(f.account.state, 'logged_out')
  assert.equal(f.account.reason, 'expired')
  assert.equal(f.under.state, 'limited')
  assert.equal(f.under.limit.window, 'five_hour')
  // a sign-in from the phone, through the fake: the limit underneath comes back
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await a.enterCode(`rightcode#${l.state}`)
  await waitFor(() => a.view().signinFlow === null || a.view().signinFlow!.condition === 'broke', 5000, 'the end of the sign-in')
  assert.equal(a.view().signinFlow, null)
  assert.equal(a.view().condition, 'capped')
  f = t.file()
  assertTodaysFile(f, 'a sign-in')
  assert.equal(f.account.state, 'limited')
  assert.equal(f.under, null)
  // a sign-out a check found, and a provider's status
  t.fake.signOut()
  await a.check(true)
  assert.equal(a.view().condition, 'signed_out')
  assert.equal(t.file().account.reason, 'not_logged_in')
  a.keyRefused('p1', 'Invalid API key')
  // every write, not only the last
  assert.ok(t.writes.length >= 5)
  t.writes.forEach((w, i) => assertTodaysFile(w, `write ${i}`))
  // and the code as it is now reads it the same way: a new piece shows the same view
  assert.deepEqual(openAccount(makeHost({ noClaude: true, file: t.file() }).host).view(), a.view())
})

test('providerStatus keeps today\'s shape and words', () => {
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const now = Date.now()
  a.sawBlocker({ kind: 'provider', text: 'limited', account: null, provider: 'limited', resetsAt: now + H, check: false }, { at: now - M, sessionId: 's', providerId: 'p1' })
  assert.deepEqual(a.providerStatus('p1'), { state: 'limited', text: 'limited', since: now - M, resetsAt: now + H, budget: false })
  assert.equal(t.file().providers.p1.state, 'limited')
})

// ---- sign-in words and error codes ----

test('beginSignIn takes the new words; the host and the log get today\'s', async () => {
  const { t, a } = signedOut()
  const v = a.beginSignIn('computer')
  assert.deepEqual(v.signinFlow, { condition: 'launching', link: null, place: 'computer', signinWay: 'plan_signin', trouble: null })
  assert.deepEqual(t.callsOf('startSignInTerminal'), [['subscription']])
  assert.match(t.logText(), /sign-in started: term-1 mac subscription/)
  a.cancelSignIn()
  const s = signedOut()
  const w = s.a.beginSignIn('handset', { method: 'plan_signin' })
  assert.equal(w.signinFlow!.signinWay, 'plan_signin')
  assert.deepEqual(s.t.callsOf('startSignInTerminal'), [['subscription']])
  s.a.cancelSignIn()
  const c = signedOut()
  const x = c.a.beginSignIn('handset', { method: 'console' })
  assert.equal(x.signinFlow!.signinWay, 'console')
  assert.deepEqual(c.t.callsOf('startSignInTerminal'), [['console']])
  assert.match(c.t.logText(), /sign-in started: term-1 phone console/)
  c.a.cancelSignIn()
})

test('each renamed error code is the one thrown in its case; status numbers and sentences unchanged', async () => {
  // not_needed → needless
  const t0 = makeHost()
  const a0 = openAccount(t0.host, FAST)
  await rejects(() => a0.beginSignIn('handset'), 409, 'needless', 'Claude Code is already signed in on this server.')
  // no_login → signin_missing (the rest-account-login-code-refused example's refusal)
  await rejects(a0.enterCode('abc#def'), 409, 'signin_missing', 'No sign-in is running. Start it again.')
  // bad_code → passcode_wrong, not_ready → unprepared
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '300' } })
  a.beginSignIn('handset')
  const l = await waitForCode(a, t, 1)
  await rejects(a.enterCode('a b'), 400, 'passcode_wrong', 'That doesn’t look like a sign-in code. Copy it again.')
  await rejects(a.enterCode('abc'), 400, 'passcode_wrong', 'That isn’t the whole code. Copy it again from the sign-in page.')
  await rejects(a.enterCode('abc#nottheone'), 400, 'passcode_wrong', 'That code is from another sign-in. Open the sign-in page again and copy the code it shows now.')
  const first = a.enterCode(`one#${l.state}`)
  await rejects(a.enterCode(`two#${l.state}`), 409, 'unprepared', 'A code is already on its way. Wait a moment.')
  await first
  await waitFor(() => a.view().signinFlow === null, 5000, 'done')
  // the host's own refusal passes through as it is
  const f = signedOut({ failStart: () => true })
  await rejects(() => f.a.beginSignIn('handset'), 409, 'no_claude', 'Claude Code is not installed.')
})

test('the view of every sign-in word, through the fake', async () => {
  const { t, a } = signedOut({ fakeEnv: { FAKE_CLAUDE_DELAY_MS: '300' } })
  const seen = new Set<string>()
  a.beginSignIn('handset')
  seen.add(a.view().signinFlow!.condition)
  const l = await waitForCode(a, t, 1)
  seen.add(a.view().signinFlow!.condition)
  await a.enterCode(`Wrong#${l.state}`)
  seen.add(a.view().signinFlow!.condition)
  a.cancelSignIn()
  const s = signedOut()
  s.a.beginSignIn('handset')
  await waitForCode(s.a, s.t, 1)
  s.t.term(1).child.kill('SIGINT') // the test's own child
  await waitFor(() => s.a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  seen.add(s.a.view().signinFlow!.condition)
  assert.deepEqual([...seen], ['launching', 'code_awaited', 'wrapping_up', 'broke'])
  for (const w of ['launching', 'code_awaited']) assert.ok(seen.has(w), w)
})

// ---- Change 7: the rest of the view's words, each in its case; the file keeps today's ----

test('Change 7: a blocker\'s state and reasons show the new words; the file holds today\'s', () => {
  const now = Date.now()
  const cases: [AccountState, AccountReason | null, string, string | null][] = [
    ['unknown', null, 'unclear', null],
    ['on_hold', 'org_disabled', 'paused_now', 'org_blocked'],
    ['no_credit', 'out_of_credits', 'credit_out', 'credit_spent'],
    ['no_credit', 'spend_cap', 'credit_out', 'spend_limit'],
    ['no_credit', 'api_credit', 'credit_out', 'prepaid_credit'],
  ]
  for (const [state, reason, condition, cause] of cases) {
    const t = makeHost({ noClaude: true })
    const a = openAccount(t.host)
    const b: Blocker = { kind: state, text: `Claude says ${state}`, account: { state, reason, limit: null }, provider: null, resetsAt: null, check: false }
    a.sawBlocker(b, { at: now - S, sessionId: 's1', providerId: 'anthropic' })
    const what = `${state} ${reason}`
    assert.equal(a.view().condition, condition, what)
    assert.equal(a.view().cause, cause, what)
    // the account message carries the same words
    const msg = t.broadcasts.at(-1)
    assert.equal(msg.topic, 'identity.changed', what)
    assert.equal(msg.identity.condition, condition, what)
    assert.equal(msg.identity.cause, cause, what)
    // the file: today's words, none of the new
    const f = t.file()
    assertTodaysFile(f, what)
    assert.equal(f.account.state, state, what)
    assert.equal(f.account.reason, reason, what)
    // read back, the same view
    assert.deepEqual(openAccount(makeHost({ noClaude: true, file: f }).host).view(), a.view(), what)
  }
})

test('Change 7: a check with no plan after a sign-in shows over; the file holds ended', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  a.applyCheckResult({ loggedIn: true, authMethod: 'claude.ai', apiProvider: 'firstParty', subscriptionType: null }, true, now)
  assert.equal(a.view().condition, 'plan_absent')
  assert.equal(a.view().cause, 'over')
  assert.equal(t.accountBroadcasts().at(-1).identity.cause, 'over')
  const f = t.file()
  assertTodaysFile(f, 'no plan')
  assert.equal(f.account.state, 'no_subscription')
  assert.equal(f.account.reason, 'ended')
})

test('Change 7: a sign-in that ended without signing in shows broke; the file has no sign-in in it', async () => {
  const s = signedOut()
  s.a.beginSignIn('handset')
  await waitForCode(s.a, s.t, 1)
  s.t.term(1).child.kill('SIGINT') // the test's own child
  await waitFor(() => s.a.view().signinFlow?.condition === 'broke', 5000, 'broke')
  assert.equal(s.t.accountBroadcasts().at(-1).identity.signinFlow.condition, 'broke')
  // the sign-in is never kept in the file: nothing of it, old or new, is written
  s.t.writes.forEach((w, i) => assertTodaysFile(w, `write ${i}`))
  assert.ok(!JSON.stringify(s.t.writes).includes('"failed"'))
})

test('change 8: a model limit reaches the wire with bucket llm_window; the file holds model', () => {
  const now = Date.now()
  const t = makeHost({ noClaude: true })
  const a = openAccount(t.host)
  const opus: Limit = { window: 'model', label: 'Opus limit', resetsAt: now + H, autoResumeAt: null, usingCredits: false }
  a.sawBlocker(limited(opus), { at: now - S, sessionId: 's1', providerId: 'anthropic' })
  assert.equal(a.view().condition, 'capped')
  assert.equal(a.view().cap!.bucket, 'llm_window')
  assert.equal(a.view().cap!.caption, 'Opus limit', 'the label is a value, not a name')
  const msg = t.accountBroadcasts().at(-1)
  assert.equal(msg.identity.cap.bucket, 'llm_window')
  // the file and the account's own window word inside the server stay model
  const f = t.file()
  assertTodaysFile(f, 'model limit')
  assert.equal(f.account.limit.window, 'model')
  assert.deepEqual(openAccount(makeHost({ noClaude: true, file: f }).host).view(), a.view(), 'read back the same')
})
