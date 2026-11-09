// Modified by Leonardo Merza, 2026. See NOTICE.
// What stops Claude from replying (docs/PROTOCOL.md, "Account"): Claude Code's API-error entries
// and limit notices classified (pinned to the owner's real lines from his transcripts, Claude Code
// 2.1.296 to 2.1.299) and read from a transcript. The account they feed is tested in test/account/
// and account-link.test.ts.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

// The owner's lines name Moscow time ("resets 2am (Europe/Moscow)"); the notices use the Mac's own.
process.env.TZ = 'Europe/Moscow'
const scratch = mkdtempSync(join(tmpdir(), 'hn-acct-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
for (const d of [process.env.HOME, process.env.ZDOTDIR]) mkdirSync(d, { recursive: true })
// Claude Code here is a stand-in: it never signs anyone in or out. It starts signed in, on Max.
const fakeState = join(scratch, 'fake')
mkdirSync(fakeState)
writeFileSync(join(fakeState, 'signed-in'), '')
process.env.FAKE_CLAUDE_STATE = fakeState
const fake = join(scratch, 'claude-bin')
copyFileSync(join(dirname(fileURLToPath(import.meta.url)), 'fixtures', 'fake-claude.sh'), fake)
chmodSync(fake, 0o755)
process.env.CLAUDE_BIN = fake

const { classifyApiError, classifyNotice, cleanText, parseWhen } = await import('../src/blockers.ts')
const { parseTranscript } = await import('../src/normalize.ts')
const account = await import('../src/account.ts')
const hub = await import('../src/hub.ts')
const hubStore = await import('../src/store.ts')

after(async () => {
  account.cancelLogin()
  await new Promise((r) => setTimeout(r, 300))
  rmSync(scratch, { recursive: true, force: true })
})

const sent: any[] = []
hub.addClient({ send: (s) => sent.push(JSON.parse(s)) })
const until = async (f: () => boolean, ms = 15_000) => {
  const t0 = Date.now()
  while (!f()) {
    if (Date.now() - t0 > ms) throw new Error('timed out waiting')
    await new Promise((r) => setTimeout(r, 50))
  }
}

// ── The owner's lines ────────────────────────────────────────────────────
// Transcript entries as Claude Code wrote them on this Mac (only the error entries, quoted whole).
const info = (resetsAt: number) => ({ status: 'rejected', resetsAt, rateLimitType: 'five_hour', overageStatus: 'rejected', overageDisabledReason: 'org_level_disabled', isUsingOverage: false })
const limitEntry = (uuid: string, ts: string, resetsAt: number, text: string) => ({
  type: 'assistant', uuid, parentUuid: 'p', isSidechain: false, timestamp: ts, cwd: '/tmp/demo', sessionId: 'sess',
  error: 'rate_limit', apiError: 'usage_limit_reached', apiErrorStatus: 429, isApiErrorMessage: true,
  apiErrorParams: { rate_limit_info: info(resetsAt) },
  quotaLimits: { ...info(resetsAt), unifiedRateLimitFallbackAvailable: false, upgradePaths: ['upgrade_plan'], lowPriorityOffer: 'control', lowPriorityRetryAfterSeconds: 20, lowPriorityMaxWaitSeconds: 1200 },
  message: { id: `m-${uuid}`, model: '<synthetic>', role: 'assistant', type: 'message', stop_reason: 'stop_sequence', content: [{ type: 'text', text }] },
})
const REAL = [
  { at: '2026-10-13T21:44:52.946Z', resetsAt: 1791932400, text: "You've hit your session limit · resets 2am (Europe/Moscow)" },
  { at: '2026-10-14T12:32:16.758Z', resetsAt: 1791987600, text: "You've hit your session limit · resets 5:20pm (Europe/Moscow)" },
  { at: '2026-10-14T17:56:50.842Z', resetsAt: 1792005600, text: "You've hit your session limit · resets 10:20pm (Europe/Moscow)" },
  { at: '2026-10-14T22:17:56.540Z', resetsAt: 1792023600, text: "You've hit your session limit · resets 3:20am (Europe/Moscow)" },
  { at: '2026-10-13T10:56:50.701Z', resetsAt: 1791896400, text: "You've hit your session limit · resets 4pm (Europe/Moscow)" },
]
const AUTH_LINE = {
  type: 'assistant', uuid: 'auth-1', parentUuid: 'p', isSidechain: false, timestamp: '2026-10-13T08:45:03.682Z', cwd: '/tmp/demo', sessionId: 'sess',
  error: 'authentication_failed', apiErrorStatus: 403, isApiErrorMessage: true,
  message: { id: '639e6459-4f4c-49fe-ad72-5b0b9aaa59c1', model: '<synthetic>', role: 'assistant', stop_reason: 'stop_sequence', content: [{ type: 'text', text: 'Please run /login · API Error: 403 Request not allowed' }] },
}

test("the owner's session limits: a 5-hour limit, its reset read from rate_limit_info and from the text alike", () => {
  for (const r of REAL) {
    const at = Date.parse(r.at)
    const b = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', status: 429, text: r.text, rateLimitInfo: info(r.resetsAt), builtIn: true, at })
    assert.equal(b.kind, 'limit')
    assert.equal(b.tone, 'warn')
    assert.equal(b.text, r.text)
    assert.deepEqual(b.account, { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: r.resetsAt * 1000, autoResumeAt: null, usingCredits: false } })
    assert.equal(b.check, false)
    // A StopFailure hook carries only the error and the text: the same reset, read from "resets 2am (Europe/Moscow)".
    const hook = classifyApiError({ error: 'rate_limit', text: r.text, builtIn: true, at })
    assert.equal(hook.kind, 'limit')
    assert.equal(hook.resetsAt, r.resetsAt * 1000, r.text)
  }
})

test("the owner's sign-in error and his network error", () => {
  const auth = classifyApiError({ error: 'authentication_failed', status: 403, text: 'Please run /login · API Error: 403 Request not allowed', builtIn: true, at: 0 })
  assert.deepEqual(auth, { kind: 'logged_out', tone: 'error', text: 'Please run /login · API Error: 403 Request not allowed', account: { state: 'logged_out', reason: 'rejected', limit: null }, provider: null, resetsAt: null, check: true })
  const net = classifyApiError({ error: 'server_error', text: 'API Error: Can’t reach the API server — check your internet or DNS (ENOTFOUND)', builtIn: true, at: 0 })
  assert.equal(net.kind, null)
  assert.equal(net.tone, 'error')
  assert.equal(net.account, null)
})

test("the owner's limit notices: when Claude Code carries on, that it won't, and that it does now", () => {
  const armed = classifyNotice('Usage limit reached · continuing automatically at 5:20pm · esc to cancel', Date.parse('2026-10-14T12:32:16.763Z'))
  assert.deepEqual(armed, { kind: 'armed', autoResumeAt: 1791987600000, text: 'Usage limit reached · continuing automatically at 5:20pm' })
  const again = classifyNotice('Usage limit reached again · continuing automatically at 10:20pm · esc to cancel', Date.parse('2026-10-14T17:56:50.839Z'))
  assert.equal(again?.kind === 'armed' && again.autoResumeAt, 1792005600000)
  // The terminal-only tail goes: the phone can't type /rate-limit-options (it has its own button).
  assert.deepEqual(classifyNotice('Automatic continue cancelled · /rate-limit-options to re-arm', 0), { kind: 'cancelled', text: 'Automatic continue cancelled' })
  assert.deepEqual(classifyNotice('Usage limit reset · continuing automatically', 0), { kind: 'reset', text: 'Usage limit reset · continuing automatically' })
  // His other notice-level lines aren't the limit's.
  assert.equal(classifyNotice('Compacted while idle, before the prompt cache expired', 0), null)
  assert.equal(classifyNotice('Saved to /Users/x/.claude/settings.json (environment, soft_deny). Run `claude auto-mode config` to see the effective result.', 0), null)
})

// ── Claude Code's other wordings (2.1.300's own strings) ─────────────────
test('weekly, model and credit limits, spend caps, and the 429s that are no quota', () => {
  const at = Date.parse('2026-10-15T09:00:00Z')
  const weekly = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You've hit your weekly limit · resets Oct 17, 10am (Europe/Moscow)", rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day' }, builtIn: true, at })
  assert.equal(weekly.account?.limit?.window, 'seven_day')
  assert.equal(weekly.account?.limit?.label, 'weekly limit')
  assert.equal(weekly.resetsAt, Date.parse('2026-10-17T07:00:00Z'))
  const opus = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You've hit your Opus limit · resets Oct 18, 9:30am", rateLimitInfo: { status: 'rejected', rateLimitType: 'seven_day_opus', resetsAt: 1792305000 }, builtIn: true, at })
  assert.equal(opus.kind, 'model')
  assert.deepEqual(opus.account?.limit, { window: 'model', label: 'Opus limit', resetsAt: 1792305000000, autoResumeAt: null, usingCredits: false })
  const credits = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You're out of usage credits · resets Nov 1, 3am", rateLimitInfo: { status: 'rejected', rateLimitType: 'overage', overageDisabledReason: 'out_of_credits', overageResetsAt: 1793491200 }, builtIn: true, at })
  assert.equal(credits.kind, 'no_credit')
  assert.deepEqual(credits.account, { state: 'no_credit', reason: 'out_of_credits', limit: { window: 'credits', label: 'usage credits', resetsAt: 1793491200000, autoResumeAt: null, usingCredits: false } })
  const cap = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You've hit your org's monthly spend limit · ask your admin to raise it", rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', overageDisabledReason: 'org_spend_cap_reached' }, builtIn: true, at })
  assert.equal(cap.account?.state, 'no_credit')
  assert.equal(cap.account?.reason, 'spend_cap')
  // Past the limit on usage credits Claude carries on: the account says so, the session isn't stopped.
  const paid = classifyApiError({ error: 'rate_limit', rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', resetsAt: 1791932400, isUsingOverage: true }, builtIn: true, at })
  assert.equal(paid.kind, null)
  assert.equal(paid.account?.limit?.usingCredits, true)
  const transient = classifyApiError({ error: 'rate_limit', status: 429, transient: true, text: 'API Error: Server is temporarily limiting requests (not your usage limit) · Rate limited', builtIn: true, at })
  assert.deepEqual([transient.kind, transient.account, transient.tone], [null, null, 'warn'])
  const creditsModel = classifyApiError({ error: 'rate_limit', apiError: 'model_requires_usage_credits', text: 'Fable 5 requires usage credits. Turn them on at claude.ai/settings/usage', builtIn: true, at })
  assert.deepEqual([creditsModel.kind, creditsModel.account], ['model', null])
  const legacy = classifyApiError({ text: 'Claude AI usage limit reached|1791932400', builtIn: true, at })
  assert.deepEqual([legacy.kind, legacy.resetsAt, legacy.text], ['limit', 1791932400000, 'Claude AI usage limit reached'])
})

