import { test, before, after, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { connect } from 'node:net'
import { makeRig, call, openWs, bearer, cert, waitFor, closed, errNew, errOld, ADMIN, LEGACY_REFUSAL } from './server-standin.ts'
import type { Rig } from './server-standin.ts'
import { wsTiming } from '../../src/http/server.ts'
import type { WebSocket } from 'ws'

let rig: Rig
const open: WebSocket[] = []
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })
afterEach(() => { for (const ws of open.splice(0)) ws.terminate() })

const APP_TOO_OLD = { refusal: { cause: 'app_too_old', sentence: 'This server speaks a newer protocol than this app. Update the app to use it.', wireVersion: 2 } }
const SERVER_TOO_OLD = { refusal: { cause: 'server_too_old', sentence: 'This app speaks a newer protocol than this server. Update the server to use it.', wireVersion: 2 } }

/** A raw upgrade: every byte the server sends before it closes the socket. */
function rawUpgrade(port: number, path: string, headers: Record<string, string> = {}): Promise<{ text: string; closed: boolean }> {
  return new Promise((resolve) => {
    const s = connect(port, '127.0.0.1')
    const chunks: Buffer[] = []
    s.on('data', (c: Buffer) => chunks.push(c))
    s.on('error', () => {})
    const timer = setTimeout(() => { s.destroy(); resolve({ text: Buffer.concat(chunks).toString('utf8'), closed: false }) }, 3000)
    s.on('close', () => { clearTimeout(timer); resolve({ text: Buffer.concat(chunks).toString('utf8'), closed: true }) })
    const extra = Object.entries(headers).map(([k, v]) => `${k}: ${v}\r\n`).join('')
    s.write(`GET ${path} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n${extra}\r\n`)
  })
}

/** A plain 426 answer to an upgrade, never a 101: its body as JSON. */
function plain426(r: { text: string; closed: boolean }): unknown {
  assert.ok(r.closed, 'socket closed')
  assert.match(r.text, /^HTTP\/1\.1 426 /)
  assert.doesNotMatch(r.text, /101 Switching/)
  const [head, body] = r.text.split('\r\n\r\n')
  assert.match(head!, /\r\ncontent-type: application\/json\r\n/i)
  return JSON.parse(body!)
}

async function ws(port: number, path: string, headers: Record<string, string> = {}, noProtocol = false) {
  const r = await openWs(port, path, headers, noProtocol)
  open.push(r.ws)
  return r
}

test('change 2: GET /api/health answers the new shape without a token and without Protocol, on every listener', async () => {
  const full = { success: true, wireVersion: 2, handle: 'test-box', latestApk: { build: 4200, release: '0.42.0' } }
  for (const port of [rig.api, rig.local, rig.lan]) {
    const r = await call(port, '/api/health', { noProtocol: true })
    assert.equal(r.status, 200)
    assert.equal(r.headers['content-type'], 'application/json; charset=utf-8')
    assert.deepEqual(r.json, full)
    // A wrong number doesn't matter there either.
    const r2 = await call(port, '/api/health', { headers: { protocol: '1' } })
    assert.deepEqual([r2.status, r2.json], [200, full])
  }
  // No offer: latestApk null.
  rig.app.info = null
  try {
    for (const port of [rig.api, rig.local]) {
      const r = await call(port, '/api/health', { noProtocol: true })
      assert.deepEqual(r.json, { success: true, wireVersion: 2, handle: 'test-box', latestApk: null })
    }
  } finally {
    rig.app.info = { versionCode: 4200, versionName: '0.42.0' }
  }
})

