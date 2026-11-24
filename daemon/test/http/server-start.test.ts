import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { connect } from 'node:net'
import type { AddressInfo } from 'node:net'
import { makeRig, call, openWs, bearer, waitFor, closed } from './server-standin.ts'

function refuses(port: number): Promise<boolean> {
  return new Promise((resolve) => {
    const s = connect(port, '127.0.0.1')
    s.on('connect', () => { s.destroy(); resolve(false) })
    s.on('error', () => resolve(true))
  })
}

test('start and close: Node fills address() only after listen() returns, so Started reads ports through getters', async () => {
  const s = createServer()
  try {
    s.listen(0, '127.0.0.1')
    // On this Node, address() is still null when listen() returns (the bind happens a tick later).
    const sync = s.address()
    await new Promise<void>((r) => process.nextTick(r))
    const a = s.address() as AddressInfo | null
    assert.ok(a && a.port > 0 && a.address === '127.0.0.1')
    assert.ok(sync === null || (sync as AddressInfo).port === a.port)
  } finally {
    await new Promise<void>((r) => s.close(() => r()))
  }
  // Started's ports are getters: read right after start() they may be 0, a tick later they are the bound ports.
  const rig = await makeRig()
  try {
    const d = Object.getOwnPropertyDescriptor(rig.started, 'apiPort')
    assert.equal(typeof d?.get, 'function')
    assert.equal(rig.started.apiPort, rig.api)
    assert.ok(rig.started.apiPort > 0 && rig.started.localPort > 0)
  } finally { await rig.close() }
})

test('start and close: both ports bound on 127.0.0.1 and reported, started() once, the stopper on close', async () => {
  const rig = await makeRig()
  try {
    assert.ok(rig.api > 0 && rig.local > 0 && rig.api !== rig.local)
    assert.equal(rig.startedCalls, 1)
    assert.equal(rig.stopperCalls, 0)
    await waitFor(() => rig.logs.length >= 2)
    assert.ok(rig.logs.some((l) => l[0] === `api on 127.0.0.1:${rig.api}`))
    assert.ok(rig.logs.some((l) => l[0] === `local api on 127.0.0.1:${rig.local}`))
    assert.equal((await call(rig.api, '/api/health')).status, 200)
    assert.equal((await call(rig.local, '/api/health')).status, 200)
    assert.equal((await call(rig.lan, '/api/health')).status, 200)
    assert.throws(() => rig.servers.start())
  } finally {
    await rig.close()
  }
  assert.equal(rig.stopperCalls, 1)
  assert.equal(rig.startedCalls, 1)
})

test('start and close: after close() the ports refuse connections and open sockets are gone', async () => {
  const rig = await makeRig()
  rig.tickets.set('c1', { term: 't1', device: 'devA' })
  const feed = await openWs(rig.api, '/api/live', bearer('tokA'))
  const term = await openWs(rig.api, '/api/ttys/t1/live?pass=c1')
  const admin = await openWs(rig.api, '/api/live', bearer('admin-secret-token-0123456789'))
  // An idle keep-alive HTTP connection.
  const idle = connect(rig.api, '127.0.0.1')
  await new Promise<void>((r) => idle.on('connect', () => r()))
  idle.write('GET /api/health HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n')
  await new Promise<void>((r) => idle.once('data', () => r()))
  const idleClosed = new Promise<void>((r) => idle.on('close', () => r()))
  idle.on('error', () => {})
  const done = [closed(feed.ws), closed(term.ws), closed(admin.ws)]

  const ports = [rig.api, rig.local, rig.lan]
  const clientsBefore = rig.clients.filter((c) => !c.removed).length
  assert.ok(clientsBefore >= 2)
  await rig.close()
  await Promise.all(done)
  await idleClosed
  await waitFor(() => rig.clients.every((c) => c.removed))
  for (const p of ports) assert.equal(await refuses(p), true, `port ${p}`)
})

test('start and close: a listener error logs and calls exit(1)', async () => {
  const blocker = createServer()
  await new Promise<void>((r) => blocker.listen(0, '127.0.0.1', () => r()))
  const taken = (blocker.address() as AddressInfo).port
  try {
    const a = await makeRig({ apiPort: taken })
    try {
      await waitFor(() => a.exits.length > 0)
      assert.deepEqual(a.exits, [1])
      const line = a.logs.find((l) => l[0] === 'api server error')
      assert.ok(line && line[1] instanceof Error)
    } finally { await a.close() }

    const b = await makeRig({ localPort: taken })
    try {
      await waitFor(() => b.exits.length > 0)
      assert.deepEqual(b.exits, [1])
      assert.ok(b.logs.some((l) => l[0] === 'local server error'))
    } finally { await b.close() }
  } finally {
    await new Promise<void>((r) => blocker.close(() => r()))
  }
})
