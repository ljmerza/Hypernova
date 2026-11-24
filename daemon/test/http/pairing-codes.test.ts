import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { groupedHex, openPairing } from '../../src/http/pairing.ts'
import { keptCodesOf } from '../../src/http/pairing-codes.ts'
import { fakeHost } from './pairing-host.ts'
import { call } from './pairing-server.ts'
import { LAN_ON, scene } from './pairing-setup.ts'

test('rule 1: a code is kept only as its SHA-256 hash and handed to knownSecret', async () => {
  const s = await scene()
  try {
    const a = await s.p.startPairing()
    const b = await s.p.startPairing(true)
    assert.deepEqual(s.h.secrets, [a.code, b.code])
    const kept = keptCodesOf(s.p)
    assert.equal(kept.length, 2)
    const dump = JSON.stringify(kept)
    for (const k of kept) assert.match(k.hash, /^[0-9a-f]{64}$/)
    assert.ok(!dump.includes(a.code) && !dump.includes(b.code), 'the plain code is never kept')
    const sha = (c: string) => createHash('sha256').update(c).digest('hex')
    assert.deepEqual(kept.map(k => k.hash).sort(), [sha(a.code), sha(b.code)].sort())
    assert.match(a.code, /^[A-Za-z0-9_-]{22}$/) // randomToken(16)
    assert.deepEqual(s.h.dbgs.filter(d => d.event === 'code-shown').map(d => d.fields), [{ dev: false }, { dev: true }])
  } finally { await s.done() }
})

test('rule 2: a code pairs once; a second use is 403 pairing_code_spent', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    const ok = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(ok.status, 200)
    const again = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(again.status, 403)
    assert.deepEqual(again.json, { refusal: { cause: 'pairing_code_spent', sentence: 'This pairing code has expired or was already used. Show a new one on your Mac.' } })
    assert.equal(s.h.devices.length, 1)
    assert.equal(keptCodesOf(s.p).length, 0)
  } finally { await s.done() }
})

test('rule 2: a code lives 10 minutes by the host clock', async () => {
  const s = await scene()
  try {
    const t0 = s.h.clock
    const { code, expiresAt } = await s.p.startPairing()
    assert.equal(expiresAt, t0 + 10 * 60 * 1000)
    s.h.clock = t0 + 10 * 60 * 1000 - 1
    assert.equal(s.p.cancelPairing(code), 1, 'still live just before 10 minutes')
    const { code: c2 } = await s.p.startPairing()
    s.h.clock += 10 * 60 * 1000 + 1
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: c2 } })
    assert.equal(r.status, 403)
    assert.equal(r.json.refusal.cause, 'pairing_code_spent')
    assert.equal(s.h.devices.length, 0)
    assert.equal(keptCodesOf(s.p).length, 0, 'expired codes are forgotten when looked at')
  } finally { await s.done() }
})

test('rule 2: cancelPairing(code) ends it at once (1, then 0); cancelPairing() ends all and counts them', async () => {
  const s = await scene()
  try {
    const { code } = await s.p.startPairing()
    assert.equal(s.p.cancelPairing(code), 1)
    assert.equal(s.p.cancelPairing(code), 0)
    const r = await call(s.port, 'POST', '/api/link-phone', { body: { passcode: code } })
    assert.equal(r.status, 403)
    assert.equal(r.json.refusal.cause, 'pairing_code_spent')
    await s.p.startPairing(); await s.p.startPairing(); await s.p.startPairing()
    assert.equal(s.p.cancelPairing(), 3)
    assert.equal(s.p.cancelPairing(null), 0)
    await s.p.startPairing()
    assert.equal(s.p.cancelPairing(''), 1)
    assert.equal(s.p.cancelPairing('nonsense'), 0)
  } finally { await s.done() }
})

test('rule 10: listener on: link is the webLink at pickLanAddress, u that origin, fp, lan, lp last in order', async () => {
  const h = fakeHost()
  try {
    h.lan = { ...LAN_ON, addresses: ['169.254.0.9', '192.168.1.20', 'fe80::1%en0'] }
    h.fingerprint = 'IGNORED-WHEN-LAN-ON'
    const p = openPairing(h)
    const r = await p.startPairing()
    const origin = 'https://192.168.1.20:8443'
    const lan = `${encodeURIComponent('192.168.1.20')},${encodeURIComponent('fe80::1%en0')}`
    const extras = `&fp=AB:CD:EF&lan=${lan}&lp=8443`
    assert.equal(r.url, origin)
    assert.equal(r.webLink, `${origin}/pair?c=${r.code}&n=Studio${extras}`)
    assert.equal(r.appLink, `hypernova://pair?v=1&u=${encodeURIComponent(origin)}&c=${r.code}&n=Studio${extras}`)
    assert.equal(r.link, r.webLink)
    assert.ok(r.webLink.endsWith('&lp=8443'))
    // downloadTarget picks from all of lan.addresses (not pairingAddresses), as the spec says
    assert.equal(r.download, 'https://169.254.0.9:8443/download/android', 'download: http base with listener on goes to the LAN')
  } finally { h.cleanup() }
})

