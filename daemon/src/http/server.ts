import { createServer } from 'node:http'
import type { IncomingMessage, Server, ServerResponse } from 'node:http'
import type { AddressInfo, Socket } from 'node:net'
import type { Duplex } from 'node:stream'
import { WebSocketServer } from 'ws'
import { SPEECH_LIVE } from '../speech.ts'
import type { WebSocket, RawData } from 'ws'
import { Refusal, answer, bodyBytes, bodyJson } from './kit.ts'
import type { Exchange, Route } from './kit.ts'
import { publicBase } from './kit.ts'
import {
  NAME, PROTOCOL_SENTENCES, TYPE_HEAD, bearerOf, bodyUnread, errorBody, isAdminToken, isApiPath, lingerThenClose, messageType, noProxy,
  parseUrl, previewCookie, protocolVerdict, qaKeyFor, sameSecret, scrubReason,
} from './server-util.ts'

export type ServerHost = {
  apiPort: number
  localPort: number
  protocol: number
  machine: string
  machineName(): string
  adminToken: string
  deviceForToken(token: string): { id: string } | null
  lanDevice(socket: Duplex): { id: string; certFingerprint: string } | null
  startLan(onRequest: (req: IncomingMessage, res: ServerResponse) => void, onUpgrade: (req: IncomingMessage, socket: Duplex, head: Buffer) => void): void
  stopLan(): Promise<void>
  sessionExists(id: string): boolean
  wasReplaced(id: string): boolean
  replacement(id: string): string
  openRoutes: Route[]
  pairedRoutes: Route[]
  localRoutes: Route[]
  servePreview(req: IncomingMessage, res: ServerResponse, token: string, rest: string, setCookie: boolean): boolean
  hookPathOk(path: string): boolean
  handleHook(event: unknown, req: IncomingMessage, res: ServerResponse): Promise<unknown>
  qaPage(): string
  qaState(): unknown
  qaSave(body: unknown): unknown
  qaShot(target: string, bytes: Buffer, contentType: string): string
  qaShotPath(name: string): string | null
  sendFile(res: ServerResponse, path: string): void
  snapshot(deviceId: string | null): unknown
  addClient(c: { send(text: string): void; phone: boolean; resync?: () => void }): () => void
  redeemTicket(ticket: string): { term: string; device: string | null } | null
  relayPhone(term: string, ws: WebSocket, cols: number, rows: number): void
  // The Android app this server offers (`GET /api/health`'s `latestApk`); null: none
  appInfo(): { versionCode: number; versionName: string } | null
  // The legacy door: the old apps' `/v1/…` and `/v2/…` paths
  /** An old path's HTTP request; the door writes the whole answer itself. */
  legacy(call: Exchange): Promise<unknown> | unknown
  /** The old live feed's socket, authenticated and tracked here; returns what to call when it closes. */
  legacyFeed(ws: WebSocket, device: string | null, admin: boolean): () => void
  /** A voice typing socket (speech.ts): sound in, words out. */
  speech(ws: WebSocket): void
  /** The body of the 426 the old terminal socket's upgrade gets. */
  legacyRefusal(): unknown
  started(): () => void
  log(...parts: unknown[]): void
  debugOn(): boolean
  dbg(area: string, event: string, fields: Record<string, unknown>): void
  dbgError(area: string, event: string, err: unknown, fields: Record<string, unknown>): void
  exit(code: number): void
}

/** How often a feed socket hears {"topic":"beat.sent"}, in ms; read when each socket opens. Tests lower it. */
export const wsTiming: { pingMs: number } = { pingMs: 25000 }

export type Started = { close(): Promise<void>; apiPort: number; localPort: number }
export type Servers = {
  start(): Started
  forgetDevice(deviceId: string): void
  certReplaced(deviceId: string, fingerprint: string): void
}

type Via = 'api' | 'lan' | 'local'

/** One open WebSocket we may have to close for its device. */
type Tracked = { ws: WebSocket; device: string | null; fingerprint: string | null }

const LAN_OPEN = new Set([
  'GET /api/health',
  'POST /api/link-phone',
  'POST /api/phones/certificate',
  // The old apps' ways in, so they reach the legacy door.
  'GET /v1/health',
  'POST /v1/pair',
  'POST /v1/device/cert',
  'GET /download/android',
  'GET /download/android/Hypernova.apk',
  'GET /pair',
])

