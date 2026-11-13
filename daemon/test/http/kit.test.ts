import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer, request } from 'node:http'
import type { IncomingMessage, ServerResponse } from 'node:http'
import type { AddressInfo } from 'node:net'
import { PassThrough } from 'node:stream'
import { Refusal, answer, bodyBytes, bodyJson, publicBase } from '../../src/http/kit.ts'

/** Runs one handler on a throwaway loopback server and sends it one request. */
async function once(handler: (req: IncomingMessage, res: ServerResponse) => void, body?: string | Buffer, headers: Record<string, string> = {}) {
  const srv = createServer(handler)
  await new Promise<void>((r) => srv.listen(0, '127.0.0.1', () => r()))
  const port = (srv.address() as AddressInfo).port
  try {
    return await new Promise<{ status: number; headers: Record<string, unknown>; text: string }>((resolve, reject) => {
      const req = request({ host: '127.0.0.1', port, method: 'POST', path: '/', headers, agent: false }, (res) => {
        const chunks: Buffer[] = []
        res.on('data', (c: Buffer) => chunks.push(c))
        res.on('end', () => resolve({ status: res.statusCode ?? 0, headers: res.headers, text: Buffer.concat(chunks).toString() }))
      })
      req.on('error', reject)
      if (body !== undefined) req.write(body)
      req.end()
    })
  } finally {
    srv.closeAllConnections()
    await new Promise<void>((r) => srv.close(() => r()))
  }
}

/** A fake request carrying a body. */
function fakeReq(body: Buffer | string, headers: Record<string, string> = {}): IncomingMessage {
  const s = new PassThrough() as unknown as IncomingMessage & PassThrough
  ;(s as unknown as { headers: Record<string, string> }).headers = headers
  ;(s as unknown as PassThrough).end(body)
  return s
}

test('kit: Refusal carries status, code, message, extra', () => {
  const r = new Refusal(409, 'conflict', 'No.', { a: 1 })
  assert.ok(r instanceof Error)
  assert.equal(r.status, 409)
  assert.equal(r.code, 'conflict')
  assert.equal(r.message, 'No.')
  assert.deepEqual(r.extra, { a: 1 })
  assert.equal(new Refusal(400, 'x', 'y').extra, undefined)
})

test('kit: answer writes JSON with exactly the two headers', async () => {
  const r = await once((_req, res) => answer(res, 418, { a: 'ü' }))
  assert.equal(r.status, 418)
  assert.equal(r.text, '{"a":"ü"}')
  assert.equal(r.headers['content-type'], 'application/json; charset=utf-8')
  assert.equal(r.headers['cache-control'], 'no-store')
  const ours = Object.keys(r.headers).filter((h) => !['date', 'connection', 'content-length', 'transfer-encoding', 'keep-alive'].includes(h))
  assert.deepEqual(ours.sort(), ['cache-control', 'content-type'])
})

test('kit: bodyBytes limit: exactly at the limit is fine, one byte over is 413 too_large', async () => {
  const limit = 1000
  assert.equal((await bodyBytes(fakeReq(Buffer.alloc(limit, 1)), limit)).length, limit)
  await assert.rejects(bodyBytes(fakeReq(Buffer.alloc(limit + 1, 1)), limit), (e: unknown) => {
    assert.ok(e instanceof Refusal)
    assert.equal(e.status, 413)
    assert.equal(e.code, 'too_large')
    assert.equal(e.message, 'That is too large.')
    return true
  })
  // Over real sockets with the default limit.
  const two = 2 * 1024 * 1024
  let r = await once(async (req, res) => {
    try { answer(res, 200, { n: (await bodyBytes(req)).length }) } catch (e) { answer(res, (e as Refusal).status, { code: (e as Refusal).code }) }
  }, Buffer.alloc(two, 0x61))
  assert.deepEqual(JSON.parse(r.text), { n: two })
  r = await once(async (req, res) => {
    try { answer(res, 200, { n: (await bodyBytes(req)).length }) } catch (e) { res.setHeader('connection', 'close'); answer(res, (e as Refusal).status, { code: (e as Refusal).code }) }
  }, Buffer.alloc(two + 1, 0x61))
  assert.equal(r.status, 413)
  assert.deepEqual(JSON.parse(r.text), { code: 'too_large' })
})

test('kit: bodyBytes stops reading once past the limit', async () => {
  const s = new PassThrough()
  const req = s as unknown as IncomingMessage
  ;(req as unknown as { headers: object }).headers = {}
  let read = 0
  s.on('data', (c: Buffer) => { read += c.length })
  const p = bodyBytes(req, 10)
  s.write(Buffer.alloc(8))
  s.write(Buffer.alloc(8))
  await assert.rejects(p, { status: 413 })
  s.write(Buffer.alloc(100))
  await new Promise((r) => setImmediate(r))
  assert.equal(read, 16)
})

test('kit: bodyJson empty is {}, bad is 400 bad_json', async () => {
  assert.deepEqual(await bodyJson(fakeReq('')), {})
  assert.deepEqual(await bodyJson(fakeReq('[1,{"a":null}]')), [1, { a: null }])
  for (const bad of ['{', 'nope', '{"a":1}x']) {
    await assert.rejects(bodyJson(fakeReq(bad)), (e: unknown) => {
      assert.ok(e instanceof Refusal)
      assert.deepEqual([e.status, e.code, e.message], [400, 'bad_json', 'That request was not valid JSON.'])
      return true
    })
  }
})

test('kit: publicBase with each header and with TLS', () => {
  const mk = (headers: Record<string, string>, encrypted = false) =>
    ({ headers, socket: encrypted ? { encrypted: true } : {} }) as unknown as IncomingMessage
  assert.equal(publicBase(mk({}), 4321), 'http://127.0.0.1:4321')
  assert.equal(publicBase(mk({ host: 'mac.local:80' }), 1), 'http://mac.local:80')
  assert.equal(publicBase(mk({ host: 'mac.local', 'x-forwarded-host': 'tunnel.example' }), 1), 'http://tunnel.example')
  assert.equal(publicBase(mk({ host: 'mac.local', 'x-forwarded-proto': 'https' }), 1), 'https://mac.local')
  assert.equal(publicBase(mk({ host: 'mac.local' }, true), 1), 'https://mac.local')
  assert.equal(publicBase(mk({ host: 'mac.local', 'x-forwarded-proto': 'http' }, true), 1), 'http://mac.local')
  assert.equal(publicBase(mk({}, true), 9), 'https://127.0.0.1:9')
})
