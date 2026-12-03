// The local-network listener: who may connect, which paired device a connection belongs to, the server's
// private addresses, and how often pairing may be tried. One TCP port, TLS only, default-deny.
import { createServer as createHttpServer } from 'node:http'
import type { IncomingMessage, Server as HttpServer, ServerResponse } from 'node:http'
import { createServer as createNetServer } from 'node:net'
import type { AddressInfo, Server as NetServer, Socket } from 'node:net'
import { TLSSocket, createServer as createTlsServer } from 'node:tls'
import type { Server as TlsServer } from 'node:tls'
import { constants } from 'node:crypto'
import { networkInterfaces } from 'node:os'
import type { NetworkInterfaceInfo } from 'node:os'
import type { Duplex } from 'node:stream'
import { THIS_OS, localnetByDefault, windowsNatNow } from './platform.ts'
import { credentialFingerprint, serverKeys } from './tls.ts'
import { log } from './util.ts'
import { phoneForCredential, storeSettings, settings } from './store.ts'
import type { Device } from './store.ts'
import { fanOut } from './hub.ts'
import { dbg, debugOn } from './debug-log.ts'
import { lanAddressesOf, parseAdvertise, bareIp } from './lan-address.ts'
import { PairLimiter, acceptDecision, startAddressWatch } from './lan-limits.ts'

export { bareIp as plainIp, isPrivateIp as privateAddress, pickLocalnetAddress as pickLanAddress, pairingAddresses, parseAdvertise, lanOrigin } from './lan-address.ts'

// ---------------------------------------------------------------------------------------------------------------
// Addresses

const portFromEnv = (raw: string | undefined): number => {
  if (raw === undefined || raw.trim() === '') return 47323
  return Number(raw)
}

// the one line written when the listener can't bind its port or fails later (the error is the second argument)
const LISTENER_FAILED = 'local network listener for phones failed'

export const LOCALNET_PORT: number = portFromEnv(process.env.HYPERNOVA_LAN_PORT)

export function localnetAddresses(ifaces: NodeJS.Dict<NetworkInterfaceInfo[]> = networkInterfaces()): string[] {
  return lanAddressesOf(ifaces)
}

export function offeredAddresses(
  ifaces?: NodeJS.Dict<NetworkInterfaceInfo[]>,
  behindWslNat: boolean = windowsNatNow(),
): string[] {
  if (behindWslNat) return []
  return localnetAddresses(ifaces ?? networkInterfaces())
}

const ADVERTISE: { address: string; port: number | null } | null = (() => {
  const raw = process.env.HYPERNOVA_ADVERTISE
  const parsed = parseAdvertise(raw)
  if (parsed === null && typeof raw === 'string' && raw.trim() !== '') {
    log('HYPERNOVA_ADVERTISE ignored: it must be a private address, optionally :port')
  }
  return parsed
})()

export const advertised = (): { address: string; port: number | null } | null => ADVERTISE

// ---------------------------------------------------------------------------------------------------------------
// The listener

/** The local-network block as the apps receive it (the overview's `localNet`, and the `local_net.changed` message). */
export type LocalNetFacts = { listenOn: number; ips: string[]; certHash: string }

/** The live-feed message that tells the apps the local-network block changed (null: the listener is off). */
const lanMessage = (localNet: LocalNetFacts | null): object => ({ topic: 'local_net.changed', localNet })

export const localnetLimits: {
  connections: number
  perSource: number
  handshakeMs: number
  headersMs: number
  keepAliveMs: number
  requestMs: number
} = {
  connections: 64,
  perSource: 32,
  handshakeMs: 10_000,
  headersMs: 15_000,
  keepAliveMs: 10_000,
  requestMs: 900_000,
}

type Limits = typeof localnetLimits
type RequestFn = (req: IncomingMessage, res: ServerResponse) => void
type SocketTakeover = (req: IncomingMessage, socket: Duplex, head: Buffer) => void

/** The client certificate as read once at the end of the handshake. */
type Peer = { fp: string; subject: string; notBefore: number; notAfter: number }

type Conn = {
  raw: Socket
  ip: string
  /** remote address and port as the socket reports them: finds the connection again once TLS is up */
  key: string
  tls: TLSSocket | null
  secure: boolean
  upgraded: boolean
  closing: boolean
  failLogged: boolean
  inFlight: number
  timer: NodeJS.Timeout | null
  peer: Peer | null
}

