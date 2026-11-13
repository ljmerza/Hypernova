import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { makeRig, call, bearer, cert, ADMIN } from './server-standin.ts'
import type { Rig } from './server-standin.ts'

let rig: Rig
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })

const unauth = { error: { code: 'unauthorized', message: 'This phone is not paired with this Mac.' } }

test('rule who: a device token names its device, an unknown token is nobody, admin only direct on loopback', async () => {
  let r = await call(rig.api, '/v1/echo', { headers: bearer('tokA') })
  assert.equal(r.status, 200)
  assert.equal(r.json.deviceId, 'devA')
  assert.equal(r.json.admin, false)
  assert.equal(r.json.lan, false)

  r = await call(rig.api, '/v1/echo', { headers: bearer('nope') })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)

  r = await call(rig.api, '/v1/echo', { headers: bearer(ADMIN) })
  assert.equal(r.status, 200)
  assert.equal(r.json.admin, true)
  assert.equal(r.json.deviceId, null)

  // Through a proxy the admin token is nobody.
  r = await call(rig.api, '/v1/echo', { headers: { ...bearer(ADMIN), 'x-forwarded-for': '10.0.0.9' } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)

  // On the local-network listener the admin token is nobody, even with a certificate.
  r = await call(rig.lan, '/v1/echo', { headers: { ...bearer(ADMIN), ...cert('devA', 'fpA') } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)

  // Only exactly "Bearer " counts.
  for (const h of [`bearer ${ADMIN}`, `Bearer  ${ADMIN}`, `Basic ${ADMIN}`, ADMIN, 'Bearer ', 'Bearer\ttokA', `Bearer  ${ADMIN}x`]) {
    r = await call(rig.api, '/v1/echo', { headers: { authorization: h } })
    assert.equal(r.status, 401, h)
  }
})

test('rule paired gate: order of steps, paired routes never reached unidentified', async () => {
  rig.routeCalls.length = 0
  // Unidentified: paired route never called.
  let r = await call(rig.api, '/v1/echo')
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)
  assert.equal(r.headers['content-type'], 'application/json; charset=utf-8')
  r = await call(rig.api, '/v1/sessions/live', { method: 'POST' })
  assert.equal(r.status, 401)
  assert.equal(rig.routeCalls.filter((c) => c.list === 'paired').length, 0)

  // Health first, any method.
  for (const m of ['GET', 'POST', 'PUT']) {
    r = await call(rig.api, '/v1/health', { method: m })
    assert.equal(r.status, 200)
    assert.deepEqual(r.json, { ok: true, protocol: 7, name: 'test-box' })
  }
  // Open routes before the gate.
  r = await call(rig.api, '/open')
  assert.equal(r.status, 200)
  assert.equal(r.json.list, 'open')
  assert.equal(r.json.deviceId, null)
  // The checklist before the gate (it has its own key check).
  r = await call(rig.api, '/qa/state')
  assert.equal(r.status, 401)
  assert.equal(r.json.error.message, 'Open the checklist from the Hypernova app.')
  // Previews by link before the gate.
  r = await call(rig.api, '/p/good/index.html?x=1')
  assert.equal(r.status, 200)
  assert.equal(r.text, 'preview:good:index.html?x=1:true')
  r = await call(rig.api, '/p/good')
  assert.equal(r.text, 'preview:good::true')
  r = await call(rig.api, '/p/stale/a.js')
  assert.equal(r.status, 404)
  assert.deepEqual(r.json, { error: { code: 'preview_expired', message: 'This preview link has expired. Open it again from the app.' } })

  // Paired: reaches the route with deviceId.
  r = await call(rig.api, '/v1/echo/x', { headers: bearer('tokB') })
  assert.equal(r.status, 200)
  assert.equal(r.json.list, 'paired')
  assert.equal(r.json.deviceId, 'devB')

  // /v1/qa after the paired routes; unidentified it is behind the gate.
  r = await call(rig.api, '/v1/qa')
  assert.equal(r.status, 401)
  r = await call(rig.api, '/v1/qa', { headers: bearer('tokA') })
  assert.equal(r.status, 200)
  assert.match(r.json.url, /\/qa\?k=[0-9a-f]{32}$/)
  // 404 last.
  r = await call(rig.api, '/v1/nothing-here', { headers: bearer('tokA') })
  assert.equal(r.status, 404)
  assert.deepEqual(r.json, { error: { code: 'not_found', message: 'Unknown endpoint.' } })
})

