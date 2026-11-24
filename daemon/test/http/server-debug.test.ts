import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { connect } from 'node:net'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { makeRig, call, openWs, bearer, waitFor, closed, ADMIN } from './server-standin.ts'
import type { Rig } from './server-standin.ts'
import { messageType } from '../../src/http/server-util.ts'

let rig: Rig
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })

const lines = (event: string) => rig.dbgs.filter((d) => d.event === event)

test('debug lines: with debugOn the request line has every field and never the query', async () => {
  rig.debug.on = true
  rig.dbgs.length = 0
  await call(rig.api, '/api/echo?secret=x', { method: 'POST', headers: bearer('tokA'), body: 'hello' })
  await waitFor(() => lines('request').length === 1)
  const f = lines('request')[0]!
  assert.equal(f.area, 'http')
  const fields = f.fields
  assert.deepEqual(Object.keys(fields).sort(), ['admin', 'device', 'done', 'in', 'method', 'ms', 'out', 'route', 'status', 'via'])
  assert.equal(fields.via, 'api')
  assert.equal(fields.method, 'POST')
  assert.equal(fields.route, '/api/echo')
  assert.equal(fields.status, 200)
  assert.equal(typeof fields.ms, 'number')
  assert.ok(Number.isInteger(fields.ms))
  assert.equal(fields.device, 'devA')
  assert.equal(fields.admin, undefined)
  assert.equal(fields.in, 5)
  assert.ok(typeof fields.out === 'number' && fields.out > 0)
  assert.equal(fields.done, undefined)
  assert.ok(!JSON.stringify(rig.dbgs).includes('secret'))

  // Admin on the local API, and the local-network listener.
  rig.dbgs.length = 0
  await call(rig.local, '/api/echo', { headers: bearer(ADMIN) })
  await call(rig.lan, '/api/health')
  await call(rig.api, '/api/nothing')
  await waitFor(() => lines('request').length === 3)
  const [local, lan, api] = lines('request').map((l) => l.fields)
  assert.deepEqual([local!.via, local!.admin, local!.status, local!.in], ['local', true, 200, 0])
  assert.deepEqual([lan!.via, lan!.status, lan!.device], ['lan', 200, null])
  assert.deepEqual([api!.via, api!.status], ['api', 401])
})

test('debug lines: with debugOn false there is no request line', async () => {
  rig.debug.on = false
  rig.dbgs.length = 0
  await call(rig.api, '/api/echo', { headers: bearer('tokA') })
  await call(rig.local, '/api/health')
  await new Promise((r) => setTimeout(r, 30))
  assert.equal(lines('request').length, 0)
})

test('debug lines: a response that did not finish has done false', async () => {
  rig.debug.on = true
  rig.dbgs.length = 0
  // A body that never finishes: the client gives up; the route is still reading.
  await new Promise<void>((resolve) => {
    const s = connect(rig.api, '127.0.0.1', () => {
      s.write('POST /throw/body HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 100\r\n\r\n{')
      setTimeout(() => { s.destroy(); resolve() }, 50)
    })
    s.on('error', () => {})
  })
  await waitFor(() => lines('request').length === 1)
  assert.equal(lines('request')[0]!.fields.done, false)
  rig.debug.on = false
})

test('debug lines: refused, open, out, in and close for a feed', async () => {
  rig.debug.on = true
  rig.dbgs.length = 0
  const bad = await openWs(rig.api, '/api/live?secret=nope')
  assert.equal(bad.refused, 401)
  assert.deepEqual(lines('refused')[0], { area: 'ws', event: 'refused', fields: { route: '/api/live', reason: 'not-paired', via: 'api' } })

  const { ws, messages } = await openWs(rig.api, '/api/live?secret=tokA')
  await waitFor(() => messages.length >= 1)
  assert.deepEqual(lines('open').at(-1), { area: 'ws', event: 'open', fields: { kind: 'feed', device: 'devA', admin: undefined, via: 'api' } })
  assert.deepEqual(lines('out')[0], { area: 'ws', event: 'out', fields: { device: 'devA', type: 'snapshot', size: messages[0]!.length } })
  const client = rig.clients.at(-1)!
  client.send('{"topic":"chat.changed","id":1}')
  client.send('[1,2,3]')
  await waitFor(() => messages.length >= 3)
  const outs = lines('out').slice(1).map((l) => l.fields)
  assert.deepEqual(outs, [
    { device: 'devA', type: 'chat.changed', size: 31 },
    { device: 'devA', type: 'other', size: 7 },
  ])
  ws.send('{"topic":"beat.returned","x":"ü"}')
  ws.send('garbage')
  await waitFor(() => lines('in').length === 2)
  assert.deepEqual(lines('in').map((l) => l.fields), [
    { device: 'devA', type: 'beat.returned', size: Buffer.byteLength('{"topic":"beat.returned","x":"ü"}') },
    { device: 'devA', type: 'other', size: 7 },
  ])
  const c = closed(ws)
  ws.close(4100, 'bye  now\tthen')
  await c
  await waitFor(() => lines('close').length === 1)
  const cl = lines('close')[0]!
  assert.equal(cl.area, 'ws')
  assert.deepEqual({ ...cl.fields, ms: 0 }, { kind: 'feed', device: 'devA', code: 4100, reason: 'bye_now_then', ms: 0 })
  assert.equal(typeof cl.fields.ms, 'number')

  // Admin feed: admin true.
  const a = await openWs(rig.api, '/api/live', bearer(ADMIN))
  await waitFor(() => a.messages.length >= 1)
  assert.deepEqual(lines('open').at(-1)!.fields, { kind: 'feed', device: null, admin: true, via: 'api' })
  const closesBefore = lines('close').length
  a.ws.terminate()
  await waitFor(() => lines('close').length === closesBefore + 1)

  // With debug off: open, snapshot out, close still; other out and in not.
  rig.debug.on = false
  rig.dbgs.length = 0
  const q = await openWs(rig.api, '/api/live?secret=tokB')
  await waitFor(() => q.messages.length >= 1)
  rig.clients.at(-1)!.send('{"topic":"x"}')
  q.ws.send('{"topic":"y"}')
  await waitFor(() => q.messages.length >= 2)
  const qc = closed(q.ws)
  q.ws.close()
  await qc
  await waitFor(() => lines('close').length === 1)
  assert.deepEqual(rig.dbgs.map((d) => `${d.event}:${String(d.fields.type ?? d.fields.kind)}`), ['open:feed', 'out:snapshot', 'close:feed'])
})

