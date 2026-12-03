// SPEC §4: the server's certificate and device CA (serverIdentity), made on first use in TLS_DIR.
import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash, createPrivateKey, X509Certificate } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'

const scratch = scratchDir('hn-lan-servercert-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const tls = await import('../../src/tls.ts')
const { identity, settings } = await import('../../src/store.ts')
settings.lanAccess = true

after(() => rmSync(scratch, { recursive: true, force: true }))

const FILES = ['ca.crt', 'ca.key', 'server.crt', 'server.key']
const YEAR = 365.25 * 24 * 3600 * 1000
const sha256 = (b: Buffer): string => createHash('sha256').update(b).digest('hex')

// What the folder looked like before anything asked, and the first identity.
const existedBefore = existsSync(tls.CERT_HOME)
const first = tls.serverKeys()

describe('§4 serverIdentity', () => {
  test('TLS_DIR is <HYPERNOVA_SUPPORT>/tls', () => {
    assert.equal(tls.CERT_HOME, join(scratch, 'support', 'tls'))
  })

  test('on first use it makes server.key, server.crt, ca.key and ca.crt, each 0600, in a 0700 folder', () => {
    assert.equal(existedBefore, false, 'nothing there before first use')
    assert.ok(first, 'an identity')
    assert.deepEqual(readdirSync(tls.CERT_HOME).sort(), FILES)
    assert.equal(statSync(tls.CERT_HOME).mode & 0o777, 0o700, 'folder mode')
    for (const f of FILES) assert.equal(statSync(join(tls.CERT_HOME, f)).mode & 0o777, 0o600, `${f} mode`)
  })

  test('fingerprint is the lowercase hex SHA-256 of the server certificate’s DER; certFingerprint agrees', () => {
    const id = first!
    assert.match(id.fingerprint, /^[0-9a-f]{64}$/)
    const der = Buffer.from(new X509Certificate(id.cert).raw)
    assert.equal(id.fingerprint, sha256(der))
    assert.equal(tls.credentialFingerprint(der), id.fingerprint)
    const onDisk = Buffer.from(new X509Certificate(readFileSync(join(tls.CERT_HOME, 'server.crt'))).raw)
    assert.equal(sha256(onDisk), id.fingerprint, 'the certificate on disk is the one fingerprinted')
    assert.equal(tls.credentialFingerprint(id.caDer), sha256(id.caDer))
  })

  test('the server certificate: EC P-256, self-signed, CN "Hypernova <identity.id>", valid about 10 years', () => {
    const x = new X509Certificate(first!.cert)
    assert.equal(x.publicKey.asymmetricKeyType, 'ec')
    assert.equal(x.publicKey.asymmetricKeyDetails?.namedCurve, 'prime256v1')
    assert.equal(x.issuer, x.subject, 'issuer is subject')
    assert.ok(x.verify(x.publicKey), 'signed by its own key')
    assert.equal(x.subject, `CN=Hypernova ${identity.id}`)
    assert.equal(x.ca, false, 'the server certificate is not a CA')
    assert.ok(x.checkPrivateKey(createPrivateKey(first!.key)), 'key matches the certificate')
    const left = x.validToDate.getTime() - Date.now()
    assert.ok(left > 9.9 * YEAR, `${(left / YEAR).toFixed(2)} years left`)
    assert.ok(left < 10.1 * YEAR, `${(left / YEAR).toFixed(2)} years left`)
    assert.ok(x.validFromDate.getTime() <= Date.now(), 'already valid')
  })

  test('the CA certificate: a certificate authority, EC P-256; ca (PEM) and caDer are the same certificate', () => {
    const id = first!
    const x = new X509Certificate(id.ca)
    assert.equal(x.ca, true)
    assert.equal(x.publicKey.asymmetricKeyType, 'ec')
    assert.equal(x.publicKey.asymmetricKeyDetails?.namedCurve, 'prime256v1')
    assert.ok(Buffer.isBuffer(id.caDer))
    assert.ok(Buffer.from(x.raw).equals(id.caDer), 'ca and caDer are one certificate')
    assert.ok(x.verify(x.publicKey), 'self-signed root')
    assert.notEqual(sha256(id.caDer), id.fingerprint, 'the CA is not the server certificate')
    const onDisk = Buffer.from(new X509Certificate(readFileSync(join(tls.CERT_HOME, 'ca.crt'))).raw)
    assert.ok(onDisk.equals(id.caDer))
  })

  test('asked again it gives the same identity and leaves the files byte for byte as they were', () => {
    const before = new Map(FILES.map((f) => [f, readFileSync(join(tls.CERT_HOME, f))]))
    const mtimes = new Map(FILES.map((f) => [f, statSync(join(tls.CERT_HOME, f)).mtimeMs]))
    const again = tls.serverKeys()
    assert.ok(again)
    assert.equal(again.key, first!.key)
    assert.equal(again.cert, first!.cert)
    assert.equal(again.ca, first!.ca)
    assert.ok(again.caDer.equals(first!.caDer))
    assert.equal(again.fingerprint, first!.fingerprint)
    assert.deepEqual(readdirSync(tls.CERT_HOME).sort(), FILES)
    for (const f of FILES) {
      assert.ok(readFileSync(join(tls.CERT_HOME, f)).equals(before.get(f)!), `${f} unchanged`)
      assert.equal(statSync(join(tls.CERT_HOME, f)).mtimeMs, mtimes.get(f), `${f} not rewritten`)
    }
  })
})
