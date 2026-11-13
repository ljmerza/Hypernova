import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { makeRig, call, bearer, cert, ADMIN } from './server-standin.ts'
import type { Rig } from './server-standin.ts'
import { qaKeyFor } from '../../src/http/server-util.ts'

let rig: Rig
before(async () => { rig = await makeRig() })
after(async () => { await rig.close() })

const forbidden = { error: { code: 'forbidden', message: 'Open the checklist from Hypernova.' } }
const noKey = { error: { code: 'unauthorized', message: 'Open the checklist from the Hypernova app.' } }

async function keyFromRedirect(): Promise<string> {
  const r = await call(rig.local, '/qa')
  assert.equal(r.status, 302)
  const m = /^\/qa\?k=([0-9a-f]{32})$/.exec(String(r.headers.location))
  assert.ok(m)
  return m[1]!
}

test('rule checklist: foreign host and foreign origin are 403, origin null passes', async () => {
  const key = await keyFromRedirect()
  for (const port of [rig.api, rig.local]) {
    for (const host of ['evil.example', 'evil.example:80', '127.0.0.1.evil.example', '[::1]', '[::1]:8080', 'localhost.', '10.0.0.2']) {
      let r = await call(port, `/qa?k=${key}`, { headers: { host } })
      assert.equal(r.status, 403, host)
      assert.deepEqual(r.json, forbidden)
      r = await call(port, `/qa/state?k=${key}`, { headers: { host, 'x-forwarded-for': '1.1.1.1' } })
      assert.equal(r.status, 403, host)
      assert.deepEqual(r.json, forbidden)
    }
    // A foreign origin, and one that differs from the host header by port.
    for (const origin of ['http://evil.example', `http://127.0.0.1:1`, 'not a url', 'http://localhost']) {
      const r = await call(port, `/qa/state?k=${key}`, { headers: { host: `127.0.0.1:${port}`, origin } })
      assert.equal(r.status, 403, origin)
    }
    // A matching origin and the literal null pass.
    let r = await call(port, `/qa/state?k=${key}`, { headers: { host: `127.0.0.1:${port}`, origin: `http://127.0.0.1:${port}` } })
    assert.equal(r.status, 200)
    r = await call(port, `/qa/state?k=${key}`, { headers: { host: `localhost:${port}`, origin: 'null' } })
    assert.equal(r.status, 200)
    r = await call(port, `/qa/state?k=${key}`, { headers: { host: 'localhost' } })
    assert.equal(r.status, 200)
  }
  // Over the local network any host is fine (still keyed).
  const r = await call(rig.lan, `/qa/state?k=${key}`, { headers: { host: 'my-mac.local:9999', ...cert('devA', 'fpA') } })
  assert.equal(r.status, 200)
})

test('rule checklist: no key and no admin is 401 and nothing is saved', async () => {
  rig.qaSaves.length = 0
  rig.qaShots.length = 0
  for (const port of [rig.api, rig.local]) {
    for (const extra of [{}, { origin: 'null' }] as Record<string, string>[]) {
      const json = { 'content-type': 'application/json', ...extra }
      let r = await call(port, '/qa/state', { headers: extra })
      assert.equal(r.status, 401)
      assert.deepEqual(r.json, noKey)
      r = await call(port, '/qa/save', { method: 'POST', headers: json, body: '{"a":1}' })
      assert.deepEqual([r.status, r.json], [401, noKey])
      r = await call(port, '/qa/shot?target=x', { method: 'POST', headers: { 'content-type': 'image/png', ...extra }, body: 'PNG' })
      assert.deepEqual([r.status, r.json], [401, noKey])
      r = await call(port, '/qa/save?k=0123456789abcdef0123456789abcdef', { method: 'POST', headers: json, body: '{}' })
      assert.deepEqual([r.status, r.json], [401, noKey])
      // A device token is not the admin token.
      r = await call(port, '/qa/save', { method: 'POST', headers: { ...json, ...bearer('tokA') }, body: '{}' })
      assert.deepEqual([r.status, r.json], [401, noKey])
    }
  }
  // Admin through a proxy header is not admin for the checklist.
  for (const port of [rig.api, rig.local]) {
    const r = await call(port, '/qa/save', { method: 'POST', headers: { 'content-type': 'application/json', ...bearer(ADMIN), 'x-forwarded-for': '1.2.3.4' }, body: '{}' })
    assert.deepEqual([r.status, r.json], [401, noKey])
  }
  // The local-network listener, certified, without a key.
  const r = await call(rig.lan, '/qa/state', { headers: { ...cert('devA', 'fpA'), ...bearer('tokA') } })
  assert.deepEqual([r.status, r.json], [401, noKey])
  assert.equal(rig.qaSaves.length, 0)
  assert.equal(rig.qaShots.length, 0)
})

