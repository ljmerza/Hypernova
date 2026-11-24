// The legacy door on its own: what an app of protocol 1 is answered (docs/DECISIONS.md, "The wire's new names,
// the daemon's side"). The routes reaching it through the listeners are in http/server-legacy.test.ts.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openDoor, PLACEHOLDER_ID, type DoorHost } from '../src/legacy-door.ts'

const AT = 1_800_000_000_000

function host(over: Partial<DoorHost> = {}): DoorHost {
  return {
    serverId: () => 'server-id',
    machineName: () => 'box',
    machine: 'server',
    version: '9.9.9',
    platform: 'linux',
    appInfo: () => ({ versionCode: 4300, versionName: '0.43.0' }),
    pingMs: () => 20,
    now: () => AT,
    ...over,
  }
}

/** A request and an answer, as much of them as the door uses. */
function call(method: string, path: string, o: { deviceId?: string | null; admin?: boolean; complete?: boolean } = {}) {
  const out: { status?: number; headers?: Record<string, unknown>; body?: any } = {}
  const res = {
    writeHead(status: number, headers: Record<string, unknown>) {
      out.status = status
      out.headers = headers
    },
    end(text: string) {
      out.body = JSON.parse(text)
    },
  }
  const req = { complete: o.complete ?? true }
  return {
    out,
    call: { req: req as never, res: res as never, url: new URL('http://x' + path), method, deviceId: o.deviceId ?? null, admin: o.admin ?? false },
  }
}

test('GET /v1/health answers as today, with protocol 1, without a token', async () => {
  const c = call('GET', '/v1/health')
  await openDoor(host()).legacy(c.call)
  assert.equal(c.out.status, 200)
  assert.deepEqual(c.out.body, { ok: true, protocol: 1, name: 'box' })
})

test('GET /v1/snapshot: the minimal old snapshot for a paired phone, with the offer and the placeholder', async () => {
  const c = call('GET', '/v1/snapshot', { deviceId: 'dev-1' })
  await openDoor(host()).legacy(c.call)
  assert.equal(c.out.status, 200)
  const s = c.out.body
  assert.deepEqual(s.mac, { id: 'server-id', name: 'box', daemonVersion: '9.9.9', platform: 'linux', app: { versionCode: 4300, versionName: '0.43.0' } })
  assert.deepEqual([s.approvals, s.projects, s.providers], [[], [], []])
  assert.equal(s.sessions.length, 1)
  const p = s.sessions[0]
  // The old reader needs only a text id; the rest is what the old lists show.
  assert.equal(typeof p.id, 'string')
  assert.equal(p.id, PLACEHOLDER_ID)
  assert.equal(p.title, 'Update the app: this server speaks a newer protocol')
  assert.equal(p.state, 'ended')
  assert.equal(p.origin, 'hypernova')
  assert.equal(p.lastActivityAt, AT)
  assert.equal(p.createdAt, AT)
  assert.match(p.lastText, /Update this app to keep using it/)
})

test('GET /v1/snapshot: no offer is a null app, and an admin call is answered too', async () => {
  const c = call('GET', '/v1/snapshot', { admin: true })
  await openDoor(host({ appInfo: () => null })).legacy(c.call)
  assert.equal(c.out.status, 200)
  assert.equal(c.out.body.mac.app, null)
})

test('GET /v1/snapshot unpaired: today\'s 401 unauthorized', async () => {
  const c = call('GET', '/v1/snapshot')
  await openDoor(host()).legacy(c.call)
  assert.equal(c.out.status, 401)
  assert.deepEqual(c.out.body, { error: { code: 'unauthorized', message: 'This phone is not paired with this server.' } })
})

test('POST /v1/pair: a 503 whose message the old pairing screens show', async () => {
  const c = call('POST', '/v1/pair', { complete: false })
  await openDoor(host()).legacy(c.call)
  assert.equal(c.out.status, 503)
  assert.deepEqual(c.out.body, { error: { code: 'app_too_old', message: 'This server speaks a newer protocol. Update the app, then pair again.' } })
  assert.equal(c.out.headers!.connection, 'close')
})

test('every other old route, any method, paired or not: 426 app_too_old', async () => {
  for (const [m, p] of [['GET', '/v1/sessions/abc/events'], ['POST', '/v1/sessions/abc/prompt'], ['DELETE', '/v2/deferred/x'],
    ['GET', '/v2/activity'], ['PUT', '/v1/agents/settings'], ['POST', '/v1/health'], ['GET', '/v1/usage']] as const) {
    for (const deviceId of [null, 'dev-1']) {
      const c = call(m, p, { deviceId })
      await openDoor(host()).legacy(c.call)
      assert.equal(c.out.status, 426, `${m} ${p}`)
      assert.deepEqual(c.out.body, { error: { code: 'app_too_old', message: 'This server speaks a newer protocol. Update the app to use it.' } })
    }
  }
  assert.deepEqual(openDoor(host()).legacyRefusal(), { error: { code: 'app_too_old', message: 'This server speaks a newer protocol. Update the app to use it.' } })
})

test('the old live feed: the snapshot at once, then pings, and the offer when it changes', async () => {
  let offer: { versionCode: number; versionName: string } | null = { versionCode: 4300, versionName: '0.43.0' }
  const sent: any[] = []
  const ws = { OPEN: 1, readyState: 1, send: (t: string) => sent.push(JSON.parse(t)) }
  const stop = openDoor(host({ appInfo: () => offer })).legacyFeed(ws, 'dev-1', false)
  // A loaded machine runs timers late: wait for each step rather than a fixed time, and always stop the feed.
  const until = async (ok: () => boolean) => {
    for (const end = Date.now() + 5000; !ok() && Date.now() < end; ) await new Promise((r) => setTimeout(r, 10))
  }
  try {
    assert.equal(sent.length, 1)
    assert.equal(sent[0].t, 'snapshot')
    assert.equal(sent[0].snapshot.sessions[0].id, PLACEHOLDER_ID)
    await until(() => sent.filter((m) => m.t === 'ping').length >= 2)
    assert.ok(sent.filter((m) => m.t === 'ping').length >= 2)
    assert.equal(sent.filter((m) => m.t === 'app').length, 0)
    offer = { versionCode: 4400, versionName: '0.44.0' }
    await until(() => sent.some((m) => m.t === 'app'))
    assert.deepEqual(sent.filter((m) => m.t === 'app'), [{ t: 'app', app: { versionCode: 4400, versionName: '0.44.0' } }])
  } finally {
    stop()
  }
  const n = sent.length
  await new Promise((r) => setTimeout(r, 50))
  assert.equal(sent.length, n)
})

test('the old live feed sends nothing once its socket is no longer open', async () => {
  const sent: string[] = []
  const ws = { OPEN: 1, readyState: 3, send: (t: string) => sent.push(t) }
  const stop = openDoor(host()).legacyFeed(ws, null, true)
  try {
    await new Promise((r) => setTimeout(r, 50))
  } finally {
    stop()
  }
  assert.deepEqual(sent, [])
})
