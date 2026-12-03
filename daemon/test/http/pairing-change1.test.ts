import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import type { IncomingMessage, ServerResponse } from 'node:http'
import type { Exchange } from '../../src/http/kit.ts'
import { openPairing } from '../../src/http/pairing.ts'
import { fakeHost } from './pairing-host.ts'
import { call, LAN } from './pairing-server.ts'
import { LAN_ON, scene } from './pairing-setup.ts'
import { keptCodesOf } from '../../src/http/pairing-codes.ts'

const enc = encodeURIComponent

test('change 1: pairing with a body in the new names pairs and answers in the new shape; a spent code gets pairing_code_spent', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    const r = await call(s.port, 'POST', '/api/link-phone', {
      body: { passcode: code, phoneName: 'Pixel of Ana', llm: 'Pixel 9', appRelease: '1.2.3', appKind: 'android', appCopyRef: 'abcdEFGH_-12' },
    })
    assert.equal(r.status, 200)
    // The shape of wire/after/rest-pair.json, exactly.
    assert.deepEqual(Object.keys(r.json).sort(), ['computer', 'phoneRef', 'secret'])
    assert.deepEqual(r.json.computer, { ref: 'srv-1', handle: 'Studio' })
    assert.equal(s.h.tokens.get(r.json.phoneRef), r.json.secret)
    // The device record (the devices file's shape) keeps its names.
    assert.deepEqual(s.h.devices, [{ id: r.json.phoneRef, name: 'Pixel of Ana', model: 'Pixel 9', createdAt: s.h.clock, lastSeenAt: s.h.clock, appVersion: '1.2.3', client: 'android', installId: 'abcdEFGH_-12' }])
    assert.deepEqual(s.h.broadcasts, [{ topic: 'phones.changed' }])

    // The old body names are no longer read: an old `code` is no code at all.
    const { code: c2 } = await s.p.startPairing()
    const old = await call(s.port, 'POST', '/api/link-phone', { body: { code: c2 } })
    assert.equal(old.status, 403)
    assert.equal(old.json.refusal.cause, 'pairing_code_spent')

    const again = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(again.status, 403)
    assert.deepEqual(again.json, { refusal: { cause: 'pairing_code_spent', sentence: 'This pairing code has expired or was already used. Show a new one on your Mac.' } })
    assert.equal(s.h.devices.length, 1)

    // The rate limit's extra field takes its Error row.
    s.h.blocked.set('127.0.0.1', 12)
    const blocked = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: c2 }, headers: LAN })
    assert.equal(blocked.status, 429)
    assert.deepEqual(blocked.json, { refusal: { cause: 'attempts_used_up', sentence: 'Too many wrong codes from this device. Try again later.', waitSeconds: 12 } })
  } finally { await s.done() }
})

test('change 1: the certificate and unpairing routes take their new paths, names and codes', async () => {
  const s = await scene()
  try {
    s.h.devices.push({ id: 'dev-1', name: 'P', model: '', createdAt: 1, lastSeenAt: 1 })
    const c = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'MIIcsr' }, headers: { 'x-test-device': 'dev-1' } })
    assert.equal(c.status, 200)
    assert.deepEqual(c.json, { certificate: Buffer.from('CERT').toString('base64'), authority: Buffer.from('CA').toString('base64'), certHash: 'SERVERFP' })
    const admin = await call(s.port, 'POST', '/api/phones/certificate', { body: { certRequest: 'x' }, headers: { 'x-test-admin': '1' } })
    assert.deepEqual(admin.json, { refusal: { cause: 'not_signed', sentence: 'Only a paired phone can ask for a device certificate.' } })
    const bad = await call(s.port, 'POST', '/api/phones/certificate', { raw: '{nope', headers: { 'x-test-device': 'dev-1' } })
    assert.equal(bad.status, 400)
    assert.deepEqual(bad.json, { refusal: { cause: 'unparsable_text', sentence: 'That request was not valid JSON.' } })
    const me = await call(s.port, 'DELETE', '/api/phones/self', { headers: { 'x-test-device': 'dev-1' } })
    assert.equal(me.status, 200)
    assert.deepEqual(me.json, { success: true })
    assert.deepEqual(s.h.devices, [])
  } finally { await s.done() }
})