test('rule checklist: the 302 only on the local port, only a bare GET, only by hand', async () => {
  for (const site of [undefined, 'none', 'same-origin']) {
    const headers: Record<string, string> = site ? { 'sec-fetch-site': site } : {}
    const r = await call(rig.local, '/qa', { headers })
    assert.equal(r.status, 302, String(site))
    assert.equal(r.headers.location, `/qa?k=${qaKeyFor(ADMIN)}`)
    assert.equal(r.headers['cache-control'], 'no-store')
    assert.equal(r.headers['referrer-policy'], 'no-referrer')
    assert.equal(r.text, '')
    const r2 = await call(rig.local, '/qa/', { headers })
    assert.equal(r2.status, 302)
  }
  // cross-site / same-site: 401.
  for (const site of ['cross-site', 'same-site']) {
    const r = await call(rig.local, '/qa', { headers: { 'sec-fetch-site': site } })
    assert.deepEqual([r.status, r.json], [401, noKey])
  }
  // Not for other methods or other subpaths.
  let r = await call(rig.local, '/qa', { method: 'POST' })
  assert.equal(r.status, 401)
  r = await call(rig.local, '/qa', { method: 'HEAD' })
  assert.equal(r.status, 401)
  r = await call(rig.local, '/qa/state')
  assert.equal(r.status, 401)
  // The phone port never redirects.
  r = await call(rig.api, '/qa')
  assert.deepEqual([r.status, r.json], [401, noKey])
  r = await call(rig.api, '/qa', { headers: { 'sec-fetch-site': 'none' } })
  assert.equal(r.status, 401)
})

test('rule checklist: the key works on both ports and through a proxy; admin works on the local port', async () => {
  const key = await keyFromRedirect()
  for (const port of [rig.api, rig.local]) {
    let r = await call(port, `/qa?k=${key}`)
    assert.equal(r.status, 200)
    assert.equal(r.text, '<html>checklist</html>')
    assert.equal(r.headers['content-type'], 'text/html; charset=utf-8')
    assert.equal(r.headers['cache-control'], 'no-store')
    r = await call(port, `/qa/state?k=${key}`, { headers: { 'x-forwarded-for': '9.9.9.9' } })
    assert.deepEqual([r.status, r.json], [200, { items: 3 }])
  }
  // A wrong key.
  let r = await call(rig.api, `/qa/state?k=${key.slice(0, 31)}0`)
  assert.equal(r.status, 401)
  // Admin instead of the key on the local port.
  r = await call(rig.local, '/qa/state', { headers: bearer(ADMIN) })
  assert.deepEqual([r.status, r.json], [200, { items: 3 }])
  // Saving and screenshots with the key.
  rig.qaSaves.length = 0
  r = await call(rig.local, `/qa/save?k=${key}`, { method: 'POST', headers: { 'content-type': 'application/json; charset=utf-8' }, body: '{"done":[1]}' })
  assert.deepEqual([r.status, r.json], [200, { saved: true }])
  assert.deepEqual(rig.qaSaves, [{ done: [1] }])
  r = await call(rig.api, `/qa/shot?k=${key}&target=login`, { method: 'POST', headers: { 'content-type': 'image/jpeg' }, body: 'JPEGDATA' })
  assert.deepEqual([r.status, r.json], [200, { name: 'login-1.png' }])
  assert.equal(rig.qaShots.at(-1)!.bytes.toString(), 'JPEGDATA')
  assert.equal(rig.qaShots.at(-1)!.contentType, 'image/jpeg')
  r = await call(rig.api, `/qa/shot?k=${key}`, { method: 'POST', body: 'X' })
  assert.equal(r.json.name, 'misc-1.png')
  assert.equal(rig.qaShots.at(-1)!.contentType, 'image/png')
  // save with GET, unknown sub: 404.
  r = await call(rig.api, `/qa/save?k=${key}`, { headers: { 'content-type': 'application/json' } })
  assert.equal(r.status, 404)
  r = await call(rig.api, `/qa/other?k=${key}`)
  assert.deepEqual([r.status, r.json], [404, { error: { code: 'not_found', message: 'Unknown endpoint.' } }])
  // /qaX is not the checklist.
  r = await call(rig.api, `/qaX?k=${key}`)
  assert.equal(r.status, 401)
  assert.equal(r.json.error.message, 'This phone is not paired with this Mac.')
})

