// Talking to the listener the way a phone (or an attacker on the Wi-Fi) does: HTTPS calls with the server's
// certificate pinned by fingerprint, raw TLS and raw TCP connections whose closing is timed. No product import.
import { createHash } from 'node:crypto'
import type { IncomingHttpHeaders } from 'node:http'
import { request as httpsRequest } from 'node:https'
import type { Agent } from 'node:https'
import { connect as netConnect } from 'node:net'
import type { Socket } from 'node:net'
import { connect as tlsConnect } from 'node:tls'
import type { SecureVersion, TLSSocket } from 'node:tls'

const fpOf = (s: TLSSocket): string => {
  const x = s.getPeerX509Certificate()
  return x ? createHash('sha256').update(Buffer.from(x.raw)).digest('hex') : ''
}

export type TlsAnswer = {
  status: number
  headers: IncomingHttpHeaders
  text: string
  json: any
  /** SHA-256 (lowercase hex) of the certificate the server presented */
  serverFp: string
  protocol: string | null
  /** whether this request went over a connection an earlier one had used (keep-alive) */
  reused: boolean
  localPort: number | undefined
}

export type TlsCall = {
  port: number
  /** where to connect: 127.0.0.1 unless said */
  host?: string
  method?: string
  path?: string
  headers?: Record<string, string>
  body?: string
  /** the device's key and certificate (PEM), when it presents one */
  key?: string
  cert?: string
  agent?: Agent
  /** the server fingerprint the phone expects: any other certificate fails the call */
  pin?: string
  minVersion?: SecureVersion
  maxVersion?: SecureVersion
}

/** One HTTPS request as a phone makes it: no chain check, the server's certificate pinned by fingerprint. */
export function tlsCall(o: TlsCall): Promise<TlsAnswer> {
  return new Promise((done, fail) => {
    const headers: Record<string, string | number> = { ...(o.headers ?? {}) }
    if (o.body !== undefined) headers['content-length'] = Buffer.byteLength(o.body)
    const req = httpsRequest(
      {
        host: o.host ?? '127.0.0.1',
        port: o.port,
        method: o.method ?? 'GET',
        path: o.path ?? '/',
        headers,
        agent: o.agent ?? false,
        rejectUnauthorized: false,
        key: o.key,
        cert: o.cert,
        minVersion: o.minVersion,
        maxVersion: o.maxVersion,
      },
      (res) => {
        const socket = res.socket as TLSSocket
        const serverFp = fpOf(socket)
        if (o.pin !== undefined && serverFp !== o.pin) {
          req.destroy()
          fail(new Error(`pinned ${o.pin} but the server presented ${serverFp}`))
          return
        }
        const protocol = socket.getProtocol()
        const parts: Buffer[] = []
        res.on('data', (p: Buffer) => parts.push(p))
        res.on('error', fail)
        res.on('end', () => {
          const text = Buffer.concat(parts).toString('utf8')
          let json: any = null
          try {
            json = text ? JSON.parse(text) : null
          } catch {
            json = null
          }
          done({ status: res.statusCode ?? 0, headers: res.headers, text, json, serverFp, protocol, reused: req.reusedSocket, localPort: socket.localPort })
        })
      },
    )
    req.on('error', fail)
    req.end(o.body)
  })
}

/** A connection whose bytes and closing are recorded. */
export type Watched<S extends Socket = Socket> = {
  socket: S
  /** when it was established (TCP connect, or the end of the TLS handshake) */
  openedAt: number
  /** resolves with the time it closed */
  closed: Promise<number>
  isClosed(): boolean
  text(): string
  /** waits until the received text satisfies [check], or fails after [ms] */
  waitText(check: (t: string) => boolean, ms: number): Promise<string>
}

function watch<S extends Socket>(socket: S, openedAt: number): Watched<S> {
  let closedFlag = false
  const parts: Buffer[] = []
  const waiters = new Set<() => void>()
  socket.on('data', (p: Buffer) => {
    parts.push(p)
    for (const w of [...waiters]) w()
  })
  socket.on('error', () => {})
  const closed = new Promise<number>((done) =>
    socket.once('close', () => {
      closedFlag = true
      done(Date.now())
      for (const w of [...waiters]) w()
    }),
  )
  const text = (): string => Buffer.concat(parts).toString('latin1')
  return {
    socket,
    openedAt,
    closed,
    isClosed: () => closedFlag,
    text,
    waitText: (check, ms) =>
      new Promise((done, fail) => {
        const look = (): void => {
          if (check(text())) {
            clearTimeout(timer)
            waiters.delete(look)
            done(text())
          } else if (closedFlag) {
            clearTimeout(timer)
            waiters.delete(look)
            fail(new Error(`closed before the expected answer; got ${JSON.stringify(text().slice(0, 200))}`))
          }
        }
        const timer = setTimeout(() => {
          waiters.delete(look)
          fail(new Error(`no expected answer within ${ms} ms; got ${JSON.stringify(text().slice(0, 200))}`))
        }, ms)
        waiters.add(look)
        look()
      }),
  }
}

/** A plain TCP connection that sends nothing unless the test writes; resolves once connected. */
export function tcpOpen(port: number, host = '127.0.0.1'): Promise<Watched> {
  return new Promise((done, fail) => {
    const s = netConnect({ port, host })
    s.once('error', fail)
    s.once('connect', () => {
      s.off('error', fail)
      done(watch(s, Date.now()))
    })
  })
}

export type TlsOpen = {
  host?: string
  key?: string
  cert?: string
  minVersion?: SecureVersion
  maxVersion?: SecureVersion
  ciphers?: string
}

/** A TLS connection that says nothing after the handshake unless the test writes; resolves once secure. */
export function tlsOpen(port: number, o: TlsOpen = {}): Promise<Watched<TLSSocket> & { serverFp: string }> {
  return new Promise((done, fail) => {
    const s = tlsConnect({
      port,
      host: o.host ?? '127.0.0.1',
      rejectUnauthorized: false,
      key: o.key,
      cert: o.cert,
      minVersion: o.minVersion,
      maxVersion: o.maxVersion,
      ciphers: o.ciphers,
    })
    s.once('error', fail)
    s.once('secureConnect', () => {
      s.off('error', fail)
      done({ ...watch(s, Date.now()), serverFp: fpOf(s) })
    })
  })
}

/** Whether an HTTP/1.1 response with a Content-Length has fully arrived in [text]. */
export function wholeResponse(text: string): boolean {
  const end = text.indexOf('\r\n\r\n')
  if (end === -1) return false
  const m = /\r\ncontent-length:\s*(\d+)/i.exec(text.slice(0, end))
  return m !== null && Buffer.byteLength(text.slice(end + 4), 'latin1') >= Number(m[1])
}

/** Resolves with the connection error's code when connecting to [port] fails, or null when it connects. */
export function connectError(port: number, host = '127.0.0.1'): Promise<string | null> {
  return new Promise((done) => {
    const s = netConnect({ port, host })
    s.once('error', (e: NodeJS.ErrnoException) => done(e.code ?? 'error'))
    s.once('connect', () => {
      s.destroy()
      done(null)
    })
  })
}
