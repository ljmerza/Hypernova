import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import http from 'node:http'
import path from 'node:path'
import { WebSocketServer, WebSocket, type RawData } from 'ws'
import { launch, stop, Conn, root, until, gone, readLog, metaPathOf, codexBridgePathOf, type Holder } from './helpers.ts'
import { connectCodexSocket } from '../../../src/termkeep/host.ts'

type Got = { text: string | null; bin: Buffer | null }
const got = (d: RawData, isBinary: boolean): Got =>
  isBinary ? { text: null, bin: Buffer.from(d as Buffer) } : { text: d.toString(), bin: null }

/** A fake Codex server on a unix socket. */
class Upstream {
  server: http.Server
  wss: WebSocketServer
  where: string
  conns: WebSocket[] = []
  received: Got[] = []
  closes = 0
  /** Answers to JSON-RPC requests: method -> result maker. */
  answer: ((o: any) => object | null) | null = null

  constructor(delayMs = 0) {
    this.where = path.join(root, `up-${Math.random().toString(36).slice(2, 8)}.sock`)
    this.server = http.createServer()
    this.wss = new WebSocketServer({
      server: this.server,
      verifyClient: (_info, cb) => { setTimeout(() => cb(true), delayMs) },
    })
    this.wss.on('connection', ws => {
      this.conns.push(ws)
      ws.on('close', () => { this.closes++ })
      ws.on('message', (d, isBinary) => {
        this.received.push(got(d, isBinary))
        if (!isBinary && this.answer) {
          try {
            const r = this.answer(JSON.parse(d.toString()))
            if (r) ws.send(JSON.stringify(r))
          } catch {}
        }
      })
    })
  }
  listen(): Promise<void> {
    return new Promise(r => this.server.listen(this.where, () => r()))
  }
  close(): void {
    for (const c of this.conns) c.terminate()
    this.wss.close()
    this.server.close()
  }
}

/** The terminal's side: a WebSocket client on the holder's bridge. */
async function terminalSide(id: string, waitOpen = true): Promise<{ ws: WebSocket; got: Got[]; closed: () => boolean }> {
  const ws = connectCodexSocket(codexBridgePathOf(id))
  const list: Got[] = []
  let closed = false
  ws.on('message', (d, isBinary) => list.push(got(d, isBinary)))
  ws.on('close', () => { closed = true })
  ws.on('error', () => {})
  if (waitOpen) await new Promise((r, j) => { ws.once('open', r); ws.once('error', j) })
  return { ws, got: list, closed: () => closed }
}

async function codexHolder(up: Upstream | null, over: Record<string, unknown> = {}): Promise<Holder> {
  return launch({ agent: 'codex', codexSocket: up ? up.where : path.join(root, 'nobody-home.sock'), args: ['--quiet'], ...over })
}

test('codex: the bridge socket, 426 for plain requests, state and meta carry sessionId and agent', async () => {
  const up = new Upstream()
  await up.listen()
  const h = await codexHolder(up, { sessionId: 'from-spec' })
  try {
    const where = codexBridgePathOf(h.id)
    assert.equal(fs.statSync(where).mode & 0o777, 0o600)
    const status = await new Promise<number>((resolve, reject) => {
      http.get({ socketPath: where, path: '/' }, res => { res.resume(); resolve(res.statusCode ?? 0) }).on('error', reject)
    })
    assert.equal(status, 426)
    const ctl = await Conn.hello(h.id, 'control')
    assert.equal(ctl.msgs[0].sessionId, 'from-spec')
    assert.deepEqual(Object.keys(ctl.msgs[0]).slice(-2), ['started', 'sessionId'])
    const meta = JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8'))
    assert.equal(meta.agent, 'codex')
    assert.equal(meta.sessionId, 'from-spec')
    // Codex shows no box the readers know: typing answers no_input.
    ctl.send({ t: 'paste', id: 1, text: 'x' })
    ctl.send({ t: 'unqueue', id: 2 })
    ctl.send({ t: 'mode', id: 3, mode: 'plan' })
    assert.deepEqual(await ctl.waitMsg(m => m.t === 'pasted' && m.id === 1), { t: 'pasted', id: 1, ok: false, reason: 'no_input' })
    assert.deepEqual(await ctl.waitMsg(m => m.t === 'pasted' && m.id === 2), { t: 'pasted', id: 2, ok: false, reason: 'no_input' })
    assert.deepEqual(await ctl.waitMsg(m => m.t === 'moded' && m.id === 3), { t: 'moded', id: 3, ok: false, reason: 'no_input' })
  } finally {
    await stop(h)
    up.close()
  }
  assert.equal(fs.existsSync(codexBridgePathOf(h.id)), false, 'the bridge socket is removed')
})

