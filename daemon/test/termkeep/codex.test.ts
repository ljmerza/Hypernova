import { scratch } from './env.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import http from 'node:http'
import path from 'node:path'
import { WebSocketServer, WebSocket } from 'ws'
import { codexBridgePathOf, metaPathOf } from '../../src/termkeep/wire.ts'
import { launch, agentSpec, Client, until, waitGone, sleep } from './helpers.ts'

type Got = { data: string; binary: boolean }

async function fakeCodex() {
  const p = path.join(scratch, `codex-${Math.random().toString(16).slice(2, 8)}.sock`)
  const server = http.createServer()
  // The handshake is held back 300 ms so the terminal's first messages arrive before upstream is open.
  const wss = new WebSocketServer({ server, verifyClient: (_info: unknown, cb: (ok: boolean) => void) => { setTimeout(() => cb(true), 300) } })
  const conns: { ws: WebSocket; got: Got[] }[] = []
  wss.on('connection', ws => {
    const c = { ws, got: [] as Got[] }
    conns.push(c)
    ws.on('message', (d, binary) => c.got.push({ data: binary ? Buffer.from(d as Buffer).toString('hex') : String(d), binary }))
  })
  await new Promise<void>(r => server.listen(p, r))
  return { path: p, conns, close: () => { wss.close(); server.close() } }
}

async function terminalClient(id: string) {
  const ws = new WebSocket(`ws+unix://${codexBridgePathOf(id)}:/`)
  const got: Got[] = []
  let closed = false
  ws.on('message', (d, binary) => got.push({ data: binary ? Buffer.from(d as Buffer).toString('hex') : String(d), binary }))
  ws.on('close', () => { closed = true })
  ws.on('error', () => {})
  return { ws, got, isClosed: () => closed }
}

test('codex bridge: passes everything both ways, follows the thread id', async () => {
  const up = await fakeCodex()
  const k = await launch(agentSpec('echo', {}, { agent: 'codex', codexSocket: up.path, sessionId: 'S0' }))
  assert.equal(fs.statSync(codexBridgePathOf(k.id)).mode & 0o777, 0o600)
  const ctl = await Client.open(k.id, { role: 'control' })
  assert.equal(ctl.messages[0].sessionId, 'S0')
  const meta0 = await until(() => { try { return JSON.parse(fs.readFileSync(metaPathOf(k.id), 'utf8')) } catch { return null } })
  assert.equal(meta0.agent, 'codex')
  assert.equal(meta0.sessionId, 'S0')

  const term = await terminalClient(k.id)
  // Sent at once, before upstream can possibly be open: they wait and go in order.
  const sent: Got[] = []
  await new Promise(r => term.ws.once('open', r))
  for (let i = 0; i < 30; i++) {
    const s = JSON.stringify({ jsonrpc: '2.0', id: 100 + i, method: 'thing/do', params: { i, pad: ' spaced  out ' } })
    term.ws.send(s)
    sent.push({ data: s, binary: false })
  }
  term.ws.send('not json at all')
  sent.push({ data: 'not json at all', binary: false })
  term.ws.send(Buffer.from([0, 1, 2, 255]))
  sent.push({ data: '000102ff', binary: true })
  await until(() => up.conns[0]?.got.length === sent.length)
  assert.deepEqual(up.conns[0].got, sent)

  const server = up.conns[0].ws
  const back = ['{"id":100,"result":{}}', '{"method":"note","params":{}}', 'raw text']
  for (const b of back) server.send(b)
  server.send(Buffer.from([9, 8]))
  await until(() => term.got.length === 4)
  assert.deepEqual(term.got, [...back.map(d => ({ data: d, binary: false })), { data: '0908', binary: true }])

  const ask = (id: unknown, method: string) => term.ws.send(JSON.stringify({ id, method, params: {} }))
  const answer = (id: unknown, thread: string) => server.send(JSON.stringify({ id, result: { thread: { id: thread } } }))
  const sessionIs = (s: string) => until(() => ctl.lastState()?.sessionId === s, 3000, `sessionId ${s}`)
  const metaIs = (s: string) => until(() => JSON.parse(fs.readFileSync(metaPathOf(k.id), 'utf8')).sessionId === s, 3000, `meta ${s}`)

  ask(1, 'thread/start')
  await until(() => up.conns[0].got.length === sent.length + 1)
  answer(1, 'T1')
  await sessionIs('T1')
  await metaIs('T1')

  ask('temporary-2', 'thread/start')
  await sleep(50)
  answer('temporary-2', 'TMP')
  ask(5, 'thread/list')
  await sleep(50)
  answer(5, 'LIST')
  answer(77, 'UNASKED')
  await sleep(300)
  assert.equal(ctl.lastState().sessionId, 'T1')

  ask(3, 'thread/resume')
  await sleep(50)
  answer(3, 'T3')
  await sessionIs('T3')
  await metaIs('T3')
  ask('f', 'thread/fork')
  await sleep(50)
  answer('f', 'T4')
  await sessionIs('T4')
  // an answer is only used once
  answer('f', 'T5')
  await sleep(300)
  assert.equal(ctl.lastState().sessionId, 'T4')

  // codex keepers say no_input for typing: no box
  const r = await ctl.request({ t: 'paste', text: 'hi' }, 'pasted')
  assert.equal(r.reason, 'no_input')

  // closing upstream closes the terminal's side
  server.terminate()
  await until(() => term.isClosed(), 3000, 'terminal side closed')

  // and the terminal closing closes upstream
  const term2 = await terminalClient(k.id)
  await until(() => up.conns.length === 2)
  let upClosed = false
  up.conns[1].ws.on('close', () => { upClosed = true })
  term2.ws.terminate()
  await until(() => upClosed, 3000, 'upstream closed')

  ctl.send({ t: 'kill' })
  await waitGone(k.pid)
  assert.equal(fs.existsSync(codexBridgePathOf(k.id)), false)
  up.close()
})

test('codex bridge: an upstream that is not there closes the terminal side', async () => {
  const k = await launch(agentSpec('echo', {}, { agent: 'codex', codexSocket: path.join(scratch, 'nothing-here.sock') }))
  const term = await terminalClient(k.id)
  term.ws.on('open', () => term.ws.send('{"id":1,"method":"thread/start"}'))
  await until(() => term.isClosed(), 3000, 'closed')
  const ctl = await Client.open(k.id, { role: 'control' })
  assert.equal(ctl.messages[0].sessionId, null)
  ctl.send({ t: 'kill' })
  await waitGone(k.pid)
})