test('change 2: the Protocol header on /api/ routes: 426 app_too_old, 426 server_too_old, 2 goes on to the gate', async () => {
  rig.routeCalls.length = 0
  const cases: [Record<string, string>, boolean, unknown][] = [
    [{}, true, APP_TOO_OLD],
    [{ protocol: '1' }, false, APP_TOO_OLD],
    [{ protocol: 'abc' }, false, APP_TOO_OLD],
    [{ protocol: '2.0' }, false, APP_TOO_OLD],
    [{ protocol: '' }, false, APP_TOO_OLD],
    [{ protocol: '3' }, false, SERVER_TOO_OLD],
    [{ protocol: '99999999999999999999999' }, false, SERVER_TOO_OLD],
  ]
  for (const [headers, noProtocol, body] of cases) {
    // Unpaired, paired, an open route, and the local listener's admin call: the number first.
    for (const [port, path, h] of [
      [rig.api, '/api/echo', {}],
      [rig.api, '/api/echo', bearer('tokA')],
      [rig.api, '/api/link-phone', {}],
      [rig.local, '/api/echo', bearer(ADMIN)],
      [rig.local, '/api/echo', {}],
      [rig.lan, '/api/echo', { ...cert('devA', 'fpA'), ...bearer('tokA') }],
    ] as const) {
      const r = await call(port, path, { method: 'POST', headers: { ...h, ...headers }, noProtocol })
      assert.equal(r.status, 426, `${path} ${JSON.stringify(headers)}`)
      assert.equal(r.headers['content-type'], 'application/json; charset=utf-8')
      assert.deepEqual(r.json, body)
    }
  }
  assert.equal(rig.routeCalls.length, 0)
  // After the local-network certificate check: no certificate is still that refusal.
  let r = await call(rig.lan, '/api/echo', { noProtocol: true })
  assert.deepEqual([r.status, r.json], [401, errNew('certificate_needed', 'This route needs your device certificate on the local network.')])

  // Protocol: 2 goes on to the paired gate, then the routes.
  r = await call(rig.api, '/api/echo', { headers: { protocol: '2' } })
  assert.deepEqual([r.status, r.json], [401, errNew('not_signed', 'This phone is not paired with this Mac.')])
  r = await call(rig.api, '/api/echo', { headers: { protocol: '2', ...bearer('tokA') } })
  assert.deepEqual([r.status, r.json.list], [200, 'paired'])
  r = await call(rig.local, '/api/echo', { headers: { protocol: '2', ...bearer(ADMIN) } })
  assert.deepEqual([r.status, r.json.admin], [200, true])

  // Kept paths are not checked.
  r = await call(rig.api, '/open', { noProtocol: true })
  assert.equal(r.status, 200)
  r = await call(rig.local, '/local/only', { headers: bearer(ADMIN), noProtocol: true })
  assert.equal(r.status, 200)
})

test('change 2: both sockets: a missing, low or high Protocol gets the plain 426, Protocol 2 opens with the new messages', async () => {
  const clientsBefore = rig.clients.length
  const relaysBefore = rig.relays.length
  for (const [headers, body] of [[{}, APP_TOO_OLD], [{ protocol: '1' }, APP_TOO_OLD], [{ protocol: 'x' }, APP_TOO_OLD], [{ protocol: '3' }, SERVER_TOO_OLD]] as const) {
    assert.deepEqual(plain426(await rawUpgrade(rig.api, '/api/live?secret=tokA', headers)), body)
    assert.deepEqual(plain426(await rawUpgrade(rig.api, '/api/live', { ...bearer(ADMIN), ...headers })), body)
    rig.tickets.set('p1', { term: 't1', device: 'devA' })
    assert.deepEqual(plain426(await rawUpgrade(rig.api, '/api/ttys/t1/live?pass=p1', headers)), body)
    // The ticket was not spent.
    assert.ok(rig.tickets.has('p1'))
    // Over the local network, after the certificate check.
    assert.deepEqual(plain426(await rawUpgrade(rig.lan, '/api/live?secret=tokA', { ...cert('devA', 'fpA'), ...headers })), body)
    const noCert = await rawUpgrade(rig.lan, '/api/live?secret=tokA', headers)
    assert.equal(noCert.text, 'HTTP/1.1 401 Unauthorized\r\n\r\n')
  }
  assert.equal(rig.clients.length, clientsBefore)
  assert.equal(rig.relays.length, relaysBefore)

  // Protocol: 2 opens both.
  const saved = wsTiming.pingMs
  wsTiming.pingMs = 40
  try {
    const feed = await ws(rig.api, '/api/live?secret=tokA', { protocol: '2' })
    assert.equal(feed.refused, undefined)
    await waitFor(() => feed.messages.length >= 2)
    assert.equal(feed.messages[0], '{"topic":"overview.full","overview":{"for":"devA"}}')
    assert.equal(feed.messages[1], '{"topic":"beat.sent"}')
  } finally {
    wsTiming.pingMs = saved
  }
  const term = await ws(rig.api, '/api/ttys/t1/live?pass=p1&width=100&height=50', { protocol: '2' })
  assert.equal(term.refused, undefined)
  await waitFor(() => rig.relays.length === relaysBefore + 1)
  assert.deepEqual([rig.relays.at(-1)!.term, rig.relays.at(-1)!.cols, rig.relays.at(-1)!.rows], ['t1', 100, 50])
})

