import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import { built, other, notice, provider } from './helpers.ts'

const loggedOut = (text: string, reason: string) => ({
  kind: 'logged_out', tone: 'error', text, account: { state: 'logged_out', reason, limit: null }, provider: null, resetsAt: null, check: true,
})

test('row 3 built in: each reason', () => {
  const cases: [string, string][] = [
    ['Login expired', 'expired'],
    ['Not logged in · your session expired', 'expired'],
    ['Failed to authenticate: OAuth token expired and could not be refreshed', 'expired'],
    ['Failed to authenticate: token expired', 'expired'],
    ['Failed to authenticate: the token has expired', 'expired'],
    ['OAuth token revoked', 'revoked'],
    ['OAuth token has been revoked · Please run /login', 'revoked'],
    ['Not logged in · Please run /login', 'not_logged_in'],
    ['Failed to authenticate. Authentication required', 'not_logged_in'],
    ['Invalid API key · Please run /login', 'rejected'],
    ['Please run /login', 'rejected'],
    ['Failed to authenticate', 'rejected'],
    ['not LOGGED in', 'not_logged_in'],
  ]
  for (const [t, reason] of cases) assert.deepEqual(readApiError(built({ text: t })), loggedOut(t, reason), t)
  assert.deepEqual(readApiError(built({ text: 'Something', error: 'authentication_failed' })), loggedOut('Something', 'rejected'))
  // whole words at the start
  assert.equal(readApiError(built({ text: 'Not logged inside' })).kind, null)
  assert.equal(readApiError(built({ text: 'Please run /logins' })).kind, null)
})

test('row 3 on another provider', () => {
  assert.deepEqual(readApiError(other({ text: 'Not logged in' })), provider('bad_key', 'error', 'Not logged in', null))
  assert.deepEqual(readApiError(other({ text: 'Login expired' })), provider('bad_key', 'error', 'Login expired', null))
  assert.deepEqual(readApiError(other({ text: 'OAuth token revoked' })), provider('bad_key', 'error', 'OAuth token revoked', null))
})

test('row 4', () => {
  assert.deepEqual(readApiError(built({ text: 'Your org does not allow this', error: 'oauth_org_not_allowed' })), {
    kind: 'no_subscription', tone: 'error', text: 'Your org does not allow this',
    account: { state: 'no_subscription', reason: 'org_disabled', limit: null }, provider: null, resetsAt: null, check: true,
  })
  assert.deepEqual(readApiError(other({ text: 'x', error: 'oauth_org_not_allowed' })), provider('bad_key', 'error', 'x', null))
})

test('row 5 on both', () => {
  const held = (text: string) => ({ kind: 'on_hold', tone: 'error', text, account: { state: 'on_hold', reason: null, limit: null }, provider: null, resetsAt: null, check: false })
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
  const noCredit = (text: string) => ({ kind: 'no_credit', tone: 'error', text, account: { state: 'no_credit', reason: 'api_credit', limit: null }, provider: null, resetsAt: null, check: false })
  assert.deepEqual(readApiError(built({ text: 'x', error: 'billing_error' })), noCredit('x'))
  for (const t of ['Your credit balance is too low', 'Insufficient credits', 'Buy more credits']) {
    assert.deepEqual(readApiError(built({ text: t })), noCredit(t))
    assert.deepEqual(readApiError(other({ text: t })), provider('no_credit', 'error', t, null))
  }
  // built in with server_error: not no_credit
  assert.deepEqual(readApiError(built({ text: 'credit balance service down', error: 'server_error' })), notice('error', 'credit balance service down'))
  // another provider: 402
  assert.deepEqual(readApiError(other({ text: 'x', status: 402 })), provider('no_credit', 'error', 'x', null))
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
  assert.equal(r.kind, 'limit')
  // another provider's table comes first of all
  assert.equal(readApiError(other({ text: 'Your account is on hold', status: 503 })).provider, 'down')
})
