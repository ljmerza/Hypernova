import '../hooks-support/home.ts'
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError, readProviderReset } from '../../src/blockers/api-error.ts'
import type { ApiErrorFacts } from '../../src/blockers/types.ts'

const AT = Date.UTC(2026, 10, 9, 15, 0)
const SEC = Math.floor(AT / 1000)

const read = (f: Partial<ApiErrorFacts>) => readApiError({ builtIn: true, at: AT, ...f })
const notice = (tone: 'warn' | 'error', text: string) => ({ kind: null, tone, text, account: null, provider: null, resetsAt: null, check: false })
const prov = (provider: string, tone: string, text: string, resetsAt: number | null = null) =>
  ({ kind: 'provider', tone, text, account: null, provider, resetsAt, check: false })

// ---- text

test('text: tidied; the legacy form; empty is "API Error: <err> (<status>)"', () => {
  assert.equal(read({ text: '  Overloaded  (request id: req_abc123)  ' }).text, 'Overloaded')
  assert.equal(read({ text: '', error: 'overloaded', status: 529 }).text, 'API Error: overloaded (529)')
  assert.equal(read({ text: 7, error: 'overloaded' }).text, 'API Error: overloaded')
  assert.equal(read({}).text, 'API Error')
  const legacy = read({ text: `Claude AI usage limit reached|${SEC + 3600}` })
  assert.deepEqual(legacy, {
    kind: 'limit', tone: 'warn', text: 'Claude AI usage limit reached',
    account: { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: (SEC + 3600) * 1000, autoResumeAt: null, usingCredits: false } },
    provider: null, resetsAt: (SEC + 3600) * 1000, check: false,
  })
})

// ---- 1. another provider

test('provider: in-flight budget is limited, reset from the body or a minute', () => {
  const body = 'API Error: 429 {\\"error\\":{\\"metadata\\":{\\"limit_source\\":\\"openrouter_in_flight_budget\\"}}}'
  const r = read({ builtIn: false, text: body })
  assert.deepEqual(r, prov('limited', 'warn', r.text, AT + 60_000))
  assert.deepEqual(read({ builtIn: false, text: 'Your in-flight budget is used up; retry-after: 30' }).resetsAt, AT + 30_000)
})

test('provider: key, guardrail, workspace budgets are no_credit with budget: true', () => {
  for (const text of [
    '{"limit_source": "openrouter_key_limit"}',
    '{"limit_source":"openrouter_guardrail_budget"}',
    '{\\"limit_source\\":\\"openrouter_workspace_budget\\"}',
    'Key limit exceeded', 'guardrail budget hit', 'Budget limit reached for this key', 'spending limit exceeded', 'Spend limit reached',
  ]) {
    assert.deepEqual(read({ builtIn: false, text }), { ...prov('no_credit', 'error', text), budget: true }, text)
  }
  // a named source wins over the words
  assert.equal(read({ builtIn: false, text: '{"limit_source":"openrouter_credits"} key limit exceeded' }).budget, undefined)
})

test('provider: credits run out is no_credit without budget', () => {
  for (const f of [
    { text: '{"limit_source":"openrouter_credits"}' }, { status: 402, text: 'Payment required' }, { error: 'billing_error', text: 'x' },
    { text: 'Insufficient credits. Add more' }, { text: 'Your credit balance is too low' }, { text: 'You are out of credits' },
  ]) {
    const r = read({ builtIn: false, ...f })
    assert.deepEqual(r, prov('no_credit', 'error', r.text), JSON.stringify(f))
    assert.equal('budget' in r, false)
  }
})

test('provider: 429 is limited with the reset it gives, or null', () => {
  assert.deepEqual(read({ builtIn: false, status: 429, text: 'Too many requests, try again in 20 seconds' }),
    prov('limited', 'warn', 'Too many requests, try again in 20 seconds', AT + 20_000))
  assert.deepEqual(read({ builtIn: false, text: 'API Error: 429 slow down' }), prov('limited', 'warn', 'API Error: 429 slow down', null))
  assert.deepEqual(read({ builtIn: false, error: 'rate_limit', text: 'busy' }), prov('limited', 'warn', 'busy', null))
})

test('provider: a bad key', () => {
  for (const f of [
    { status: 401, text: 'x' }, { status: 403, text: 'x' }, { error: 'authentication_failed', text: 'x' }, { error: 'oauth_org_not_allowed', text: 'x' },
    { text: 'got authentication_error back' }, { text: 'permission_error' }, { text: 'Invalid API key · check it' }, { text: 'Failed to authenticate.' },
    { text: 'Please run /login' }, { text: 'API Error: 401 nope' }, { text: 'API Error 403' },
  ]) {
    const r = read({ builtIn: false, ...f })
    assert.deepEqual(r, prov('bad_key', 'error', r.text), JSON.stringify(f))
  }
})