test('signed out, the plan, a hold, credit, and other providers', () => {
  const k = (text: string, error = 'authentication_failed', builtIn = true, status?: number) => classifyApiError({ error, text, builtIn, status, at: 0 })
  assert.equal(k('Login expired · Please run /login').account?.reason, 'expired')
  assert.equal(k('Failed to authenticate: OAuth session expired and could not be refreshed').account?.reason, 'expired')
  assert.equal(k('OAuth token revoked · Please run /login').account?.reason, 'revoked')
  assert.equal(k('Not logged in · Please run /login').account?.reason, 'not_logged_in')
  const org = k('Your organization has disabled Claude subscription access for Claude Code · …', 'oauth_org_not_allowed')
  assert.deepEqual([org.kind, org.account?.state, org.account?.reason, org.check], ['no_subscription', 'no_subscription', 'org_disabled', true])
  const hold = k("Your account is on hold and can't use Claude Code. View details or appeal: https://claude.ai/restricted", 'account_on_hold')
  assert.equal(hold.account?.state, 'on_hold')
  assert.match(hold.text, /claude\.ai\/restricted/)
  const pro = k('Claude Opus is not available with the Claude Pro plan. If you have updated your subscription plan recently, run /logout and /login for the plan to take effect.', 'invalid_request')
  assert.deepEqual([pro.kind, pro.account, pro.check], ['model', null, true])
  assert.deepEqual([k('Credit balance is too low', 'billing_error').account?.reason], ['api_credit'])
  // Another provider's trouble is its own: its key, its credit, its limits. The account hears nothing.
  const key = k('Please run /login · API Error: 401 {"error":"invalid key"}', 'authentication_failed', false, 401)
  assert.deepEqual([key.kind, key.provider, key.account], ['provider', 'bad_key', null])
  assert.equal(k('API Error: 402 {"error":{"message":"Insufficient credits"}}', 'unknown', false, 402).provider, 'no_credit')
  assert.equal(k('Credit balance is too low', 'billing_error', false).provider, 'no_credit')
  assert.equal(k('API Error: 429 Too many requests', 'rate_limit', false, 429).provider, 'limited')
})

