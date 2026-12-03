// The server's own certificate, its device certificate authority, and the device certificates it signs for phones.
// Certificates are built here as DER with node:crypto (no external program runs), and every result is checked
// with Node's own X509Certificate before it is used or handed out.
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, randomBytes, sign, verify, X509Certificate } from 'node:crypto'
import type { KeyObject } from 'node:crypto'
import { chmodSync, existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { MACHINE } from './platform.ts'
import { STATE_DIR, log } from './util.ts'
import { identity } from './store.ts'
import {
  OID,
  SIGNATURE_HASH,
  bitString,
  certificateParts,
  childrenOf,
  commonNameName,
  decodeOid,
  expectTag,
  explicit,
  extension,
  oid,
  parseDer,
  seq,
  smallInteger,
  soleCommonName,
  time,
  unsignedInteger,
  boolTrue,
  octetString,
} from './tls-der.ts'
import type { DerNode } from './tls-der.ts'

export const CERT_HOME: string = join(STATE_DIR, 'tls')

export type ServerKeys = {
  key: string
  cert: string
  ca: string
  caDer: Buffer
  fingerprint: string
}

export class CertFault extends Error {
  code: 'cert_request_wrong' | 'needs_https'
  constructor(code: 'cert_request_wrong' | 'needs_https', message: string) {
    super(message)
    this.name = 'TlsError'
    this.code = code
  }
}

export const credentialFingerprint = (der: Buffer): string => createHash('sha256').update(der).digest('hex')

/** expiresAt: when the device certificate runs out (epoch ms). */
export type IssuedCredential = { cert: Buffer; ca: Buffer; fingerprint: string; certFingerprint: string; expiresAt: number }

const DAY = 24 * 60 * 60 * 1000
const SERVER_DAYS = 3650
const CA_DAYS = 3650
const DEVICE_DAYS = 730

// ---------------------------------------------------------------------------------------------------------------
// Building certificates

type CertSpec = {
  issuer: Buffer // the issuer's Name, DER
  subject: Buffer // the subject's Name, DER
  spki: Buffer // the subject's SubjectPublicKeyInfo, DER
  days: number
  extensions: Buffer[]
  signer: KeyObject // an EC key: the signature is ECDSA with SHA-256
}

/** A positive serial from 16 random bytes. */
function serialNumber(): Buffer {
  for (;;) {
    const bytes = randomBytes(16)
    if (bytes.some((b) => b !== 0)) return unsignedInteger(bytes)
  }
}

function buildCertificate(spec: CertSpec): Buffer {
  const now = Math.floor(Date.now() / 1000) * 1000
  const algorithm = seq(oid(OID.ecdsaSha256))
  const tbs = seq(
    explicit(0, smallInteger(2)), // X.509 v3
    serialNumber(),
    algorithm,
    spec.issuer,
    seq(time(new Date(now)), time(new Date(now + spec.days * DAY))),
    spec.subject,
    spec.spki,
    explicit(3, seq(...spec.extensions)),
  )
  const signature = sign('sha256', tbs, spec.signer) // DER-encoded ECDSA signature
  return seq(tbs, algorithm, bitString(signature))
}

const basicConstraints = (ca: boolean): Buffer =>
  extension(OID.basicConstraints, true, ca ? seq(boolTrue(), smallInteger(0)) : seq())
/** digitalSignature (bit 0) */
const KU_DIGITAL_SIGNATURE = Buffer.from([0x03, 0x02, 0x07, 0x80])
/** keyCertSign (bit 5) and cRLSign (bit 6) */
const KU_CERT_AND_CRL_SIGN = Buffer.from([0x03, 0x02, 0x01, 0x06])
const keyUsage = (bits: Buffer): Buffer => extension(OID.keyUsage, true, bits)
const extKeyUsage = (purpose: string): Buffer => extension(OID.extKeyUsage, false, seq(oid(purpose)))

/** The usual key identifier: SHA-1 of the subjectPublicKey bits. */
function subjectKeyIdentifier(spki: Buffer): Buffer {
  const parts = childrenOf(parseDer(spki))
  const bits = expectTag(parts[1], 0x03, 'a public key bit string')
  return extension(OID.subjectKeyIdentifier, false, octetString(createHash('sha1').update(bits.content.subarray(1)).digest()))
}

function freshEcKey(): { keyPem: string; key: KeyObject; spki: Buffer } {
  const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' })
  return {
    keyPem: privateKey.export({ type: 'sec1', format: 'pem' }) as string,
    key: privateKey,
    spki: publicKey.export({ type: 'spki', format: 'der' }),
  }
}

// ---------------------------------------------------------------------------------------------------------------
// The four files

/** Writes a file whole with mode 0600 (through a temporary name, so a crash never leaves half a file). */
function writePrivate(path: string, text: string): void {
  const tmp = `${path}.${process.pid}.tmp`
  try {
    writeFileSync(tmp, text, { mode: 0o600, flag: 'w' })
    chmodSync(tmp, 0o600)
    renameSync(tmp, path)
  } finally {
    rmSync(tmp, { force: true })
  }
}

type Pair = { keyPem: string; key: KeyObject; cert: X509Certificate }

/** Reads a key and its certificate, making both anew when either file is missing. */
function loadPair(keyFile: string, certFile: string, make: () => { keyPem: string; certDer: Buffer }, made: string): Pair {
  const keyPath = join(CERT_HOME, keyFile)
  const certPath = join(CERT_HOME, certFile)
  if (!existsSync(keyPath) || !existsSync(certPath)) {
    const fresh = make()
    const pem = new X509Certificate(fresh.certDer).toString()
    writePrivate(keyPath, fresh.keyPem)
    writePrivate(certPath, pem)
    log(made)
  }
  chmodSync(keyPath, 0o600)
  chmodSync(certPath, 0o600)
  const keyPem = readFileSync(keyPath, 'utf8')
  const key = createPrivateKey(keyPem)
  const cert = new X509Certificate(readFileSync(certPath))
  if (!cert.checkPrivateKey(key)) throw new Error(`${certFile} does not match ${keyFile}`)
  return { keyPem, key, cert }
}

function makeServerPair(): { keyPem: string; certDer: Buffer } {
  const k = freshEcKey()
  const name = commonNameName(`Hypernova ${identity.id}`)
  const certDer = buildCertificate({
    issuer: name,
    subject: name,
    spki: k.spki,
    days: SERVER_DAYS,
    extensions: [basicConstraints(false), keyUsage(KU_DIGITAL_SIGNATURE), extKeyUsage(OID.serverAuth)],
    signer: k.key,
  })
  return { keyPem: k.keyPem, certDer }
}

function makeCaPair(): { keyPem: string; certDer: Buffer } {
  const k = freshEcKey()
  const name = commonNameName(`Hypernova device CA ${identity.id}`)
  const certDer = buildCertificate({
    issuer: name,
    subject: name,
    spki: k.spki,
    days: CA_DAYS,
    extensions: [basicConstraints(true), keyUsage(KU_CERT_AND_CRL_SIGN)],
    signer: k.key,
  })
  return { keyPem: k.keyPem, certDer }
}

type Loaded = { identity: ServerKeys; ca: Pair; caSubject: Buffer }

/** undefined: not worked out yet; null: no certificates for this process's life. */
let loaded: Loaded | null | undefined

function load(): Loaded | null {
  if (loaded !== undefined) return loaded
  try {
    mkdirSync(CERT_HOME, { recursive: true, mode: 0o700 })
    chmodSync(CERT_HOME, 0o700)
    const server = loadPair('server.key', 'server.crt', makeServerPair, 'tls: made the server certificate')
    const ca = loadPair('ca.key', 'ca.crt', makeCaPair, 'tls: made the device CA')
    if (!ca.cert.ca) throw new Error('ca.crt is not a certificate authority')
    const caDer = Buffer.from(ca.cert.raw)
    loaded = {
      identity: {
        key: server.keyPem,
        cert: server.cert.toString(),
        ca: ca.cert.toString(),
        caDer,
        fingerprint: credentialFingerprint(Buffer.from(server.cert.raw)),
      },
      ca,
      caSubject: Buffer.from(certificateParts(caDer).subject.raw),
    }
  } catch (e) {
    log('tls: no certificates, so no LAN listener', e)
    loaded = null
  }
  return loaded
}

export function serverKeys(): ServerKeys | null {
  return load()?.identity ?? null
}

// ---------------------------------------------------------------------------------------------------------------
// Device certificates

const CERT_TEXT = {
  noTls: (): string => `This ${MACHINE} has no certificates for the local network.`,
  notDer: 'Send the certificate request as base64 DER.',
  invalid: 'That certificate request is not valid.',
  subject: 'The request’s subject must be CN=<your device id>.',
  key: 'The key must be EC P-256.',
  made: 'The certificate could not be made.',
  failed: 'That certificate request could not be signed.',
} as const

type Request = { subject: DerNode; publicKey: KeyObject }

/** A PKCS#10 request whose own signature verifies with the key it carries, or null. */
function readRequest(der: Buffer): Request | null {
  try {
    const root = expectTag(parseDer(der), 0x30, 'a request')
    const top = childrenOf(root)
    if (top.length !== 3) return null
    const info = expectTag(top[0], 0x30, 'certificationRequestInfo')
    const algorithm = expectTag(top[1], 0x30, 'a signature algorithm')
    const signature = expectTag(top[2], 0x03, 'a signature')
    const fields = childrenOf(info)
    if (fields.length !== 4) return null
    const version = expectTag(fields[0], 0x02, 'a version')
    if (version.content.length !== 1 || version.content[0] !== 0) return null
    const subject = expectTag(fields[1], 0x30, 'a subject')
    const spki = expectTag(fields[2], 0x30, 'a public key')
    expectTag(fields[3], 0xa0, 'attributes')
    const algOid = decodeOid(expectTag(childrenOf(algorithm)[0], 0x06, 'an algorithm'))
    if (!Object.hasOwn(SIGNATURE_HASH, algOid)) return null
    const hash = SIGNATURE_HASH[algOid]!
    if (signature.content.length < 2 || signature.content[0] !== 0) return null
    const publicKey = createPublicKey({ key: Buffer.from(spki.raw), format: 'der', type: 'spki' })
    if (!verify(hash, info.raw, publicKey, signature.content.subarray(1))) return null
    return { subject, publicKey }
  } catch {
    return null
  }
}

function isP256(key: KeyObject): boolean {
  return key.asymmetricKeyType === 'ec' && key.asymmetricKeyDetails?.namedCurve === 'prime256v1'
}

export function issuePhoneCredential(deviceId: string, csrBase64: string): IssuedCredential {
  const state = load()
  if (!state) throw new CertFault('needs_https', CERT_TEXT.noTls())
  try {
    const der = Buffer.from(String(csrBase64 ?? ''), 'base64')
    if (der.length < 64 || der.length > 8192 || der[0] !== 0x30) throw new CertFault('cert_request_wrong', CERT_TEXT.notDer)
    const request = readRequest(der)
    if (!request) throw new CertFault('cert_request_wrong', CERT_TEXT.invalid)
    const id = typeof deviceId === 'string' ? deviceId : ''
    if (id === '' || soleCommonName(request.subject) !== id) throw new CertFault('cert_request_wrong', CERT_TEXT.subject)
    if (!isP256(request.publicKey)) throw new CertFault('cert_request_wrong', CERT_TEXT.key)

    const spki = request.publicKey.export({ type: 'spki', format: 'der' })
    const certDer = buildCertificate({
      issuer: state.caSubject,
      subject: commonNameName(id),
      spki,
      days: DEVICE_DAYS,
      extensions: [
        basicConstraints(false),
        keyUsage(KU_DIGITAL_SIGNATURE),
        extKeyUsage(OID.clientAuth),
        subjectKeyIdentifier(spki),
      ],
      signer: state.ca.key,
    })
    const made = new X509Certificate(certDer)
    const madeName = soleCommonName(certificateParts(certDer).subject)
    if (!made.verify(state.ca.cert.publicKey) || !made.checkIssued(state.ca.cert) || madeName !== id) {
      throw new CertFault('cert_request_wrong', CERT_TEXT.made)
    }
    return {
      cert: certDer,
      ca: Buffer.from(state.identity.caDer),
      fingerprint: state.identity.fingerprint,
      certFingerprint: credentialFingerprint(certDer),
      expiresAt: made.validToDate.getTime(),
    }
  } catch (e) {
    if (e instanceof CertFault) throw e
    log('tls: device certificate request refused', e instanceof Error ? e.message : String(e))
    throw new CertFault('cert_request_wrong', CERT_TEXT.failed)
  }
}