type OpenPort = {
  server: NetServer
  http: HttpServer
  tls: TlsServer
  limits: Limits
  conns: Set<Conn>
  byPeer: Map<string, Conn>
  perSource: Map<string, number>
  /** the port actually bound; null until then */
  port: number | null
  closed: Promise<void>
}

let handlers: { handler: RequestFn; upgrade: SocketTakeover } | null = null
let listener: OpenPort | null = null
let watch: { stop: () => void } | null = null
/** The connection each TLS socket of the listener belongs to (nothing else is ever in here). */
const byTls = new WeakMap<TLSSocket, Conn>()

const RESPONSE_408 = 'HTTP/1.1 408 Request Timeout\r\nConnection: close\r\nContent-Length: 0\r\n\r\n'
/** How long a connection told 408 gets to read it before it is cut. */
const SHUT_WAIT_MS = 300

export const localnetEnabled = (): boolean =>
  typeof settings.lanAccess === 'boolean' ? settings.lanAccess : localnetByDefault(THIS_OS, networkInterfaces())

export function localnetInfo(): LocalNetFacts | null {
  const l = listener
  if (!l || l.port === null) return null
  const id = serverKeys()
  if (!id) return null
  const adv = advertised()
  if (adv) return { listenOn: adv.port ?? l.port, ips: [adv.address], certHash: id.fingerprint }
  return { listenOn: l.port, ips: offeredAddresses(), certHash: id.fingerprint }
}

function clearTimer(c: Conn): void {
  if (c.timer) clearTimeout(c.timer)
  c.timer = null
}

function arm(c: Conn, ms: number, fire: () => void): void {
  clearTimer(c)
  c.timer = setTimeout(() => {
    c.timer = null
    fire()
  }, ms)
}

function destroyConn(c: Conn): void {
  clearTimer(c)
  c.closing = true
  c.tls?.destroy()
  c.raw.destroy()
}

/** Tells the peer 408 and closes, giving it a moment to read the answer. */
function close408(c: Conn): void {
  clearTimer(c)
  if (c.closing) return
  c.closing = true
  const t = c.tls
  if (!t || t.destroyed || !t.writable) return destroyConn(c)
  t.end(RESPONSE_408)
  const cut = setTimeout(() => destroyConn(c), SHUT_WAIT_MS)
  cut.unref()
}

function handshakeFailed(c: Conn, errno: unknown): void {
  if (c.failLogged || c.secure) return
  c.failLogged = true
  dbg('tls', 'failed', { ip: c.ip, errno: typeof errno === 'string' ? errno : undefined })
}

/** Waiting for a request's headers: silence closes; headers begun but not finished get 408. */
function armHeaders(l: OpenPort, c: Conn, ms: number): void {
  const mark = c.raw.bytesRead
  arm(c, ms, () => (c.raw.bytesRead > mark ? close408(c) : destroyConn(c)))
}

/** Idle after a response: silence closes; a next request begun gets the headers clock. */
function armKeepAlive(l: OpenPort, c: Conn): void {
  const mark = c.raw.bytesRead
  arm(c, l.limits.keepAliveMs, () => (c.raw.bytesRead > mark ? armHeaders(l, c, l.limits.headersMs) : destroyConn(c)))
}

function readPeer(t: TLSSocket): Peer | null {
  try {
    const x = t.getPeerX509Certificate()
    if (!x) return null
    return {
      fp: credentialFingerprint(Buffer.from(x.raw)),
      subject: x.subject,
      notBefore: x.validFromDate.getTime(),
      notAfter: x.validToDate.getTime(),
    }
  } catch {
    return null
  }
}