test('rule paired gate: a route that is not its own falls through in order', async () => {
  const order: string[] = []
  const r2 = await makeRig({
    pairedRoutes: [
      async () => { order.push('one'); return false },
      async (c) => { order.push('two'); c.res.end('two'); return true },
      async () => { order.push('three'); return true },
    ],
  })
  try {
    const r = await call(r2.api, '/v1/anything', { headers: bearer('tokA') })
    assert.equal(r.text, 'two')
    assert.deepEqual(order, ['one', 'two'])
  } finally { await r2.close() }
})

test('rule preview cookie: unidentified non-/v1/ paths try the cookie, /v1/ never', async () => {
  rig.previews.length = 0
  let r = await call(rig.api, '/assets/app.js?v=2', { headers: { cookie: 'a=b; hn_preview=good; c=d' } })
  assert.equal(r.status, 200)
  assert.equal(r.text, 'preview:good:assets/app.js?v=2:false')
  assert.deepEqual(rig.previews.at(-1), { token: 'good', rest: 'assets/app.js?v=2', setCookie: false })

  rig.previews.length = 0
  r = await call(rig.api, '/v1/echo', { headers: { cookie: 'hn_preview=good' } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)
  assert.equal(rig.previews.length, 0)

  // A cookie whose preview doesn't answer: 401.
  r = await call(rig.api, '/index.html', { headers: { cookie: 'hn_preview=stale' } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)
  assert.deepEqual(rig.previews.at(-1), { token: 'stale', rest: 'index.html', setCookie: false })

  // A malformed token is not tried.
  rig.previews.length = 0
  r = await call(rig.api, '/index.html', { headers: { cookie: 'hn_preview=../x' } })
  assert.equal(r.status, 401)
  assert.equal(rig.previews.length, 0)
})

test('rule local network: OPTIONS, the six open routes, wrong device, certificate alone, own device', async () => {
  rig.routeCalls.length = 0
  // OPTIONS: 404 and no route called, with or without a certificate.
  for (const h of [{}, cert('devA', 'fpA'), { ...cert('devA', 'fpA'), ...bearer('tokA') }]) {
    const r = await call(rig.lan, '/v1/pair', { method: 'OPTIONS', headers: h })
    assert.equal(r.status, 404)
    assert.deepEqual(r.json, { error: { code: 'not_found', message: 'Unknown endpoint.' } })
  }
  assert.equal(rig.routeCalls.length, 0)

  // Without a certificate exactly the six get further.
  const open: [string, string][] = [
    ['GET', '/v1/health'], ['POST', '/v1/pair'], ['POST', '/v1/device/cert'],
    ['GET', '/download/android'], ['GET', '/download/android/Hypernova.apk'], ['GET', '/pair'],
  ]
  for (const [m, p] of open) {
    const r = await call(rig.lan, p, { method: m })
    assert.equal(r.status, 200, `${m} ${p}`)
  }
  const certRequired = { error: { code: 'device_cert_required', message: 'This route needs your device certificate on the local network.' } }
  const nearMisses: [string, string][] = [
    ['GET', '/v1/device/cert'], ['POST', '/v1/health'], ['GET', '/v1/pair'], ['POST', '/pair'],
    ['GET', '/download/android/'], ['GET', '/download/android/other.apk'], ['GET', '/v1/health/'],
    ['GET', '/qa'], ['GET', '/p/good'], ['GET', '/v1/echo'], ['GET', '/open'], ['PUT', '/v1/pair'],
  ]
  for (const [m, p] of nearMisses) {
    const r = await call(rig.lan, p, { method: m, headers: bearer('tokA') })
    assert.equal(r.status, 401, `${m} ${p}`)
    assert.deepEqual(r.json, certRequired, `${m} ${p}`)
  }
  assert.equal(rig.routeCalls.filter((c) => c.call.path === '/open' || c.call.path.startsWith('/v1/echo')).length, 0)

  // A certificate with another device's token.
  let r = await call(rig.lan, '/v1/echo', { headers: { ...cert('devA', 'fpA'), ...bearer('tokB') } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, { error: { code: 'wrong_device', message: 'That token belongs to another device.' } })
  // Even on an open route.
  r = await call(rig.lan, '/v1/health', { headers: { ...cert('devA', 'fpA'), ...bearer('tokB') } })
  assert.equal(r.status, 401)
  assert.equal(r.json.error.code, 'wrong_device')

  // A certificate alone: nobody.
  r = await call(rig.lan, '/v1/echo', { headers: cert('devA', 'fpA') })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)

  // A certificate with its own device's token.
  r = await call(rig.lan, '/v1/echo', { headers: { ...cert('devA', 'fpA'), ...bearer('tokA') } })
  assert.equal(r.status, 200)
  assert.deepEqual([r.json.deviceId, r.json.lan, r.json.admin], ['devA', true, false])
  // The admin token over the local network is not admin.
  r = await call(rig.lan, '/v1/echo', { headers: { ...cert('devA', 'fpA'), ...bearer(ADMIN) } })
  assert.equal(r.status, 401)
  assert.deepEqual(r.json, unauth)
})

test('rule no CORS: no answer carries access-control-*, OPTIONS preflight is not a 2xx', async () => {
  const pre = { origin: 'http://evil.example', 'access-control-request-method': 'POST', 'access-control-request-headers': 'authorization' }
  const replies = [
    await call(rig.api, '/v1/echo', { method: 'OPTIONS', headers: pre }),
    await call(rig.api, '/v1/unclaimed', { method: 'OPTIONS', headers: { ...pre, ...bearer('tokA') } }),
    await call(rig.api, '/v1/nothing', { method: 'OPTIONS', headers: { ...pre, ...bearer('tokA') } }),
    await call(rig.api, '/v1/health', { headers: pre }),
    await call(rig.api, '/v1/echo', { headers: { ...pre, ...bearer('tokA') } }),
    await call(rig.lan, '/v1/pair', { method: 'OPTIONS', headers: pre }),
    await call(rig.local, '/v1/health', { method: 'OPTIONS', headers: pre }),
    await call(rig.local, '/v1/echo', { method: 'OPTIONS', headers: pre }),
    await call(rig.api, '/qa', { headers: pre }),
    await call(rig.api, '/throw/error', { headers: pre }),
  ]
  for (const r of replies) {
    for (const name of Object.keys(r.headers)) assert.ok(!name.startsWith('access-control-'), name)
  }
  assert.equal(replies[0]!.status, 401)
  assert.equal(replies[1]!.status, 404)
  assert.equal(replies[2]!.status, 404)
})

test('rule local API: hooks, health, the exact admin check, local routes then phone routes as admin', async () => {
  // Hooks: POST and the host's path check, no token.
  let r = await call(rig.local, '/hooks/s3cret/event', { method: 'POST', body: '{"kind":"stop"}', headers: { 'content-type': 'application/json' } })
  assert.equal(r.status, 200)
  assert.deepEqual(r.json, { handled: { kind: 'stop' } })
  assert.deepEqual(rig.hooks.at(-1), { kind: 'stop' })
  const hookCount = rig.hooks.length
  const unknownHook = { error: { code: 'not_found', message: 'Unknown hook.' } }
  for (const [m, p] of [['GET', '/hooks/s3cret/event'], ['POST', '/hooks/wrong/event'], ['PUT', '/hooks/s3cret/event'], ['POST', '/hooks/']]) {
    r = await call(rig.local, p!, { method: m, body: m === 'GET' ? undefined : '{}', headers: bearer(ADMIN) })
    assert.equal(r.status, 404, `${m} ${p}`)
    assert.deepEqual(r.json, unknownHook)
  }
  assert.equal(rig.hooks.length, hookCount)

  // Health without a token.
  r = await call(rig.local, '/v1/health')
  assert.deepEqual(r.json, { ok: true, protocol: 7, name: 'test-box' })

  // Anything else needs exactly Bearer <admin>.
  const missing = { error: { code: 'unauthorized', message: 'Missing the admin token.' } }
  for (const h of [{}, bearer('tokA'), bearer('wrong'), { authorization: `bearer ${ADMIN}` }, { authorization: `Bearer ${ADMIN}x` }, { authorization: `Bearer  ${ADMIN}` }, { authorization: ADMIN }]) {
    for (const p of ['/v1/local-only', '/v1/echo', '/open', '/v1/nothing']) {
      r = await call(rig.local, p, { headers: h })
      assert.equal(r.status, 401, `${JSON.stringify(h)} ${p}`)
      assert.deepEqual(r.json, missing)
    }
  }
  // With it: local routes first, admin true.
  r = await call(rig.local, '/v1/local-only', { headers: bearer(ADMIN) })
  assert.equal(r.status, 200)
  assert.deepEqual([r.json.list, r.json.admin, r.json.lan], ['local', true, false])
  // Then the phone API's routes with admin true (open, paired, /v1/qa, 404).
  r = await call(rig.local, '/v1/echo', { headers: bearer(ADMIN) })
  assert.deepEqual([r.json.list, r.json.admin], ['paired', true])
  r = await call(rig.local, '/open', { headers: bearer(ADMIN) })
  assert.equal(r.json.list, 'open')
  r = await call(rig.local, '/v1/nothing', { headers: bearer(ADMIN) })
  assert.equal(r.status, 404)
  // A proxy header doesn't matter on this port.
  r = await call(rig.local, '/v1/echo', { headers: { ...bearer(ADMIN), 'x-forwarded-for': '1.2.3.4' } })
  assert.equal(r.status, 200)
  // The local route list does not exist on the phone API.
  r = await call(rig.api, '/v1/local-only', { headers: bearer(ADMIN) })
  assert.equal(r.status, 404)
})

test('rule replaced session: old session paths are answered as the new one', async () => {
  const h = bearer('tokA')
  let r = await call(rig.api, '/v1/sessions/old/prompt', { method: 'POST', headers: h })
  assert.equal(r.json.path, '/v1/sessions/new/prompt')
  r = await call(rig.api, '/v1/sessions/old', { headers: h })
  assert.equal(r.json.path, '/v1/sessions/new')
  r = await call(rig.api, '/v1/sessions/old/a/b?x=1', { headers: h })
  assert.equal(r.json.path, '/v1/sessions/new/a/b')
  // Not for DELETE.
  r = await call(rig.api, '/v1/sessions/old', { method: 'DELETE', headers: h })
  assert.equal(r.json.path, '/v1/sessions/old')
  // Not when the session still exists.
  r = await call(rig.api, '/v1/sessions/old-but-live/prompt', { method: 'POST', headers: h })
  assert.equal(r.json.path, '/v1/sessions/old-but-live/prompt')
  // Not when it wasn't replaced.
  r = await call(rig.api, '/v1/sessions/gone/prompt', { method: 'POST', headers: h })
  assert.equal(r.json.path, '/v1/sessions/gone/prompt')
  // The local API applies it too.
  r = await call(rig.local, '/v1/sessions/old/x', { headers: bearer(ADMIN) })
  assert.equal(r.json.path, '/v1/sessions/new/x')
})