test('request ids are taken out of what the phone shows', () => {
  assert.equal(cleanText('API Error: 500 {"type":"error","error":{"type":"api_error","message":"Internal"},"request_id":"req_011CVabcdefghij"}'), 'API Error: 500 {"type":"error","error":{"type":"api_error","message":"Internal"}}')
  assert.equal(cleanText('API Error: Overloaded · request_id: req_011CVabcdefghij'), 'API Error: Overloaded')
  assert.equal(cleanText('Failed (request id: req_011CVabcdefghij)'), 'Failed')
  assert.equal(cleanText('Overloaded ·  request_id:\n req_011CVabcdefghij  · try later'), 'Overloaded · try later')
  assert.equal(cleanText("You've hit your session limit ·  ·\n · "), "You've hit your session limit")
  assert.equal(cleanText('x'.repeat(300)).length, 200)
})

test('cleaning a line stays linear, whatever the server put in it', () => {
  // Two open-ended whitespace runs side by side took 12 s on 4000 spaces (cubic).
  for (const s of [
    'x' + ' '.repeat(200_000) + 'x',
    ' '.repeat(200_000) + '·',
    ' ·'.repeat(100_000) + ' ',
    '\t\n '.repeat(60_000) + 'request id req_0123456789',
    'request id: req_'.repeat(20_000),
    ' · request_id: req_0123456789'.repeat(10_000),
    ',"request_id":"req_'.repeat(20_000),
    'req_' + 'a'.repeat(200_000),
  ]) {
    const t0 = performance.now()
    cleanText(s, 1000)
    assert.ok(performance.now() - t0 < 1500, `${JSON.stringify(s.slice(0, 12))}… took ${Math.round(performance.now() - t0)} ms`)
  }
})