test('debug lines: terminal open and close with bytes', async () => {
  rig.debug.on = true
  rig.dbgs.length = 0
  rig.tickets.set('dbg', { term: 'tt', device: 'devB' })
  const t = await openWs(rig.api, '/api/ttys/tt/live?pass=dbg')
  assert.equal(t.refused, undefined)
  await waitFor(() => lines('open').length === 1)
  assert.deepEqual(lines('open')[0]!.fields, { kind: 'terminal', term: 'tt', device: 'devB', via: 'api' })
  const c = closed(t.ws)
  t.ws.close(1000, 'done')
  await c
  await waitFor(() => lines('close').length === 1)
  const f = lines('close')[0]!.fields
  assert.deepEqual([f.kind, f.term, f.device, f.code, f.reason], ['terminal', 'tt', 'devB', 1000, 'done'])
  assert.ok((f.in as number) > 0 && (f.out as number) > 0)
  assert.equal(typeof f.ms, 'number')
  rig.debug.on = false
})

test('debug lines: type comes from the head of the JSON text only', () => {
  assert.equal(messageType('{"topic":"beat.sent"}'), 'beat.sent')
  assert.equal(messageType('{"topic":"a_b-9.c","x":1}'), 'a_b-9.c')
  assert.equal(messageType('{"topic":"' + 'a'.repeat(40) + '"}'), 'a'.repeat(40))
  assert.equal(messageType('{"topic":"' + 'a'.repeat(41) + '"}'), 'other')
  assert.equal(messageType('{"topic":""}'), 'other')
  assert.equal(messageType('{ "topic":"beat.sent"}'), 'other')
  assert.equal(messageType('{"x":1,"topic":"beat.sent"}'), 'other')
  assert.equal(messageType('{"topic":"has space"}'), 'other')
  assert.equal(messageType('{"topic":"beat.sent'), 'other')
  // The old key is no longer read.
  assert.equal(messageType('{"t":"ping"}'), 'other')
  assert.equal(messageType('hello'), 'other')
  assert.equal(messageType(''), 'other')
})

test('debug lines: every dbg( and dbgError( call in the source names its area and event as literals from the table', () => {
  // The sources' folder, found through a module path so it follows the files when the tests are copied elsewhere.
  const root = dirname(fileURLToPath(import.meta.resolve('../../src/http/server.ts')))
  const files = readdirSync(root).filter((f) => f === 'kit.ts' || (f.startsWith('server') && f.endsWith('.ts')))
  assert.ok(files.includes('server.ts'))
  const allowed = new Set(['http request', 'http error', 'ws refused', 'ws open', 'ws close', 'ws out', 'ws in'])
  const allowedErr = new Set(['http error'])
  let count = 0
  for (const f of files) {
    const src = readFileSync(join(root, f), 'utf8')
    const calls = src.match(/\bdbg(Error)?\s*\(/g) ?? []
    const good = [...src.matchAll(/\bdbg(Error)?\s*\(\s*'([a-z]+)'\s*,\s*'([a-z]+)'\s*,/g)]
    // Every call (but the type's declaration) must be the literal form.
    const decls = [...src.matchAll(/\bdbg(Error)?\s*\(\s*area\s*:/g)].length
    assert.equal(good.length + decls, calls.length, `${f}: a dbg call without literal words`)
    for (const m of good) {
      const words = `${m[2]} ${m[3]}`
      assert.ok(m[1] ? allowedErr.has(words) : allowed.has(words), `${f}: ${m[0]}`)
      count++
    }
  }
  assert.ok(count >= 10)
})