test('provider: down', () => {
  for (const f of [
    { error: 'overloaded', text: 'x' }, { error: 'server_error', text: 'x' }, { status: 503, text: 'x' }, { text: 'Upstream overloaded' },
    { text: 'API Error: 502 bad gateway' }, { text: 'Connection error.' }, { text: 'Request timed out.' }, { text: 'connect ECONNREFUSED 1.2.3.4' },
    { text: 'read ECONNRESET' }, { text: 'socket hang up' }, { text: 'TypeError: fetch failed' },
  ]) {
    const r = read({ builtIn: false, ...f })
    assert.deepEqual(r, prov('down', 'warn', r.text), JSON.stringify(f))
  }
})

test('provider: the status from the start of the line when none is given', () => {
  assert.equal(read({ builtIn: false, text: 'API Error: 402 {"message":"pay"}' }).provider, 'no_credit')
  assert.equal(read({ builtIn: false, text: 'API Error: 500' }).provider, 'down')
})

test('provider: nothing it knows falls through to the rest', () => {
  assert.deepEqual(read({ builtIn: false, text: 'API Error: 400 bad request' }), notice('error', 'API Error: 400 bad request'))
  assert.deepEqual(read({ builtIn: false, text: "You've hit your limit · resets 5pm" }),
    prov('limited', 'warn', "You've hit your limit · resets 5pm", Date.UTC(2026, 10, 9, 17, 0)))
  assert.deepEqual(read({ builtIn: false, text: "You've hit your limit", rateLimitInfo: { resetsAt: SEC + 99 } }),
    prov('limited', 'warn', "You've hit your limit", (SEC + 99) * 1000))
  assert.deepEqual(read({ builtIn: false, text: 'Your account is on hold' }).kind, 'on_hold')
})

// ---- 2. quotas and credit

test('quota: a session limit with the line\'s reset', () => {
  assert.deepEqual(read({ error: 'rate_limit', text: "You've hit your session limit · resets 5pm" }), {
    kind: 'limit', tone: 'warn', text: "You've hit your session limit · resets 5pm",
    account: { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: Date.UTC(2026, 10, 9, 17, 0), autoResumeAt: null, usingCredits: false } },
    provider: null, resetsAt: Date.UTC(2026, 10, 9, 17, 0), check: false,
  })
})

test('quota: the curly apostrophe counts, and the label reads to " · "', () => {
  const r = read({ text: 'You’ve reached your weekly limit · resets Nov 12, 9am' })
  assert.equal(r.kind, 'limit')
  assert.equal(r.account?.limit?.window, 'seven_day')
  assert.equal(r.account?.limit?.label, 'weekly limit')
  assert.equal(r.resetsAt, Date.UTC(2026, 10, 12, 9, 0))
})

test('quota: the window and label from rateLimitInfo', () => {
  const info = (rateLimitType: string, extra = {}) => ({ status: 'rejected', resetsAt: SEC + 100, rateLimitType, ...extra })
  const cases: [string, string, string, string][] = [
    ['five_hour', 'five_hour', 'session limit', 'limit'],
    ['seven_day', 'seven_day', 'weekly limit', 'limit'],
    ['seven_day_opus', 'model', 'Opus limit', 'model'],
    ['seven_day_sonnet', 'model', 'Sonnet limit', 'model'],
    ['seven_day_overage_included', 'model', 'Fable limit', 'model'],
    ['seven_day_other', 'model', 'usage limit', 'model'],
  ]
  for (const [type, window, label, kind] of cases) {
    const r = read({ error: 'rate_limit', rateLimitInfo: info(type) })
    assert.equal(r.kind, kind, type)
    assert.equal(r.text, 'API Error: rate_limit')
    assert.deepEqual(r.account, { state: 'limited', reason: null, limit: { window, label, resetsAt: (SEC + 100) * 1000, autoResumeAt: null, usingCredits: false } }, type)
    assert.equal(r.resetsAt, (SEC + 100) * 1000)
  }
  const overage = read({ apiError: 'usage_limit_reached', rateLimitInfo: { rateLimitType: 'overage', resetsAt: SEC + 1, overageResetsAt: SEC + 2 } })
  assert.equal(overage.account?.limit?.window, 'credits')
  assert.equal(overage.account?.limit?.label, 'usage credit limit')
  assert.equal(overage.resetsAt, (SEC + 2) * 1000)
  assert.equal(overage.kind, 'limit')
})