const RAW_401 = 'HTTP/1.1 401 Unauthorized\r\n\r\n'
const CHAT_PATH = /^\/api\/chats\/([A-Za-z0-9_-]+)(\/.*)?$/
const PREVIEW_PATH = /^\/p\/([A-Za-z0-9_-]+)(?:\/(.*))?$/s
const TTY_PATH = /^\/api\/ttys\/([A-Za-z0-9_-]+)\/live$/
const LEGACY_TERM_PATH = /^\/v1\/terms\/([A-Za-z0-9_-]+)\/ws$/
const QA_HOST = /^(127\.0\.0\.1|localhost)(:[0-9]{1,5})?$/
const SHOT_NAME = /^shot\/([A-Za-z0-9_.-]+)$/

/** An old app's path: the legacy door's (all of `/v1/…` and `/v2/…` but the checklist's `/v1/qa`). */
function isLegacyPath(path: string): boolean {
  return (path.startsWith('/v1/') || path.startsWith('/v2/')) && path !== '/v1/qa'
}

/** A plain HTTP answer written on a socket that asked to upgrade; the socket is then destroyed. */
function plainAnswer(socket: Duplex, status: number, statusText: string, body: unknown): void {
  socket.on('error', () => {})
  const text = JSON.stringify(body) ?? 'null'
  const head = `HTTP/1.1 ${status} ${statusText}\r\ncontent-type: application/json\r\ncontent-length: ${Buffer.byteLength(text)}\r\nconnection: close\r\n\r\n`
  try {
    socket.write(head + text, () => socket.destroy())
  } catch {
    socket.destroy()
  }
}

/** The `Protocol` refusal: 426 with `cause` and `wireVersion` (the error answer gives it the new shape on `/api/…`). */
function protocolRefusal(code: 'app_too_old' | 'server_too_old', wireVersion: number): Refusal {
  return new Refusal(426, code, PROTOCOL_SENTENCES[code], { wireVersion })
}

function notFound(): Refusal {
  return new Refusal(404, 'not_found', 'Unknown endpoint.')
}

/** The state one request's debug line is written from. */
type Caller = { device: string | null; admin: boolean }

