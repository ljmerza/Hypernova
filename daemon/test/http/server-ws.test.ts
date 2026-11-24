import { test, before, after, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { connect } from 'node:net'
import { makeRig, openWs, bearer, cert, waitFor, closed, withProtocol, ADMIN } from './server-standin.ts'
import type { Rig } from './server-standin.ts'
import { wsTiming } from '../../src/http/server.ts'
import type { WebSocket } from 'ws'

let rig: Rig
const open: WebSocket[] = []
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })
afterEach(() => { for (const ws of open.splice(0)) ws.terminate() })

async function ws(port: number, path: string, headers: Record<string, string> = {}) {
  const r = await openWs(port, path, headers)
  open.push(r.ws)
  return r
}

/** A raw upgrade: every byte the server sends before it closes the socket. */
function rawUpgrade(port: number, path: string, headers: Record<string, string> = {}, noProtocol = false): Promise<{ text: string; closed: boolean }> {
  headers = withProtocol(path, headers, noProtocol)
  return new Promise((resolve) => {
    const s = connect(port, '127.0.0.1')
    const chunks: Buffer[] = []
    s.on('data', (c: Buffer) => chunks.push(c))
    s.on('error', () => {})
    const timer = setTimeout(() => { s.destroy(); resolve({ text: Buffer.concat(chunks).toString('latin1'), closed: false }) }, 3000)
    s.on('close', () => { clearTimeout(timer); resolve({ text: Buffer.concat(chunks).toString('latin1'), closed: true }) })
    const extra = Object.entries(headers).map(([k, v]) => `${k}: ${v}\r\n`).join('')
    s.write(`GET ${path} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n${extra}\r\n`)
  })
}

async function expectRefused(port: number, path: string, headers: Record<string, string>, reason: string, via: string) {
  rig.dbgs.length = 0
  const r = await rawUpgrade(port, path, headers)
  assert.equal(r.text, 'HTTP/1.1 401 Unauthorized\r\n\r\n', `${path} ${JSON.stringify(headers)}`)
  assert.ok(r.closed, 'socket destroyed')
  const route = new URL('http://x' + path).pathname
  assert.deepEqual(rig.dbgs.filter((d) => d.event === 'refused'), [{ area: 'ws', event: 'refused', fields: { route, reason, via } }])
}

test('rule feed: refusals are the raw 401, a destroyed socket and a refused line', async () => {
  const clientsBefore = rig.clients.length
  await expectRefused(rig.api, '/api/live', {}, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live?secret=', {}, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live?secret=wrong', {}, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live', bearer('wrong'), 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live', { authorization: 'bearer tokA' }, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/other?secret=tokA', {}, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live/?secret=tokA', {}, 'not-paired', 'api')
  // The old query name is not read on the new path.
  await expectRefused(rig.api, '/api/live?token=tokA', {}, 'not-paired', 'api')
  // Admin through a proxy header.
  await expectRefused(rig.api, `/api/live?secret=${ADMIN}`, { 'x-forwarded-for': '1.2.3.4' }, 'not-paired', 'api')
  await expectRefused(rig.api, '/api/live', { ...bearer(ADMIN), 'x-forwarded-for': '1.2.3.4' }, 'not-paired', 'api')
  // Local network: no certificate, before anything else.
  await expectRefused(rig.lan, '/api/live?secret=tokA', {}, 'no-device-cert', 'lan')
  await expectRefused(rig.lan, '/api/ttys/t1/live?pass=x', {}, 'no-device-cert', 'lan')
  // Local network: a certificate of another device than the token's.
  await expectRefused(rig.lan, '/api/live?secret=tokB', cert('devA', 'fpA'), 'not-paired', 'lan')
  // Local network: the admin token is never admin there.
  await expectRefused(rig.lan, `/api/live?secret=${ADMIN}`, cert('devA', 'fpA'), 'not-paired', 'lan')
  // The local API has no sockets at all.
  const r = await rawUpgrade(rig.local, `/api/live?secret=${ADMIN}`, bearer(ADMIN))
  assert.equal(r.text, 'HTTP/1.1 401 Unauthorized\r\n\r\n')
  assert.equal(rig.clients.length, clientsBefore)
})