test('codex: messages pass both ways untouched and in order; early ones wait for upstream', async () => {
  const up = new Upstream(500) // upstream takes half a second to open
  await up.listen()
  const h = await codexHolder(up)
  try {
    const t = await terminalSide(h.id)
    const sent: Got[] = [
      { text: 'first', bin: null },
      { text: null, bin: Buffer.from([0, 1, 2, 255]) },
      { text: '{"jsonrpc":"2.0","method":"note","params":{"x":"ünïcödé"}}', bin: null },
      { text: null, bin: Buffer.from('binary text') },
      { text: 'x'.repeat(200_000), bin: null },
      { text: 'last', bin: null },
    ]
    for (const m of sent) t.ws.send(m.text ?? m.bin!, { binary: m.bin !== null })
    await until(() => up.received.length === sent.length, 10000, 'upstream to get everything')
    assert.deepEqual(up.received, sent)
    // And back.
    const back: Got[] = [
      { text: 'from upstream', bin: null },
      { text: null, bin: Buffer.from([9, 8, 7]) },
      { text: '{"id":"abc","result":{}}', bin: null },
    ]
    for (const m of back) up.conns[0].send(m.text ?? m.bin!, { binary: m.bin !== null })
    await until(() => t.got.length === back.length, 10000, 'the terminal to get everything')
    assert.deepEqual(t.got, back)
    t.ws.close()
  } finally {
    await stop(h)
    up.close()
  }
})

test('codex: the thread is followed from thread/start, resume and fork, never from temporary- ids', async () => {
  const up = new Upstream()
  await up.listen()
  let nextThread = ''
  up.answer = o => (o.method && o.id !== undefined ? { id: o.id, result: { thread: { id: nextThread } } } : null)
  const h = await codexHolder(up)
  try {
    const ctl = await Conn.hello(h.id, 'control')
    assert.equal(ctl.msgs[0].sessionId, null)
    const t = await terminalSide(h.id)
    const meta = (): any => JSON.parse(fs.readFileSync(metaPathOf(h.id), 'utf8'))
    const ask = async (id: unknown, method: string, thread: string): Promise<void> => {
      nextThread = thread
      const n = t.got.length
      t.ws.send(JSON.stringify({ jsonrpc: '2.0', id, method, params: {} }))
      await until(() => t.got.length > n, 10000, 'the answer')
    }
    for (const [i, method] of ['thread/start', 'thread/resume', 'thread/fork'].entries()) {
      await ask(i + 1, method, `th-${method}`)
      const st = await ctl.waitMsg(m => m.t === 'state' && m.sessionId === `th-${method}`, 10000, method)
      assert.equal(st.sessionId, `th-${method}`)
      // The holder sends the state and then writes the meta file, in the same turn; a busy reader may look between.
      await until(() => meta().sessionId === `th-${method}`, 10000, 'the meta file')
    }
    const states = (): number => ctl.msgs.filter(m => m.t === 'state').length
    const before = states()
    await ask('temporary-1', 'thread/start', 'th-temp-request') // a temporary request
    await ask(10, 'thread/start', 'temporary-thread') // a temporary thread
    await ask(11, 'thread/list', 'th-other-method') // another method
    await ask(12, 'thread/fork', 'th-thread/fork') // the same thread: no change
    // The holder reads an answer (and sends any state) before passing it on, so ctl's answer to a later screen
    // request comes after any state those answers caused.
    await ctl.screen()
    assert.equal(states(), before)
    assert.equal(meta().sessionId, 'th-thread/fork')
    // Ids are compared by their JSON form: 7 and "7" are different requests.
    up.answer = null
    t.ws.send(JSON.stringify({ id: 7, method: 'thread/resume' }))
    t.ws.send(JSON.stringify({ id: '7', method: 'other' }))
    await until(() => up.received.length >= 2 + 7, 10000)
    up.conns[0].send(JSON.stringify({ id: '7', result: { thread: { id: 'th-wrong' } } }))
    up.conns[0].send(JSON.stringify({ id: 7, result: { thread: { id: 'th-seven' } } }))
    // The answers come in order on one connection: once th-seven is here, the "7" answer was read before it.
    await ctl.waitMsg(m => m.t === 'state' && m.sessionId === 'th-seven')
    assert.ok(!ctl.msgs.some(m => m.sessionId === 'th-wrong'), 'the "7" answer was not taken for 7')
    // An answer is matched once: a second answer to 7 is nobody's.
    up.conns[0].send(JSON.stringify({ id: 7, result: { thread: { id: 'th-again' } } }))
    // A notification from upstream with a method is not an answer.
    const r8 = up.received.length
    t.ws.send(JSON.stringify({ id: 8, method: 'thread/start' }))
    await until(() => up.received.length > r8, 10000, 'request 8 upstream')
    up.conns[0].send(JSON.stringify({ id: 8, method: 'thread/started', result: { thread: { id: 'th-notify' } } }))
    // A request with id null is not remembered.
    const rNull = up.received.length
    t.ws.send(JSON.stringify({ id: null, method: 'thread/start' }))
    await until(() => up.received.length > rNull, 10000, 'request null upstream')
    up.conns[0].send(JSON.stringify({ id: null, result: { thread: { id: 'th-null' } } }))
    // A later request and its answer, to know the ones before were read: no other thread came in between.
    const r9 = up.received.length
    t.ws.send(JSON.stringify({ id: 9, method: 'thread/start' }))
    await until(() => up.received.length > r9, 10000, 'request 9 upstream')
    const from = ctl.msgs.length
    up.conns[0].send(JSON.stringify({ id: 9, result: { thread: { id: 'th-nine' } } }))
    await ctl.waitMsg(m => m.t === 'state' && m.sessionId === 'th-nine')
    const seen = ctl.msgs.filter(m => m.t === 'state').map(m => m.sessionId)
    for (const bad of ['th-again', 'th-notify', 'th-null']) assert.ok(!seen.includes(bad), `${bad} was taken`)
    assert.equal(ctl.msgs.slice(0, from).filter(m => m.t === 'state').map(m => m.sessionId).pop(), 'th-seven')
    await until(() => meta().sessionId === 'th-nine', 10000, 'the meta file')
    assert.match(readLog(), new RegExp(`\\[${h.id}\\] Codex runs thread th-seven`))
  } finally {
    await stop(h)
    up.close()
  }
})