test('credits that ran out stop the session even while it ran on them; credits refused carry nothing on', () => {
  const at = Date.parse('2026-10-15T09:00:00Z')
  const base = { status: 'rejected', rateLimitType: 'five_hour', resetsAt: 1791932400 }
  // Running on credits when they ran out: the account is out of credit, and the session stopped (not a failed run).
  const out = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You're out of usage credits · resets Nov 1, 3am", rateLimitInfo: { ...base, rateLimitType: 'overage', overageStatus: 'rejected', overageDisabledReason: 'out_of_credits', overageResetsAt: 1793491200, isUsingOverage: true }, builtIn: true, at })
  assert.deepEqual([out.kind, out.account?.state, out.account?.reason, out.account?.limit?.usingCredits], ['no_credit', 'no_credit', 'out_of_credits', false])
  // Credits refused: the limit stops it.
  const refused = classifyApiError({ error: 'rate_limit', apiError: 'usage_limit_reached', text: "You've hit your session limit · resets 2am", rateLimitInfo: { ...base, isUsingOverage: true, overageStatus: 'rejected' }, builtIn: true, at })
  assert.deepEqual([refused.kind, refused.account?.limit?.usingCredits], ['limit', false])
  // Credits that still take it, warned or not: Claude carries on.
  for (const overageStatus of ['allowed', 'allowed_warning']) {
    const paid = classifyApiError({ error: 'rate_limit', rateLimitInfo: { ...base, isUsingOverage: true, overageStatus }, builtIn: true, at })
    assert.deepEqual([paid.kind, paid.account?.limit?.usingCredits], [null, true], overageStatus)
  }
  // Another provider's limit says when it's over, when it can.
  const gw = classifyApiError({ error: 'rate_limit', status: 429, text: "You've hit your limit · resets 2am (Europe/Moscow)", builtIn: false, at: Date.parse('2026-10-13T21:44:52.946Z') })
  assert.deepEqual([gw.provider, gw.resetsAt], ['limited', 1791932400000])
})

