import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError, readProviderReset } from '../../../src/blockers/api-error.ts'
import { other, built, provider, AT, MIN, HOUR } from './helpers.ts'

const budget = (text: string) => ({ ...provider('credit_out', 'error', text, null), budget: true })

test('in-flight budget: source raw and escaped, and phrase', () => {
  const raw = 'API Error: 429 {"error":{"metadata":{"limit_source":"openrouter_in_flight_budget"}}}'
  assert.deepEqual(readApiError(other({ text: raw })), provider('limited', 'warn', raw, AT + MIN))
  const esc = 'API Error: 429 {\\"limit_source\\" :  \\"openrouter_in_flight_budget\\"}'
  assert.deepEqual(readApiError(other({ text: esc })), provider('limited', 'warn', esc.replace('  ', ' '), AT + MIN))
  const phrase = 'Request exceeds your In-Flight Budget'
  assert.deepEqual(readApiError(other({ text: phrase })), provider('limited', 'warn', phrase, AT + MIN))
})

test('in-flight budget takes the reset from readProviderReset when there is one', () => {
  const t = 'in-flight budget exceeded, retry-after: 30'
  assert.equal(readApiError(other({ text: t })).resetsAt, AT + 30_000)
  const info = { resetsAt: Math.floor((AT + 10 * MIN) / 1000) }
  assert.equal(readApiError(other({ text: 'in-flight budget', rateLimitInfo: info })).resetsAt, info.resetsAt * 1000)
})

test('in-flight budget phrase is whole words', () => {
  const t = 'pre-in-flight budgetary'
  assert.equal(readApiError(other({ text: t })).kind, null)
})

test('budget sources each give credit_out with budget', () => {
  for (const s of ['openrouter_key_limit', 'openrouter_guardrail_budget', 'openrouter_workspace_budget']) {
    const raw = `{"limit_source":"${s}"}`
    assert.deepEqual(readApiError(other({ text: raw })), budget(raw))
    const esc = `{\\"limit_source\\":\\"${s}\\"}`
    assert.deepEqual(readApiError(other({ text: esc })), budget(esc))
  }
})

test('budget phrases each give credit_out with budget', () => {
  const phrases = [
    'key limit exceeded', 'guardrail budget', 'workspace budget', 'key budget', 'budget exceeded', 'budget reached',
    'budget limit exceeded', 'budget limit reached', 'spend limit exceeded', 'spend limit reached',
    'spending limit exceeded', 'spending limit reached',
  ]
  for (const p of phrases) {
    const t = `Error: ${p.toUpperCase()}.`
    assert.deepEqual(readApiError(other({ text: t })), budget(t), p)
  }
  // not as whole words
  assert.equal(readApiError(other({ text: 'mykey budgets' })).kind, null)
})

test('budget is absent everywhere else', () => {
  const cases = [
    other({ text: '{"limit_source":"openrouter_credits"}' }),
    other({ status: 402 }),
    other({ status: 429 }),
    built({ error: 'billing_error' }),
    built({ text: 'spend limit exceeded' }),
    built({ text: "You've hit your spend limit", rateLimitInfo: { status: 'rejected' } }),
  ]
  for (const c of cases) assert.equal('budget' in readApiError(c), false)
})

test('openrouter_credits source', () => {
  const t = '{"limit_source": "openrouter_credits"}'
  assert.deepEqual(readApiError(other({ text: t })), provider('credit_out', 'error', t, null))
})

test('a source that is none of the named ones skips the phrase checks', () => {
  const t = '{"limit_source":"openrouter_other_thing","message":"in-flight budget, key budget"}'
  assert.equal(readApiError(other({ text: t })).kind, null)
  // later rows still apply
  const t2 = '{"limit_source":"openrouter_other_thing","message":"key budget"}'
  assert.deepEqual(readApiError(other({ text: t2, status: 429 })), provider('limited', 'warn', t2, null))
})

test('a limit source must be a whole lower-case word', () => {
  // 41 letters: not a source, so the phrase checks run
  const long = `{"limit_source":"openrouter_${'a'.repeat(41)}","m":"key budget"}`
  assert.deepEqual(readApiError(other({ text: long })), budget(long))
  const upper = '{"limit_source":"openrouter_OTHER","m":"key budget"}'
  assert.deepEqual(readApiError(other({ text: upper })), budget(upper))
})

test('credit_out row: 402, billing_error, phrases', () => {
  assert.deepEqual(readApiError(other({ text: 'nope', status: 402 })), provider('credit_out', 'error', 'nope', null))
  assert.deepEqual(readApiError(other({ text: 'nope', error: 'billing_error' })), provider('credit_out', 'error', 'nope', null))
  for (const p of ['Insufficient credits', 'low credit balance', 'buy more credits', 'You are OUT OF CREDITS']) {
    assert.deepEqual(readApiError(other({ text: p })), provider('credit_out', 'error', p, null))
  }
})