test('rule feed: accepted with the token in the header or the query; snapshot first, then pings', async () => {
  const saved = wsTiming.pingMs
  wsTiming.pingMs = 40
  try {
    for (const [path, headers] of [['/api/live', bearer('tokA')], ['/api/live?secret=tokA', {}]] as const) {
      const before = rig.clients.length
      const { ws: sock, messages, refused } = await ws(rig.api, path, headers)
      assert.equal(refused, undefined)
      await waitFor(() => messages.length >= 3)
      assert.equal(messages[0], '{"topic":"overview.full","overview":{"for":"devA"}}')
      assert.equal(messages[1], '{"topic":"beat.sent"}')
      assert.equal(messages[2], '{"topic":"beat.sent"}')
      const client = rig.clients[before]!
      assert.equal(client.phone, true)
      assert.equal(typeof client.resync, 'function')
      // The client sends while open.
      client.send('{"topic":"post.added","x":1}')
      await waitFor(() => messages.includes('{"topic":"post.added","x":1}'))
      client.resync!()
      await waitFor(() => messages.filter((m) => m.startsWith('{"topic":"overview.full"')).length === 2)
      // Closing calls the removal and stops the pings.
      sock.close()
      await waitFor(() => client.removed)
      const count = messages.length
      client.send('{"topic":"after"}')
      await new Promise((r) => setTimeout(r, 150))
      assert.equal(messages.length, count)
    }
  } finally {
    wsTiming.pingMs = saved
  }
})

test('rule feed: admin direct on loopback has no device, phone false and no resync', async () => {
  const before = rig.clients.length
  const { messages, refused } = await ws(rig.api, '/api/live', bearer(ADMIN))
  assert.equal(refused, undefined)
  await waitFor(() => messages.length >= 1)
  assert.equal(messages[0], '{"topic":"overview.full","overview":{"for":null}}')
  const client = rig.clients[before]!
  assert.equal(client.phone, false)
  assert.equal(client.resync, undefined)
  const r2 = await ws(rig.api, `/api/live?secret=${ADMIN}`)
  assert.equal(r2.refused, undefined)
})

test('rule feed: over the local network with its own certificate', async () => {
  const { messages, refused } = await ws(rig.lan, '/api/live?secret=tokA', cert('devA', 'fpA'))
  assert.equal(refused, undefined)
  await waitFor(() => messages.length >= 1)
  assert.equal(messages[0], '{"topic":"overview.full","overview":{"for":"devA"}}')
})

test('rule terminal socket: a valid ticket opens and relayPhone gets cols and rows', async () => {
  rig.tickets.set('tk1', { term: 't1', device: 'devA' })
  rig.tickets.set('tk2', { term: 't1', device: 'devA' })
  rig.tickets.set('tk3', { term: 't1', device: 'devA' })
  const before = rig.relays.length
  let r = await ws(rig.api, '/api/ttys/t1/live?pass=tk1&width=120&height=40')
  assert.equal(r.refused, undefined)
  await waitFor(() => rig.relays.length === before + 1)
  assert.deepEqual([rig.relays.at(-1)!.term, rig.relays.at(-1)!.cols, rig.relays.at(-1)!.rows], ['t1', 120, 40])
  r = await ws(rig.api, '/api/ttys/t1/live?pass=tk2')
  await waitFor(() => rig.relays.length === before + 2)
  assert.deepEqual([rig.relays.at(-1)!.cols, rig.relays.at(-1)!.rows], [60, 30])
  r = await ws(rig.api, '/api/ttys/t1/live?pass=tk3&width=0&height=abc')
  await waitFor(() => rig.relays.length === before + 3)
  assert.deepEqual([rig.relays.at(-1)!.cols, rig.relays.at(-1)!.rows], [60, 30])
})

