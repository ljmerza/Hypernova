// A test phone for the whole server: its keys and certificate requests (openssl), its calls over the
// local-network listener (HTTPS with the server's certificate pinned, its device certificate when it has one),
// its calls on the loopback APIs with headers of the test's choosing, and its WebSockets. No product import (only host/e2e.ts's protocolHeaders).
import { execFileSync } from 'node:child_process'
import { createHash, X509Certificate } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { request as httpRequest } from 'node:http'
import type { IncomingHttpHeaders, IncomingMessage } from 'node:http'
import { request as httpsRequest } from 'node:https'
import type { Agent } from 'node:https'
import { connect as netConnect } from 'node:net'
import type { TLSSocket } from 'node:tls'
import { join } from 'node:path'
import WebSocket from 'ws'
import { protocolHeaders } from '../../helpers/e2e.ts'

const OPENSSL = '/usr/bin/openssl'
let made = 0

export const sha256Hex = (der: Buffer): string => createHash('sha256').update(der).digest('hex')

/** A phone's key (PEM, and where it is) and the certificate it presents (PEM), once it has one. */
export type PhoneKey = { path: string; pem: string }
export type Creds = { key: string; cert: string }

export function newKey(dir: string): PhoneKey {
  const path = join(dir, `phone-key-${++made}.pem`)
  execFileSync(OPENSSL, ['ecparam', '-name', 'prime256v1', '-genkey', '-noout', '-out', path], { cwd: dir, stdio: ['ignore', 'pipe', 'pipe'] })
  return { path, pem: readFileSync(path, 'utf8') }
}