test('rule 10: listener off: link is the appLink with the emulator u, fp only when there is one', async () => {
  const h = fakeHost()
  try {
    h.machineName = () => 'Ana’s Mac & co'
    const p = openPairing(h)
    const a = await p.startPairing()
    const n = encodeURIComponent('Ana’s Mac & co')
    assert.equal(a.url, 'http://10.0.2.2:7333')
    assert.equal(a.appLink, `hypernova://pair?v=1&u=${encodeURIComponent('http://10.0.2.2:7333')}&c=${a.code}&n=${n}`)
    assert.equal(a.webLink, `http://10.0.2.2:7333/pair?c=${a.code}&n=${n}`)
    assert.equal(a.link, a.appLink)
    assert.equal(a.download, 'http://10.0.2.2:7333/download/android')
    h.fingerprint = 'FF:00'
    const b = await p.startPairing()
    assert.equal(b.appLink, `hypernova://pair?v=1&u=${encodeURIComponent('http://10.0.2.2:7333')}&c=${b.code}&n=${n}&fp=FF:00`)
    assert.ok(!b.appLink.includes('&lan=') && !b.appLink.includes('&lp='))
  } finally { h.cleanup() }
})

test('rule 10: dev keeps the emulator u and the app link even with the listener on; no address means no origin', async () => {
  const h = fakeHost()
  try {
    h.lan = LAN_ON
    const p = openPairing(h)
    const d = await p.startPairing(true)
    assert.equal(d.url, 'http://10.0.2.2:7333')
    assert.equal(d.link, d.appLink)
    assert.ok(d.appLink.startsWith(`hypernova://pair?v=1&u=${encodeURIComponent('http://10.0.2.2:7333')}&c=`))
    assert.ok(d.appLink.endsWith(`&fp=AB:CD:EF&lan=192.168.1.20,fe80%3A%3A1&lp=8443`))
    h.pickLanAddress = () => null
    const e = await p.startPairing()
    assert.equal(e.link, e.appLink)
    assert.equal(e.url, 'http://10.0.2.2:7333')
    // nothing points anywhere but this server
    for (const r of [d, e]) for (const l of [r.link, r.appLink, r.webLink, r.url, r.download]) {
      assert.ok(/^(hypernova:\/\/pair\?v=1&u=http%3A%2F%2F10\.0\.2\.2%3A7333|http:\/\/10\.0\.2\.2:7333|https:\/\/192\.168\.1\.20:8443)/.test(l), l)
    }
  } finally { h.cleanup() }
})

test('rule 11: download target: published build, LAN for a non-https base, else the base', () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    assert.deepEqual(p.downloadTarget('http://127.0.0.1:7333'), { url: 'http://127.0.0.1:7333/download/android', local: false, trusted: false })
    assert.deepEqual(p.downloadTarget('https://relay.example'), { url: 'https://relay.example/download/android', local: false, trusted: true })
    h.lan = LAN_ON
    assert.deepEqual(p.downloadTarget('http://127.0.0.1:7333'), { url: 'https://192.168.1.20:8443/download/android', local: true, trusted: false })
    assert.deepEqual(p.downloadTarget('https://relay.example'), { url: 'https://relay.example/download/android', local: false, trusted: true })
    h.lan = { ...LAN_ON, addresses: ['fd00::5'] }
    assert.deepEqual(p.downloadTarget('http://x'), { url: 'https://[fd00::5]:8443/download/android', local: true, trusted: false })
    h.pickLanAddress = () => null
    assert.deepEqual(p.downloadTarget('http://x'), { url: 'http://x/download/android', local: false, trusted: false })
    h.envVars.HYPERNOVA_APK_URL = 'https://github.example/hypernova.apk'
    assert.deepEqual(p.downloadTarget('http://x'), { url: 'https://github.example/hypernova.apk', local: false, trusted: true })
    assert.equal(p.downloadUrl('http://x'), 'https://github.example/hypernova.apk')
  } finally { h.cleanup() }
})

test('rule 14: groupedHex', () => {
  assert.equal(groupedHex(''), '')
  assert.equal(groupedHex('abc'), 'abc')
  assert.equal(groupedHex('ab12cd34'), 'ab12 cd34')
  assert.equal(groupedHex('ab12cd34ef'), 'ab12 cd34 ef')
  const h64 = 'a'.repeat(16) + 'b'.repeat(16) + 'c'.repeat(16) + 'd'.repeat(16)
  const g = groupedHex(h64)
  assert.equal(g.split(' ').length, 16)
  assert.ok(g.split(' ').every(x => x.length === 4))
  assert.equal(g.replace(/ /g, ''), h64)
  assert.equal(g, g.trim())
})

test('local routes: start (with dev), cancel, devices list', async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const st = await call(s.port, 'POST', '/local/pair/start')
    assert.equal(st.status, 200)
    assert.equal(st.json.link, st.json.webLink)
    assert.equal(st.headers['content-type'], 'application/json; charset=utf-8')
    const dv = await call(s.port, 'POST', '/local/pair/start?dev')
    assert.equal(dv.json.url, 'http://10.0.2.2:7333')
    assert.equal(dv.json.link, dv.json.appLink)
    const c1 = await call(s.port, 'POST', '/local/pair/cancel', { body: { code: st.json.code } })
    assert.deepEqual(c1.json, { ok: true, cancelled: 1 })
    const c2 = await call(s.port, 'POST', '/local/pair/cancel', { body: { code: 5 } })
    assert.deepEqual(c2.json, { ok: true, cancelled: 1 }, 'a code that is not a string cancels all')
    const c3 = await call(s.port, 'POST', '/local/pair/cancel')
    assert.deepEqual(c3.json, { ok: true, cancelled: 0 })
    s.h.devices.push({ id: 'd1', name: 'P', model: '', createdAt: 1, lastSeenAt: 1 })
    const l = await call(s.port, 'GET', '/local/devices')
    assert.deepEqual(l.json, { devices: s.h.devices })
    const bad = await call(s.port, 'POST', '/local/pair/start/x')
    assert.equal(bad.status, 404)
  } finally { await s.done() }
})