test('rule terminal socket: another term, unknown, used tickets, and another device over the local network are refused', async () => {
  rig.tickets.set('other', { term: 't2', device: 'devA' })
  await expectRefused(rig.api, '/api/ttys/t1/live?pass=other', {}, 'bad-ticket', 'api')
  await expectRefused(rig.api, '/api/ttys/t1/live?pass=unknown', {}, 'bad-ticket', 'api')
  await expectRefused(rig.api, '/api/ttys/t1/live', {}, 'bad-ticket', 'api')
  // The old query name is not read on the new path.
  rig.tickets.set('oldname', { term: 't1', device: 'devA' })
  await expectRefused(rig.api, '/api/ttys/t1/live?ticket=oldname', {}, 'bad-ticket', 'api')
  rig.tickets.set('once', { term: 't1', device: 'devA' })
  const ok = await ws(rig.api, '/api/ttys/t1/live?pass=once')
  assert.equal(ok.refused, undefined)
  await expectRefused(rig.api, '/api/ttys/t1/live?pass=once', {}, 'bad-ticket', 'api')
  // Over the local network the ticket's device must be the certified one.
  rig.tickets.set('lanB', { term: 't1', device: 'devB' })
  await expectRefused(rig.lan, '/api/ttys/t1/live?pass=lanB', cert('devA', 'fpA'), 'bad-ticket', 'lan')
  rig.tickets.set('lanNull', { term: 't1', device: null })
  await expectRefused(rig.lan, '/api/ttys/t1/live?pass=lanNull', cert('devA', 'fpA'), 'bad-ticket', 'lan')
  rig.tickets.set('lanA', { term: 't1', device: 'devA' })
  const lanOk = await ws(rig.lan, '/api/ttys/t1/live?pass=lanA', cert('devA', 'fpA'))
  assert.equal(lanOk.refused, undefined)
  // A bad term name is not a terminal path (and not the feed either).
  rig.tickets.set('dots', { term: 'a.b', device: 'devA' })
  await expectRefused(rig.api, '/api/ttys/a.b/live?pass=dots', {}, 'not-paired', 'api')
})

test('rule forget and replace: forgetDevice closes that device\'s feeds and terminals with 4001', async () => {
  rig.tickets.set('fa', { term: 't1', device: 'devA' })
  const feedA = await ws(rig.api, '/api/live?secret=tokA')
  const termA = await ws(rig.api, '/api/ttys/t1/live?pass=fa')
  const feedB = await ws(rig.api, '/api/live?secret=tokB')
  const admin = await ws(rig.api, '/api/live', bearer(ADMIN))
  const lanA = await ws(rig.lan, '/api/live?secret=tokA', cert('devA', 'fpA'))
  for (const s of [feedA, termA, feedB, admin, lanA]) assert.equal(s.refused, undefined)
  const done = [closed(feedA.ws), closed(termA.ws), closed(lanA.ws)]
  rig.servers.forgetDevice('devA')
  for (const c of await Promise.all(done)) assert.deepEqual(c, { code: 4001, reason: 'unpaired' })
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(feedB.ws.readyState, feedB.ws.OPEN)
  assert.equal(admin.ws.readyState, admin.ws.OPEN)
})

test('rule forget and replace: certReplaced closes only sockets opened with another fingerprint, with 4002', async () => {
  rig.tickets.set('ra', { term: 't1', device: 'devA' })
  rig.tickets.set('rb', { term: 't1', device: 'devA' })
  const oldFeed = await ws(rig.lan, '/api/live?secret=tokA', cert('devA', 'old'))
  const oldTerm = await ws(rig.lan, '/api/ttys/t1/live?pass=ra', cert('devA', 'old'))
  const newFeed = await ws(rig.lan, '/api/live?secret=tokA', cert('devA', 'new'))
  const loopFeed = await ws(rig.api, '/api/live?secret=tokA')
  const loopTerm = await ws(rig.api, '/api/ttys/t1/live?pass=rb')
  const otherDev = await ws(rig.lan, '/api/live?secret=tokB', cert('devB', 'old'))
  for (const s of [oldFeed, oldTerm, newFeed, loopFeed, loopTerm, otherDev]) assert.equal(s.refused, undefined)
  const done = [closed(oldFeed.ws), closed(oldTerm.ws)]
  rig.servers.certReplaced('devA', 'new')
  for (const c of await Promise.all(done)) assert.deepEqual(c, { code: 4002, reason: 'certificate replaced' })
  await new Promise((r) => setTimeout(r, 50))
  for (const s of [newFeed, loopFeed, loopTerm, otherDev]) assert.equal(s.ws.readyState, s.ws.OPEN)
})
