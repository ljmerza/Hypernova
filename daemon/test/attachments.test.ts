// POST /v1/attachments over HTTP (docs/PROTOCOL.md, "Attachments"; attachments.ts): a picked file's
// bytes kept in <support>/attachments/<12 hex>/<name> (folder 0700, file 0600, the name made safe),
// only with the device's token, and 30 MB at most, whether the phone says its length or streams it.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, statSync } from 'node:fs'
import { Agent, request } from 'node:http'
import { connect } from 'node:net'
import { basename, dirname, join } from 'node:path'
import { protocolHeaders } from './helpers/e2e.ts'
import { pairedDaemon, rawCall, standInClaude, throwaway, type Got } from './helpers/kit.ts'

const place = await throwaway('hn-attach-', { real: false, ports: true, made: ['home'] })
standInClaude(place)
const API = place.api!

const { ENCLOSURE_DIR: ATTACH_DIR, MAX_ATTACHMENT } = await import('../src/attachments.ts')
const TOKEN = 'attach-test-device-token-0123456789abcdef'
await pairedDaemon({ token: TOKEN, phone: { id: 'device', name: 'Pixel', model: 'Pixel 9' } })

/**
 * POST /v1/attachments?name=[name]: [body] whole with its length, or (an array) in chunks with no
 * length, as a stream of unknown size arrives; a connection of its own each time.
 */
const upload = (name: string, body: Buffer | Buffer[], token: string | null = TOKEN): Promise<Got> =>
  rawCall(API, { method: 'POST', path: `/api/uploads?handle=${encodeURIComponent(name)}`, token, headers: { 'content-type': 'application/octet-stream' }, body })

test('a picked file is kept as it came, under a safe name, for the device alone', async () => {
  const bytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0, 1, 2, 3, 255])
  const r = await upload('../../screen "shot".png', bytes)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const a = r.json.upload
  assert.equal(a.handle, 'screen -shot-.png')
  assert.equal(a.byteCount, bytes.length)
  assert.equal(a.mediaType, 'image/png')
  assert.equal(dirname(dirname(a.location)), ATTACH_DIR)
  assert.match(basename(dirname(a.location)), /^[0-9a-f]{12}$/)
  assert.deepEqual(readFileSync(a.location), bytes)
  assert.equal(statSync(a.location).mode & 0o777, 0o600)
  assert.equal(statSync(dirname(a.location)).mode & 0o777, 0o700)
  // Two of the same name never meet.
  const again = (await upload('../../screen "shot".png', Buffer.from('x'))).json.upload
  assert.notEqual(again.location, a.location)
  // No name: "file".
  assert.equal((await upload('', Buffer.from('x'))).json.upload.handle, 'file')
})