test('times as Claude Code writes them', () => {
  const now = Date.parse('2026-10-14T22:30:00Z') // 01:30 in Moscow
  assert.equal(parseWhen('2am (Europe/Moscow)', now), Date.parse('2026-10-14T23:00:00Z'))
  assert.equal(parseWhen('1am', now), Date.parse('2026-10-15T22:00:00Z')) // passed already: tomorrow's
  assert.equal(parseWhen('Oct 17, 10:30am (Europe/Moscow)', now), Date.parse('2026-10-17T07:30:00Z'))
  assert.equal(parseWhen('Jan 3, 9am (UTC)', Date.parse('2026-12-30T12:00:00Z')), Date.parse('2027-01-03T09:00:00Z'))
  assert.equal(parseWhen('Jan 3, 2028, 9am (UTC)', now), Date.parse('2028-01-03T09:00:00Z'))
  assert.equal(parseWhen('10pm (America/New_York)', Date.parse('2026-10-15T12:00:00Z')), Date.parse('2026-10-16T02:00:00Z'))
  assert.equal(parseWhen('soon', now), null)
  assert.equal(parseWhen('13pm', now), null)
})

// ── Reading a transcript ─────────────────────────────────────────────────
const reply = (uuid: string, ts: string, text: string) => ({ type: 'assistant', uuid, parentUuid: 'p', timestamp: ts, isSidechain: false, message: { id: `m-${uuid}`, model: 'claude-opus-4-8', role: 'assistant', content: [{ type: 'text', text }] } })
const prompt = (uuid: string, ts: string, text: string) => ({ type: 'user', uuid, parentUuid: null, timestamp: ts, isSidechain: false, message: { role: 'user', content: text } })
const notice = (uuid: string, ts: string, content: string) => ({ type: 'system', subtype: 'informational', level: 'notice', isMeta: false, uuid, timestamp: ts, content })
const read = (...lines: object[]) => parseTranscript(lines.map((l) => JSON.stringify(l)).join('\n'))

test("a limit in a transcript is a notice, never Claude's words, and its session's blocker until the reset", () => {
  const st = read(
    prompt('u1', '2026-10-14T12:30:00.000Z', 'carry on'),
    reply('r1', '2026-10-14T12:31:00.000Z', 'Done with the parser.'),
    prompt('u2', '2026-10-14T12:32:10.000Z', 'now the tests'),
    limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text),
    notice('n1', '2026-10-14T12:32:16.763Z', 'Usage limit reached · continuing automatically at 5:20pm · esc to cancel'),
  )
  assert.equal(st.lastText, 'Done with the parser.')
  assert.ok(!st.events.some((e) => e.kind === 'assistant' && e.text.includes('hit your')))
  const ev = st.events.find((e) => e.id === 'lim')
  assert.deepEqual(ev && { ...ev, ts: 0 }, { id: 'lim', kind: 'notice', ts: 0, text: REAL[1]!.text, tone: 'warn', blocker: 'limit' })
  const n = st.events.find((e) => e.id === 'n1')
  assert.deepEqual(n && { ...n, ts: 0 }, { id: 'n1', kind: 'notice', ts: 0, text: 'Usage limit reached · continuing automatically at 5:20pm', tone: 'info' })
  assert.deepEqual(st.blocker?.blocked, { kind: 'limit', text: REAL[1]!.text, resetsAt: 1791987600000, autoResumeAt: 1791987600000 })
  // The reply was to a request sent before the limit: the account hears it was fine then.
  assert.deepEqual(st.account.map((x) => [x.kind, x.at]), [['healthy', Date.parse('2026-10-14T12:30:00.000Z')], ['blocker', Date.parse(REAL[1]!.at)], ['notice', Date.parse('2026-10-14T12:32:16.763Z')]])
  // Cancelled, then the reset: the blocker goes.
  for (const l of [notice('n2', '2026-10-14T12:40:00.000Z', 'Automatic continue cancelled · /rate-limit-options to re-arm')]) {
    const st2 = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), l)
    assert.equal(st2.blocker?.blocked.autoResumeAt, null)
  }
  const reset = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), notice('n3', '2026-10-14T14:21:17.127Z', 'Usage limit reset · continuing automatically'))
  assert.equal(reset.blocker, null)
  // A real reply after it ends it too.
  const after = read(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text), prompt('u3', '2026-10-14T14:30:00.000Z', 'go'), reply('r2', '2026-10-14T14:30:10.000Z', 'Back at it.'))
  assert.equal(after.blocker, null)
  assert.equal(after.lastText, 'Back at it.')
})

