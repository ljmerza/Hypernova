import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import { built, other, notice, provider } from './helpers.ts'

const loggedOut = (text: string, reason: string) => ({
  kind: 'logged_out', tone: 'error', text, account: { state: 'signed_out', reason, limit: null }, provider: null, resetsAt: null, check: true,
})

test('row 3 built in: each reason', () => {
  const cases: [string, string][] = [
    ['Login expired', 'lapsed'],
    ['Not logged in · your session expired', 'lapsed'],
    ['Failed to authenticate: OAuth token expired and could not be refreshed', 'lapsed'],
    ['Failed to authenticate: token expired', 'lapsed'],
    ['Failed to authenticate: the token has expired', 'lapsed'],
    ['OAuth token revoked', 'withdrawn'],
    ['OAuth token has been revoked · Please run /login', 'withdrawn'],
    ['Not logged in · Please run /login', 'signed_out'],
    ['Failed to authenticate. Authentication required', 'signed_out'],
    ['Invalid API key · Please run /login', 'turned_down'],
    ['Please run /login', 'turned_down'],
    ['Failed to authenticate', 'turned_down'],
    ['not LOGGED in', 'signed_out'],
  ]
  for (const [t, reason] of cases) assert.deepEqual(readApiError(built({ text: t })), loggedOut(t, reason), t)
  assert.deepEqual(readApiError(built({ text: 'Something', error: 'authentication_failed' })), loggedOut('Something', 'turned_down'))
  // whole words at the start
  assert.equal(readApiError(built({ text: 'Not logged inside' })).kind, null)
  assert.equal(readApiError(built({ text: 'Please run /logins' })).kind, null)
})

test('row 3 on another provider', () => {
  assert.deepEqual(readApiError(other({ text: 'Not logged in' })), provider('key_refused', 'error', 'Not logged in', null))
  assert.deepEqual(readApiError(other({ text: 'Login expired' })), provider('key_refused', 'error', 'Login expired', null))
  assert.deepEqual(readApiError(other({ text: 'OAuth token revoked' })), provider('key_refused', 'error', 'OAuth token revoked', null))
})

test('row 4', () => {
  assert.deepEqual(readApiError(built({ text: 'Your org does not allow this', error: 'oauth_org_not_allowed' })), {
    kind: 'plan_absent', tone: 'error', text: 'Your org does not allow this',
    account: { state: 'plan_absent', reason: 'org_blocked', limit: null }, provider: null, resetsAt: null, check: true,
  })
  assert.deepEqual(readApiError(other({ text: 'x', error: 'oauth_org_not_allowed' })), provider('key_refused', 'error', 'x', null))
})

test('row 5 on both', () => {
  const held = (text: string) => ({ kind: 'paused_now', tone: 'error', text, account: { state: 'paused_now', reason: null, limit: null }, provider: null, resetsAt: null, check: false })
  for (const mk of [built, other]) {
    assert.deepEqual(readApiError(mk({ text: 'Your account is on hold. Contact support.' })), held('Your account is on hold. Contact support.'))
    assert.deepEqual(readApiError(mk({ text: 'x', error: 'account_on_hold' })), held('x'))
    assert.equal(readApiError(mk({ text: 'Your account is on holdings' })).kind, null)
  }
})

test('row 6 on both', () => {
  const t = 'Claude Opus is not available with the Claude Pro plan. Switch models.'
  assert.deepEqual(readApiError(built({ text: t })), { kind: 'model', tone: 'warn', text: t, account: null, provider: null, resetsAt: null, check: true })
  assert.deepEqual(readApiError(other({ text: t })), { kind: 'model', tone: 'warn', text: t, account: null, provider: null, resetsAt: null, check: false })
})

test('row 7 on both', () => {
  const noCredit = (text: string) => ({ kind: 'credit_out', tone: 'error', text, account: { state: 'credit_out', reason: 'prepaid_credit', limit: null }, provider: null, resetsAt: null, check: false })
  assert.deepEqual(readApiError(built({ text: 'x', error: 'billing_error' })), noCredit('x'))
  for (const t of ['Your credit balance is too low', 'Insufficient credits', 'Buy more credits']) {
    assert.deepEqual(readApiError(built({ text: t })), noCredit(t))
    assert.deepEqual(readApiError(other({ text: t })), provider('credit_out', 'error', t, null))
  }
  // built in with server_error: not credit_out
  assert.deepEqual(readApiError(built({ text: 'credit balance service down', error: 'server_error' })), notice('error', 'credit balance service down'))
  // another provider: 402
  assert.deepEqual(readApiError(other({ text: 'x', status: 402 })), provider('credit_out', 'error', 'x', null))
  // built in: 402 alone is not row 7
  assert.deepEqual(readApiError(built({ text: 'x', status: 402 })), notice('error', 'x'))
})

test('row 8 notices', () => {
  assert.deepEqual(readApiError(built({ text: 'API Error: 529 Overloaded', error: 'overloaded' })), notice('warn', 'API Error: 529 Overloaded'))
  assert.deepEqual(readApiError(built({ text: 'API Error: 500', error: 'server_error' })), notice('error', 'API Error: 500'))
  assert.deepEqual(readApiError(built({ text: 'Something odd' })), notice('error', 'Something odd'))
  assert.deepEqual(readApiError(other({ text: 'Something odd' })), notice('error', 'Something odd'))
})

test('order: a limit refusal comes before login words on the built-in account', () => {
  const r = readApiError(built({ text: 'Not logged in', status: 429, apiError: 'usage_limit_reached' }))
  assert.equal(r.kind, 'cap_hit')
  // another provider's table comes first of all
  assert.equal(readApiError(other({ text: 'Your account is on hold', status: 503 })).provider, 'unreachable_now')
})