test('change 2: /v1/ and /v2/ requests reach legacy and nothing else', async () => {
  rig.routeCalls.length = 0
  rig.legacyCalls.length = 0
  rig.previews.length = 0
  const cases: [number, string, string, Record<string, string>, { deviceId: string | null; admin: boolean; lan: boolean }][] = [
    [rig.api, 'GET', '/v1/health', {}, { deviceId: null, admin: false, lan: false }],
    [rig.api, 'POST', '/v1/pair', {}, { deviceId: null, admin: false, lan: false }],
    [rig.api, 'GET', '/v1/echo', { cookie: 'hn_preview=good' }, { deviceId: null, admin: false, lan: false }],
    [rig.api, 'POST', '/v1/sessions/old/prompt', bearer('tokA'), { deviceId: 'devA', admin: false, lan: false }],
    [rig.api, 'DELETE', '/v2/deferred/1', bearer('tokB'), { deviceId: 'devB', admin: false, lan: false }],
    [rig.api, 'PUT', '/v2/activity', bearer(ADMIN), { deviceId: null, admin: true, lan: false }],
    [rig.api, 'OPTIONS', '/v1/echo', {}, { deviceId: null, admin: false, lan: false }],
    [rig.api, 'GET', '/v1/echo', { ...bearer(ADMIN), 'x-forwarded-for': '1.2.3.4' }, { deviceId: null, admin: false, lan: false }],
    [rig.api, 'GET', '/v1/echo', { protocol: '1' }, { deviceId: null, admin: false, lan: false }],
    [rig.lan, 'GET', '/v1/sessions', { ...cert('devA', 'fpA'), ...bearer('tokA') }, { deviceId: 'devA', admin: false, lan: true }],
    [rig.lan, 'GET', '/v1/sessions', cert('devA', 'fpA'), { deviceId: null, admin: false, lan: true }],
    [rig.local, 'GET', '/v1/health', {}, { deviceId: null, admin: false, lan: false }],
    [rig.local, 'POST', '/v1/sessions', bearer(ADMIN), { deviceId: null, admin: true, lan: false }],
    [rig.local, 'GET', '/v2/deferred', bearer('tokA'), { deviceId: 'devA', admin: false, lan: false }],
  ]
  for (const [port, method, path, headers, facts] of cases) {
    const before = rig.legacyCalls.length
    const r = await call(port, path, { method, headers })
    const label = `${method} ${path} ${JSON.stringify(headers)}`
    assert.equal(r.status, 410, label)
    assert.equal(rig.legacyCalls.length, before + 1, label)
    const c = rig.legacyCalls.at(-1)!
    // As it is made today, the path not redirected.
    assert.deepEqual({ method: c.method, path: c.path, deviceId: c.deviceId, admin: c.admin, lan: c.lan }, { method, path, ...facts }, label)
  }
  assert.equal(rig.routeCalls.length, 0)
  assert.equal(rig.previews.length, 0)
  // /v1/qa stays the checklist's.
  const r = await call(rig.api, '/v1/qa', { headers: bearer('tokA') })
  assert.match(r.json.url, /\/qa\?k=[0-9a-f]{32}$/)
  assert.equal(rig.legacyCalls.length, cases.length)
})

test('change 2: GET /v1/ws reaches legacyFeed only when authenticated, and is closed with 4001 when its device is forgotten', async () => {
  rig.legacyFeeds.length = 0
  const clientsBefore = rig.clients.length
  // Refused as today: the raw 401.
  for (const [port, path, headers] of [
    [rig.api, '/v1/ws', {}],
    [rig.api, '/v1/ws?token=wrong', {}],
    [rig.api, '/v1/ws?secret=tokA', {}],
    [rig.api, `/v1/ws?token=${ADMIN}`, { 'x-forwarded-for': '1.2.3.4' }],
    [rig.lan, '/v1/ws?token=tokA', {}],
    [rig.lan, '/v1/ws?token=tokB', cert('devA', 'fpA')],
  ] as const) {
    const r = await rawUpgrade(port, path, headers)
    assert.equal(r.text, 'HTTP/1.1 401 Unauthorized\r\n\r\n', path)
    assert.ok(r.closed)
  }
  assert.equal(rig.legacyFeeds.length, 0)

  // Authenticated as today: header or ?token=, no Protocol needed; admin too.
  const a = await ws(rig.api, '/v1/ws?token=tokA')
  const b = await ws(rig.api, '/v1/ws', bearer('tokB'))
  const adm = await ws(rig.api, '/v1/ws', bearer(ADMIN))
  const lanA = await ws(rig.lan, '/v1/ws?token=tokA', cert('devA', 'fpA'))
  for (const s of [a, b, adm, lanA]) assert.equal(s.refused, undefined)
  await waitFor(() => rig.legacyFeeds.length === 4)
  assert.deepEqual(rig.legacyFeeds.map((f) => [f.device, f.admin]), [['devA', false], ['devB', false], [null, true], ['devA', false]])
  // No snapshot, no ping from this piece: only what the door sends.
  const saved = wsTiming.pingMs
  wsTiming.pingMs = 20
  try {
    await new Promise((r) => setTimeout(r, 80))
  } finally { wsTiming.pingMs = saved }
  await waitFor(() => a.messages.length >= 1)
  assert.deepEqual(a.messages, ['legacy-hello'])
  assert.equal(rig.clients.length, clientsBefore)

  // Forgetting the device closes it with 4001; a replaced certificate with 4002.
  const done = [closed(a.ws)]
  rig.servers.forgetDevice('devA')
  assert.deepEqual(await done[0], { code: 4001, reason: 'unpaired' })
  await waitFor(() => rig.legacyFeeds[0]!.closed)
  await new Promise((r) => setTimeout(r, 30))
  assert.equal(b.ws.readyState, b.ws.OPEN)
  assert.equal(adm.ws.readyState, adm.ws.OPEN)
  const lanB = await ws(rig.lan, '/v1/ws?token=tokB', cert('devB', 'old'))
  const lanClosed = closed(lanB.ws)
  rig.servers.certReplaced('devB', 'new')
  assert.deepEqual(await lanClosed, { code: 4002, reason: 'certificate replaced' })
  assert.equal(b.ws.readyState, b.ws.OPEN)
})