export function openServers(host: ServerHost): Servers {
  const tracked = new Set<Tracked>()
  /** Connections in their gentle close (`lingerThenClose`): `close()` ends them at once. */
  const lingering = new Set<Socket>()
  const wss = new WebSocketServer({ noServer: true, perMessageDeflate: true })
  let apiServer: Server | null = null
  let localServer: Server | null = null

  const boundPort = (s: Server | null): number => {
    const a = s?.address()
    return a && typeof a === 'object' ? (a as AddressInfo).port : 0
  }

  // ---------------------------------------------------------------- HTTP

  function replacedPath(method: string, path: string): string {
    if (method === 'DELETE') return path
    const m = CHAT_PATH.exec(path)
    if (!m) return path
    const id = m[1]!
    if (host.sessionExists(id) || !host.wasReplaced(id)) return path
    return `/api/chats/${host.replacement(id)}${m[2] ?? ''}`
  }

  function makeCall(req: IncomingMessage, res: ServerResponse, url: URL, method: string, deviceId: string | null, admin: boolean, lan: boolean, redirect = true): Exchange {
    let body: Promise<any> | null = null
    return {
      req, res, url, method,
      path: redirect ? replacedPath(method, url.pathname) : url.pathname,
      deviceId, admin, lan,
      body() {
        if (body === null) body = bodyJson(req)
        return body
      },
    }
  }

  async function tryRoutes(routes: Route[], call: Exchange): Promise<boolean> {
    for (const route of routes) {
      if (await route(call)) return true
      // A route that started answering but said "not mine" must not be answered twice.
      if (call.res.headersSent || call.res.writableEnded) return true
    }
    return false
  }

  /** The checklist. `port` is the listener; `admin` as "Who a request is" decides it for that listener. */
  async function checklist(req: IncomingMessage, res: ServerResponse, url: URL, method: string, port: Via, admin: boolean): Promise<void> {
    const path = url.pathname
    const sub = path === '/qa' ? '' : path.slice('/qa/'.length)

    // 1. Host and origin.
    const hostHeader = req.headers.host
    const forbidden = () => new Refusal(403, 'forbidden', 'Open the checklist from Hypernova.')
    if (port !== 'lan' && (typeof hostHeader !== 'string' || !QA_HOST.test(hostHeader))) throw forbidden()
    const origin = req.headers.origin
    if (origin !== undefined && origin !== 'null') {
      let originHost: string | null = null
      try { originHost = new URL(origin).host } catch { originHost = null }
      if (originHost === null || originHost === '' || originHost !== hostHeader) throw forbidden()
    }

    // 2. The key.
    if (!admin) {
      const key = qaKeyFor(host.adminToken)
      const given = url.searchParams.get('k')
      const keyOk = typeof host.adminToken === 'string' && host.adminToken !== '' && given !== null && sameSecret(given, key)
      if (!keyOk) {
        const fetchSite = req.headers['sec-fetch-site']
        const byHand = fetchSite === undefined || fetchSite === 'none' || fetchSite === 'same-origin'
        if (port === 'local' && method === 'GET' && sub === '' && byHand && host.adminToken) {
          res.writeHead(302, {
            location: `/qa?k=${key}`,
            'cache-control': 'no-store',
            'referrer-policy': 'no-referrer',
          })
          res.end()
          return
        }
        throw new Refusal(401, 'unauthorized', 'Open the checklist from the Hypernova app.')
      }
    }

    // 3. JSON only for save.
    if (sub === 'save') {
      const ct = req.headers['content-type']
      if (typeof ct !== 'string' || !ct.includes('application/json')) throw new Refusal(415, 'json_only', 'Send JSON.')
    }

    // 4. The checklist's own answers.
    if (sub === '') {
      const html = host.qaPage()
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
      res.end(html)
      return
    }
    if (sub === 'state') {
      answer(res, 200, await host.qaState())
      return
    }
    if (sub === 'save' && method === 'POST') {
      const body = await bodyJson(req)
      answer(res, 200, await host.qaSave(body))
      return
    }
    if (sub === 'shot' && method === 'POST') {
      const bytes = await bodyBytes(req, 25 * 1024 * 1024)
      const target = url.searchParams.get('target') || 'misc'
      const ct = req.headers['content-type']
      const contentType = typeof ct === 'string' && ct !== '' ? ct : 'image/png'
      answer(res, 200, { name: await host.qaShot(target, bytes, contentType) })
      return
    }
    const shot = SHOT_NAME.exec(sub)
    if (shot) {
      const name = shot[1]!
      // The pattern allows dots; a name made to walk out of the folder is still not a screenshot.
      if (name.startsWith('.') || name.includes('..')) throw notFound()
      const file = host.qaShotPath(name)
      if (file === null) throw new Refusal(404, 'not_found', 'No such screenshot.')
      host.sendFile(res, file)
      return
    }
    throw notFound()
  }

  /** `GET /api/health`'s answer. */
  function health(): unknown {
    const app = host.appInfo()
    return {
      success: true,
      wireVersion: host.protocol,
      handle: host.machineName(),
      latestApk: app ? { build: app.versionCode, release: app.versionName } : null,
    }
  }

  /** The `Protocol` header, on every `/api/…` path (`/api/health` is answered before this is asked). */
  function checkProtocol(req: IncomingMessage, path: string): void {
    if (!isApiPath(path)) return
    const verdict = protocolVerdict(req.headers.protocol, host.protocol)
    if (verdict !== null) throw protocolRefusal(verdict, host.protocol)
  }

  /** Hands an old app's request to the legacy door, which answers it itself. */
  async function toLegacy(call: Exchange): Promise<void> {
    await host.legacy(call)
    // Default-deny: a door that answered nothing doesn't leave the request hanging.
    if (!call.res.headersSent && !call.res.writableEnded) throw notFound()
  }

  /** The phone API's steps 2–9 (also the local API's last step, with admin true). */
  async function phoneSteps(call: Exchange, via: Via): Promise<void> {
    const { req, res, url } = call
    const rawPath = url.pathname

    // 2. Health.
    if (rawPath === '/api/health') {
      answer(res, 200, health())
      return
    }
    // The Protocol header, before anything else on /api/… (open routes and the paired gate included).
    checkProtocol(req, rawPath)
    // 3. Open routes.
    if (await tryRoutes(host.openRoutes, call)) return
    // 4. The checklist, as the phone port.
    if (rawPath === '/qa' || rawPath.startsWith('/qa/')) {
      await checklist(req, res, url, call.method, via === 'lan' ? 'lan' : 'api', call.admin)
      return
    }
    // 5. Previews by link.
    const pv = PREVIEW_PATH.exec(rawPath)
    if (pv) {
      const rest = (pv[2] ?? '') + url.search
      if (host.servePreview(req, res, pv[1]!, rest, true)) return
      throw new Refusal(404, 'preview_expired', 'This preview link has expired. Open it again from the app.')
    }
    // 6. The paired gate.
    if (!call.admin && call.deviceId === null) {
      if (!rawPath.startsWith('/v1/') && !isApiPath(rawPath)) {
        const token = previewCookie(req.headers.cookie)
        if (token !== null && host.servePreview(req, res, token, rawPath.slice(1) + url.search, false)) return
      }
      throw new Refusal(401, 'unauthorized', `This phone is not paired with this ${host.machine}.`)
    }
    // 7. Paired routes.
    if (await tryRoutes(host.pairedRoutes, call)) return
    // 8. The checklist's address.
    if (rawPath === '/v1/qa') {
      const base = call.admin ? `http://127.0.0.1:${boundPort(localServer)}` : publicBase(req, boundPort(apiServer))
      answer(res, 200, { url: `${base}/qa?k=${qaKeyFor(host.adminToken)}` })
      return
    }
    // 9. Nothing answered.
    throw notFound()
  }

  async function phoneRequest(req: IncomingMessage, res: ServerResponse, url: URL, method: string, via: 'api' | 'lan', seen: Caller): Promise<void> {
    const lan = via === 'lan'
    const token = bearerOf(req.headers.authorization)
    let deviceId = token !== null ? host.deviceForToken(token)?.id ?? null : null
    const direct = !lan && noProxy(req)
    const admin = direct && isAdminToken(token, host.adminToken)

    if (lan) {
      if (method === 'OPTIONS') throw notFound()
      const cert = host.lanDevice(req.socket)
      if (cert === null) {
        if (!LAN_OPEN.has(`${method} ${url.pathname}`)) {
          throw new Refusal(401, 'device_cert_required', 'This route needs your device certificate on the local network.')
        }
      } else if (deviceId !== null && cert.id !== deviceId) {
        throw new Refusal(401, 'wrong_device', 'That token belongs to another device.')
      }
    }
    if (typeof deviceId !== 'string' || deviceId === '') deviceId = null
    seen.device = deviceId
    seen.admin = admin
    // The old apps' paths go to the legacy door, as they come: no Protocol check, no paired gate, no redirect.
    if (isLegacyPath(url.pathname)) {
      await toLegacy(makeCall(req, res, url, method, deviceId, admin, lan, false))
      return
    }
    await phoneSteps(makeCall(req, res, url, method, deviceId, admin, lan), via)
  }

  async function localRequest(req: IncomingMessage, res: ServerResponse, url: URL, method: string, seen: Caller): Promise<void> {
    const path = url.pathname
    // 1. Hooks: the secret in the path is the check.
    if (path.startsWith('/hooks/')) {
      if (method !== 'POST' || !host.hookPathOk(path)) throw new Refusal(404, 'not_found', 'Unknown hook.')
      const event = await bodyJson(req)
      const result = await host.handleHook(event, req, res)
      if (!res.headersSent && !res.writableEnded) answer(res, 200, result)
      return
    }
    const token = bearerOf(req.headers.authorization)
    // 2. The checklist, as the local port.
    if (path === '/qa' || path.startsWith('/qa/')) {
      const admin = noProxy(req) && isAdminToken(token, host.adminToken)
      seen.admin = admin
      await checklist(req, res, url, method, 'local', admin)
      return
    }
    // 3. Health.
    if (path === '/api/health') {
      answer(res, 200, health())
      return
    }
    const header = req.headers.authorization
    const adminToken = host.adminToken
    const isAdmin = typeof header === 'string' && typeof adminToken === 'string' && adminToken !== '' && sameSecret(header, `Bearer ${adminToken}`)
    let deviceId = token !== null ? host.deviceForToken(token)?.id ?? null : null
    if (typeof deviceId !== 'string' || deviceId === '') deviceId = null
    // The old apps' and old command's paths go to the legacy door with the facts as they are (admin only
    // with exactly `Bearer <adminToken>`); the door decides. No Protocol check, no redirect.
    if (isLegacyPath(path)) {
      seen.admin = isAdmin
      seen.device = deviceId
      await toLegacy(makeCall(req, res, url, method, deviceId, isAdmin, false, false))
      return
    }
    // The Protocol header, before the admin check (as before the paired gate on the phone API).
    checkProtocol(req, path)
    // 4. The admin check: exactly `Bearer <adminToken>`; a proxy header doesn't matter here.
    if (!isAdmin) throw new Refusal(401, 'unauthorized', 'Missing the admin token.')
    seen.admin = true
    seen.device = deviceId
    const call = makeCall(req, res, url, method, deviceId, true, false)
    // 5. The local API's own routes.
    if (await tryRoutes(host.localRoutes, call)) return
    // 6. The phone API's steps 2–9, as admin.
    await phoneSteps(call, 'local')
  }

  /**
   * Node's HTTP server closes a `connection: close` answer's socket by calling its `destroySoon()` once the answer is
   * handed over (and nothing else of the server calls it). For this one socket, that call becomes the gentle close
   * (`lingerThenClose`); every other socket keeps Node's own close.
   */
  function closeGentlyAfter(socket: Socket | null | undefined): void {
    if (!socket || socket.destroyed) return
    const s = socket as Socket & { destroySoon?: () => void }
    if (typeof s.destroySoon !== 'function') return
    s.destroySoon = () => {
      lingering.add(socket)
      lingerThenClose(socket, () => lingering.delete(socket))
    }
  }

  /** `route` is the URL's path: it picks the answer's shape (`/api/…`: the new one) as well as naming the route in the log. */
  function errorAnswer(req: IncomingMessage, res: ServerResponse, method: string, route: string, err: unknown): void {
    const o: Record<string, unknown> = typeof err === 'object' && err !== null ? (err as Record<string, unknown>) : {}
    let status = typeof o.status === 'number' ? o.status : 500
    if (!Number.isInteger(status) || status < 100 || status > 599) status = 500
    const code = typeof o.code === 'string' && o.code !== '' ? o.code : 'error'
    const message = typeof o.message === 'string' && o.message !== '' ? o.message : 'Something went wrong.'
    const extra = typeof o.extra === 'object' && o.extra !== null ? (o.extra as Record<string, unknown>) : {}
    if (status >= 500 && status !== 501) {
      host.log('http error', method, route, err)
      host.dbgError('http', 'error', err, { method, route, status })
    }
    if (res.headersSent) {
      res.end()
      return
    }
    for (const name of res.getHeaderNames()) res.removeHeader(name)
    if (bodyUnread(req)) {
      res.setHeader('connection', 'close')
      closeGentlyAfter(req.socket)
    }
    answer(res, status, errorBody(route, code, message, extra))
  }

  function requestHandler(via: Via): (req: IncomingMessage, res: ServerResponse) => void {
    return (req, res) => {
      const startedAt = Date.now()
      const method = req.method || 'GET'
      const url = parseUrl(req.url)
      const seen: Caller = { device: null, admin: false }
      if (host.debugOn()) {
        const sock = req.socket
        const writtenBefore = sock?.bytesWritten ?? 0
        const len = Number(req.headers['content-length'])
        res.once('close', () => {
          host.dbg('http', 'request', {
            via,
            method,
            route: url.pathname,
            status: res.statusCode,
            ms: Math.round(Date.now() - startedAt),
            device: seen.device,
            admin: seen.admin ? true : undefined,
            in: Number.isFinite(len) ? len : 0,
            out: Math.max(0, (sock?.bytesWritten ?? writtenBefore) - writtenBefore),
            done: res.writableFinished ? undefined : false,
          })
        })
      }
      const work = via === 'local'
        ? localRequest(req, res, url, method, seen)
        : phoneRequest(req, res, url, method, via, seen)
      work.catch((err: unknown) => {
        try {
          errorAnswer(req, res, method, url.pathname, err)
        } catch {
          res.destroy()
        }
      })
    }
  }

  // ---------------------------------------------------------- WebSockets

  function refuse(socket: Duplex, route: string, reason: 'no-device-cert' | 'bad-ticket' | 'not-paired', via: 'api' | 'lan'): void {
    host.dbg('ws', 'refused', { route, reason, via })
    rawRefuse(socket)
  }

  function rawRefuse(socket: Duplex): void {
    socket.on('error', () => {})
    try {
      socket.write(RAW_401, () => socket.destroy())
    } catch {
      socket.destroy()
    }
  }

  function closeTracked(match: (t: Tracked) => boolean, code: number, reason: string): void {
    for (const t of [...tracked]) {
      if (!match(t)) continue
      tracked.delete(t)
      try { t.ws.close(code, reason) } catch { t.ws.terminate() }
    }
  }

  function socketBytes(socket: Duplex): { read: number; written: number } {
    const s = socket as Duplex & { bytesRead?: number; bytesWritten?: number }
    return { read: s.bytesRead ?? 0, written: s.bytesWritten ?? 0 }
  }

  function openTerminal(req: IncomingMessage, socket: Duplex, head: Buffer, url: URL, term: string, device: string | null, fingerprint: string | null, via: 'api' | 'lan'): void {
    const num = (v: string | null, dflt: number) => {
      const n = Number(v)
      return v !== null && Number.isFinite(n) && n >= 1 ? Math.floor(n) : dflt
    }
    const cols = num(url.searchParams.get('width'), 60)
    const rows = num(url.searchParams.get('height'), 30)
    wss.handleUpgrade(req, socket, head, (ws) => {
      const openedAt = Date.now()
      const entry: Tracked = { ws, device, fingerprint }
      tracked.add(entry)
      const debug = host.debugOn()
      if (debug) host.dbg('ws', 'open', { kind: 'terminal', term, device, via })
      ws.on('error', () => {})
      ws.on('close', (code: number, reason: Buffer) => {
        tracked.delete(entry)
        if (debug) {
          const bytes = socketBytes(socket)
          host.dbg('ws', 'close', {
            kind: 'terminal', term, device, code,
            reason: scrubReason(reason.toString('utf8')),
            ms: Date.now() - openedAt,
            in: bytes.read, out: bytes.written,
          })
        }
      })
      try {
        host.relayPhone(term, ws, cols, rows)
      } catch (err) {
        host.log('terminal relay error', err)
        ws.close(1011, 'server error')
      }
    })
  }

  function openFeed(req: IncomingMessage, socket: Duplex, head: Buffer, device: string | null, admin: boolean, fingerprint: string | null, via: 'api' | 'lan'): void {
    wss.handleUpgrade(req, socket, head, (ws) => {
      const openedAt = Date.now()
      const entry: Tracked = { ws, device, fingerprint }
      tracked.add(entry)
      let removal: (() => void) | null = null
      let timer: ReturnType<typeof setInterval> | null = null
      ws.on('error', () => {})

      const sendText = (text: string, snapshot: boolean) => {
        if (ws.readyState !== ws.OPEN) return
        ws.send(text, () => {})
        if (snapshot) host.dbg('ws', 'out', { device, type: 'snapshot', size: text.length })
        else if (host.debugOn()) host.dbg('ws', 'out', { device, type: messageType(text), size: text.length })
      }
      const sendSnapshot = () => sendText(JSON.stringify({ topic: 'overview.full', overview: host.snapshot(device) }), true)

      ws.on('message', (data: RawData) => {
        if (!host.debugOn()) return
        const buf = Array.isArray(data) ? Buffer.concat(data) : Buffer.isBuffer(data) ? data : Buffer.from(data)
        host.dbg('ws', 'in', { device, type: messageType(buf.subarray(0, TYPE_HEAD).toString('utf8')), size: buf.length })
      })
      ws.on('close', (code: number, reason: Buffer) => {
        if (timer !== null) clearInterval(timer)
        timer = null
        tracked.delete(entry)
        if (removal !== null) {
          const r = removal
          removal = null
          try { r() } catch (err) { host.log('feed removal error', err) }
        }
        host.dbg('ws', 'close', { kind: 'feed', device, code, reason: scrubReason(reason.toString('utf8')), ms: Date.now() - openedAt })
      })

      host.dbg('ws', 'open', { kind: 'feed', device, admin: admin ? true : undefined, via })
      try {
        sendSnapshot()
        const client: { send(text: string): void; phone: boolean; resync?: () => void } = {
          send: (text: string) => sendText(text, false),
          phone: device !== null,
        }
        if (device !== null) client.resync = () => sendSnapshot()
        if (ws.readyState === ws.OPEN) {
          removal = host.addClient(client)
          const pingMs = wsTiming.pingMs
          timer = setInterval(() => sendText('{"topic":"beat.sent"}', false), pingMs)
        }
      } catch (err) {
        host.log('feed open error', err)
        ws.close(1011, 'server error')
      }
    })
  }

  /** The old live feed: authenticated and tracked as the feed, then handed to the legacy door (no snapshot, no ping). */
  function openLegacyFeed(req: IncomingMessage, socket: Duplex, head: Buffer, device: string | null, admin: boolean, fingerprint: string | null, via: 'api' | 'lan'): void {
    wss.handleUpgrade(req, socket, head, (ws) => {
      const openedAt = Date.now()
      const entry: Tracked = { ws, device, fingerprint }
      tracked.add(entry)
      let done: (() => void) | null = null
      ws.on('error', () => {})
      ws.on('close', (code: number, reason: Buffer) => {
        tracked.delete(entry)
        if (done !== null) {
          const d = done
          done = null
          try { d() } catch (err) { host.log('feed removal error', err) }
        }
        host.dbg('ws', 'close', { kind: 'feed', device, code, reason: scrubReason(reason.toString('utf8')), ms: Date.now() - openedAt })
      })
      host.dbg('ws', 'open', { kind: 'feed', device, admin: admin ? true : undefined, via })
      try {
        if (ws.readyState === ws.OPEN) done = host.legacyFeed(ws, device, admin)
      } catch (err) {
        host.log('feed open error', err)
        ws.close(1011, 'server error')
      }
    })
  }

  function openSpeechSocket(req: IncomingMessage, socket: Duplex, head: Buffer, device: string | null, fingerprint: string | null, via: 'api' | 'lan'): void {
    wss.handleUpgrade(req, socket, head, (ws) => {
      const openedAt = Date.now()
      const entry: Tracked = { ws, device, fingerprint }
      tracked.add(entry)
      ws.on('error', () => {})
      ws.on('close', (code: number, reason: Buffer) => {
        tracked.delete(entry)
        host.dbg('ws', 'close', { kind: 'speech', device, code, reason: scrubReason(reason.toString('utf8')), ms: Date.now() - openedAt })
      })
      host.dbg('ws', 'open', { kind: 'speech', device, via })
      try {
        host.speech(ws)
      } catch (err) {
        host.log('speech socket error', err)
        ws.close(1011, 'server error')
      }
    })
  }

  function upgradeHandler(via: 'api' | 'lan'): (req: IncomingMessage, socket: Duplex, head: Buffer) => void {
    return (req, socket, head) => {
      socket.on('error', () => {})
      const url = parseUrl(req.url)
      const route = url.pathname
      try {
        let cert: { id: string; certFingerprint: string } | null = null
        if (via === 'lan') {
          cert = host.lanDevice(socket)
          if (cert === null) return refuse(socket, route, 'no-device-cert', via)
        }
        const fingerprint = cert !== null ? cert.certFingerprint : null

        // The old terminal socket: the legacy door's refusal, as a plain 426, never an upgrade.
        if (LEGACY_TERM_PATH.test(route)) return plainAnswer(socket, 426, 'Upgrade Required', host.legacyRefusal())

        // The Protocol header on every /api/… upgrade: a plain 426, never an upgrade.
        if (isApiPath(route)) {
          const verdict = protocolVerdict(req.headers.protocol, host.protocol)
          if (verdict !== null) {
            const r = protocolRefusal(verdict, host.protocol)
            return plainAnswer(socket, 426, 'Upgrade Required', errorBody(route, r.code, r.message, r.extra ?? {}))
          }
        }

        const termMatch = TTY_PATH.exec(route)
        if (termMatch) {
          const term = termMatch[1]!
          const ticketText = url.searchParams.get('pass')
          const ticket = ticketText ? host.redeemTicket(ticketText) : null
          if (ticket === null || ticket.term !== term || (cert !== null && ticket.device !== cert.id)) {
            return refuse(socket, route, 'bad-ticket', via)
          }
          return openTerminal(req, socket, head, url, term, ticket.device ?? null, fingerprint, via)
        }

        const legacyFeed = route === '/v1/ws'
        const token = bearerOf(req.headers.authorization) ?? url.searchParams.get(legacyFeed ? 'token' : 'secret')
        if ((route !== '/api/live' && route !== SPEECH_LIVE && !legacyFeed) || token === null || token === '') return refuse(socket, route, 'not-paired', via)
        let device: string | null = host.deviceForToken(token)?.id ?? null
        if (typeof device !== 'string' || device === '') device = null
        if (cert !== null && device !== cert.id) device = null
        const admin = device === null && via !== 'lan' && noProxy(req) && isAdminToken(token, host.adminToken)
        if (device === null && !admin) return refuse(socket, route, 'not-paired', via)
        if (legacyFeed) return openLegacyFeed(req, socket, head, device, admin, fingerprint, via)
        if (route === SPEECH_LIVE) return openSpeechSocket(req, socket, head, device, fingerprint, via)
        openFeed(req, socket, head, device, admin, fingerprint, via)
      } catch (err) {
        host.log('ws upgrade error', err)
        rawRefuse(socket)
      }
    }
  }

  // ------------------------------------------------------ start and stop

  function closeServer(s: Server | null): Promise<void> {
    return new Promise((resolve) => {
      if (s === null) return resolve()
      s.close(() => resolve())
      s.closeAllConnections()
    })
  }

  let startedOnce = false

  return {
    start(): Started {
      if (startedOnce) throw new Error('start() is called once')
      startedOnce = true

      const api = createServer({ requestTimeout: 15 * 60 * 1000 }, requestHandler('api'))
      apiServer = api
      api.on('upgrade', upgradeHandler('api'))
      api.on('error', (e) => {
        host.log('api server error', e)
        host.exit(1)
      })
      api.listen(host.apiPort, '127.0.0.1', () => host.log(`api on 127.0.0.1:${boundPort(api)}`))

      host.startLan(requestHandler('lan'), upgradeHandler('lan'))

      const local = createServer(requestHandler('local'))
      localServer = local
      // The local API has no WebSockets.
      local.on('upgrade', (_req: IncomingMessage, socket: Duplex) => rawRefuse(socket))
      local.on('error', (e) => {
        host.log('local server error', e)
        host.exit(1)
      })
      local.listen(host.localPort, '127.0.0.1', () => host.log(`local api on 127.0.0.1:${boundPort(local)}`))

      let stopStarted: (() => void) | null = host.started()
      let closing: Promise<void> | null = null

      return {
        get apiPort() { return boundPort(api) },
        get localPort() { return boundPort(local) },
        close(): Promise<void> {
          if (closing) return closing
          closing = (async () => {
            const stop = stopStarted
            stopStarted = null
            try { stop?.() } catch (err) { host.log('stop error', err) }
            for (const t of tracked) t.ws.terminate()
            tracked.clear()
            for (const ws of wss.clients) ws.terminate()
            for (const s of [...lingering]) s.destroy()
            lingering.clear()
            await Promise.all([
              closeServer(api),
              closeServer(local),
              Promise.resolve().then(() => host.stopLan()),
              new Promise<void>((resolve) => wss.close(() => resolve())),
            ])
          })()
          return closing
        },
      }
    },

    forgetDevice(deviceId: string): void {
      closeTracked((t) => t.device !== null && t.device === deviceId, 4001, 'unpaired')
    },

    certReplaced(deviceId: string, fingerprint: string): void {
      closeTracked((t) => t.device !== null && t.device === deviceId && t.fingerprint !== null && t.fingerprint !== fingerprint, 4002, 'certificate replaced')
    },
  }
}
