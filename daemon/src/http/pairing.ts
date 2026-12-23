import type { IncomingMessage, ServerResponse } from 'node:http'
import { Refusal, answer, publicBase } from './kit.ts'
import type { Exchange, Route } from './kit.ts'
import { CodeStore, codeStores } from './pairing-codes.ts'
import { HashCache, locateApk, readAppInfo } from './pairing-apk.ts'
import type { ApkFile } from './pairing-apk.ts'
import { downloadPage, noApkPage, enrolPage } from './pairing-html.ts'

export type PhoneRecord = { id: string; name: string; model: string; createdAt: number; lastSeenAt: number; appVersion?: string; client?: string; installId?: string; [k: string]: unknown }
export type LocalNetFacts = { port: number; addresses: string[]; fingerprint: string }

export type PairingHost = {
  now(): number
  apiPort: number
  machine: string
  machineName(): string
  serverId(): string
  version: string
  releasesUrl: string
  /** Where the APK may be, in this order: the server's own copy, the copy bundled with the server, and a development checkout's folder of builds. */
  apkPlaces: { own: string; bundled: string; devDir: string }
  env(name: string): string | undefined
  randomToken(bytes: number): string
  knownSecret(value: string): void
  lanInfo(): LocalNetFacts | null
  serverFingerprint(): string | null
  advertised(): { address: string; port: number | null } | null
  pickLanAddress(addresses: string[]): string | null
  pairingAddresses(addresses: string[]): string[]
  lanOrigin(address: string, port: number): string
  plainIp(ip: string | undefined): string
  pairAllowed(ip: string): { ok: true } | { ok: false; retryAfterSeconds: number }
  pairFailed(ip: string): void
  listDevices(): PhoneRecord[]
  addDevice(d: PhoneRecord, token: string): void
  removeDevice(id: string): boolean
  setDeviceCert(id: string, certFingerprint: string, expiresAt: number): void
  forgetDevice(id: string): void
  certReplaced(id: string, certFingerprint: string): void
  /** A device certificate from the phone's request (base64 DER). Throws when it can't; tlsRefusal tells which of those are refusals. */
  issueDeviceCert(deviceId: string, csr: string): { cert: Buffer; ca: Buffer; fingerprint: string; certFingerprint: string; expiresAt: number }
  tlsRefusal(e: unknown): { code: 'no_tls' | 'bad_csr'; message: string } | null
  broadcast(msg: object): void
  /** Answers with a file, with ranges (206) and the given download name. */
  sendFile(req: IncomingMessage, res: ServerResponse, f: { full: string; size: number; mtime: number; mime: string }, download: boolean, name: string): Promise<void>
  log(...parts: unknown[]): void
  dbg(area: string, event: string, fields: Record<string, unknown>): void
}

export type PairingStarted = { code: string; link: string; appLink: string; webLink: string; expiresAt: number; url: string; download: string }
export type AppInfo = { versionCode: number; versionName: string }
export type ApkInfo = { sha256: string; size: number; versionCode: number | null; versionName: string | null }
export type DownloadTarget = { url: string; local: boolean; trusted: boolean }
export type Pairing = {
  startPairing(dev?: boolean): Promise<PairingStarted>
  cancelPairing(code?: string | null): number
  downloadUrl(base: string): string
  downloadTarget(base: string): DownloadTarget
  appInfo(): AppInfo | null
  announceApp(): void
  apkInfo(): ApkInfo | null
  /** Records the app offered now and looks every 5 s for a change (announceApp); the timer doesn't keep the process alive. Returns its stop. */
  watchApp(): () => void
  open: Route
  paired: Route
  local: Route
}

/** "ab12 cd34 ef": a hex string in groups of four, one space between groups, no space at the ends. */
export function spacedHex(hex: string): string {
  const groups: string[] = []
  for (let i = 0; i < hex.length; i += 4) groups.push(hex.slice(i, i + 4))
  return groups.join(' ')
}

const enc = encodeURIComponent
const REFUSED_LOG_GAP_MS = 10_000
const WATCH_EVERY_MS = 5_000
const APK_MIME = 'application/vnd.android.package-archive'
const CLIENT_RE = /^[a-z][a-z0-9-]{0,23}$/
const INSTALL_ID_RE = /^[A-Za-z0-9_-]{8,64}$/
const DEVICE_ID_PATH_RE = /^\/local\/devices\/([A-Za-z0-9_-]+)$/

/** A body value as text: missing (undefined/null) gives `missing`. */
function text(v: unknown, missing: string): string {
  if (v === undefined || v === null) return missing
  return typeof v === 'string' ? v : String(v)
}