test("the owner's sign-in error, then /login: blocked, then not", () => {
  const login = { type: 'system', subtype: 'local_command', level: 'info', isMeta: false, uuid: 'l1', parentUuid: 'c1', timestamp: '2026-10-13T08:45:59.489Z', content: '<local-command-stdout>Login successful</local-command-stdout>' }
  const st = read(AUTH_LINE)
  assert.deepEqual(st.blocker?.blocked, { kind: 'logged_out', text: 'Please run /login · API Error: 403 Request not allowed', resetsAt: null, autoResumeAt: null })
  assert.equal(st.events[0]?.kind, 'notice')
  const st2 = read(AUTH_LINE, login)
  assert.equal(st2.blocker, null)
  assert.deepEqual(st2.account.map((x) => x.kind), ['blocker', 'login'])
})

test("a subagent's limit left in the main transcript only tells the account", () => {
  const st = read({ ...limitEntry('sub', REAL[4]!.at, REAL[4]!.resetsAt, REAL[4]!.text), isSidechain: true })
  assert.deepEqual(st.events, [])
  assert.equal(st.blocker, null)
  assert.deepEqual(st.account.map((x) => x.kind), ['blocker'])
})

// ── Through the hub ──────────────────────────────────────────────────────
test("another provider's trouble is its own: its card says so until it replies", () => {
  const { saveProvider, listProviders } = hubStore
  const p = saveProvider({ name: 'OpenRouter', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const now = Date.now()
  hub.upsertSession('or-1', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'working' })
  hub.blockSession('or-1', classifyApiError({ error: 'unknown', status: 402, text: 'API Error: 402 Insufficient credits', builtIn: false, at: now }), now)
  assert.equal(account.getAccount().state, 'ok')
  assert.deepEqual(listProviders().find((x: any) => x.id === p.id)?.status?.state, 'no_credit')
  assert.ok(sent.some((m) => m.t === 'providers' && m.providers.some((x: any) => x.status?.state === 'no_credit')))
  assert.equal(hub.getSession('or-1')!.blocked?.kind, 'provider')
  hub.sessionHealthy('or-1', now + 1000, 'anthropic/claude-sonnet-4')
  assert.equal(listProviders().find((x: any) => x.id === p.id)?.status, null)
  assert.equal(hub.getSession('or-1')!.blocked, null)
})
test('a session blocked by a limit whose reset has passed is blocked no more', async () => {
  await new Promise((r) => setTimeout(r, 5))
  hub.upsertSession('bl-1', { cwd: scratch, origin: 'terminal', state: 'idle' })
  hub.setBlocked('bl-1', { kind: 'limit', text: 'x', resetsAt: Date.now() - 1000, autoResumeAt: null }, Date.now() - 60_000)
  assert.equal(hub.getSession('bl-1')!.blocked, null)
  const resetsAt = Date.now() + 60_000
  hub.setBlocked('bl-1', { kind: 'limit', text: 'x', resetsAt, autoResumeAt: null }, Date.now())
  assert.equal(hub.getSession('bl-1')!.blocked?.resetsAt, resetsAt)
})

test('StopFailure: the session stops idle with why, and Claude Code\'s error never becomes its last words', async () => {
  const { handleHook } = await import('../src/hooks.ts')
  hub.upsertSession('sf-1', { cwd: scratch, origin: 'terminal', state: 'working', lastText: 'Done with the parser.' })
  await handleHook({ session_id: 'sf-1', hook_event_name: 'StopFailure', cwd: scratch, error: 'rate_limit', error_details: '429', last_assistant_message: "You've hit your session limit · resets 2am (Europe/Moscow)" }, {} as never, {} as never)
  const s = hub.getSession('sf-1')!
  assert.deepEqual([s.state, s.blocked?.kind, s.lastText], ['idle', 'limit', 'Done with the parser.'])
  assert.ok((s.blocked?.resetsAt ?? 0) > Date.now())
  // A subagent's own StopFailure isn't the session's.
  hub.upsertSession('sf-2', { cwd: scratch, origin: 'terminal', state: 'working' })
  await handleHook({ session_id: 'sf-2', hook_event_name: 'StopFailure', cwd: scratch, agent_id: 'a0123456789abcdef', error: 'rate_limit', last_assistant_message: "You've hit your session limit · resets 2am" }, {} as never, {} as never)
  assert.equal(hub.getSession('sf-2')!.blocked, null)
  account.tickAccount(Date.now() + 2 * 86400_000)
})

test('StopFailure is installed with the hooks and added to an older install, but never required', async () => {
  const { addOptionalHooks, installIntegration, integrationStatus, uninstallIntegration } = await import('../src/hooks.ts')
  const file = join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')
  assert.equal(addOptionalHooks(), false) // nothing installed: nothing added
  installIntegration()
  assert.ok(JSON.parse(readFileSync(file, 'utf8')).hooks.StopFailure)
  // An install from before StopFailure: still installed, and the hook is added at start.
  const s = JSON.parse(readFileSync(file, 'utf8'))
  delete s.hooks.StopFailure
  writeFileSync(file, JSON.stringify(s))
  assert.equal(integrationStatus().hooks.installed, true)
  assert.equal(addOptionalHooks(), true)
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).hooks.StopFailure[0].hooks[0].type, 'http')
  assert.equal(addOptionalHooks(), false)
  uninstallIntegration()
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).hooks?.StopFailure, undefined)
})

