import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { connect } from 'node:net'
import type { AddressInfo, Socket } from 'node:net'
import { createServer } from 'node:http'
import type { Server } from 'node:http'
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

// ------------------------------------------------- change 4: the gentle close

/** What a raw client saw: everything read, whether the server's end (FIN) came, an error, and when. */
type Seen = { text: string; ended: boolean; endedAt: number; closedAt: number; error: string | null; writeError: string | null; t0: number }

/** The whole HTTP answer is in `text`: its head and as many body bytes as its content-length says. */
function wholeAnswer(text: string): boolean {
  const at = text.indexOf('\r\n\r\n')
  if (at < 0) return false
  const m = /\r\ncontent-length: (\d+)\r\n/i.exec(text.slice(0, at + 2))
  return m !== null && Buffer.byteLength(text.slice(at + 4), 'latin1') >= Number(m[1])
}

function bodyOf(text: string): any {
  return JSON.parse(text.slice(text.indexOf('\r\n\r\n') + 4))
}

/**
 * A client that writes `head` and every part of `parts` before reading anything (its socket paused until the last
 * write's callback), then reads until the server closes (or 5 s, its own give-up).
 */
function sendAllThenRead(port: number, head: string, parts: Buffer[]): Promise<Seen> {
  return new Promise((resolve) => {
    const seen: Seen = { text: '', ended: false, endedAt: 0, closedAt: 0, error: null, writeError: null, t0: Date.now() }
    const s = connect({ port, host: '127.0.0.1' })
    s.pause()
    const chunks: Buffer[] = []
    s.on('error', (e) => { seen.error ??= (e as NodeJS.ErrnoException).code ?? e.message })
    s.on('end', () => { seen.ended = true; seen.endedAt = Date.now() })
    s.on('close', () => {
      seen.closedAt = Date.now()
      seen.text = Buffer.concat(chunks).toString('latin1')
      resolve(seen)
    })
    const giveUp = setTimeout(() => s.destroy(), 5000)
    giveUp.unref()
    s.write(head)
    parts.forEach((p, i) => {
      s.write(p, (err) => {
        if (err) seen.writeError ??= (err as NodeJS.ErrnoException).code ?? err.message
        if (i === parts.length - 1) {
          s.on('data', (c: Buffer) => chunks.push(c))
          s.resume()
        }
      })
    })
  })
}

test('change 4: a client that sends its whole too-large body before reading anything gets the whole 413', { timeout: 20_000 }, async () => {
  const MiB = 1024 * 1024
  const total = 32 * MiB
  const parts: Buffer[] = []
  for (let i = 0; i < 32; i++) parts.push(Buffer.alloc(MiB, 0x20))

  // Declared: refused before a byte of the body is read.
  let seen = await sendAllThenRead(rig.api, `POST /throw/body HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: ${total}\r\n\r\n`, parts)
  assert.equal(seen.writeError, null, 'no write fails')
  assert.equal(seen.error, null, 'no reset')
  assert.match(seen.text, /^HTTP\/1\.1 413 /)
  assert.match(seen.text, /\r\nconnection: close\r\n/i)
  assert.ok(wholeAnswer(seen.text), 'the whole answer')
  assert.deepEqual(bodyOf(seen.text), { error: { code: 'too_large', message: 'That is too large.' } })

  // Chunked: refused as the count passes 2 MiB.
  const framed = parts.map((p) => Buffer.concat([Buffer.from(p.length.toString(16) + '\r\n'), p, Buffer.from('\r\n')]))
  framed.push(Buffer.from('0\r\n\r\n'))
  // What follows the body is thrown away, never parsed as a request: this pipelined one gets no answer.
  framed.push(Buffer.from('GET /api/health HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n'))
  seen = await sendAllThenRead(rig.api, 'POST /throw/body HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n', framed)
  assert.equal(seen.writeError, null, 'no write fails')
  assert.equal(seen.error, null, 'no reset')
  assert.match(seen.text, /^HTTP\/1\.1 413 /)
  assert.match(seen.text, /\r\nconnection: close\r\n/i)
  assert.ok(wholeAnswer(seen.text), 'the whole answer')
  assert.deepEqual(bodyOf(seen.text), { error: { code: 'too_large', message: 'That is too large.' } })
  assert.equal(seen.text.match(/HTTP\/1\.1 /g)?.length, 1, 'only the one answer')

  // The server still answers.
  const r = await call(rig.api, '/throw/body', { method: 'POST', body: '{"a":1}' })
  assert.deepEqual([r.status, r.json], [200, { ok: true }])
})