test('quota: the window from the label when there is no type', () => {
  const w = (text: string) => read({ text }).account?.limit?.window
  assert.equal(w("You've hit your weekly limit"), 'seven_day')
  assert.equal(w("You've hit your Opus limit"), 'model')
  assert.equal(w("You've hit your opus limit · resets 5pm"), 'model')
  assert.equal(w("You've hit your Opus weekly limit"), 'five_hour')
  assert.equal(w("You've hit your credit cap"), 'credits')
  assert.equal(w("You've hit your limit"), 'five_hour')
})

test('quota: out of credits is no_credit, label "usage credits", the overage reset', () => {
  assert.deepEqual(read({ text: "You're out of extra usage · resets Dec 1, 12am", rateLimitInfo: { status: 'rejected', resetsAt: SEC + 10, overageResetsAt: SEC + 20 } }), {
    kind: 'no_credit', tone: 'warn', text: "You're out of extra usage · resets Dec 1, 12am",
    account: { state: 'no_credit', reason: 'out_of_credits', limit: { window: 'credits', label: 'usage credits', resetsAt: (SEC + 20) * 1000, autoResumeAt: null, usingCredits: false } },
    provider: null, resetsAt: (SEC + 20) * 1000, check: false,
  })
  const r = read({ apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'out_of_credits', rateLimitType: 'five_hour', isUsingOverage: true } })
  assert.equal(r.kind, 'no_credit')
  assert.equal(r.account?.reason, 'out_of_credits')
  assert.equal(r.account?.limit?.usingCredits, false)
  assert.equal(read({ text: 'Your org is out of usage credits' }).account?.reason, 'out_of_credits')
})

test('quota: a spend cap is no_credit with reason spend_cap', () => {
  for (const f of [
    { text: "You've hit your org's monthly spend limit · resets Dec 1" },
    { text: "Your group's usage limit is set to $0" },
    { apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'org_spend_cap_reached', rateLimitType: 'five_hour' } },
    { apiError: 'usage_limit_reached', rateLimitInfo: { overageDisabledReason: 'org_level_disabled_until' } },
    { text: "You've reached your shared budget" },
  ]) {
    const r = read(f)
    assert.equal(r.kind, 'no_credit', JSON.stringify(f))
    assert.equal(r.account?.state, 'no_credit')
    assert.equal(r.account?.reason, 'spend_cap')
    assert.equal(r.account?.limit?.window, 'credits')
  }
})

