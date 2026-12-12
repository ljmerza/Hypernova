// R rows: rawCall(), against small servers of this file's own on loopback ports the system hands out.
import assert from 'node:assert/strict'
import { createServer as createHttpServer, type IncomingHttpHeaders } from 'node:http'
import { createServer as createNetServer, type AddressInfo, type Server, type Socket } from 'node:net'
import { after, test } from 'node:test'
import { unusedPort } from '../helpers/e2e.ts'
import { rawCall, throwaway } from '../helpers/kit.ts'

await throwaway('kit-raw-', { clean: true })

type Seen = { method: string; url: string; headers: IncomingHttpHeaders; raw: string[]; body: Buffer; connection: number }
const seen: Seen[] = []
let connections = 0
let answer: { status: number; type?: string; body: string } = { status: 200, body: '' }

const recorder = createHttpServer((req, res) => {
  const parts: Buffer[] = []
  req.on('data', (part: Buffer) => parts.push(part))
  req.on('end', () => {
    const socket = req.socket as Socket & { kitId?: number }
    seen.push({ method: req.method!, url: req.url!, headers: req.headers, raw: req.rawHeaders, body: Buffer.concat(parts), connection: socket.kitId! })
    res.writeHead(answer.status, answer.type ? { 'content-type': answer.type, 'x-kit': 'yes' } : { 'x-kit': 'yes' })
    res.end(answer.body)
  })
})
recorder.on('connection', (socket: Socket & { kitId?: number }) => {
  socket.kitId = ++connections
})
const port = await listen(recorder)
after(() => {
  recorder.closeAllConnections()
  recorder.close()
})

function listen(server: Server): Promise<number> {
  return new Promise((done) => server.listen(0, '127.0.0.1', () => done((server.address() as AddressInfo).port)))
}
const last = (): Seen => seen[seen.length - 1]

test('R1: method, path, host, the protocol headers for the path, then the given headers and a bearer token', async () => {
  await rawCall(port, { method: 'PUT', path: '/api/things/1?full=yes', token: 'tok-1', headers: { 'x-one': 'a', protocol: '3' } })
  assert.equal(last().method, 'PUT')
  assert.equal(last().url, '/api/things/1?full=yes')
  assert.equal(last().headers.host, `127.0.0.1:${port}`)
  assert.equal(last().headers.protocol, '3', 'the given header wins over the protocol header')
  assert.equal(last().headers['x-one'], 'a')
  assert.equal(last().headers.authorization, 'Bearer tok-1')

  await rawCall(port, { method: 'POST', path: '/api/things' })
  assert.equal(last().headers.protocol, '2')
  assert.equal(last().headers.authorization, undefined)

  await rawCall(port, { method: 'GET', path: '/api/health', token: null })
  assert.equal(last().headers.protocol, undefined)
  assert.equal(last().headers.authorization, undefined)

  await rawCall(port, { method: 'POST', path: '/local/thing' })
  assert.equal(last().headers.protocol, undefined)

  await rawCall(port, { method: 'GET', path: '/x', headers: { host: 'elsewhere.test' } })
  assert.equal(last().headers.host, 'elsewhere.test')
})

test('R2: a string goes whole, with its length, and no content type is added', async () => {
  await rawCall(port, { method: 'POST', path: '/api/text', body: 'héllo' })
  assert.equal(last().body.toString('utf8'), 'héllo')
  assert.equal(last().headers['content-length'], `${Buffer.byteLength('héllo')}`)
  assert.equal(last().headers['transfer-encoding'], undefined)
  assert.equal(last().headers['content-type'], undefined)
})

test('R2: a buffer goes whole, with its length; the caller’s headers say the type', async () => {
  const bytes = Buffer.from([0, 1, 2, 255, 254])
  await rawCall(port, { method: 'POST', path: '/api/bytes', body: bytes, headers: { 'content-type': 'application/octet-stream' } })
  assert.deepEqual(last().body, bytes)
  assert.equal(last().headers['content-length'], '5')
  assert.equal(last().headers['content-type'], 'application/octet-stream')
})

test('R2: an array of buffers goes one after another, with no length given', async () => {
  await rawCall(port, { method: 'POST', path: '/api/stream', body: [Buffer.from('one,'), Buffer.from('two,'), Buffer.from('three')] })
  assert.equal(last().body.toString(), 'one,two,three')
  assert.equal(last().headers['content-length'], undefined)
  assert.equal(last().headers['transfer-encoding'], 'chunked')
})