test('change 1: a new app offer sends the new message shape; the release note read from disk keeps its names', () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    const apk = h.apkPlaces.own
    mkdirSync(dirname(apk), { recursive: true })
    writeFileSync(apk, 'apk')
    // A release note as older servers and the hypernova command write it.
    writeFileSync(join(dirname(apk), 'Hypernova.json'), JSON.stringify({ versionCode: 4300, versionName: '0.43.0', sha256: 'aa', serverSha256: 'bb' }))
    assert.deepEqual(p.appInfo(), { versionCode: 4300, versionName: '0.43.0' })
    const info = p.apkInfo()!
    assert.equal(info.versionCode, 4300)
    assert.equal(info.versionName, '0.43.0')
    p.announceApp()
    // wire/after/ws-app.json, exactly.
    assert.deepEqual(h.broadcasts, [{ topic: 'latest_apk.changed', latestApk: { build: 4300, release: '0.43.0' } }])
  } finally { h.cleanup() }
})

test('change 1: /local/… pairing and GET /pair answer exactly as before', async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const st = await call(s.port, 'POST', '/local/pair/start')
    assert.equal(st.status, 200)
    assert.deepEqual(Object.keys(st.json).sort(), ['appLink', 'code', 'download', 'expiresAt', 'link', 'url', 'webLink'])
    const code: string = st.json.code
    const extras = `&fp=AB:CD:EF&lan=192.168.1.20,${enc('fe80::1')}&lp=8443`
    assert.equal(st.json.webLink, `https://192.168.1.20:8443/pair?c=${code}&n=Studio${extras}`)
    assert.equal(st.json.appLink, `hypernova://pair?v=1&u=${enc('https://192.168.1.20:8443')}&c=${code}&n=Studio${extras}`)

    const page = await call(s.port, 'GET', `/pair?c=${code}&n=Box`, { headers: LAN })
    assert.equal(page.status, 200)
    assert.equal(page.headers['content-type'], 'text/html; charset=utf-8')
    assert.ok(page.text.includes(JSON.stringify(`hypernova://pair?v=1&u=${enc('https://127.0.0.1:8443')}&c=${code}&n=Box${extras}`)))
    assert.ok(page.text.includes('<h1>Pair with Box.</h1>'))
    const nope = await call(s.port, 'GET', '/pair?c=nope', { headers: LAN })
    assert.equal(nope.status, 404)
    assert.deepEqual(nope.json, { error: { code: 'not_found', message: 'Unknown endpoint.' } })

    const cancel = await call(s.port, 'POST', '/local/pair/cancel', { body: { code } })
    assert.deepEqual(cancel.json, { ok: true, cancelled: 1 })
    s.h.devices.push({ id: 'd1', name: 'P', model: 'M', createdAt: 1, lastSeenAt: 1, appVersion: '1', installId: 'install-0001' })
    const list = await call(s.port, 'GET', '/local/devices')
    assert.deepEqual(list.json, { devices: [{ id: 'd1', name: 'P', model: 'M', createdAt: 1, lastSeenAt: 1, appVersion: '1', installId: 'install-0001' }] })
    const del = await call(s.port, 'DELETE', '/local/devices/d1')
    assert.deepEqual(del.json, { ok: true })

    const apk = await call(s.port, 'GET', '/download/android/Hypernova.apk')
    assert.deepEqual(apk.json, { error: { code: 'no_apk', message: 'The Android app isn’t on this computer: get hypernova-client-<tag>-android.apk from https://example.invalid/releases/latest' } })
  } finally { await s.done() }
})

test('change 1: an old /v1/… path is not answered by this piece', async () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    const { code } = await p.startPairing()
    let bodyRead = false
    const stub = (method: string, path: string): Exchange => ({
      req: {} as IncomingMessage,
      res: {} as ServerResponse,
      url: new URL(path, 'http://dummy.invalid'),
      method,
      path,
      deviceId: 'dev-1',
      admin: true,
      lan: false,
      body: async () => { bodyRead = true; return { code, passcode: code, csr: 'x', certRequest: 'x' } },
    })
    const old: Array<[string, string]> = [['POST', '/v1/pair'], ['POST', '/v1/device/cert'], ['DELETE', '/v1/devices/me'], ['POST', '/v2/pair']]
    for (const [m, path] of old) {
      for (const route of [p.open, p.paired, p.local]) assert.equal(await route(stub(m, path)), false, `${m} ${path}`)
    }
    assert.equal(bodyRead, false)
    assert.equal(keptCodesOf(p).length, 1, 'the code was not spent')
    assert.deepEqual(h.devices, [])
    assert.deepEqual(h.removed, [])
    assert.deepEqual(h.certs, [])
  } finally { h.cleanup() }
})
