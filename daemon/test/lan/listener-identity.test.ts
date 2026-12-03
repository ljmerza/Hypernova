// SPEC §6: the listener and who a connection is (startLan, lanInfo, lanDevice), over real TLS on loopback.
import { after, before, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { X509Certificate } from 'node:crypto'
import { mkdirSync, rmSync } from 'node:fs'
import { createServer as createHttpServer, request as httpRequest } from 'node:http'
import type { AddressInfo } from 'node:net'
import { Agent, createServer as createHttpsServer } from 'node:https'
import type { IncomingMessage } from 'node:http'
import type { TLSSocket } from 'node:tls'
import { join } from 'node:path'
import WebSocket from 'ws'
import { addPhone, scratchDir, waiter } from '../helpers/e2e.ts'
import { recordingHandlers } from './helpers/handlers.ts'
import { tcpOpen, tlsCall, tlsOpen } from './helpers/net.ts'
import type { TlsCall } from './helpers/net.ts'
import { csrDer, ecKey, pemOf, selfSigned, sha256Hex } from './helpers/pki.ts'
import type { Creds } from './helpers/pki.ts'

const scratch = scratchDir('hn-lan-identity-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const lan = await import('../../src/lan.ts')
const tls = await import('../../src/tls.ts')
const store = await import('../../src/store.ts')
store.settings.lanAccess = true

const work = join(scratch, 'phones')
mkdirSync(work)
const until = waiter({ ms: 5000, every: 20 })
const rec = recordingHandlers(lan.localnetPhone)

let infoBeforeStart: unknown = 'unset'
let infoRightAfterStart: unknown = 'unset'
let port = 0
let fp = ''

before(async () => {
  infoBeforeStart = lan.localnetInfo()
  lan.startLocalnet(rec.handler, rec.upgrade)
  infoRightAfterStart = lan.localnetInfo() // listen() binds asynchronously
  await until('the listener to bind', () => lan.localnetInfo() !== null)
  port = lan.localnetInfo()!.listenOn
  fp = lan.localnetInfo()!.certHash
})

after(async () => {
  rec.close()
  await lan.stopLocalnet()
  rmSync(scratch, { recursive: true, force: true })
})

/** A paired phone with a certificate issued and (unless [record] is false) recorded. */
function phone(id: string, record = true): Creds & { certFingerprint: string; expiresAt: number; keyPath: string } {
  addPhone(store.storePhone, `token-${id}`, { id, name: `Phone ${id}`, model: 'Test 1' })
  const key = ecKey(work)
  const issued = tls.issuePhoneCredential(id, csrDer(work, key, id).toString('base64'))
  if (record) assert.equal(store.setPhoneCredential(id, issued.certFingerprint, issued.expiresAt), true)
  return { key: key.pem, cert: pemOf(issued.cert), certFingerprint: issued.certFingerprint, expiresAt: issued.expiresAt, keyPath: key.path }
}

/** A request as the phone makes it: the server's certificate pinned. */
const ask = (o: Omit<TlsCall, 'port' | 'pin'> = {}) => tlsCall({ port, pin: fp, path: '/who', ...o })

describe('§6 the listener: lanInfo and TLS', () => {
  test('lanInfo() is null before the port is bound; then port, advertisedAddresses() and the server fingerprint', () => {
    assert.equal(infoBeforeStart, null, 'before startLan')
    assert.equal(infoRightAfterStart, null, 'right after startLan, before the port is bound')
    const info = lan.localnetInfo()!
    assert.ok(info.listenOn > 0)
    assert.deepEqual(info.ips, lan.offeredAddresses())
    assert.equal(info.certHash, tls.serverKeys()!.fingerprint)
    assert.deepEqual(Object.keys(info).sort(), ['certHash', 'ips', 'listenOn'])
  })

  test('the port speaks TLS and presents the server’s certificate', async () => {
    const a = await tlsCall({ port })
    assert.equal(a.status, 200)
    assert.equal(a.serverFp, lan.localnetInfo()!.certHash)
    const v6 = await tlsCall({ port, host: '::1' })
    assert.equal(v6.serverFp, lan.localnetInfo()!.certHash, 'over IPv6 too')
  })

  test('a plain-HTTP request on the port never gets an HTTP answer, and never reaches the handler', async () => {
    const seen = rec.seen.length
    const c = await tcpOpen(port)
    c.socket.write('GET /who HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n')
    const closedAt = await Promise.race([c.closed, new Promise<number>((_, no) => setTimeout(() => no(new Error('plain HTTP left open')), 5000))])
    assert.ok(closedAt > 0)
    assert.doesNotMatch(c.text(), /HTTP\//, 'no HTTP answer')
    assert.equal(rec.seen.length, seen, 'the handler never ran')
  })

  test('TLS 1.2 and TLS 1.3 connect', async () => {
    const v12 = await ask({ minVersion: 'TLSv1.2', maxVersion: 'TLSv1.2' })
    assert.equal(v12.status, 200)
    assert.equal(v12.protocol, 'TLSv1.2')
    const v13 = await ask({ minVersion: 'TLSv1.3', maxVersion: 'TLSv1.3' })
    assert.equal(v13.status, 200)
    assert.equal(v13.protocol, 'TLSv1.3')
  })

  test('a client offering at most TLS 1.1 is refused by the server', async () => {
    const seen = rec.seen.length
    await assert.rejects(
      tlsOpen(port, { minVersion: 'TLSv1', maxVersion: 'TLSv1.1', ciphers: 'DEFAULT:@SECLEVEL=0' }),
      (e: NodeJS.ErrnoException) => {
        // the server's protocol_version alert, not the client giving up on its own
        assert.equal(e.code, 'ERR_SSL_TLSV1_ALERT_PROTOCOL_VERSION', `${e.code}: ${e.message}`)
        return true
      },
    )
    assert.equal(rec.seen.length, seen)
  })
})

describe('§6 lanDevice: who a connection is', () => {
  test('no client certificate: the connection completes, the handler runs, lanDevice is null', async () => {
    const before = rec.seen.length
    const a = await ask()
    assert.equal(a.status, 200)
    assert.equal(a.json.device, null)
    assert.equal(rec.seen.length, before + 1, 'the handler ran')
  })

  test('a paired device with an issued and recorded certificate is that device', async () => {
    const p = phone('dev-alpha')
    const a = await ask({ key: p.key, cert: p.cert })
    assert.equal(a.json.device, 'dev-alpha')
    const v6 = await ask({ key: p.key, cert: p.cert, host: '::1' })
    assert.equal(v6.json.device, 'dev-alpha', 'over IPv6 too')
  })

  test('null: a certificate this CA did not sign (self-signed, the device’s id as its name)', async () => {
    const p = phone('dev-bravo')
    const fake = selfSigned(work, { path: p.keyPath, pem: p.key }, 'dev-bravo')
    const a = await ask({ key: p.key, cert: fake })
    assert.equal(a.status, 200)
    assert.equal(a.json.device, null)
    // even with that self-signed certificate's fingerprint recorded on the device: the CA is what vouches
    assert.equal(store.setPhoneCredential('dev-bravo', sha256Hex(Buffer.from(new X509Certificate(fake).raw)), Date.now() + 86_400_000), true)
    const b = await ask({ key: p.key, cert: fake })
    assert.equal(b.json.device, null, 'a recorded but self-signed certificate')
  })

  test('null: the device’s earlier certificate once a newer one is recorded; the newer one works at once', async () => {
    const old = phone('dev-charlie')
    assert.equal((await ask({ key: old.key, cert: old.cert })).json.device, 'dev-charlie')
    const newer = phone('dev-charlie') // a new key and certificate, recorded as the device's one
    assert.equal((await ask({ key: old.key, cert: old.cert })).json.device, null, 'the earlier certificate')
    assert.equal((await ask({ key: newer.key, cert: newer.cert })).json.device, 'dev-charlie', 'the newer certificate')
  })

  test('null: a certificate whose fingerprint is recorded on another device than the one its name gives', async () => {
    addPhone(store.storePhone, 'token-dev-echo', { id: 'dev-echo', name: 'Echo', model: 'Test 1' })
    const delta = phone('dev-delta', false) // issued for CN=dev-delta …
    assert.equal(store.setPhoneCredential('dev-echo', delta.certFingerprint, delta.expiresAt), true) // … recorded on dev-echo
    const a = await ask({ key: delta.key, cert: delta.cert })
    assert.equal(a.json.device, null)
  })

  test('null: a certificate issued and never recorded', async () => {
    const p = phone('dev-foxtrot', false)
    assert.equal((await ask({ key: p.key, cert: p.cert })).json.device, null)
  })

  test('removing a device cuts it off at once on a connection already open (kept alive, socket reused)', async () => {
    const p = phone('dev-golf')
    const agent = new Agent({ keepAlive: true, maxSockets: 1 })
    try {
      const a = await ask({ key: p.key, cert: p.cert, agent })
      assert.equal(a.json.device, 'dev-golf')
      assert.equal(store.removePhone('dev-golf'), true)
      const b = await ask({ key: p.key, cert: p.cert, agent })
      assert.equal(b.reused, true, 'the second request went over the same connection')
      assert.equal(b.localPort, a.localPort)
      assert.equal(b.json.remotePort, a.json.remotePort, 'the server saw the same connection')
      assert.equal(b.json.device, null, 'the removed device')
    } finally {
      agent.destroy()
    }
  })

  test('a newer certificate recorded between two requests on one connection cuts the older off at once', async () => {
    const old = phone('dev-hotel')
    const agent = new Agent({ keepAlive: true, maxSockets: 1 })
    try {
      const a = await ask({ key: old.key, cert: old.cert, agent })
      assert.equal(a.json.device, 'dev-hotel')
      const key = ecKey(work)
      const newer = tls.issuePhoneCredential('dev-hotel', csrDer(work, key, 'dev-hotel').toString('base64'))
      store.setPhoneCredential('dev-hotel', newer.certFingerprint, newer.expiresAt)
      const b = await ask({ key: old.key, cert: old.cert, agent })
      assert.equal(b.reused, true, 'the same connection')
      assert.equal(b.json.remotePort, a.json.remotePort)
      assert.equal(b.json.device, null)
      // and the device record coming back to that certificate lets it in again: decided on every request
      store.setPhoneCredential('dev-hotel', old.certFingerprint, old.expiresAt)
      const c = await ask({ key: old.key, cert: old.cert, agent })
      assert.equal(c.reused, true)
      assert.equal(c.json.device, 'dev-hotel')
    } finally {
      agent.destroy()
    }
  })
})

describe('§6 lanDevice in the upgrade handler', () => {
  const firstMessage = (o: { key?: string; cert?: string }): Promise<{ device: string | null; serverFp: string }> =>
    new Promise((done, fail) => {
      let serverFp = ''
      const ws = new WebSocket(`wss://127.0.0.1:${port}/ws`, { rejectUnauthorized: false, key: o.key, cert: o.cert })
      ws.once('upgrade', (res: IncomingMessage) => {
        const x = (res.socket as TLSSocket).getPeerX509Certificate()
        serverFp = x ? sha256Hex(Buffer.from(x.raw)) : ''
      })
      ws.once('message', (data) => {
        ws.close()
        done({ ...JSON.parse(String(data)), serverFp })
      })
      ws.once('error', fail)
    })

  test('a WebSocket upgrade over TLS with the device’s certificate is the device', async () => {
    const p = phone('dev-india')
    const got = await firstMessage({ key: p.key, cert: p.cert })
    assert.equal(got.serverFp, fp)
    assert.equal(got.device, 'dev-india')
    assert.equal(rec.seen.at(-1)?.upgrade, true)
  })

  test('a WebSocket upgrade without a certificate is null', async () => {
    const got = await firstMessage({})
    assert.equal(got.device, null)
  })

  test('a WebSocket upgrade with a certificate this CA did not sign is null', async () => {
    const p = phone('dev-juliet')
    const got = await firstMessage({ key: p.key, cert: selfSigned(work, { path: p.keyPath, pem: p.key }, 'dev-juliet') })
    assert.equal(got.device, null)
  })
})

describe('§6 lanDevice of a socket that is not the listener’s', () => {
  test('a plain loopback connection to a server of the test’s own is null', async () => {
    phone('dev-kilo') // a device with a recorded certificate exists, so null is not for want of one
    let device: unknown = 'unset'
    const own = createHttpServer((req, res) => {
      device = lan.localnetPhone(req.socket)
      res.end('ok')
    })
    await new Promise<void>((done) => own.listen(0, '127.0.0.1', done))
    try {
      await new Promise<void>((done, fail) => {
        const r = httpRequest({ host: '127.0.0.1', port: (own.address() as AddressInfo).port, path: '/', agent: false }, (res) => {
          res.resume()
          res.on('end', done)
        })
        r.on('error', fail)
        r.end()
      })
      assert.equal(device, null)
    } finally {
      own.close()
    }
  })

  test('a TLS connection to a TLS server of the test’s own, with a recorded device certificate the CA signed, is null', async () => {
    const p = phone('dev-lima')
    const id = tls.serverKeys()!
    let device: unknown = 'unset'
    let authorized: unknown = 'unset'
    const own = createHttpsServer({ key: id.key, cert: id.cert, ca: id.ca, requestCert: true, rejectUnauthorized: false }, (req, res) => {
      authorized = (req.socket as TLSSocket).authorized
      device = lan.localnetPhone(req.socket)
      res.end('ok')
    })
    await new Promise<void>((done) => own.listen(0, '127.0.0.1', done))
    try {
      const a = await tlsCall({ port: (own.address() as AddressInfo).port, key: p.key, cert: p.cert })
      assert.equal(a.status, 200)
      assert.equal(authorized, true, 'the certificate did verify on that server')
      assert.equal(device, null)
    } finally {
      own.close()
    }
  })
})