test('rule checklist: 415 for save without JSON', async () => {
  const key = qaKeyFor(ADMIN)
  rig.qaSaves.length = 0
  for (const ct of [undefined, 'text/plain', 'application/x-www-form-urlencoded']) {
    const headers: Record<string, string> = ct ? { 'content-type': ct } : {}
    const r = await call(rig.local, `/qa/save?k=${key}`, { method: 'POST', headers, body: '{"a":1}' })
    assert.deepEqual([r.status, r.json], [415, { error: { code: 'json_only', message: 'Send JSON.' } }])
  }
  assert.equal(rig.qaSaves.length, 0)
})

test('rule checklist: screenshots by name, never by path', async () => {
  const key = qaKeyFor(ADMIN)
  let r = await call(rig.api, `/qa/shot/known.png?k=${key}`)
  assert.equal(r.status, 200)
  assert.equal(r.text, 'PNGDATA')
  r = await call(rig.api, `/qa/shot/unknown.png?k=${key}`)
  assert.deepEqual([r.status, r.json], [404, { error: { code: 'not_found', message: 'No such screenshot.' } }])
  for (const p of ['/qa/shot/a%2Fb', '/qa/shot/..%2Fx', '/qa/shot/a/b', '/qa/shot/...', '/qa/shot/a..b', '/qa/shot/.hidden', '/qa/shot/..x', '/qa/shot/a%00b', '/qa/shot/']) {
    r = await call(rig.api, `${p}?k=${key}`)
    assert.equal(r.status, 404, p)
    assert.notEqual(r.text, 'PNGDATA')
  }
  // Dot segments are resolved by the URL parser before matching: these become /qa/ (the page), never a file.
  for (const p of ['/qa/shot/..', '/qa/shot/%2e%2e', '/qa/shot/../shot/known.png/..']) {
    r = await call(rig.api, `${p}?k=${key}`)
    assert.notEqual(r.text, 'PNGDATA', p)
  }
})

test('rule checklist: /v1/qa gives the local address for admin and publicBase otherwise', async () => {
  const key = qaKeyFor(ADMIN)
  let r = await call(rig.api, '/v1/qa', { headers: bearer(ADMIN) })
  assert.deepEqual(r.json, { url: `http://127.0.0.1:${rig.local}/qa?k=${key}` })
  r = await call(rig.local, '/v1/qa', { headers: bearer(ADMIN) })
  assert.deepEqual(r.json, { url: `http://127.0.0.1:${rig.local}/qa?k=${key}` })
  r = await call(rig.api, '/v1/qa', { headers: { ...bearer('tokA'), host: 'phone-side:1234' } })
  assert.deepEqual(r.json, { url: `http://phone-side:1234/qa?k=${key}` })
  r = await call(rig.api, '/v1/qa', { headers: { ...bearer('tokA'), 'x-forwarded-host': 'tunnel.example', 'x-forwarded-proto': 'https' } })
  assert.deepEqual(r.json, { url: `https://tunnel.example/qa?k=${key}` })
  r = await call(rig.lan, '/v1/qa', { headers: { ...bearer('tokA'), ...cert('devA', 'fpA'), host: '192.168.1.5:4443' } })
  assert.deepEqual(r.json, { url: `http://192.168.1.5:4443/qa?k=${key}` })
})

test('rule checklist: the key is 32 hex, stable, token-specific, and not the token', () => {
  const a = qaKeyFor(ADMIN)
  assert.match(a, /^[0-9a-f]{32}$/)
  assert.equal(qaKeyFor(ADMIN), a)
  assert.notEqual(qaKeyFor(ADMIN + 'x'), a)
  assert.ok(!a.includes(ADMIN))
  const hexToken = '0123456789abcdef0123456789abcdef0123456789abcdef'
  const b = qaKeyFor(hexToken)
  assert.ok(!hexToken.includes(b) && !b.includes(hexToken) && b !== hexToken.slice(0, 32))
})