/** One request over [agent] (kept alive): its status and body. */
function over(agent: Agent, method: string, path: string, body?: Buffer[]): Promise<{ status: number; conn: string | undefined }> {
  return new Promise((resolve, reject) => {
    const headers: Record<string, string> = { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}` }
    const req = request({ host: '127.0.0.1', port: API, method, path, headers, agent }, (res) => {
      res.resume()
      res.on('end', () => resolve({ status: res.statusCode ?? 0, conn: res.headers.connection }))
    })
    req.on('error', (e: any) => (e.code === 'EPIPE' || e.code === 'ECONNRESET' ? undefined : reject(e)))
    if (body) for (const b of body) req.write(b)
    req.end()
  })
}

test('a refused upload closes its connection, so the next request on a kept-alive agent never hangs', async () => {
  const agent = new Agent({ keepAlive: true, maxSockets: 1 })
  try {
    const chunk = Buffer.alloc(1024 * 1024, 7)
    const refused = await over(agent, 'POST', '/api/uploads?handle=s.bin', Array.from({ length: 31 }, () => chunk))
    assert.equal(refused.status, 413)
    assert.equal(refused.conn, 'close')
    // The next request on the same agent answers (before the fix it waited behind the unread body).
    const next = await Promise.race([
      over(agent, 'GET', '/api/overview'),
      new Promise<never>((_, rej) => setTimeout(() => rej(new Error('the next request hung')), 5_000)),
    ])
    assert.equal(next.status, 200)
  } finally {
    agent.destroy()
  }
})

test('an upload stopped while a write is on its way to the disk leaves nothing uncaught', async () => {
  const { saveEnclosure: saveAttachment } = await import('../src/attachments.ts')
  async function* stopsMidWrite() {
    // The file open, then a chunk small enough that the next one is asked for at once: still writing as the phone goes.
    yield Buffer.from('x')
    await new Promise((r) => setTimeout(r, 100))
    yield Buffer.from('y')
    throw new Error('the phone went away')
  }
  await assert.rejects(saveAttachment('gone.bin', stopsMidWrite()), (e: any) => e.status === 400 && e.code === 'called_off')
  // Anything uncaught fails this test while it waits.
  await new Promise((r) => setTimeout(r, 100))
  const { readdirSync } = await import('node:fs')
  assert.ok(!readdirSync(ATTACH_DIR).flatMap((d) => readdirSync(join(ATTACH_DIR, d))).includes('gone.bin'))
})

test('only with the token', async () => {
  assert.equal((await upload('a.txt', Buffer.from('x'), null)).status, 401)
  assert.equal((await upload('a.txt', Buffer.from('x'), 'not-the-token')).status, 401)
})

test('30 MB at most: refused at once by its length, or once a stream of no length passes it, and nothing is kept', async () => {
  const big = await upload('big.bin', Buffer.alloc(MAX_ATTACHMENT + 1))
  assert.equal(big.status, 413)
  assert.equal(big.json.refusal.cause, 'oversized')
  const chunk = Buffer.alloc(1024 * 1024, 7)
  const streamed = await upload('stream.bin', Array.from({ length: 31 }, () => chunk))
  assert.equal(streamed.status, 413)
  assert.equal(streamed.json.refusal.cause, 'oversized')
  // Exactly 30 MB goes.
  const most = await upload('most.bin', Array.from({ length: 30 }, () => chunk))
  assert.equal(most.status, 200, JSON.stringify(most.json))
  assert.equal(most.json.upload.byteCount, MAX_ATTACHMENT)
  // The refused stream left no file behind.
  const { readdirSync } = await import('node:fs')
  const names = readdirSync(ATTACH_DIR).flatMap((d) => readdirSync(join(ATTACH_DIR, d)))
  assert.ok(!names.includes('stream.bin') && !names.includes('big.bin'), names.join(', '))
})

test('a phone that sends the whole too-big file before it reads anything still gets the 413', async () => {
  // As many HTTP clients do: every byte written before the answer is read. A server that closed at once, with the body
  // still coming, would answer with a reset that breaks these writes, and the answer would never be read (a Mac's
  // runners lost it even reading as they went).
  const path = '/api/uploads?handle=whole.bin'
  const head = [`POST ${path} HTTP/1.1`, `host: 127.0.0.1:${API}`, `authorization: Bearer ${TOKEN}`, 'content-type: application/octet-stream',
    `content-length: ${MAX_ATTACHMENT + 1}`, ...Object.entries(protocolHeaders('POST', path)).map(([k, v]) => `${k}: ${v}`)]
  const s = connect(API, '127.0.0.1')
  s.pause()
  let failed: string | null = null
  s.on('error', (e: NodeJS.ErrnoException) => { failed ??= e.code ?? String(e) })
  await new Promise<void>((done) => s.once('connect', () => done()))
  s.write(head.join('\r\n') + '\r\n\r\n')
  const chunk = Buffer.alloc(1024 * 1024, 7)
  let left = MAX_ATTACHMENT + 1
  while (left > 0 && failed === null) {
    const piece = left >= chunk.length ? chunk : chunk.subarray(0, left)
    left -= piece.length
    await new Promise<void>((done) => s.write(piece, (e) => { if (e) failed ??= (e as NodeJS.ErrnoException).code ?? String(e); done() }))
  }
  assert.equal(failed, null, 'every write went through')
  const answer = await new Promise<string>((done) => {
    const parts: Buffer[] = []
    s.on('data', (b: Buffer) => parts.push(b))
    s.on('close', () => done(Buffer.concat(parts).toString('utf8')))
    s.resume()
    setTimeout(() => s.destroy(), 10_000).unref()
  })
  assert.match(answer, /^HTTP\/1\.1 413 /)
  assert.match(answer, /"oversized"/)
})