type Mode =
  | 'halfClose'    // a usual client: when the server ends its half, it ends its own (allowHalfOpen false)
  | 'endOnAnswer'  // ends its own half as soon as it has the whole answer
  | 'keepOpen'     // never ends its half; writes a little every 100 ms after the answer, to see when the server is gone

/**
 * A client that declares `declared` bytes, sends `sent` of them and reads as it goes, behaving after the answer as
 * `mode` says. Gives up after 5 s.
 */
function partialSender(port: number, path: string, declared: number, sent: number, mode: Mode): { seen: Promise<Seen>; answered: Promise<number>; socket: Socket } {
  const seen: Seen = { text: '', ended: false, endedAt: 0, closedAt: 0, error: null, writeError: null, t0: Date.now() }
  const s = connect({ port, host: '127.0.0.1', allowHalfOpen: mode !== 'halfClose' })
  const chunks: Buffer[] = []
  let onAnswer: (t: number) => void = () => {}
  const answered = new Promise<number>((r) => { onAnswer = r })
  let gotAnswer = false
  let ticker: ReturnType<typeof setInterval> | null = null
  s.on('data', (c: Buffer) => {
    chunks.push(c)
    if (!gotAnswer && wholeAnswer(Buffer.concat(chunks).toString('latin1'))) {
      gotAnswer = true
      onAnswer(Date.now())
      if (mode === 'endOnAnswer') s.end()
      if (mode === 'keepOpen') {
        ticker = setInterval(() => {
          if (!s.destroyed) s.write(Buffer.alloc(1024, 0x20), (err) => { if (err) seen.writeError ??= (err as NodeJS.ErrnoException).code ?? err.message })
        }, 100)
      }
    }
  })
  s.on('error', (e) => { seen.error ??= (e as NodeJS.ErrnoException).code ?? e.message })
  s.on('end', () => { seen.ended = true; seen.endedAt = Date.now() })
  const done = new Promise<Seen>((resolve) => {
    s.on('close', () => {
      if (ticker !== null) clearInterval(ticker)
      if (!gotAnswer) onAnswer(-1)  // no answer came: the test fails on what it then reads, never hangs
      seen.closedAt = Date.now()
      seen.text = Buffer.concat(chunks).toString('latin1')
      resolve(seen)
    })
  })
  setTimeout(() => s.destroy(), 5000).unref()
  s.write(`POST ${path} HTTP/1.1\r\nHost: 127.0.0.1\r\nProtocol: 2\r\nContent-Type: application/json\r\nContent-Length: ${declared}\r\n\r\n`)
  s.write(Buffer.alloc(sent, 0x20), (err) => { if (err) seen.writeError ??= (err as NodeJS.ErrnoException).code ?? err.message })
  return { seen: done, answered, socket: s }
}

test('change 4: a client that stops sending and keeps its connection open gets the whole answer and is closed within about 2 s', { timeout: 20_000 }, async () => {
  // A usual client (as rule 8's): it sees the server's end with the answer, so it closes long before its 5 s give-up.
  const a = partialSender(rig.api, '/throw/body', 10_000_000, 64 * 1024, 'halfClose')
  const aAnswered = await a.answered
  const aSeen = await a.seen
  assert.equal(aSeen.error, null, 'no reset')
  assert.equal(aSeen.writeError, null)
  assert.match(aSeen.text, /^HTTP\/1\.1 413 /)
  assert.match(aSeen.text, /\r\nconnection: close\r\n/i)
  assert.ok(wholeAnswer(aSeen.text))
  assert.ok(aSeen.ended, 'the server ended its half (FIN)')
  assert.ok(aSeen.closedAt - aAnswered < 500, `closed right after the answer (${aSeen.closedAt - aAnswered} ms)`)

  // A client that never ends its half and keeps a trickle going: the server reads and throws it away, then closes
  // the connection 2 s after the answer (its next write then fails).
  const b = partialSender(rig.api, '/throw/body', 10_000_000, 64 * 1024, 'keepOpen')
  const bAnswered = await b.answered
  const bSeen = await b.seen
  assert.match(bSeen.text, /^HTTP\/1\.1 413 /)
  assert.ok(wholeAnswer(bSeen.text))
  assert.ok(bSeen.ended && bSeen.endedAt - bAnswered < 500, 'the server ended its half with the answer')
  const lasted = bSeen.closedAt - bAnswered
  assert.ok(lasted >= 1500, `the server kept reading for a while (${lasted} ms)`)
  assert.ok(lasted < 3000, `the server closed within about 2 s, not at the client's 5 s give-up (${lasted} ms)`)
})

