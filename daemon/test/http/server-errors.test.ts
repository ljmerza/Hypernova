import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { connect } from 'node:net'
import { makeRig, call } from './server-standin.ts'
import type { Rig } from './server-standin.ts'

let rig: Rig
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })

function jsonHeaders(h: Record<string, unknown>) {
  assert.equal(h['content-type'], 'application/json; charset=utf-8')
  assert.equal(h['cache-control'], 'no-store')
}

test('rule errors: a Refusal with extra gives its status and exactly {error:{code,message,...extra}}', async () => {
  rig.logs.length = 0
  rig.dbgErrors.length = 0
  const r = await call(rig.api, '/throw/refusal')
  assert.equal(r.status, 409)
  jsonHeaders(r.headers)
  assert.deepEqual(r.json, { error: { code: 'conflict', message: 'Nope.', hint: 'try again', n: 2 } })
  assert.equal(rig.logs.filter((l) => l[0] === 'http error').length, 0)
  assert.equal(rig.dbgErrors.length, 0)
})

test('rule errors: a plain object with status, code, message, extra is answered the same way', async () => {
  const r = await call(rig.api, '/throw/plain')
  assert.equal(r.status, 422)
  jsonHeaders(r.headers)
  assert.deepEqual(r.json, { error: { code: 'plain_code', message: 'Plain.', field: 'x' } })
})

test('rule errors: an Error without status is 500 with its message, logged and dbgError-ed', async () => {
  rig.logs.length = 0
  rig.dbgErrors.length = 0
  let r = await call(rig.api, '/throw/error?secret=1')
  assert.equal(r.status, 500)
  jsonHeaders(r.headers)
  assert.deepEqual(r.json, { error: { code: 'error', message: 'boom' } })
  const logged = rig.logs.filter((l) => l[0] === 'http error')
  assert.equal(logged.length, 1)
  assert.equal(logged[0]![1], 'GET')
  assert.equal(logged[0]![2], '/throw/error')
  assert.ok(logged[0]![3] instanceof Error)
  assert.equal(rig.dbgErrors.length, 1)
  assert.equal(rig.dbgErrors[0]!.area, 'http')
  assert.equal(rig.dbgErrors[0]!.event, 'error')
  assert.deepEqual(rig.dbgErrors[0]!.fields, { method: 'GET', route: '/throw/error', status: 500 })

  // A thrown non-object.
  r = await call(rig.api, '/throw/string')
  assert.deepEqual([r.status, r.json], [500, { error: { code: 'error', message: 'Something went wrong.' } }])
  // A 503 Refusal is logged too.
  rig.logs.length = 0
  r = await call(rig.api, '/throw/503')
  assert.equal(r.status, 503)
  assert.equal(rig.logs.filter((l) => l[0] === 'http error').length, 1)
})

test('rule errors: 501 and 4xx are not logged', async () => {
  rig.logs.length = 0
  rig.dbgErrors.length = 0
  let r = await call(rig.api, '/throw/501')
  assert.deepEqual([r.status, r.json], [501, { error: { code: 'not_here', message: 'Not on this machine.' } }])
  r = await call(rig.api, '/throw/refusal')
  assert.equal(r.status, 409)
  r = await call(rig.api, '/api/echo')
  assert.equal(r.status, 401)
  assert.equal(rig.logs.length, 0)
  assert.equal(rig.dbgErrors.length, 0)
})

test('rule errors: when headers were already sent the response is just ended', async () => {
  const r = await call(rig.api, '/throw/late')
  assert.equal(r.status, 200)
  assert.equal(r.text, 'partial')
})

/** Sends raw bytes and collects everything until the server closes. */
function raw(port: number, head: string, body: Buffer | null): Promise<string> {
  return new Promise((resolve) => {
    const s = connect(port, '127.0.0.1')
    const chunks: Buffer[] = []
    s.on('data', (c: Buffer) => chunks.push(c))
    s.on('error', () => {})
    s.on('close', () => resolve(Buffer.concat(chunks).toString('latin1')))
    s.write(head)
    if (body) s.write(body)
    setTimeout(() => s.destroy(), 5000).unref()
  })
}

test('rule errors: a refusal before a large body was read closes the connection; a new connection works', async () => {
  // Declared too large.
  let text = await raw(rig.api, 'POST /throw/body HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: 10000000\r\n\r\n', Buffer.alloc(64 * 1024, 0x20))
  assert.match(text, /^HTTP\/1\.1 413 /)
  assert.match(text, /\r\nconnection: close\r\n/i)
  assert.match(text, /"too_large"/)
  // Chunked, counted past the limit.
  const big = Buffer.alloc(3 * 1024 * 1024, 0x20)
  const chunked = Buffer.concat([Buffer.from(big.length.toString(16) + '\r\n'), big, Buffer.from('\r\n')])
  text = await raw(rig.api, 'POST /throw/body HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\n\r\n', chunked)
  assert.match(text, /^HTTP\/1\.1 413 /)
  assert.match(text, /\r\nconnection: close\r\n/i)
  // A gate refusal before any body was read.
  text = await raw(rig.api, 'POST /api/echo HTTP/1.1\r\nHost: 127.0.0.1\r\nProtocol: 2\r\nContent-Length: 5000000\r\n\r\n', Buffer.alloc(1024, 0x20))
  assert.match(text, /^HTTP\/1\.1 401 /)
  assert.match(text, /\r\nconnection: close\r\n/i)
  // A small fully-sent body keeps the usual connection handling.
  const r0 = await call(rig.api, '/throw/body', { method: 'POST', body: 'not json', headers: { 'content-type': 'application/json' } })
  assert.deepEqual([r0.status, r0.json], [400, { error: { code: 'bad_json', message: 'That request was not valid JSON.' } }])
  // And a later request works.
  const r = await call(rig.api, '/throw/body', { method: 'POST', body: '{"a":1}' })
  assert.deepEqual([r.status, r.json], [200, { ok: true }])
})

test('kit: call.body() read twice gives the same object', async () => {
  const r = await call(rig.api, '/throw/twice', { method: 'POST', body: '{"x":[1,2]}' })
  assert.deepEqual(r.json, { same: true, a: { x: [1, 2] } })
})
