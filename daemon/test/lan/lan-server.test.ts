// SPEC §9 (rules 1–11): the whole server's local-network listener, driven as phones and as the owner.
// Runs only against the real server (startServers() from the product); here it type-checks.
import { after, before, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { X509Certificate } from 'node:crypto'
import { chmodSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { Agent } from 'node:https'
import { join } from 'node:path'
import { addPhone, callDaemon, clearAgentEnv, scratchDir, sleep, throwawayEnv, usePorts, waiter } from '../helpers/e2e.ts'
import type { Got } from '../helpers/e2e.ts'
import { connectError, csrBase64, lanCall, loopbackCall, newKey, openSocket, pemOfBase64Der, refusedStatus, selfSignedPem, sha256Hex } from './helpers/phone.ts'
import type { Creds, LanCall, PhoneGot, Socketed } from './helpers/phone.ts'

// ---------------------------------------------------------------------------------------------------------------
// The environment, before any import of the product: everything inside the scratch folder.
clearAgentEnv() // nothing inherited may point the server at anything real (HYPERNOVA_ADVERTISE included)
const scratch = scratchDir('hn-lan-daemon-')
for (const d of ['home', 'zdot', 'tmp', 'claude-config', 'bin', 'phones', 'projects']) mkdirSync(join(scratch, d), { recursive: true })
const agentBin = join(scratch, 'bin', 'agent-version.sh')
writeFileSync(agentBin, '#!/bin/sh\necho "2.0.0 (Claude Code)"\nexit 0\n')
chmodSync(agentBin, 0o755)
const ports = await usePorts() // HYPERNOVA_API_PORT, HYPERNOVA_LOCAL_PORT, HYPERNOVA_LAN_PORT=0
throwawayEnv(scratch, {
  CLAUDE_CONFIG_DIR: join(scratch, 'claude-config'),
  CLAUDE_BIN: agentBin,
  HYPERNOVA_WSL: '0',
})

const { openListeners: startServers, startEnrolment: startPairing } = await import('../../src/http.ts')
const store = await import('../../src/store.ts')
const lan = await import('../../src/lan.ts')

const phones = join(scratch, 'phones')
const projectsRoot = join(scratch, 'projects')
store.settings.lanAccess = true
store.settings.projectsRoot = projectsRoot
store.storeSettings()

const until = waiter({ ms: 8000, every: 25 })
const token = (name: string): string => `${name}-${sha256Hex(Buffer.from(`${name}${Math.random()}`)).slice(0, 32)}`

let close: (() => Promise<void>) | null = null
let lanPort = 0
let fp = ''
const sockets: Socketed[] = []

// Paired phones, by role.
const A = { id: 'phone-alpha', token: token('alpha') }
const B = { id: 'phone-bravo', token: token('bravo') }

const api = (t: string | null, method: string, path: string, body?: unknown): Promise<Got> => callDaemon(ports.api, t, method, path, body)
const owner = (method: string, path: string, body?: unknown): Promise<Got> => callDaemon(ports.local, store.ownerToken, method, path, body)
/** Over the listener, pinned to the server's certificate. */
const over = (o: Omit<LanCall, 'port' | 'pin'> & { port?: number }): Promise<PhoneGot> => lanCall({ port: lanPort, pin: fp, ...o })

function isError(a: { status: number; json: any; text: string }, status: number, code?: string): void {
  assert.equal(a.status, status, `HTTP ${a.status} ${a.text.slice(0, 300)}`)
  if (code !== undefined) assert.equal(a.json?.refusal?.cause, code, a.text.slice(0, 300))
}

/** An error on a kept path (`/p/…`, `/qa…`, `/local/…`…): today's `{"error": {"code", "message"}}`, today's code. */
function isKeptError(a: { status: number; json: any; text: string }, status: number, code: string): void {
  assert.equal(a.status, status, `HTTP ${a.status} ${a.text.slice(0, 300)}`)
  assert.equal(a.json?.error?.code, code, a.text.slice(0, 300))
  assert.equal(typeof a.json?.error?.message, 'string', `error.message: ${a.text.slice(0, 300)}`)
  assert.equal('refusal' in (a.json ?? {}), false, `no refusal on a kept path: ${a.text.slice(0, 300)}`)
}

/** Asks the phone API for a certificate for [who] (with its token) and returns it with its key. */
async function certify(who: { id: string; token: string }): Promise<Creds & { der: Buffer }> {
  const key = newKey(phones)
  const a = await api(who.token, 'POST', '/api/phones/certificate', { certRequest: csrBase64(phones, key, who.id) })
  assert.equal(a.status, 200, a.text)
  const der = Buffer.from(a.json.certificate, 'base64')
  return { key: key.pem, cert: pemOfBase64Der(a.json.certificate), der }
}

const wsLan = (t: string, creds: Creds | null, port = lanPort): Promise<Socketed> =>
  openSocket(`wss://127.0.0.1:${port}/api/live?secret=${encodeURIComponent(t)}`, creds).then((s) => (sockets.push(s), s))
const wsApi = (t: string): Promise<Socketed> => openSocket(`ws://127.0.0.1:${ports.api}/api/live?secret=${encodeURIComponent(t)}`).then((s) => (sockets.push(s), s))
const snapshotOf = (s: Socketed): Promise<any> => s.next((m) => m?.topic === 'overview.full')

before(async () => {
  addPhone(store.storePhone, A.token, { id: A.id, name: 'Alpha', model: 'Test Phone' })
  addPhone(store.storePhone, B.token, { id: B.id, name: 'Bravo', model: 'Test Phone' })
  close = startServers()
  await until('the local-network listener to bind', () => lan.localnetInfo() !== null)
  lanPort = lan.localnetInfo()!.listenOn
  fp = lan.localnetInfo()!.certHash
  await until('the phone API to answer', async () => {
    try {
      return (await api(null, 'GET', '/api/health')).status === 200
    } catch {
      return false
    }
  })
})

after(async () => {
  for (const s of sockets) s.ws.terminate()
  if (close) await close()
  await lan.stopLocalnet()
  rmSync(scratch, { recursive: true, force: true })
})

// State carried from one rule to the next (the tests run in order).
let certA: Creds & { der: Buffer }
let certA2: Creds & { der: Buffer }

describe('§9 the whole server over the local-network listener', () => {
  test('9.1 the listener presents the server certificate; without a certificate: health 200, pair while closed 403 linking_off, overview 401 certificate_needed', async () => {
    const snap = await api(A.token, 'GET', '/api/overview')
    assert.equal(snap.status, 200, snap.text)
    assert.deepEqual(Object.keys(snap.json.localNet).sort(), ['certHash', 'hasDeviceCertificate', 'ips', 'listenOn'], 'localNet has exactly those four keys')
    assert.equal(snap.json.localNet.certHash, lan.localnetInfo()!.certHash)
    assert.equal(snap.json.localNet.listenOn, lanPort)

    const health = await lanCall({ port: lanPort, path: '/api/health' })
    assert.equal(health.status, 200, health.text)
    assert.equal(health.json.success, true)
    assert.equal(health.serverFp, snap.json.localNet.certHash, 'the certificate is the overview’s localNet.certHash')
    assert.equal(health.serverFp, lan.localnetInfo()!.certHash, 'and lanInfo()’s')
    const kept = await lanCall({ port: lanPort, path: '/v1/health' })
    assert.equal(kept.status, 200, kept.text)
    assert.equal(kept.json.ok, true, 'GET /v1/health is kept, with its old shape')

    isError(await over({ method: 'POST', path: '/api/link-phone', body: { passcode: '000000', phoneName: 'Mallory', llm: 'Evil' } }), 403, 'linking_off')
    isError(await over({ path: '/api/overview', token: A.token }), 401, 'certificate_needed')
  })

  test('9.2 a device certificate from the phone API verifies with its ca; /local/devices shows its fingerprint and end; hasDeviceCertificate true for it only', async () => {
    const beforeA = await api(A.token, 'GET', '/api/overview')
    assert.equal(beforeA.json.localNet.hasDeviceCertificate, false, 'false before it asked')

    isError(await api(A.token, 'POST', '/api/phones/certificate', { certRequest: Buffer.from('not a request at all, just some words here').toString('base64') }), 400, 'cert_request_wrong')
    isError(await api(store.ownerToken, 'POST', '/api/phones/certificate', { certRequest: csrBase64(phones, newKey(phones), A.id) }), 401)

    const key = newKey(phones)
    const got = await api(A.token, 'POST', '/api/phones/certificate', { certRequest: csrBase64(phones, key, A.id) })
    assert.equal(got.status, 200, got.text)
    assert.deepEqual(Object.keys(got.json).sort(), ['authority', 'certHash', 'certificate'], 'the answer’s keys (wire/after/rest-device-cert.json)')
    const x = new X509Certificate(Buffer.from(got.json.certificate, 'base64'))
    const ca = new X509Certificate(Buffer.from(got.json.authority, 'base64'))
    assert.ok(x.verify(ca.publicKey), 'the certificate verifies with the authority returned')
    assert.equal(x.subject, `CN=${A.id}`)
    assert.equal(got.json.certHash, fp, 'the server’s fingerprint')
    certA = { key: key.pem, cert: x.toString(), der: Buffer.from(x.raw) }

    const devices = await owner('GET', '/local/devices')
    assert.equal(devices.status, 200, devices.text)
    const rec = devices.json.devices.find((d: any) => d.id === A.id)
    assert.ok(rec, 'the device is listed')
    assert.equal(rec.certFingerprint, sha256Hex(certA.der), 'certFingerprint is the SHA-256 of the DER')
    assert.equal(rec.certExpiresAt, x.validToDate.getTime(), 'certExpiresAt is the certificate’s end')

    assert.equal((await api(A.token, 'GET', '/api/overview')).json.localNet.hasDeviceCertificate, true, 'true once it has one')
    assert.equal((await api(B.token, 'GET', '/api/overview')).json.localNet.hasDeviceCertificate, false, 'false for another device without one')
    const status = await owner('GET', '/local/status')
    assert.equal(status.status, 200, status.text)
    assert.equal(status.json.lan.deviceCert, false, 'false on /local/status (a kept route: lan and deviceCert keep their names)')
    const adminSnap = await api(store.ownerToken, 'GET', '/api/overview')
    assert.equal(adminSnap.status, 200, adminSnap.text)
    assert.equal(adminSnap.json.localNet.hasDeviceCertificate, false, 'false for the admin token')
  })

  test('9.3 certified with its own token 200; another device’s token other_phone; no token not_signed; admin token 401; self-signed certificate_needed', async () => {
    const ok = await over({ path: '/api/overview', token: A.token, creds: certA })
    assert.equal(ok.status, 200, ok.text)
    assert.equal(ok.json.localNet.hasDeviceCertificate, true)
    isError(await over({ path: '/api/overview', token: B.token, creds: certA }), 401, 'other_phone')
    isError(await over({ path: '/api/overview', creds: certA }), 401, 'not_signed')
    isError(await over({ path: '/api/overview', token: store.ownerToken, creds: certA }), 401)
    const key = newKey(phones)
    isError(await over({ path: '/api/overview', token: A.token, creds: { key: key.pem, cert: selfSignedPem(phones, key, A.id) } }), 401, 'certificate_needed')
  })

  test('9.4 a second certificate: the first is refused at once, the new one works; the listener WebSocket on the first closes 4002, the phone-API one stays', async () => {
    const lanWs = await wsLan(A.token, certA)
    await snapshotOf(lanWs)
    const apiWs = await wsApi(A.token)
    await snapshotOf(apiWs)

    certA2 = await certify(A)

    const closed = await Promise.race([lanWs.closed, sleep(5000).then(() => null)])
    assert.ok(closed, 'the WebSocket over the listener with the first certificate was closed')
    assert.equal(closed.code, 4002)
    isError(await over({ path: '/api/overview', token: A.token, creds: certA }), 401, 'certificate_needed')
    const ok = await over({ path: '/api/overview', token: A.token, creds: certA2 })
    assert.equal(ok.status, 200, ok.text)

    await sleep(500)
    assert.equal(apiWs.ws.readyState, apiWs.ws.OPEN, 'the phone-API WebSocket stays open')
    const fresh = await wsLan(A.token, certA2)
    const first = await snapshotOf(fresh)
    assert.equal(first.overview.localNet.hasDeviceCertificate, true)
    apiWs.ws.close()
    fresh.ws.close()
  })

  test('9.5 a certified WebSocket over the listener opens with its overview; no certificate 401; another device’s token 401', async () => {
    const s = await wsLan(A.token, certA2)
    assert.equal(s.serverFp, fp, 'the server certificate')
    await until('the first message', () => s.messages.length > 0)
    const first = s.messages[0]
    assert.equal(first.topic, 'overview.full', 'the first message is the overview')
    assert.equal(first.overview.localNet.hasDeviceCertificate, true)
    assert.equal(first.overview.localNet.listenOn, lanPort)
    s.ws.close()
    assert.equal(await refusedStatus(`wss://127.0.0.1:${lanPort}/api/live?secret=${A.token}`, null), 401, 'no certificate')
    assert.equal(await refusedStatus(`wss://127.0.0.1:${lanPort}/api/live?secret=${B.token}`, certA2), 401, 'another device’s token')
  })

  test('9.6 the owner forgetting a device cuts its open kept-alive connection; DELETE /api/phones/self then certificate_needed', async () => {
    const C = { id: 'phone-charlie', token: token('charlie') }
    addPhone(store.storePhone, C.token, { id: C.id, name: 'Charlie', model: 'Test Phone' })
    const certC = await certify(C)
    const agent = new Agent({ keepAlive: true, maxSockets: 1 })
    try {
      const first = await over({ path: '/api/overview', token: C.token, creds: certC, agent })
      assert.equal(first.status, 200, first.text)
      const del = await owner('DELETE', `/local/devices/${C.id}`)
      assert.equal(del.status, 200, del.text)
      assert.ok(del.json.ok)
      const next = await over({ path: '/api/overview', token: C.token, creds: certC, agent })
      assert.equal(next.reused, true, 'the same TLS connection')
      isError(next, 401)
    } finally {
      agent.destroy()
    }

    const D = { id: 'phone-delta', token: token('delta') }
    addPhone(store.storePhone, D.token, { id: D.id, name: 'Delta', model: 'Test Phone' })
    const certD = await certify(D)
    const gone = await over({ method: 'DELETE', path: '/api/phones/self', token: D.token, creds: certD })
    assert.equal(gone.status, 200, gone.text)
    assert.equal(gone.json.success, true)
    isError(await over({ path: '/api/overview', token: D.token, creds: certD }), 401, 'certificate_needed')
  })

  test('9.7 pairing over the listener: 5 wrong from 127.0.0.1 then 429 attempts_used_up; ::1 still pairs and gets certified; the phone API never limits', async () => {
    lan.resetEnrolLimits()
    const shown = await startPairing()
    const wrong = (i: number): string => {
      const last = shown.code.slice(-1)
      const swap = /\d/.test(last) ? String((Number(last) + 1 + (i % 8)) % 10) : last === 'a' ? 'b' : 'a'
      return shown.code.slice(0, -1) + swap
    }
    const pair = (code: string, host: string): Promise<PhoneGot> =>
      over({ host, method: 'POST', path: '/api/link-phone', body: { passcode: code, phoneName: 'Echo', llm: 'Test Phone' } })

    for (let i = 0; i < 5; i++) isError(await pair(wrong(i), '127.0.0.1'), 403, 'pairing_code_spent')
    const sixth = await pair(shown.code, '127.0.0.1')
    isError(sixth, 429, 'attempts_used_up')
    const retry = sixth.json?.refusal?.waitSeconds
    assert.equal(typeof retry, 'number', sixth.text)
    assert.ok(retry > 0 && retry <= 600, `waitSeconds ${retry}`)

    const paired = await pair(shown.code, '::1')
    assert.equal(paired.status, 200, paired.text)
    assert.equal(typeof paired.json.secret, 'string')
    assert.equal(typeof paired.json.phoneRef, 'string')
    assert.ok(paired.json.secret.length > 0 && paired.json.phoneRef.length > 0)
    assert.ok('computer' in paired.json, 'the answer carries computer')

    const E = { id: paired.json.phoneRef as string, token: paired.json.secret as string }
    const key = newKey(phones)
    const issued = await over({ method: 'POST', path: '/api/phones/certificate', token: E.token, body: { certRequest: csrBase64(phones, key, E.id) } })
    assert.equal(issued.status, 200, issued.text)
    const certE: Creds = { key: key.pem, cert: pemOfBase64Der(issued.json.certificate) }
    const snap = await over({ path: '/api/overview', token: E.token, creds: certE })
    assert.equal(snap.status, 200, snap.text)
    assert.equal(snap.json.localNet.hasDeviceCertificate, true)

    // the phone API (loopback, behind the owner's own proxy) is never limited, even with 127.0.0.1 blocked above
    const again = await startPairing()
    for (let i = 0; i < 12; i++) {
      const a = await api(null, 'POST', '/api/link-phone', { passcode: again.code === '000000' ? '111111' : '000000', phoneName: 'Foxtrot', llm: 'Test Phone' })
      isError(a, 403, 'pairing_code_spent')
    }
    lan.resetEnrolLimits()
  })

  test('9.8 the certificate’s end on record decides hasDeviceCertificate: past false, real end true, missing false', async () => {
    const x = new X509Certificate(certA2.der)
    const certFp = sha256Hex(certA2.der)
    const end = x.validToDate.getTime()
    try {
      assert.equal(store.setPhoneCredential(A.id, certFp, Date.now() - 60_000), true)
      assert.equal((await api(A.token, 'GET', '/api/overview')).json.localNet.hasDeviceCertificate, false, 'an end in the past')
      store.setPhoneCredential(A.id, certFp, end)
      assert.equal((await api(A.token, 'GET', '/api/overview')).json.localNet.hasDeviceCertificate, true, 'its real end')
      const record = store.getPhone(A.id)!
      delete record.certExpiresAt
      assert.equal((await api(A.token, 'GET', '/api/overview')).json.localNet.hasDeviceCertificate, false, 'no certExpiresAt')
    } finally {
      store.setPhoneCredential(A.id, certFp, end)
    }
  })

  test('9.9 turning it off and on: localNet:null to clients and the overview, port refuses, appLink without lan/lp; on again same fingerprint', async () => {
    const watcher = await wsApi(A.token)
    await snapshotOf(watcher)
    const oldPort = lanPort

    const from = watcher.messages.length
    const off = await owner('POST', '/local/settings', { lanAccess: false })
    assert.equal(off.status, 200, off.text)
    assert.equal(off.json.lanAccess, false)
    const toldOff = await watcher.next((m) => m?.topic === 'local_net.changed', 5000, from)
    assert.equal(toldOff.localNet, null)
    assert.equal((await api(A.token, 'GET', '/api/overview')).json.localNet, null, 'the overview says localNet: null')
    assert.equal(await connectError(oldPort), 'ECONNREFUSED', 'the listener’s port refuses connections')
    const link = new URL((await startPairing()).appLink)
    assert.equal(link.searchParams.get('fp'), fp, 'fp= still there')
    assert.equal(link.searchParams.has('lan'), false, 'no lan=')
    assert.equal(link.searchParams.has('lp'), false, 'no lp=')

    const from2 = watcher.messages.length
    const on = await owner('POST', '/local/settings', { lanAccess: true })
    assert.equal(on.status, 200, on.text)
    assert.equal(on.json.lanAccess, true)
    const toldOn = await watcher.next((m) => m?.topic === 'local_net.changed' && m.localNet !== null, 5000, from2)
    assert.equal(toldOn.localNet.certHash, fp, 'the same fingerprint')
    assert.ok(toldOn.localNet.listenOn > 0)
    assert.equal('hasDeviceCertificate' in toldOn.localNet, false, 'nothing per device in a message to everyone')
    await until('the listener to bind again', () => lan.localnetInfo() !== null)
    lanPort = lan.localnetInfo()!.listenOn
    assert.equal(toldOn.localNet.listenOn, lanPort)
    const health = await lanCall({ port: lanPort, path: '/api/health' })
    assert.equal(health.status, 200)
    assert.equal(health.serverFp, fp, 'the new port shows the same certificate')
    watcher.ws.close()
  })

  test('9.10 a preview over the listener: link on the phone’s Host; certified without token 200 (and the file beside it); no certificate 401; phone API via proxy 200', async () => {
    const site = join(projectsRoot, 'lan-preview')
    mkdirSync(site, { recursive: true })
    writeFileSync(join(site, 'index.html'), '<!doctype html><html><head><link rel="stylesheet" href="style.css"></head><body>preview-marker-7731</body></html>')
    writeFileSync(join(site, 'style.css'), 'body { color: #123456 } /* css-marker-7731 */')
    const hostHeader = `192.168.1.20:${lanPort}`

    const made = await over({ method: 'POST', path: '/api/share-link', token: A.token, creds: certA2, hostHeader, body: { location: join(site, 'index.html') } })
    assert.equal(made.status, 200, made.text)
    const url = new URL(made.json.link)
    assert.equal(url.origin, `https://${hostHeader}`, 'the link’s origin is the phone’s Host over https')
    const page = url.pathname + url.search
    const beside = url.pathname.replace(/[^/]*$/, 'style.css') + url.search

    const got = await over({ path: page, creds: certA2, hostHeader })
    assert.equal(got.status, 200, got.text.slice(0, 300))
    assert.match(got.text, /preview-marker-7731/)
    const css = await over({ path: beside, creds: certA2, hostHeader })
    assert.equal(css.status, 200, css.text.slice(0, 300))
    assert.match(css.text, /css-marker-7731/)

    isKeptError(await over({ path: page, hostHeader }), 401, 'device_cert_required')

    const proxied = await loopbackCall({ port: ports.api, path: page, headers: { 'x-forwarded-for': '192.168.1.30' } })
    assert.equal(proxied.status, 200, proxied.text.slice(0, 300))
    assert.match(proxied.text, /preview-marker-7731/)
  })

  test('9.11 the checklist over the listener: link on the phone’s Host; page, state and save certified; foreign Origin 403; no certificate 401; phone API via proxy 200', async () => {
    const hostHeader = `192.168.1.20:${lanPort}`
    const made = await over({ path: '/v1/qa', token: A.token, creds: certA2, hostHeader })
    assert.equal(made.status, 200, made.text)
    const url = new URL(made.json.url)
    assert.equal(url.origin, `https://${hostHeader}`)
    const k = url.searchParams.get('k')
    assert.ok(k, 'a key k')
    const page = url.pathname + url.search
    const q = `?k=${encodeURIComponent(k)}`

    const html = await over({ path: page, creds: certA2, hostHeader })
    assert.equal(html.status, 200, html.text.slice(0, 300))
    assert.match(String(html.headers['content-type']), /text\/html/)
    const state = await over({ path: `/qa/state${q}`, creds: certA2, hostHeader })
    assert.equal(state.status, 200, state.text.slice(0, 300))
    const saved = await over({ method: 'POST', path: `/qa/save${q}`, creds: certA2, hostHeader, headers: { origin: url.origin }, body: { checked: {} } })
    assert.equal(saved.status, 200, saved.text.slice(0, 300))
    const foreign = await over({ method: 'POST', path: `/qa/save${q}`, creds: certA2, hostHeader, headers: { origin: 'https://evil.example' }, body: { checked: {} } })
    assert.equal(foreign.status, 403, foreign.text.slice(0, 300))
    isError(await over({ path: page, hostHeader }), 401)

    const proxied = await loopbackCall({ port: ports.api, path: page, headers: { 'x-forwarded-for': '192.168.1.30' } })
    assert.equal(proxied.status, 200, proxied.text.slice(0, 300))
  })

  test('change 2: a request without a certificate gets the old error shape on a preview page and the new refusal shape on an /api/… path', async () => {
    const site = join(projectsRoot, 'change-2-preview')
    mkdirSync(site, { recursive: true })
    writeFileSync(join(site, 'index.html'), '<!doctype html><html><body>change-2-marker</body></html>')
    const hostHeader = `192.168.1.20:${lanPort}`
    const made = await over({ method: 'POST', path: '/api/share-link', token: A.token, creds: certA2, hostHeader, body: { location: join(site, 'index.html') } })
    assert.equal(made.status, 200, made.text)
    const url = new URL(made.json.link)
    const page = url.pathname + url.search
    assert.ok(url.pathname.startsWith('/p/'), `a preview page path: ${url.pathname}`)

    // The same phone, the same missing certificate, two kinds of path.
    const onPreview = await over({ path: page, hostHeader })
    isKeptError(onPreview, 401, 'device_cert_required')
    const onApi = await over({ path: '/api/overview', token: A.token, hostHeader })
    isError(onApi, 401, 'certificate_needed')
    assert.equal(typeof onApi.json.refusal.sentence, 'string', 'refusal.sentence')
    assert.equal('error' in onApi.json, false, `no error key on an /api/… path: ${onApi.text.slice(0, 300)}`)
  })
})
