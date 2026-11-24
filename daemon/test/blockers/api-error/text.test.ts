import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readApiError } from '../../../src/blockers/api-error.ts'
import { built, other, AT } from './helpers.ts'

test('shown text is the tidied line', () => {
  const r = readApiError(built({ text: '  API Error:   500   something   broke (request_id: req_abcdef123456) · ' }))
  assert.equal(r.text, 'API Error: 500 something broke')
})

test('shown text is cut to 200 characters', () => {
  const r = readApiError(built({ text: 'x'.repeat(500) }))
  assert.equal(r.text.length, 200)
  assert.ok(r.text.endsWith('…'))
})

test('the very old form shows its fixed words', () => {
  const r = readApiError(built({ text: 'Claude AI usage limit reached|1795000000' }))
  assert.equal(r.text, 'Claude AI usage limit reached')
  assert.equal(r.resetsAt, 1795000000 * 1000)
})

test('the very old form needs nine digits and exact case', () => {
  assert.equal(readApiError(built({ text: 'Claude AI usage limit reached|12345678' })).text, 'Claude AI usage limit reached|12345678')
  assert.equal(readApiError(built({ text: 'claude ai usage limit reached|1795000000' })).text, 'claude ai usage limit reached|1795000000')
})

test('empty line with error and status', () => {
  assert.equal(readApiError(built({ text: '  ', error: 'server_error', status: 503 })).text, 'API Error: server_error (503)')
  assert.equal(readApiError(built({ error: 'server_error', status: '502' })).text, 'API Error: server_error (502)')
})

test('empty line with error and status 0 or none', () => {
  assert.equal(readApiError(built({ error: 'server_error', status: 0 })).text, 'API Error: server_error')
  assert.equal(readApiError(built({ error: 'server_error' })).text, 'API Error: server_error')
  assert.equal(readApiError(built({ error: 'server_error', status: 'abc' })).text, 'API Error: server_error')
})

test('empty line with no error', () => {
  assert.equal(readApiError(built({ status: 500 })).text, 'API Error')
  assert.equal(readApiError(built({ text: 42, error: '' })).text, 'API Error')
  assert.equal(readApiError(built({ text: 'request_id: req_abcdef123456' })).text, 'API Error')
})

test('fields read as the contract says', () => {
  // text not a string: empty line; at not finite: 0; transient only when exactly true
  const r = readApiError({ builtIn: true, at: NaN, text: ['x'], error: 'rate_limit', transient: 'true' as unknown })
  assert.equal(r.text, 'API Error: rate_limit')
  assert.deepEqual(r, { kind: null, tone: 'warn', text: 'API Error: rate_limit', account: null, provider: null, resetsAt: null, check: false })
  // builtIn only when exactly true
  const p = readApiError({ builtIn: 1 as unknown as boolean, at: AT, status: 401 })
  assert.equal(p.kind, 'backend')
  // status as a string of digits; longer than 20 digits is none
  assert.equal(readApiError(other({ status: '402' })).provider, 'credit_out')
  assert.equal(readApiError(other({ status: '0000000000000000000402' })).kind, null)
  // rateLimitInfo must be a plain object
  assert.equal(readApiError(built({ rateLimitInfo: [{ status: 'rejected' }] })).kind, null)
  assert.equal(readApiError(built({ rateLimitInfo: { status: 'rejected' } })).kind, 'cap_hit')
})