function onConnection(l: OpenPort, raw: Socket): void {
  raw.on('error', () => {})
  const ip = bareIp(raw.remoteAddress)
  const reason = acceptDecision(ip, l.conns.size, l.perSource.get(ip) ?? 0, l.limits)
  if (listener !== l) {
    raw.destroy()
    return
  }
  if (reason !== null) {
    dbg('tls', 'dropped', { ip, reason })
    raw.destroy()
    return
  }
  const key = peerKey(raw)
  const c: Conn = {
    raw,
    ip,
    key,
    tls: null,
    secure: false,
    upgraded: false,
    closing: false,
    failLogged: false,
    inFlight: 0,
    timer: null,
    peer: null,
  }
  l.conns.add(c)
  l.perSource.set(ip, (l.perSource.get(ip) ?? 0) + 1)
  l.byPeer.set(key, c)
  raw.once('close', () => {
    clearTimer(c)
    l.conns.delete(c)
    if (l.byPeer.get(key) === c) l.byPeer.delete(key)
    const n = (l.perSource.get(ip) ?? 1) - 1
    if (n > 0) l.perSource.set(ip, n)
    else l.perSource.delete(ip)
  })

  // the handshake, as the server, with a client certificate requested and checked against the device CA alone
  arm(c, l.limits.handshakeMs, () => {
    handshakeFailed(c, 'ERR_TLS_HANDSHAKE_TIMEOUT')
    destroyConn(c)
  })
  l.tls.emit('connection', raw)
}

const peerKey = (s: { remoteAddress?: string; remotePort?: number }): string => `${s.remoteAddress ?? ''}|${s.remotePort ?? ''}`

/** A failed handshake (the TLS server destroys the socket itself). */
function onTlsClientError(l: OpenPort, e: Error & { code?: unknown }, t: TLSSocket): void {
  const c = l.byPeer.get(peerKey(t))
  if (!c) {
    t.destroy()
    return
  }
  handshakeFailed(c, e?.code)
  destroyConn(c)
}

/** A finished handshake: read the client certificate once, then hand the connection to HTTP. */
function onSecure(l: OpenPort, t: TLSSocket): void {
  const c = l.byPeer.get(peerKey(t))
  if (!c || c.closing || t.destroyed || listener !== l) {
    t.destroy()
    return
  }
  c.tls = t
  c.secure = true
  clearTimer(c)
  t.on('error', () => destroyConn(c))
  t.once('close', () => c.raw.destroy())
  try {
    t.disableRenegotiation()
  } catch {
    /* renegotiation is off in the context too */
  }
  c.peer = readPeer(t)
  if (debugOn()) {
    dbg('tls', 'ok', { ip: c.ip, proto: t.getProtocol() ?? undefined, authorized: t.authorized === true, fp: c.peer?.fp })
  }
  byTls.set(t, c)
  armHeaders(l, c, l.limits.headersMs)
  l.http.emit('connection', t)
}

function connOf(socket: unknown): Conn | null {
  return socket instanceof TLSSocket ? (byTls.get(socket) ?? null) : null
}

function makeHttp(l: { limits: Limits }): HttpServer {
  const { limits } = l
  const requestTimeout = Math.max(0, limits.requestMs)
  const server = createHttpServer({
    // Node checks these two only for a server it considers listening; the clocks that count are this module's own
    requestTimeout,
    headersTimeout: requestTimeout > 0 ? Math.min(limits.headersMs, requestTimeout) : limits.headersMs,
    keepAliveTimeout: limits.keepAliveMs,
  })
  server.on('request', (req: IncomingMessage, res: ServerResponse) => {
    const c = connOf(req.socket)
    if (!c || !handlers) {
      req.socket.destroy()
      return
    }
    clearTimer(c)
    c.inFlight++
    const whole = setTimeout(() => {
      if (req.complete) return
      if (!res.headersSent) close408(c)
      else destroyConn(c)
    }, limits.requestMs)
    let done = false
    const finished = (): void => {
      if (done) return
      done = true
      clearTimeout(whole)
      c.inFlight--
      if (c.inFlight === 0 && !c.upgraded && !c.closing && listener && listener.conns.has(c)) armKeepAlive(listener, c)
    }
    res.once('finish', finished)
    res.once('close', finished)
    handlers.handler(req, res)
  })
  server.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const c = connOf(socket)
    if (!c || !handlers) {
      socket.destroy()
      return
    }
    clearTimer(c)
    c.upgraded = true
    handlers.upgrade(req, socket, head)
  })
  return server
}

function closeListener(l: OpenPort): Promise<void> {
  try {
    l.server.close()
  } catch {
    /* not listening */
  }
  for (const c of [...l.conns]) destroyConn(c)
  return l.closed
}

