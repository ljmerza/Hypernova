// Change 2: the headers an app sends for a call, from the shared helper. Imports nothing from src/.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { protocolHeaders } from '../helpers/e2e.ts'

test('change 2: an /api/ path with a query gets Protocol 2, the query left out', () => {
  assert.deepEqual(protocolHeaders('GET', '/api/chats/abc/posts?before=12&limit=5'), { protocol: '2' })
})

test('change 2: GET /api/health needs no header', () => {
  assert.deepEqual(protocolHeaders('GET', '/api/health'), {})
})

test('change 2: POST /api/health still gets Protocol 2', () => {
  assert.deepEqual(protocolHeaders('POST', '/api/health'), { protocol: '2' })
})

test('change 2: a /v1/ path gets no header', () => {
  assert.deepEqual(protocolHeaders('GET', '/v1/sessions'), {})
})

test('change 2: a /local/ path gets no header', () => {
  assert.deepEqual(protocolHeaders('POST', '/local/pair'), {})
})