test('quota: using credits is a notice-like reading (kind null) with the limit', () => {
  const r = read({ error: 'rate_limit', rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', resetsAt: SEC + 5, isUsingOverage: true, overageStatus: 'allowed_warning' } })
  assert.equal(r.kind, null)
  assert.deepEqual(r.account, { state: 'limited', reason: null, limit: { window: 'five_hour', label: 'session limit', resetsAt: (SEC + 5) * 1000, autoResumeAt: null, usingCredits: true } })
  const off = read({ error: 'rate_limit', rateLimitInfo: { status: 'rejected', rateLimitType: 'five_hour', isUsingOverage: true, overageStatus: 'rejected' } })
  assert.equal(off.kind, 'limit')
  assert.equal(off.account?.limit?.usingCredits, false)
})

test('quota: a model that needs usage credits', () => {
  const model = (text: string) => ({ kind: 'model', tone: 'warn', text, account: null, provider: null, resetsAt: null, check: false })
  assert.deepEqual(read({ text: 'Opus 4.5 requires usage credits. Turn them on in settings.' }), model('Opus 4.5 requires usage credits. Turn them on in settings.'))
  assert.deepEqual(read({ text: 'Sonnet requires usage credits.' }), model('Sonnet requires usage credits.'))
  assert.deepEqual(read({ error: 'rate_limit', apiError: 'model_requires_usage_credits', text: 'x' }), model('x'))
  assert.deepEqual(read({ status: 429, apiError: 'long_context_credits_required', text: 'y' }), model('y'))
})

test('quota: transient and "not your usage limit" are warn notices; a 429 naming no quota is a notice', () => {
  assert.deepEqual(read({ error: 'rate_limit', transient: true, text: "You've hit your limit" }), notice('warn', "You've hit your limit"))
  assert.deepEqual(read({ status: 429, text: 'Request rejected (429) · this is not your usage limit' }), notice('warn', 'Request rejected (429) · this is not your usage limit'))
  assert.deepEqual(read({ status: 429, text: 'API Error: 429 slow down' }), notice('warn', 'API Error: 429 slow down'))
})

// ---- 3 to 8

test('signed out: the reason from the words; check: true', () => {
  const out = (text: string, reason: string, error?: string) => {
    assert.deepEqual(read({ text, error }), {
      kind: 'logged_out', tone: 'error', text, account: { state: 'logged_out', reason, limit: null }, provider: null, resetsAt: null, check: true,
    }, text)
  }
  out('OAuth token has expired. Please run /login', 'expired', 'authentication_failed')
  out('Login expired · Please run /login', 'expired')
  out('OAuth token revoked · Please run /login', 'revoked')
  out('Not logged in · Please run /login', 'not_logged_in')
  out('Authentication required', 'not_logged_in', 'authentication_failed')
  out('Invalid API key · Fix external API key', 'rejected')
  out('Failed to authenticate. API Error: 401', 'rejected')
  assert.equal(read({ text: 'Not logged inx' }).kind, null)
})

test('organisation not allowed, on hold, Opus on Pro', () => {
  assert.deepEqual(read({ error: 'oauth_org_not_allowed', text: 'x' }), {
    kind: 'no_subscription', tone: 'error', text: 'x', account: { state: 'no_subscription', reason: 'org_disabled', limit: null }, provider: null, resetsAt: null, check: true,
  })
  const hold = { kind: 'on_hold', tone: 'error', text: 'Your account is on hold.', account: { state: 'on_hold', reason: null, limit: null }, provider: null, resetsAt: null, check: false }
  assert.deepEqual(read({ text: 'Your account is on hold.' }), hold)
  assert.deepEqual(read({ text: 'Your account is on hold.', builtIn: false }), hold)
  assert.equal(read({ error: 'account_on_hold', text: 'x' }).kind, 'on_hold')
  assert.deepEqual(read({ text: 'Claude Opus is not available with the Claude Pro plan' }),
    { kind: 'model', tone: 'warn', text: 'Claude Opus is not available with the Claude Pro plan', account: null, provider: null, resetsAt: null, check: true })
  assert.equal(read({ text: 'Claude Opus is not available with the Claude Pro plan', builtIn: false }).check, false)
})

test('credit: no_credit api_credit on the built-in provider, unless a server error', () => {
  const nc = (text: string) => ({ kind: 'no_credit', tone: 'error', text, account: { state: 'no_credit', reason: 'api_credit', limit: null }, provider: null, resetsAt: null, check: false })
  assert.deepEqual(read({ text: 'Credit balance is too low' }), nc('Credit balance is too low'))
  assert.deepEqual(read({ error: 'billing_error', text: 'Billing' }), nc('Billing'))
  assert.deepEqual(read({ error: 'server_error', text: 'credit balance service down' }), notice('error', 'credit balance service down'))
})

test('anything else: a notice, warn only for overloaded', () => {
  assert.deepEqual(read({ error: 'overloaded', text: 'Overloaded' }), notice('warn', 'Overloaded'))
  assert.deepEqual(read({ error: 'invalid_request', text: 'Prompt is too long' }), notice('error', 'Prompt is too long'))
})

// ---- readProviderReset

test('readProviderReset: rateLimitInfo.resetsAt in seconds, if reasonable', () => {
  assert.equal(readProviderReset('', { resetsAt: SEC + 60 }, AT), (SEC + 60) * 1000)
  assert.equal(readProviderReset('', { resetsAt: String(SEC + 60) }, AT), (SEC + 60) * 1000)
  assert.equal(readProviderReset('retry-after: 5', { resetsAt: SEC + 8 * 86400 }, AT), null)
  assert.equal(readProviderReset('retry-after: 5', { resetsAt: SEC - 3600 }, AT), null)
  assert.equal(readProviderReset('retry-after: 5', { resetsAt: 0 }, AT), AT + 5000)
})

test('readProviderReset: X-RateLimit-Reset in seconds or ms; a stale one keeps looking', () => {
  assert.equal(readProviderReset('X-RateLimit-Reset: 1' + String(SEC + 30).slice(1), null, AT), (SEC + 30) * 1000)
  assert.equal(readProviderReset(`{\\"x-ratelimit-reset\\": \\"${(SEC + 30) * 1000}\\"}`, null, AT), (SEC + 30) * 1000)
  assert.equal(readProviderReset(`x-ratelimit-reset=${SEC - 3600} retry-after: 7`, null, AT), AT + 7000)
  assert.equal(readProviderReset(`x-ratelimit-reset=${SEC - 3600}`, null, AT), null)
})

test('readProviderReset: retry-after, retry_after, retry after', () => {
  assert.equal(readProviderReset('Retry-After: 120', null, AT), AT + 120_000)
  assert.equal(readProviderReset('{\\"retry_after\\": 9}', null, AT), AT + 9000)
  assert.equal(readProviderReset('please retry after 3', null, AT), AT + 3000)
  assert.equal(readProviderReset('retry-after: 0 · try again in 5 minutes', null, AT), null)
  assert.equal(readProviderReset('retry-after: 999999', null, AT), null)
})

test('readProviderReset: try again in ...', () => {
  assert.equal(readProviderReset('Try again in 5 minutes', null, AT), AT + 300_000)
  assert.equal(readProviderReset('try again in 2h', null, AT), AT + 7_200_000)
  assert.equal(readProviderReset('try again in 30s.', null, AT), AT + 30_000)
  assert.equal(readProviderReset('try again in 10 mins', null, AT), AT + 600_000)
  assert.equal(readProviderReset('try again in 1 hour', null, AT), AT + 3_600_000)
  assert.equal(readProviderReset('try again in 200 hours', null, AT), null)
  assert.equal(readProviderReset('try again in 3 days', null, AT), null)
})

test('readProviderReset: per-minute and per-day limits', () => {
  assert.equal(readProviderReset('Rate limit exceeded: tokens per min', null, AT), AT + 60_000)
  assert.equal(readProviderReset('limit: requests-per-minute', null, AT), AT + 60_000)
  assert.equal(readProviderReset('Model-per-minute', null, AT), AT + 60_000)
  assert.equal(readProviderReset('tokens per minutes', null, AT), null)
  assert.equal(readProviderReset('Rate limit exceeded: free-models-per-day', null, AT), Date.UTC(2026, 10, 10))
})

test("readProviderReset: the line's own resets, else null", () => {
  assert.equal(readProviderReset('Limited · resets 5pm', null, AT), Date.UTC(2026, 10, 9, 17, 0))
  assert.equal(readProviderReset('Limited · Your org limit resets 5pm (UTC) · more', null, AT), Date.UTC(2026, 10, 9, 17, 0))
  assert.equal(readProviderReset('nothing here', null, AT), null)
})

// ---- performance

test('performance: 200,000-character adversarial inputs complete in under a second', () => {
  const N = 200_000
  const inputs = [
    ' '.repeat(N),
    ' '.repeat(N) + 'x',
    'req_'.repeat(N / 4),
    'req_' + 'a'.repeat(N),
    'request id: '.repeat(N / 12),
    '(request id: req_' + 'a'.repeat(N),
    '"request_id":"req_'.repeat(N / 18),
    'limit_source'.repeat(N / 12),
    'limit_source\\": \\"openrouter_'.repeat(N / 30),
    'limit_source:"openrouter_' + 'a'.repeat(N),
    '· resets '.repeat(N / 9),
    '· Your '.repeat(N / 7),
    '· resets ' + ' '.repeat(N) + 'x',
    'x-ratelimit-reset: '.repeat(N / 19),
    'retry-after: '.repeat(N / 13),
    'try again in 1'.repeat(N / 14),
    'tokens per '.repeat(N / 11),
    'API Error: '.repeat(N / 11),
    "You've hit your " + 'a'.repeat(N),
    'Opus ' + 'a '.repeat(N / 2),
    'Claude AI usage limit reached|' + '9'.repeat(N),
    'budget '.repeat(N / 7),
    'in-flight '.repeat(N / 10),
    '·'.repeat(N),
    ' ·'.repeat(N / 2),
    '\\"'.repeat(N / 2),
  ]
  for (const s of inputs) {
    const t0 = performance.now()
    tidyLineCheck(s)
    readApiError({ text: s, builtIn: true, at: AT })
    readApiError({ text: s, builtIn: false, at: AT, error: 'rate_limit' })
    readApiError({ text: s, builtIn: true, at: AT, apiError: 'usage_limit_reached' })
    readProviderReset(s, null, AT)
    const ms = performance.now() - t0
    assert.ok(ms < 1000, `${JSON.stringify(s.slice(0, 30))}: ${ms} ms`)
  }
})

import { tidyLine } from '../../src/blockers/words.ts'
function tidyLineCheck(s: string): void {
  const t = tidyLine(s)
  assert.ok(t.length <= 200)
}