function startListener(): void {
  if (listener || !handlers) return
  const id = serverKeys()
  if (!id) return
  const limits: Limits = { ...localnetLimits }
  let tlsServer: TlsServer
  try {
    // never listens: the TCP listener hands it each connection it lets in
    tlsServer = createTlsServer({
      key: id.key,
      cert: id.cert,
      ca: id.ca, // the device CA alone: no system or public authority is trusted for client certificates
      minVersion: 'TLSv1.2',
      secureOptions: constants.SSL_OP_NO_RENEGOTIATION | constants.SSL_OP_NO_TICKET,
      requestCert: true,
      rejectUnauthorized: false, // a connection without a good certificate still completes; lanDevice decides
      handshakeTimeout: limits.handshakeMs + 1000, // a backstop: the module's own clock runs from accept
    })
  } catch (e) {
    log(LISTENER_FAILED, e)
    return
  }
  const server = createNetServer({ pauseOnConnect: true })
  let closedResolve: () => void = () => {}
  const closed = new Promise<void>((resolve) => (closedResolve = resolve))
  const l: OpenPort = {
    server,
    http: makeHttp({ limits }),
    tls: tlsServer,
    limits,
    conns: new Set(),
    byPeer: new Map(),
    perSource: new Map(),
    port: null,
    closed,
  }
  tlsServer.on('secureConnection', (t: TLSSocket) => onSecure(l, t))
  tlsServer.on('tlsClientError', (e: Error, t: TLSSocket) => onTlsClientError(l, e, t))
  server.on('close', () => closedResolve())
  server.on('connection', (raw: Socket) => onConnection(l, raw))
  server.on('error', (e) => {
    log(LISTENER_FAILED, e)
    if (listener !== l) return
    const wasBound = l.port !== null
    listener = null
    void closeListener(l)
    if (wasBound) fanOut(lanMessage(null))
    closedResolve()
  })
  server.on('listening', () => {
    if (listener !== l) return
    l.port = (server.address() as AddressInfo).port
    log(`lan api on *:${l.port} (fingerprint ${id.fingerprint.slice(0, 16)}…)`)
    fanOut(lanMessage(localnetInfo()))
  })
  listener = l
  try {
    // no host: every interface, IPv6 and IPv4 (dual stack) where the system has IPv6
    server.listen({ port: LOCALNET_PORT })
  } catch (e) {
    log(LISTENER_FAILED, e)
    listener = null
    closedResolve()
  }
}

export function localnetPhone(socket: Duplex): Device | null {
  const c = connOf(socket)
  if (!c || !c.secure || !c.peer || c.closing) return null
  const l = listener
  if (!l || !l.conns.has(c)) return null
  const t = c.tls
  if (!t || t !== socket || !t.encrypted || t.authorized !== true || t.destroyed) return null
  const now = Date.now()
  if (now < c.peer.notBefore || now > c.peer.notAfter) return null
  const device = phoneForCredential(c.peer.fp)
  if (!device || device.certFingerprint !== c.peer.fp) return null
  if (typeof device.id !== 'string' || device.id === '' || c.peer.subject !== `CN=${device.id}`) return null
  return device
}

export function startLocalnet(handler: RequestFn, upgrade: SocketTakeover): void {
  handlers = { handler, upgrade }
  if (!watch) {
    watch = startAddressWatch({
      initial: offeredAddresses(),
      read: () => offeredAddresses(),
      running: () => listener !== null && listener.port !== null,
      announce: () => fanOut(lanMessage(localnetInfo())),
    })
  }
  if (localnetEnabled()) startListener()
}

export async function stopLocalnet(): Promise<void> {
  watch?.stop()
  watch = null
  const l = listener
  listener = null
  if (l) await closeListener(l)
}

export function setLocalnetAccess(on: boolean): void {
  const running = listener !== null
  if (localnetEnabled() === on && running === on) return
  settings.lanAccess = on
  storeSettings()
  if (on) {
    startListener()
    return
  }
  const l = listener
  if (!l) return
  listener = null
  void closeListener(l)
  log('lan listener off')
  fanOut(lanMessage(null))
}

// ---------------------------------------------------------------------------------------------------------------
// Pairing tries

export type EnrolGate = { ok: true } | { ok: false; retryAfterSeconds: number }

const pairs = new PairLimiter()

export function enrolAllowed(ip: string): EnrolGate {
  return pairs.allowed(ip)
}

export function enrolFailed(ip: string): void {
  pairs.failed(ip)
}

export function resetEnrolLimits(): void {
  pairs.reset()
}