test('limited row: 429, rate_limit, exact phrases, with and without a time', () => {
  assert.deepEqual(readApiError(other({ text: 'slow', status: 429 })), provider('limited', 'warn', 'slow', null))
  assert.deepEqual(readApiError(other({ text: 'slow', error: 'rate_limit' })), provider('limited', 'warn', 'slow', null))
  const a = 'API Error 429 too many, try again in 2 minutes'
  assert.deepEqual(readApiError(other({ text: a })), provider('limited', 'warn', a, AT + 2 * MIN))
  const b = 'Oops: API Error: 429 tokens per minute'
  assert.deepEqual(readApiError(other({ text: b })), provider('limited', 'warn', b, AT + MIN))
  // exact case for this phrase
  assert.equal(readApiError(other({ text: 'oops: api error: 429' })).kind, null)
})

test('the status from the start of the line', () => {
  assert.equal(readApiError(other({ text: 'API Error: 429 slow down' })).provider, 'limited')
  assert.equal(readApiError(other({ text: 'API Error:402 pay' })).provider, 'credit_out')
  assert.equal(readApiError(other({ text: 'API Error 401' })).provider, 'key_refused')
  // a fourth digit: no status
  assert.equal(readApiError(other({ text: 'API Error: 4021' })).kind, null)
  // wrong case: no status from the line
  assert.equal(readApiError(other({ text: 'api error: 402' })).kind, null)
  // a status that came in wins over the line
  assert.equal(readApiError(other({ text: 'API Error: 402', status: 503 })).provider, 'unreachable_now')
  assert.equal(readApiError(other({ text: 'API Error: 418', status: 503 })).provider, 'unreachable_now')
})

test('key_refused row', () => {
  for (const s of [401, 403]) assert.equal(readApiError(other({ text: 'x', status: s })).provider, 'key_refused')
  for (const e of ['authentication_failed', 'oauth_org_not_allowed']) {
    assert.deepEqual(readApiError(other({ text: 'x', error: e })), provider('key_refused', 'error', 'x', null))
  }
  for (const t of [
    '{"type":"authentication_error"}', '{"type":"PERMISSION_ERROR"}', 'Invalid API key · Fix it', 'Failed to authenticate.',
    'Please run /login', 'Upstream said API Error 401', 'Upstream: API Error: 403 forbidden',
  ]) {
    assert.deepEqual(readApiError(other({ text: t })), provider('key_refused', 'error', t, null), t)
  }
  // not whole words / not whole numbers
  assert.equal(readApiError(other({ text: 'x_authentication_error' })).kind, null)
  assert.equal(readApiError(other({ text: 'Invalid API keys' })).kind, null)
  assert.equal(readApiError(other({ text: 'got API Error 4011' })).kind, null)
})

test('unreachable_now row', () => {
  for (const e of ['overloaded', 'server_error']) {
    assert.deepEqual(readApiError(other({ text: 'x', error: e })), provider('unreachable_now', 'warn', 'x', null))
  }
  for (const s of [500, 503, 529]) assert.equal(readApiError(other({ text: 'x', status: s })).provider, 'unreachable_now')
  for (const t of [
    'Upstream Overloaded', 'got API Error 502', 'got API Error: 599 bad', 'Connection error.', 'Request timed out.',
    'ECONNREFUSED', 'econnreset', 'socket hang up', 'TypeError: fetch failed',
  ]) {
    assert.deepEqual(readApiError(other({ text: t })), provider('unreachable_now', 'warn', t, null), t)
  }
  assert.equal(readApiError(other({ text: 'overloadedness' })).kind, null)
  assert.equal(readApiError(other({ text: 'got API Error 5000' })).kind, null)
})

test('a line that matches no provider row falls through to the later rows', () => {
  // row 3: not logged in is key_refused on another provider
  assert.deepEqual(readApiError(other({ text: 'Not logged in' })), provider('key_refused', 'error', 'Not logged in', null))
  // row 5: on hold
  assert.equal(readApiError(other({ text: 'Your account is on hold' })).kind, 'paused_now')
  // row 8: a notice
  assert.deepEqual(readApiError(other({ text: 'Something odd' })).kind, null)
  assert.deepEqual(readApiError(other({ text: 'Something odd' })).tone, 'error')
})

test('readProviderReset is used for the limited row', () => {
  const t = '{"headers":{"X-RateLimit-Reset":"' + (AT + HOUR) + '"}}'
  assert.equal(readApiError(other({ text: t, status: 429 })).resetsAt, AT + HOUR)
  assert.equal(readProviderReset(t, null, AT), AT + HOUR)
})