/** A rig whose local-network listener is the test's own, so the test can count the server's connections. */
async function rigWithOwnLan(): Promise<{ rig: Rig; lan: Server; lanPort: number }> {
  let lan: Server | null = null
  const r = await makeRig({
    lanDevice: () => null,
    startLan(onRequest, onUpgrade) {
      lan = createServer(onRequest)
      lan.on('upgrade', onUpgrade)
      lan.listen(0, '127.0.0.1')
    },
    stopLan: () => new Promise<void>((resolve) => {
      if (!lan) return resolve()
      lan.close(() => resolve())
      lan.closeAllConnections()
    }),
  })
  const server = lan as unknown as Server
  if (!server.listening) await new Promise<void>((res) => server.once('listening', () => res()))
  return { rig: r, lan: server, lanPort: (server.address() as AddressInfo).port }
}

const connections = (s: Server) => new Promise<number>((res, rej) => s.getConnections((e, n) => (e ? rej(e) : res(n))))

test('change 4: a client that closes as soon as it has the answer leaves nothing behind on the server', { timeout: 20_000 }, async () => {
  const own = await rigWithOwnLan()
  try {
    // On the local-network listener without a certificate: refused before the body is read.
    const { seen: p, answered } = partialSender(own.lanPort, '/api/echo', 10_000_000, 1024 * 1024, 'endOnAnswer')
    const answeredAt = await answered
    const seen = await p
    assert.equal(seen.error, null, 'no reset')
    assert.match(seen.text, /^HTTP\/1\.1 401 /)
    assert.match(seen.text, /\r\nconnection: close\r\n/i)
    assert.equal(bodyOf(seen.text).refusal.cause, 'certificate_needed')
    assert.ok(seen.closedAt - answeredAt < 500, `the server closed once the client closed (${seen.closedAt - answeredAt} ms)`)
    while ((await connections(own.lan)) > 0 && Date.now() - answeredAt < 1500) await new Promise((r) => setTimeout(r, 10))
    assert.equal(await connections(own.lan), 0)
    assert.ok(Date.now() - answeredAt < 1000, `gone from the server well before 2 s (${Date.now() - answeredAt} ms)`)
  } finally {
    await own.rig.close()
  }
})

test('change 4: close() with a lingering connection resolves at once and leaves the ports free', { timeout: 20_000 }, async () => {
  const own = await rigWithOwnLan()
  let closed = false
  try {
    const ports = [own.rig.api, own.rig.local, own.lanPort]
    // One lingering connection on the phone API and one on the local-network listener.
    const api = partialSender(own.rig.api, '/throw/body', 10_000_000, 64 * 1024, 'keepOpen')
    const lan = partialSender(own.lanPort, '/api/echo', 10_000_000, 64 * 1024, 'keepOpen')
    await Promise.all([api.answered, lan.answered])
    await new Promise((r) => setTimeout(r, 300))
    // Still lingering: the server ended its half, but still takes what the client writes.
    assert.equal(await connections(own.lan), 1, 'the local-network connection lingers')
    const t0 = Date.now()
    closed = true
    await own.rig.close()
    const took = Date.now() - t0
    assert.ok(took < 500, `close() took ${took} ms`)
    const [aSeen, lSeen] = await Promise.all([api.seen, lan.seen])
    for (const seen of [aSeen, lSeen]) {
      assert.ok(seen.ended && seen.endedAt < t0, 'the server had ended its half before close()')
      assert.ok(seen.closedAt >= t0, 'the connection was still open when close() was called')
      assert.ok(seen.closedAt - t0 < 500, `the lingering connection is gone with close() (${seen.closedAt - t0} ms)`)
    }
    for (const port of ports) {
      const s = createServer()
      await new Promise<void>((res, rej) => { s.once('error', rej); s.listen(port, '127.0.0.1', () => res()) })
      await new Promise<void>((res) => s.close(() => res()))
    }
  } finally {
    if (!closed) await own.rig.close()
  }
})

test('kit: call.body() read twice gives the same object', async () => {
  const r = await call(rig.api, '/throw/twice', { method: 'POST', body: '{"x":[1,2]}' })
  assert.deepEqual(r.json, { same: true, a: { x: [1, 2] } })
})