/** The first `n` characters (whole code points, so a cut never splits a surrogate pair). */
function cut(s: string, n: number): string {
  const chars = Array.from(s)
  return chars.length <= n ? s : chars.slice(0, n).join('')
}

function asObject(v: unknown): Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {}
}

function html(res: ServerResponse, status: number, body: string): void {
  res.statusCode = status
  res.setHeader('content-type', 'text/html; charset=utf-8')
  res.setHeader('cache-control', 'no-store')
  res.setHeader('referrer-policy', 'no-referrer')
  res.setHeader('x-content-type-options', 'nosniff')
  res.end(body)
}

/** The live feed's app offer (`{topic:"latest_apk.changed"}`): the wire's names for what AppInfo holds. */
type AppOffer = { build: number; release: string }

function appOffer(info: AppInfo | null): AppOffer | null {
  return info ? { build: info.versionCode, release: info.versionName } : null
}

/** The kit's body refusals under the wire's codes, for the /api/… routes (the kit itself is shared and unchanged). */
const KIT_BODY_CODES: Record<string, string> = { bad_json: 'unparsable_text', too_large: 'oversized', aborted: 'called_off' }

async function apiBody(call: Exchange): Promise<Record<string, unknown>> {
  try {
    return asObject(await call.body())
  } catch (e) {
    const renamed = e instanceof Refusal ? KIT_BODY_CODES[e.code] : undefined
    if (e instanceof Refusal && renamed !== undefined) throw new Refusal(e.status, renamed, e.message, e.extra)
    throw e
  }
}

function notFound(): Refusal {
  return new Refusal(404, 'not_found', 'Unknown endpoint.')
}

