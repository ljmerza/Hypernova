import { randomBytes } from 'node:crypto'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type { PhoneRecord, LocalNetFacts, PairingHost } from '../../src/http/pairing.ts'

export type Logged = unknown[]
export type Dbg = { area: string; event: string; fields: Record<string, unknown> }
export type SentFile = { full: string; size: number; mtime: number; mime: string; download: boolean; name: string }

/** A stand-in host that records what it's told. Tests change its fields to set the scene. */
export type FakeHost = PairingHost & {
  clock: number
  dir: string
  envVars: Record<string, string>
  lan: LocalNetFacts | null
  fingerprint: string | null
  advertisedAddr: { address: string; port: number | null } | null
  blocked: Map<string, number>
  devices: PhoneRecord[]
  tokens: Map<string, string>
  secrets: string[]
  logs: Logged[]
  dbgs: Dbg[]
  broadcasts: object[]
  failed: string[]
  removed: string[]
  forgotten: string[]
  certs: Array<{ id: string; fp: string; expiresAt: number }>
  replacedCerts: Array<{ id: string; fp: string }>
  sent: SentFile[]
  issue: (deviceId: string, csr: string) => { cert: Buffer; ca: Buffer; fingerprint: string; certFingerprint: string; expiresAt: number }
  cleanup(): void
}

export class CertFault extends Error {
  code: 'no_tls' | 'bad_csr'
  constructor(code: 'no_tls' | 'bad_csr', message: string) {
    super(message)
    this.code = code
  }
}

export function fakeHost(): FakeHost {
  const dir = mkdtempSync(join(tmpdir(), 'pairing-test-'))
  const h: FakeHost = {
    clock: 1_800_000_000_000,
    dir,
    envVars: {},
    lan: null,
    fingerprint: null,
    advertisedAddr: null,
    blocked: new Map(),
    devices: [],
    tokens: new Map(),
    secrets: [],
    logs: [],
    dbgs: [],
    broadcasts: [],
    failed: [],
    removed: [],
    forgotten: [],
    certs: [],
    replacedCerts: [],
    sent: [],
    issue: () => ({ cert: Buffer.from('CERT'), ca: Buffer.from('CA'), fingerprint: 'SERVERFP', certFingerprint: 'DEVFP', expiresAt: 42 }),

    now: () => h.clock,
    apiPort: 7333,
    machine: 'Mac',
    machineName: () => 'Studio',
    serverId: () => 'srv-1',
    version: '9.9.9',
    releasesUrl: 'https://example.invalid/releases/latest',
    apkPlaces: { own: join(dir, 'own', 'Hypernova.apk'), bundled: join(dir, 'bundled', 'Hypernova.apk'), devDir: join(dir, 'dev') },
    env: name => h.envVars[name],
    randomToken: bytes => randomBytes(bytes).toString('base64url'),
    knownSecret: v => { h.secrets.push(v) },
    lanInfo: () => h.lan,
    serverFingerprint: () => h.fingerprint,
    advertised: () => h.advertisedAddr,
    pickLanAddress: addrs => addrs[0] ?? null,
    pairingAddresses: addrs => addrs.filter(a => !a.startsWith('169.254.')),
    lanOrigin: (address, port) => `https://${address.includes(':') ? `[${address}]` : address}:${port}`,
    plainIp: ip => (ip ?? '').replace(/^::ffff:/, ''),
    pairAllowed: ip => {
      const r = h.blocked.get(ip)
      return r === undefined ? { ok: true } : { ok: false, retryAfterSeconds: r }
    },
    pairFailed: ip => { h.failed.push(ip) },
    listDevices: () => h.devices.slice(),
    addDevice: (d, token) => { h.devices.push(d); h.tokens.set(d.id, token) },
    removeDevice: id => {
      h.removed.push(id)
      const i = h.devices.findIndex(d => d.id === id)
      if (i < 0) return false
      h.devices.splice(i, 1)
      return true
    },
    setDeviceCert: (id, fp, expiresAt) => { h.certs.push({ id, fp, expiresAt }) },
    forgetDevice: id => { h.forgotten.push(id) },
    certReplaced: (id, fp) => { h.replacedCerts.push({ id, fp }) },
    issueDeviceCert: (id, csr) => h.issue(id, csr),
    tlsRefusal: e => (e instanceof CertFault ? { code: e.code, message: e.message } : null),
    broadcast: msg => { h.broadcasts.push(msg) },
    sendFile: async (_req, res, f, download, name) => {
      h.sent.push({ ...f, download, name })
      res.statusCode = 200
      res.setHeader('content-type', f.mime)
      res.end('APK')
    },
    log: (...parts) => { h.logs.push(parts) },
    dbg: (area, event, fields) => { h.dbgs.push({ area, event, fields }) },
    cleanup: () => rmSync(dir, { recursive: true, force: true }),
  }
  return h
}