/** The base64 DER of a PKCS#10 request for [key] with subject CN=[deviceId], signed with SHA-256. */
export function csrBase64(dir: string, key: PhoneKey, deviceId: string): string {
  const path = join(dir, `phone-csr-${++made}.der`)
  execFileSync(OPENSSL, ['req', '-new', '-key', key.path, '-subj', `/CN=${deviceId}`, '-sha256', '-outform', 'DER', '-out', path], {
    cwd: dir,
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  return readFileSync(path).toString('base64')
}

/** A self-signed client certificate for [key] named CN=[cn] (PEM): one no CA of the server's signed. */
export function selfSignedPem(dir: string, key: PhoneKey, cn: string): string {
  const path = join(dir, `phone-self-${++made}.pem`)
  execFileSync(
    OPENSSL,
    ['req', '-x509', '-new', '-key', key.path, '-subj', `/CN=${cn}`, '-sha256', '-days', '30', '-addext', 'extendedKeyUsage=clientAuth', '-out', path],
    { cwd: dir, stdio: ['ignore', 'pipe', 'pipe'] },
  )
  return readFileSync(path, 'utf8')
}

export const pemOfBase64Der = (b64: string): string => new X509Certificate(Buffer.from(b64, 'base64')).toString()

export type PhoneGot = {
  status: number
  headers: IncomingHttpHeaders
  text: string
  json: any
  /** over the listener: SHA-256 of the certificate the server presented */
  serverFp: string
  /** whether the request went over a connection an earlier one had used */
  reused: boolean
}

const parse = (text: string): any => {
  try {
    return text ? JSON.parse(text) : null
  } catch {
    return null
  }
}

export type LanCall = {
  port: number
  /** where to connect: 127.0.0.1 unless said (::1 for IPv6) */
  host?: string
  method?: string
  path: string
  /** the bearer token, if any */
  token?: string | null
  /** the device's key and certificate, if it presents one */
  creds?: Creds | null
  /** the Host header, as a phone on the Wi-Fi sends it; the connected address by default */
  hostHeader?: string
  headers?: Record<string, string>
  /** a JSON body (or a string sent as it is) */
  body?: unknown
  agent?: Agent
  /** the server fingerprint the phone pins: another certificate fails the call */
  pin?: string
}

/** One HTTPS request over the local-network listener, as the phone app makes it (`Protocol: 2` on `/api/…` paths). */
export function lanCall(o: LanCall): Promise<PhoneGot> {
  const host = o.host ?? '127.0.0.1'
  const sent = o.body === undefined ? undefined : typeof o.body === 'string' ? o.body : JSON.stringify(o.body)
  const headers: Record<string, string | number> = {
    host: o.hostHeader ?? (host.includes(':') ? `[${host}]:${o.port}` : `${host}:${o.port}`),
    ...protocolHeaders(o.method ?? 'GET', o.path),
    ...(o.headers ?? {}),
  }
  if (o.token) headers.authorization = `Bearer ${o.token}`
  if (sent !== undefined) {
    if (!Object.keys(headers).some((h) => h.toLowerCase() === 'content-type')) headers['content-type'] = 'application/json'
    headers['content-length'] = Buffer.byteLength(sent)
  }
  return new Promise((done, fail) => {
    const req = httpsRequest(
      {
        host,
        port: o.port,
        method: o.method ?? 'GET',
        path: o.path,
        headers,
        agent: o.agent ?? false,
        rejectUnauthorized: false,
        key: o.creds?.key,
        cert: o.creds?.cert,
      },
      (res) => {
        const peer = (res.socket as TLSSocket).getPeerX509Certificate()
        const serverFp = peer ? sha256Hex(Buffer.from(peer.raw)) : ''
        if (o.pin !== undefined && serverFp !== o.pin) {
          req.destroy()
          fail(new Error(`pinned ${o.pin}, the server presented ${serverFp}`))
          return
        }
        const parts: Buffer[] = []
        res.on('data', (p: Buffer) => parts.push(p))
        res.on('end', () => {
          const text = Buffer.concat(parts).toString('utf8')
          done({ status: res.statusCode ?? 0, headers: res.headers, text, json: parse(text), serverFp, reused: req.reusedSocket })
        })
      },
    )
    req.on('error', fail)
    req.end(sent)
  })
}

/** One plain HTTP request to a loopback API, with headers of the test's choosing (a proxy's, say). */
export function loopbackCall(o: { port: number; method?: string; path: string; token?: string | null; headers?: Record<string, string>; body?: unknown }): Promise<PhoneGot> {
  const sent = o.body === undefined ? undefined : JSON.stringify(o.body)
  const headers: Record<string, string | number> = { host: `127.0.0.1:${o.port}`, ...protocolHeaders(o.method ?? 'GET', o.path), ...(o.headers ?? {}) }
  if (o.token) headers.authorization = `Bearer ${o.token}`
  if (sent !== undefined) {
    headers['content-type'] = 'application/json'
    headers['content-length'] = Buffer.byteLength(sent)
  }
  return new Promise((done, fail) => {
    const req = httpRequest({ host: '127.0.0.1', port: o.port, method: o.method ?? 'GET', path: o.path, headers }, (res) => {
      const parts: Buffer[] = []
      res.on('data', (p: Buffer) => parts.push(p))
      res.on('end', () => {
        const text = Buffer.concat(parts).toString('utf8')
        done({ status: res.statusCode ?? 0, headers: res.headers, text, json: parse(text), serverFp: '', reused: req.reusedSocket })
      })
    })
    req.on('error', fail)
    req.end(sent)
  })
}

/** The error code connecting to [port] gives (ECONNREFUSED, say), or null when it connects. */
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

/** A WebSocket whose messages (parsed JSON) and closing are recorded. */
export type Socketed = {
  ws: WebSocket
  messages: any[]
  /** the TLS server certificate's SHA-256, over the listener ('' on plain ws) */
  serverFp: string
  closed: Promise<{ code: number; reason: string }>
  /** the first message matching [match] (from the start), or fails after [ms] */
  next(match: (m: any) => boolean, ms?: number, from?: number): Promise<any>
}

/** Opens a WebSocket (`Protocol: 2` on `/api/…` paths); resolves once open, fails with the HTTP status when the upgrade is refused. */
export function openSocket(url: string, creds?: Creds | null): Promise<Socketed> {
  return new Promise((done, fail) => {
    const headers = protocolHeaders('GET', new URL(url).pathname)
    const ws = new WebSocket(url, { rejectUnauthorized: false, key: creds?.key, cert: creds?.cert, headers })
    const messages: any[] = []
    const waiters = new Set<() => void>()
    let serverFp = ''
    ws.on('message', (data) => {
      messages.push(parse(String(data)))
      for (const w of [...waiters]) w()
    })
    const closed = new Promise<{ code: number; reason: string }>((ok) => ws.once('close', (code, reason) => ok({ code, reason: String(reason) })))
    ws.once('upgrade', (res: IncomingMessage) => {
      const peer = (res.socket as TLSSocket).getPeerX509Certificate?.()
      serverFp = peer ? sha256Hex(Buffer.from(peer.raw)) : ''
    })
    ws.once('unexpected-response', (_req, res: IncomingMessage) => {
      res.resume()
      ws.terminate()
      fail(Object.assign(new Error(`upgrade refused with HTTP ${res.statusCode}`), { status: res.statusCode ?? 0 }))
    })
    ws.once('error', (e) => fail(e))
    ws.once('open', () =>
      done({
        ws,
        messages,
        get serverFp() {
          return serverFp
        },
        closed,
        next: (match, ms = 5000, from = 0) =>
          new Promise((ok, no) => {
            const look = (): void => {
              const hit = messages.slice(from).find((m) => match(m))
              if (hit !== undefined) {
                clearTimeout(timer)
                waiters.delete(look)
                ok(hit)
              }
            }
            const timer = setTimeout(() => {
              waiters.delete(look)
              no(new Error(`no matching message within ${ms} ms; got ${JSON.stringify(messages).slice(0, 400)}`))
            }, ms)
            waiters.add(look)
            look()
          }),
      }),
    )
  })
}

/** The HTTP status a refused WebSocket upgrade gets (fails if the upgrade succeeds). */
export async function refusedStatus(url: string, creds?: Creds | null): Promise<number> {
  try {
    const s = await openSocket(url, creds)
    s.ws.terminate()
    throw new Error('the upgrade was accepted')
  } catch (e) {
    const status = (e as { status?: unknown }).status
    if (typeof status === 'number') return status
    throw e
  }
}