test('change 2: GET /v1/terms/x/ws gets the plain 426 with legacyRefusal()\'s body', async () => {
  rig.tickets.set('lt', { term: 'x', device: 'devA' })
  const relays = rig.relays.length
  for (const [port, headers] of [[rig.api, {}], [rig.api, { protocol: '2' }], [rig.lan, cert('devA', 'fpA')]] as const) {
    assert.deepEqual(plain426(await rawUpgrade(port, '/v1/terms/x/ws?ticket=lt', headers)), LEGACY_REFUSAL)
  }
  assert.ok(rig.tickets.has('lt'))
  assert.equal(rig.relays.length, relays)
  // Over the local network without a certificate: refused first, as today.
  const r = await rawUpgrade(rig.lan, '/v1/terms/x/ws?ticket=lt')
  assert.equal(r.text, 'HTTP/1.1 401 Unauthorized\r\n\r\n')
})

test('change 2: an error on an /api/ path has the new shape and code; on the checklist or /local/ it keeps today\'s', async () => {
  // The thrower's code and extra fields pass through, under the new envelope.
  let r = await call(rig.api, '/api/throw/refusal')
  assert.deepEqual([r.status, r.json], [409, errNew('conflict', 'Nope.', { hint: 'try again', n: 2 })])
  assert.equal(r.headers['content-type'], 'application/json; charset=utf-8')
  assert.equal(r.headers['cache-control'], 'no-store')
  r = await call(rig.api, '/api/throw/plain')
  assert.deepEqual([r.status, r.json], [422, errNew('plain_code', 'Plain.', { field: 'x' })])
  // This piece's own codes take their new names.
  r = await call(rig.api, '/api/throw/error')
  assert.deepEqual([r.status, r.json], [500, errNew('failure_inside', 'boom')])
  r = await call(rig.api, '/api/throw/string')
  assert.deepEqual([r.status, r.json], [500, errNew('failure_inside', 'Something went wrong.')])
  r = await call(rig.api, '/api/throw/notfound')
  assert.deepEqual([r.status, r.json], [404, errNew('nothing_there', 'Unknown endpoint.')])
  r = await call(rig.api, '/api/throw/body', { method: 'POST', body: 'not json' })
  assert.deepEqual([r.status, r.json], [400, errNew('unparsable_text', 'That request was not valid JSON.')])
  r = await call(rig.api, '/api/nothing', { headers: bearer('tokA') })
  assert.deepEqual([r.status, r.json], [404, errNew('nothing_there', 'Unknown endpoint.')])

  // The same kinds of error on kept paths: today's shape and code.
  r = await call(rig.api, '/throw/notfound')
  assert.deepEqual([r.status, r.json], [404, errOld('not_found', 'Unknown endpoint.')])
  r = await call(rig.api, '/throw/error')
  assert.deepEqual([r.status, r.json], [500, errOld('error', 'boom')])
  r = await call(rig.local, '/local/throw', { headers: bearer(ADMIN) })
  assert.deepEqual([r.status, r.json], [404, errOld('not_found', 'Unknown endpoint.')])
  r = await call(rig.local, '/local/only')
  assert.deepEqual([r.status, r.json], [401, errOld('unauthorized', 'Missing the admin token.')])
  r = await call(rig.api, '/qa/state')
  assert.deepEqual([r.status, r.json], [401, errOld('unauthorized', 'Open the checklist from the Hypernova app.')])
  r = await call(rig.local, '/qa/other', { headers: bearer(ADMIN) })
  assert.deepEqual([r.status, r.json], [404, errOld('not_found', 'Unknown endpoint.')])
  r = await call(rig.local, '/hooks/nope', { method: 'POST' })
  assert.deepEqual([r.status, r.json], [404, errOld('not_found', 'Unknown hook.')])
})
