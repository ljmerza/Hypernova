// SPEC §5: device certificates (issueDeviceCert) from a phone's PKCS#10 request.
import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { createPublicKey, X509Certificate } from 'node:crypto'
import { mkdirSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'
import { csrDer, ecKey, rsaKey, sha256Hex } from './helpers/pki.ts'

const scratch = scratchDir('hn-lan-devicecert-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const tls = await import('../../src/tls.ts')
const { settings } = await import('../../src/store.ts')
settings.lanAccess = true

const work = join(scratch, 'phone')
mkdirSync(work)
after(() => rmSync(scratch, { recursive: true, force: true }))

const DAY = 24 * 3600 * 1000
const FILES = ['ca.crt', 'ca.key', 'server.crt', 'server.key']
const DEVICE = 'dev-4c1a9e2b'
const identity = tls.serverKeys()!
const caX = new X509Certificate(identity.caDer)
const deviceKey = ecKey(work)
const goodCsr = csrDer(work, deviceKey, DEVICE)

function assertBadCsr(what: string, deviceId: string, csrBase64: string): void {
  let issued: unknown = undefined
  assert.throws(
    () => {
      issued = tls.issuePhoneCredential(deviceId, csrBase64)
    },
    (e: unknown) => {
      assert.ok(e instanceof tls.CertFault, `${what}: a TlsError`)
      assert.equal(e.code, 'cert_request_wrong', `${what}: code`)
      return true
    },
    what,
  )
  assert.equal(issued, undefined, `${what}: nothing issued`)
}

describe('§5 issueDeviceCert', () => {
  test('a sound request gives a client certificate for CN=<id>, signed by the CA, valid about two years', () => {
    const before = Date.now()
    const got = tls.issuePhoneCredential(DEVICE, goodCsr.toString('base64'))
    const x = new X509Certificate(got.cert)
    assert.equal(x.subject, `CN=${DEVICE}`, 'subject exactly CN=<id>')
    assert.equal(x.issuer, caX.subject, 'issuer is the CA’s subject')
    assert.ok(x.checkIssued(caX), 'issued by the CA')
    assert.ok(x.verify(caX.publicKey), 'verifies with the CA’s public key')
    assert.ok(!x.verify(new X509Certificate(identity.cert).publicKey), 'not signed by the server key')
    assert.equal(x.ca, false, 'not a CA')
    assert.deepEqual(x.keyUsage, ['1.3.6.1.5.5.7.3.2'], 'extended key usage exactly client authentication')
    const requestKey = createPublicKey(deviceKey.pem).export({ type: 'spki', format: 'der' })
    assert.ok(x.publicKey.export({ type: 'spki', format: 'der' }).equals(requestKey), 'the request’s public key')
    const days = (x.validToDate.getTime() - before) / DAY
    assert.ok(days > 729 && days < 731, `valid ${days.toFixed(2)} days`)
    assert.ok(x.validFromDate.getTime() <= Date.now(), 'valid now')

    assert.ok(Buffer.isBuffer(got.cert) && Buffer.isBuffer(got.ca))
    assert.ok(got.ca.equals(identity.caDer), 'ca is the CA certificate (DER)')
    assert.equal(got.fingerprint, identity.fingerprint, 'fingerprint is the server’s')
    assert.equal(got.certFingerprint, sha256Hex(got.cert), 'certFingerprint is the new certificate’s')
    assert.equal(got.certFingerprint, tls.credentialFingerprint(got.cert))
    assert.equal(got.expiresAt, x.validToDate.getTime(), 'expiresAt is its end in epoch ms')
  })

  test('two requests for the same device give two different certificates', () => {
    const a = tls.issuePhoneCredential(DEVICE, goodCsr.toString('base64'))
    const b = tls.issuePhoneCredential(DEVICE, goodCsr.toString('base64'))
    assert.ok(!a.cert.equals(b.cert))
    assert.notEqual(a.certFingerprint, b.certFingerprint)
    assert.notEqual(new X509Certificate(a.cert).serialNumber, new X509Certificate(b.cert).serialNumber)
  })

  test('cert_request_wrong: a request whose subject names another device', () => {
    assertBadCsr('another device', DEVICE, csrDer(work, deviceKey, 'dev-someone-else').toString('base64'))
    assertBadCsr('a prefix of the id', DEVICE, csrDer(work, deviceKey, `${DEVICE}x`).toString('base64'))
  })

  test('cert_request_wrong: a key on another curve (P-384)', () => {
    assertBadCsr('P-384', DEVICE, csrDer(work, ecKey(work, 'secp384r1'), DEVICE).toString('base64'))
  })

  test('cert_request_wrong: an RSA key', () => {
    assertBadCsr('RSA', DEVICE, csrDer(work, rsaKey(work), DEVICE).toString('base64'))
  })

  test('cert_request_wrong: bytes that are not a request', () => {
    assertBadCsr('text', DEVICE, Buffer.from('this is certainly not a certificate request, just words').toString('base64'))
    assertBadCsr('not base64', DEVICE, '!!!! not base64 at all ????')
    assertBadCsr('a certificate instead of a request', DEVICE, identity.caDer.toString('base64'))
    assertBadCsr('a cut-off request', DEVICE, goodCsr.subarray(0, goodCsr.length - 10).toString('base64'))
  })

  test('cert_request_wrong: an empty string', () => {
    assertBadCsr('empty', DEVICE, '')
  })

  test('cert_request_wrong: a sound request with one byte of its signature changed', () => {
    const tampered = Buffer.from(goodCsr)
    tampered[tampered.length - 1] = tampered[tampered.length - 1]! ^ 0x01 // the last byte is the signature's
    assertBadCsr('tampered signature', DEVICE, tampered.toString('base64'))
    // and the untouched request still works, so it is the signature that was refused
    assert.equal(new X509Certificate(tls.issuePhoneCredential(DEVICE, goodCsr.toString('base64')).cert).subject, `CN=${DEVICE}`)
  })

  test('none of it leaves a file behind: TLS_DIR holds the four files', () => {
    assert.deepEqual(readdirSync(tls.CERT_HOME).sort(), FILES)
  })
})