test('a session seen for the first time is announced at once, then only when it changes', () => {
  const n = sent.length
  hub.upsertSession('first-seen', { cwd: scratch, origin: 'terminal' })
  assert.deepEqual(sent.slice(n).filter((m) => m.t === 'session').map((m) => [m.session.id, m.session.state]), [['first-seen', 'idle']])
  const n2 = sent.length
  hub.upsertSession('first-seen', { cwd: scratch, origin: 'terminal' })
  assert.equal(sent.slice(n2).filter((m) => m.t === 'session').length, 0)
})

test("a fork's copy of its parent's history shows the limit but neither tells the account nor stops the fork", () => {
  // As Claude Code writes a fork: the parent's entries, same uuid and time, with forkedFrom.
  const copy = (o: any) => ({ ...o, sessionId: 'fork', forkedFrom: { sessionId: 'sess', messageUuid: o.uuid } })
  const st = read(copy(prompt('u1', '2026-10-14T12:30:00.000Z', 'carry on')), copy(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text)))
  assert.deepEqual(st.events.map((e) => [e.kind, e.kind === 'notice' ? e.blocker : null]), [['user', null], ['notice', 'limit']])
  assert.equal(st.blocker, null)
  assert.deepEqual(st.account, [])
  // Its own lines after the copy count as ever.
  const own = read(copy(limitEntry('lim', REAL[1]!.at, REAL[1]!.resetsAt, REAL[1]!.text)), prompt('u2', '2026-10-14T12:40:00.000Z', 'go on'), limitEntry('lim2', '2026-10-14T12:40:05.000Z', REAL[1]!.resetsAt, REAL[1]!.text))
  assert.equal(own.blocker?.id, 'lim2')
  assert.deepEqual(own.account.map((n) => n.kind), ['blocker'])
})