test('R2: no body sends none', async () => {
  await rawCall(port, { method: 'GET', path: '/api/nothing' })
  assert.equal(last().body.length, 0)
  assert.equal(last().headers['transfer-encoding'], undefined)
  assert.ok(last().headers['content-length'] === undefined || last().headers['content-length'] === '0')
})

test('R3: every call is a connection of its own', async () => {
  const from = connections
  await rawCall(port, { method: 'GET', path: '/one' })
  const first = last().connection
  await rawCall(port, { method: 'GET', path: '/two' })
  const second = last().connection
  await Promise.all([rawCall(port, { method: 'GET', path: '/three' }), rawCall(port, { method: 'GET', path: '/four' })])
  assert.notEqual(first, second)
  assert.equal(connections - from, 4)
})

test('R3: a call whose body the server never read does not carry the next', async () => {
  // A server that answers at once without reading the body, and leaves the connection open.
  const lazy = createHttpServer((req, res) => {
    res.writeHead(req.url === '/refuse' ? 413 : 200, { 'content-type': 'text/plain' })
    res.end(req.url)
  })
  const lazyPort = await listen(lazy)
  try {
    const refused = await rawCall(lazyPort, { method: 'POST', path: '/refuse', body: 'x'.repeat(64 * 1024) })
    assert.equal(refused.status, 413)
    const next = await rawCall(lazyPort, { method: 'GET', path: '/next' })
    assert.equal(next.status, 200)
    assert.equal(next.text, '/next')
  } finally {
    lazy.closeAllConnections()
    lazy.close()
  }
})

test('R4: an answer before the whole body is sent resolves; the broken pipe after it is not a failure', async () => {
  // Answers as soon as the request's first bytes are in, never reads the body, and hangs up about a tenth of a
  // second after the answer, with most of the 16 MB body still coming: the unread body makes that a reset, which
  // reaches the call as ECONNRESET or EPIPE after the answer. Hanging up in the same moment as the answer would let
  // the reset overtake the answer on some systems (a Mac), so the call would rightly reject with no answer; the short
  // wait puts the answer on its way first on any system, while the reset still comes as the body is being sent.
  const hasty = createNetServer((socket) => {
    socket.on('error', () => {})
    socket.once('data', () => {
      socket.write('HTTP/1.1 413 Payload Too Large\r\ncontent-type: application/json\r\ncontent-length: 15\r\n\r\n{"error":"big"}')
      setTimeout(() => socket.destroy(), 100)
    })
  })
  const hastyPort = await listen(hasty)
  try {
    const big = Array.from({ length: 64 }, () => Buffer.alloc(256 * 1024, 120))
    const got = await rawCall(hastyPort, { method: 'POST', path: '/api/upload', body: big })
    assert.equal(got.status, 413)
    assert.deepEqual(got.json, { error: 'big' })
    const whole = await rawCall(hastyPort, { method: 'POST', path: '/api/upload', body: Buffer.alloc(16 * 1024 * 1024, 120) })
    assert.equal(whole.status, 413)
    assert.deepEqual(whole.json, { error: 'big' })
  } finally {
    hasty.close()
  }
})

test('R4: a connection error with no answer rejects', async () => {
  const nobody = await unusedPort()
  await assert.rejects(rawCall(nobody, { method: 'GET', path: '/api/health' }), { code: 'ECONNREFUSED' })
  const rude = createNetServer((socket) => socket.destroy())
  const rudePort = await listen(rude)
  try {
    await assert.rejects(rawCall(rudePort, { method: 'GET', path: '/x' }))
  } finally {
    rude.close()
  }
})

test('R5: the answer has status, headers, text and parsed JSON', async () => {
  answer = { status: 201, type: 'application/json', body: '{"made":["ü",2]}' }
  const made = await rawCall(port, { method: 'POST', path: '/api/make' })
  assert.equal(made.status, 201)
  assert.equal(made.headers['x-kit'], 'yes')
  assert.equal(made.text, '{"made":["ü",2]}')
  assert.deepEqual(made.json, { made: ['ü', 2] })

  answer = { status: 200, type: 'text/plain', body: 'not json ✓' }
  const plain = await rawCall(port, { method: 'GET', path: '/plain' })
  assert.equal(plain.text, 'not json ✓')
  assert.equal(plain.json, null)

  answer = { status: 204, body: '' }
  const empty = await rawCall(port, { method: 'GET', path: '/empty' })
  assert.equal(empty.status, 204)
  assert.equal(empty.text, '')
  assert.equal(empty.json, null)
})