function builtAt(mtime: number): string {
  return new Date(mtime).toLocaleString('en-GB', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
}

export function openPairing(host: PairingHost): Pairing {
  // Host fields are read when needed, never here (the server's modules load in a circle).
  const codes = new CodeStore(() => host.now())
  const hashes = new HashCache()
  let lastRefusedLog: number | null = null
  let announced: string | undefined

  /** The server's own link extras, read now: fp, then (listener on) lan and lp. */
  function extras(): string {
    const lan = host.lanInfo()
    const fp = lan ? lan.fingerprint : host.serverFingerprint()
    let s = fp ? `&fp=${fp}` : ''
    if (lan) s += `&lan=${host.pairingAddresses(lan.addresses).map(a => enc(a)).join(',')}&lp=${lan.port}`
    return s
  }

  function emulatorBase(): string {
    return `http://10.0.2.2:${host.apiPort}`
  }

  async function startPairing(dev: boolean = false): Promise<PairingStarted> {
    const code = host.randomToken(16)
    host.knownSecret(code)
    const expiresAt = codes.add(code)
    host.dbg('pair', 'code-shown', { dev })

    let origin: string | null = null
    const lan = host.lanInfo()
    if (!dev && lan) {
      const address = host.pickLanAddress(host.pairingAddresses(lan.addresses))
      if (address) origin = host.lanOrigin(address, lan.port)
    }
    const url = origin ?? emulatorBase()
    const name = enc(host.machineName())
    const ex = extras()
    const appLink = `nebrio://pair?v=1&u=${enc(url)}&c=${code}&n=${name}${ex}`
    const webLink = `${origin ?? url}/pair?c=${code}&n=${name}${ex}`
    return {
      code,
      link: origin ? webLink : appLink,
      appLink,
      webLink,
      expiresAt,
      url,
      download: downloadUrl(emulatorBase()),
    }
  }

  function cancelPairing(code?: string | null): number {
    return codes.cancel(code)
  }

  function downloadTarget(base: string): DownloadTarget {
    const published = host.env('NEBRIO_APK_URL')
    if (published) return { url: published, local: false, trusted: true }
    const https = base.startsWith('https://')
    if (!https) {
      const lan = host.lanInfo()
      if (lan) {
        const a = host.pickLanAddress(lan.addresses)
        if (a) {
          const h = a.includes(':') ? `[${a}]` : a
          return { url: `https://${h}:${lan.port}/download/android`, local: true, trusted: false }
        }
      }
    }
    return { url: `${base}/download/android`, local: false, trusted: https }
  }

  function downloadUrl(base: string): string {
    return downloadTarget(base).url
  }

  function apk(): ApkFile | null {
    return locateApk(host.apkPlaces, !!host.env('NEBRIO_NO_DEV_APK'))
  }

  function appInfoOf(f: ApkFile | null): AppInfo | null {
    return f ? readAppInfo(f.full) : null
  }

  function appInfo(): AppInfo | null {
    return appInfoOf(apk())
  }

  function apkInfo(): ApkInfo | null {
    const f = apk()
    if (!f) return null
    const info = appInfoOf(f)
    return { sha256: hashes.get(f), size: f.size, versionCode: info?.versionCode ?? null, versionName: info?.versionName ?? null }
  }

  function announceApp(): void {
    const info = appInfo()
    const now = JSON.stringify(info)
    if (now === announced) return
    announced = now
    host.broadcast({ topic: 'latest_apk.changed', latestApk: appOffer(info) })
  }

  function watchApp(): () => void {
    announced = JSON.stringify(appInfo())
    const timer = setInterval(() => {
      try {
        announceApp()
      } catch (e) {
        host.log('app watch failed', e instanceof Error ? e.message : String(e))
      }
    }, WATCH_EVERY_MS)
    timer.unref()
    return () => clearInterval(timer)
  }

  function refused(source: string, why: string): void {
    host.dbg('pair', 'refused', { ip: source, reason: why.replace(/\s+/g, '_') })
    const now = host.now()
    if (lastRefusedLog === null || now - lastRefusedLog >= REFUSED_LOG_GAP_MS) {
      lastRefusedLog = now
      host.log(`pairing from ${source} refused: ${why}`)
    }
  }

  async function pair(call: Exchange): Promise<void> {
    const body = await apiBody(call)
    const source = host.plainIp(call.req.socket.remoteAddress)
    if (call.lan) {
      if (!codes.anyLive()) {
        refused(source, 'no code is being shown')
        throw new Refusal(403, 'linking_off', `No pairing code is being shown on the ${host.machine}.`)
      }
      const allowed = host.pairAllowed(source)
      if (!allowed.ok) {
        refused(source, 'too many wrong codes')
        throw new Refusal(429, 'attempts_used_up', 'Too many wrong codes from this device. Try again later.', { waitSeconds: allowed.retryAfterSeconds })
      }
    }
    const code = text(body.passcode, '')
    // Taking the code ends it, so two racing requests with one code can't both pair.
    if (!codes.take(code)) {
      if (call.lan) {
        host.pairFailed(source)
        refused(source, 'a wrong or used code')
      }
      throw new Refusal(403, 'pairing_code_spent', `This pairing code has expired or was already used. Show a new one on your ${host.machine}.`)
    }

    const token = host.randomToken(32)
    const deviceId = host.randomToken(8)
    // The body's `appKind` (wire row `client` → `appKind`); the device record keeps `client`. An old `client` is not read.
    const client = typeof body.appKind === 'string' && CLIENT_RE.test(body.appKind) ? body.appKind : undefined
    const appVersion = typeof body.appRelease === 'string' ? cut(body.appRelease, 40) : undefined
    const installId = typeof body.appCopyRef === 'string' && INSTALL_ID_RE.test(body.appCopyRef) ? body.appCopyRef : undefined

    let replaced = 0
    if (installId !== undefined) {
      for (const d of host.listDevices()) {
        const dClient = typeof d.client === 'string' ? d.client : undefined
        if (d.installId === installId && dClient === client) {
          host.removeDevice(d.id)
          host.forgetDevice(d.id)
          replaced++
        }
      }
    }

    const now = host.now()
    const device: PhoneRecord = {
      id: deviceId,
      name: cut(text(body.phoneName, 'Phone'), 60),
      model: cut(text(body.llm, ''), 60),
      createdAt: now,
      lastSeenAt: now,
      appVersion,
    }
    if (client !== undefined) device.client = client
    if (installId !== undefined) device.installId = installId
    host.addDevice(device, token)

    host.log('paired', body.phoneName, body.llm, client ?? '', replaced > 0 ? `(in place of ${replaced})` : '')
    host.dbg('pair', 'paired', { device: deviceId, client, replaced, via: call.lan ? 'lan' : 'api' })
    host.broadcast({ topic: 'phones.changed' })
    answer(call.res, 200, { secret: token, phoneRef: deviceId, computer: { ref: host.serverId(), handle: host.machineName() } })
  }

  function pairingPage(call: Exchange): void {
    const code = call.url.searchParams.get('c') ?? ''
    const live = codes.isLive(code)
    let base: string
    if (call.lan) {
      if (!live) throw notFound()
      // From the socket or the owner's own setting, never from a request header.
      const address = host.advertised()?.address || host.plainIp(call.req.socket.localAddress)
      const port = host.lanInfo()?.port
      if (!address || !port) throw notFound()
      base = host.lanOrigin(address, port)
    } else {
      base = publicBase(call.req, host.apiPort)
    }
    const name = call.url.searchParams.get('n') || host.machineName()
    const ex = live ? extras() : ''
    const q = `pair?v=1&u=${enc(base)}&c=${enc(code)}&n=${enc(name)}${ex}`
    const download = `${base}/download/android`
    const intentTo = (fallback: string): string => `intent://${q}#Intent;scheme=nebrio;package=io.github.ljmerza.nebrio;S.browser_fallback_url=${enc(fallback)};end`
    const again = `${base}/pair?c=${enc(code)}&n=${enc(name)}&stay=1`
    html(call.res, 200, enrolPage({
      name,
      appLink: `nebrio://${q}`,
      intentLink: intentTo(download),
      autoLink: call.url.searchParams.get('stay') === '1' ? null : intentTo(again),
      downloadLink: download,
    }))
  }

  function downloadAndroid(call: Exchange): void {
    const f = apk()
    if (!f) {
      html(call.res, 404, noApkPage(host.releasesUrl))
      return
    }
    const info = appInfoOf(f)
    const version = info ? `Version ${info.versionName} (${info.versionCode})` : `Version ${host.version}`
    const sha = hashes.get(f)
    html(call.res, 200, downloadPage({
      versionLine: `${version} · ${builtAt(f.mtime)} · ${(f.size / 1048576).toFixed(1)} MB`,
      sha256: sha,
      groupedSha: spacedHex(sha),
    }))
  }

  async function sendApk(call: Exchange): Promise<void> {
    const f = apk()
    if (!f) {
      answer(call.res, 404, { error: { code: 'no_apk', message: `The Android app isn’t on this computer: get nebrio-client-<tag>-android.apk from ${host.releasesUrl}` } })
      return
    }
    await host.sendFile(call.req, call.res, { full: f.full, size: f.size, mtime: f.mtime, mime: APK_MIME }, true, 'Nebrio.apk')
  }

  const open: Route = async call => {
    if (call.path === '/api/link-phone' && call.method === 'POST') {
      await pair(call)
      return true
    }
    if (call.path === '/download/android') {
      downloadAndroid(call)
      return true
    }
    if (call.path === '/download/android/Nebrio.apk') {
      await sendApk(call)
      return true
    }
    if (call.path === '/pair' && call.method === 'GET') {
      pairingPage(call)
      return true
    }
    return false
  }

  const paired: Route = async call => {
    if (call.path === '/api/phones/certificate' && call.method === 'POST') {
      const deviceId = call.deviceId
      if (!deviceId) throw new Refusal(401, 'not_signed', 'Only a paired phone can ask for a device certificate.')
      const body = await apiBody(call)
      const csr = text(body.certRequest, '')
      let issued: ReturnType<PairingHost['issueDeviceCert']>
      try {
        issued = host.issueDeviceCert(deviceId, csr)
      } catch (e) {
        const r = host.tlsRefusal(e)
        if (r && r.code === 'no_tls') throw new Refusal(503, 'needs_https', r.message)
        if (r && r.code === 'bad_csr') throw new Refusal(400, 'cert_request_wrong', r.message)
        throw e
      }
      host.setDeviceCert(deviceId, issued.certFingerprint, issued.expiresAt)
      host.certReplaced(deviceId, issued.certFingerprint)
      host.log('device certificate issued', deviceId)
      host.dbg('pair', 'cert-issued', { device: deviceId, fp: issued.certFingerprint })
      answer(call.res, 200, { certificate: issued.cert.toString('base64'), authority: issued.ca.toString('base64'), certHash: issued.fingerprint })
      return true
    }
    if (call.path === '/api/phones/self' && call.method === 'DELETE') {
      const deviceId = call.deviceId
      if (deviceId) {
        host.removeDevice(deviceId)
        host.forgetDevice(deviceId)
      }
      answer(call.res, 200, { success: true })
      return true
    }
    return false
  }

  const local: Route = async call => {
    if (call.path === '/local/pair/start' && call.method === 'POST') {
      answer(call.res, 200, await startPairing(call.url.searchParams.has('dev')))
      return true
    }
    if (call.path === '/local/pair/cancel' && call.method === 'POST') {
      const body = asObject(await call.body())
      const cancelled = cancelPairing(typeof body.code === 'string' ? body.code : null)
      answer(call.res, 200, { ok: true, cancelled })
      return true
    }
    if (call.path === '/local/devices') {
      answer(call.res, 200, { devices: host.listDevices() })
      return true
    }
    const m = call.method === 'DELETE' ? DEVICE_ID_PATH_RE.exec(call.path) : null
    if (m) {
      const id = m[1]!
      const ok = host.removeDevice(id)
      host.forgetDevice(id)
      answer(call.res, 200, { ok })
      return true
    }
    return false
  }

  const pairing: Pairing = {
    startPairing,
    cancelPairing,
    downloadUrl,
    downloadTarget,
    appInfo,
    announceApp,
    apkInfo,
    watchApp,
    open,
    paired,
    local,
  }
  codeStores.set(pairing, codes)
  return pairing
}