test('moved to another provider and read again (a daemon restart): its limit from before is neither the new provider\'s nor its blocker', async () => {
  const p = hubStore.saveProvider({ name: 'Elsewhere', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const now = Date.now()
  const id = 'aaaaaaaa-0000-4000-8000-000000000101'
  const cwd = join(scratch, 'moved')
  const file = hub.transcriptPathFor(cwd, id)
  mkdirSync(dirname(file), { recursive: true })
  const at = (ms: number) => new Date(ms).toISOString()
  const resetsAt = Math.ceil((now + 3600_000) / 1000)
  writeFileSync(file, [prompt('m1', at(now - 120_000), 'carry on'), limitEntry('mlim', at(now - 60_000), resetsAt, "You've hit your session limit · resets 2am"), prompt('m2', at(now - 1000), 'go on')].map((l) => JSON.stringify(l)).join('\n') + '\n')
  // Moved half a minute ago, from the built-in provider, as "Continue on Elsewhere" records it.
  hubStore.saveManaged({ id, cwd, providerId: p.id, model: null, permissionMode: 'default', createdAt: now - 300_000, engine: 'term', providerAt: now - 30_000, providerFrom: 'anthropic' })
  const r = hub.upsertSession(id, { cwd, origin: 'hypernova', providerId: p.id, state: 'idle' })
  const st = hub.ensureParsed(r)
  assert.equal(account.providerStatus(p.id), null)
  assert.equal(hub.getSession(id)!.blocked, null)
  // The notice is still there, read as the built-in provider's limit it was.
  assert.equal(st.events.find((e) => e.id === 'mlim')?.kind === 'notice' && (st.events.find((e) => e.id === 'mlim') as any).blocker, 'limit')
  hubStore.deleteProvider(p.id)
})

test("a provider deleted under its sessions: their 401 and 402 are nobody's (least of all the account's), and each says it was removed", async () => {
  const runner = await import('../src/runner.ts')
  const p = hubStore.saveProvider({ name: 'Gone soon', kind: 'openrouter', apiKey: 'test-only-not-a-key' })
  const before = account.getAccount().state
  const now = Date.now()
  // A terminal still running on the old key, an SDK session between turns, one that ended.
  hub.upsertSession('rm-term', { cwd: scratch, origin: 'terminal', providerId: p.id, state: 'working' })
  hubStore.saveManaged({ id: 'rm-sdk', cwd: scratch, providerId: p.id, model: null, permissionMode: 'default', createdAt: now, engine: 'sdk' })
  hub.upsertSession('rm-sdk', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'idle' })
  hub.upsertSession('rm-ended', { cwd: scratch, origin: 'hypernova', providerId: p.id, state: 'ended' })
  hubStore.deleteProvider(p.id)
  account.noteProviderRemoved(p.id, now)
  assert.equal(hub.getSession('rm-term')!.blocked, null)
  assert.deepEqual([hub.getSession('rm-sdk')!.blocked?.kind, hub.getSession('rm-sdk')!.blocked?.text], ['provider', hubStore.REMOVED_TEXT])
  assert.equal(hub.getSession('rm-ended')!.blocked?.kind, 'provider')
  // The terminal's next requests are refused: out of credit, then the key. Neither is the account's.
  const builtIn = hubStore.isSubscription(p.id)
  assert.equal(builtIn, false)
  hub.blockSession('rm-term', classifyApiError({ error: 'billing_error', status: 402, text: 'API Error: 402 Insufficient credits.', builtIn, at: now }), now)
  hub.blockSession('rm-term', classifyApiError({ error: 'authentication_failed', status: 401, text: 'API Error: 401 invalid x-api-key', builtIn, at: now }), now)
  assert.equal(account.getAccount().state, before)
  assert.equal(account.providerStatus(p.id), null)
  assert.equal(hub.getSession('rm-term')!.blocked?.kind, 'provider')
  // Still removed a while later (nothing clears it but a move).
  hub.reviewBlocked()
  assert.equal(hub.getSession('rm-sdk')!.blocked?.kind, 'provider')
  // A new session on it is refused, and the SDK session's next prompt goes nowhere.
  assert.throws(() => runner.createSession({ cwd: scratch, providerId: p.id, prompt: 'hello' }), (e: any) => e.status === 404 && e.code === 'no_provider')
  hub.upsertSession('rm-sdk', { blocked: null })
  runner.sendPrompt('rm-sdk', 'carry on')
  await until(() => hub.getSession('rm-sdk')!.blocked?.kind === 'provider')
  const evs = hub.eventsFor('rm-sdk')
  assert.deepEqual(evs.slice(-2).map((e: any) => [e.kind, e.kind === 'notice' ? e.text : e.text]), [['user', 'carry on'], ['notice', `Not sent. ${hubStore.REMOVED_TEXT}`]])
  assert.equal(hub.getSession('rm-sdk')!.state, 'idle')
  assert.equal(account.getAccount().state, before)
})