test("codex: an upstream that isn't there closes the terminal's side", async () => {
  const h = await codexHolder(null)
  try {
    const t = await terminalSide(h.id, false)
    await until(() => t.closed(), 10000, 'the terminal side to close')
    assert.match(readLog(), new RegExp(`\\[${h.id}\\] could not reach Codex's server`))
  } finally {
    await stop(h)
  }
})

test('codex: closing one side closes the other', async () => {
  const up = new Upstream()
  await up.listen()
  const h = await codexHolder(up)
  try {
    // The terminal closes: upstream is closed.
    const t1 = await terminalSide(h.id)
    await until(() => up.conns.length === 1, 10000, 'upstream connection')
    t1.ws.close()
    await until(() => up.closes === 1, 10000, 'upstream to close')
    // Upstream closes: the terminal is closed.
    const t2 = await terminalSide(h.id)
    await until(() => up.conns.length === 2, 10000, 'second upstream connection')
    up.conns[1].close()
    await until(() => t2.closed(), 10000, 'the terminal to close')
    // Upstream breaks (no close frame): the terminal is closed too.
    const t3 = await terminalSide(h.id)
    await until(() => up.conns.length === 3, 10000, 'third upstream connection')
    up.conns[2].terminate()
    await until(() => t3.closed(), 10000, 'the terminal to close after an error')
  } finally {
    await stop(h)
    up.close()
  }
})

test('codex: the holder and its bridge go away together', async () => {
  const up = new Upstream()
  await up.listen()
  const h = await codexHolder(up)
  const t = await terminalSide(h.id)
  const ctl = await Conn.hello(h.id, 'control')
  ctl.send({ t: 'kill' })
  await gone(h.pid)
  await until(() => t.closed(), 10000, 'the bridge connection to close')
  assert.equal(fs.existsSync(codexBridgePathOf(h.id)), false)
  up.close()
})
