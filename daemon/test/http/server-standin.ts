// A stand-in host for the tests: records every call, runs a stand-in local-network listener.
import { createServer, request } from 'node:http'
import type { IncomingMessage, Server, ServerResponse, IncomingHttpHeaders } from 'node:http'
import type { AddressInfo } from 'node:net'
import type { Duplex } from 'node:stream'
import { mkdtempSync, rmSync, writeFileSync, readFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { WebSocket } from 'ws'
import { Refusal, answer } from '../../src/http/kit.ts'
import type { Call, Route } from '../../src/http/kit.ts'
import { openServers } from '../../src/http/server.ts'
import type { ServerHost, Servers, Started } from '../../src/http/server.ts'

export const ADMIN = 'admin-secret-token-0123456789'
export const TOKENS: Record<string, string> = { tokA: 'devA', tokB: 'devB' }
/** The header the stand-in local-network listener reads a "verified certificate" from: `<device>:<fingerprint>`. */
export const CERT_HEADER = 'x-test-cert'

export type ClientRec = { send(text: string): void; phone: boolean; resync?: () => void; removed: boolean }

export type Rig = {
  host: ServerHost
  servers: Servers
  started: Started
  api: number
  local: number
  lan: number
  dir: string
  debug: { on: boolean }
  logs: unknown[][]
  dbgs: { area: string; event: string; fields: Record<string, unknown> }[]
  dbgErrors: { area: string; event: string; err: unknown; fields: Record<string, unknown> }[]
  exits: number[]
  routeCalls: { list: string; call: Call }[]
  previews: { token: string; rest: string; setCookie: boolean }[]
  hooks: unknown[]
  qaSaves: unknown[]
  qaShots: { target: string; bytes: Buffer; contentType: string }[]
  clients: ClientRec[]
  relays: { term: string; ws: WebSocket; cols: number; rows: number }[]
  tickets: Map<string, { term: string; device: string | null }>
  startedCalls: number
  stopperCalls: number
  close(): Promise<void>
}

function tryEcho(list: string, rig: { routeCalls: Rig['routeCalls'] }, prefix: string): Route {
  return async (call) => {
    if (!call.path.startsWith(prefix)) return false
    rig.routeCalls.push({ list, call })
    answer(call.res, 200, { list, path: call.path, deviceId: call.deviceId, admin: call.admin, lan: call.lan, method: call.method })
    return true
  }
}

export async function makeRig(over: Partial<ServerHost> = {}): Promise<Rig> {
  const dir = mkdtempSync(join(tmpdir(), 'server-test-'))
  writeFileSync(join(dir, 'known.png'), 'PNGDATA')
  const certs = new WeakMap<object, { id: string; certFingerprint: string }>()
  let lanServer: Server | null = null

  const rig = {
    dir,
    debug: { on: false },
    logs: [] as unknown[][],
    dbgs: [] as Rig['dbgs'],
    dbgErrors: [] as Rig['dbgErrors'],
    exits: [] as number[],
    routeCalls: [] as Rig['routeCalls'],
    previews: [] as Rig['previews'],
    hooks: [] as unknown[],
    qaSaves: [] as unknown[],
    qaShots: [] as Rig['qaShots'],
    clients: [] as ClientRec[],
    relays: [] as Rig['relays'],
    tickets: new Map<string, { term: string; device: string | null }>(),
    startedCalls: 0,
    stopperCalls: 0,
  }

  const remember = (req: IncomingMessage, socket: Duplex) => {
    const h = req.headers[CERT_HEADER]
    if (typeof h === 'string') {
      const [id, fp] = h.split(':')
      certs.set(socket, { id: id!, certFingerprint: fp! })
    } else certs.delete(socket)
  }

  const openRoutes: Route[] = [
    async (call) => {
      const p = call.path
      if (p === '/v1/pair' || p === '/v1/device/cert' || p === '/download/android' || p === '/download/android/Hypernova.apk' || p === '/pair' || p === '/open') {
        rig.routeCalls.push({ list: 'open', call })
        answer(call.res, 200, { list: 'open', path: p, deviceId: call.deviceId, admin: call.admin, lan: call.lan })
        return true
      }
      return false
    },
    async (call) => {
      const p = call.path
      if (!p.startsWith('/throw/')) return false
      const kind = p.slice('/throw/'.length)
      if (kind === 'refusal') throw new Refusal(409, 'conflict', 'Nope.', { hint: 'try again', n: 2 })
      if (kind === 'plain') throw { status: 422, code: 'plain_code', message: 'Plain.', extra: { field: 'x' } }
      if (kind === 'error') throw new Error('boom')
      if (kind === 'string') throw 'just a string'
      if (kind === '501') throw { status: 501, code: 'not_here', message: 'Not on this machine.' }
      if (kind === '503') throw new Refusal(503, 'busy', 'Busy.')
      if (kind === 'body') { await call.body(); answer(call.res, 200, { ok: true }); return true }
      if (kind === 'twice') {
        const a = await call.body()
        const b = await call.body()
        answer(call.res, 200, { same: a === b, a })
        return true
      }
      if (kind === 'late') { call.res.writeHead(200, { 'content-type': 'text/plain' }); call.res.write('partial'); throw new Error('late') }
      return false
    },
  ]

  const host: ServerHost = {
    apiPort: 0,
    localPort: 0,
    protocol: 7,
    machine: 'Mac',
    machineName: () => 'test-box',
    adminToken: ADMIN,
    deviceForToken: (t) => (TOKENS[t] ? { id: TOKENS[t]! } : null),
    lanDevice: (socket) => certs.get(socket) ?? null,
    startLan(onRequest, onUpgrade) {
      lanServer = createServer((req, res) => {
        remember(req, req.socket)
        onRequest(req, res)
      })
      lanServer.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
        remember(req, socket)
        onUpgrade(req, socket, head)
      })
      lanServer.listen(0, '127.0.0.1')
    },
    stopLan: () => new Promise<void>((resolve) => {
      if (!lanServer) return resolve()
      lanServer.close(() => resolve())
      lanServer.closeAllConnections()
    }),
    sessionExists: (id) => id === 'live' || id === 'old-but-live',
    wasReplaced: (id) => id === 'old' || id === 'old-but-live',
    replacement: (id) => (id === 'old' ? 'new' : 'other'),
    openRoutes,
    pairedRoutes: [tryEcho('paired', rig, '/v1/echo'), tryEcho('paired', rig, '/v1/sessions/')],
    localRoutes: [tryEcho('local', rig, '/v1/local-only')],
    servePreview(_req, res, token, rest, setCookie) {
      rig.previews.push({ token, rest, setCookie })
      if (token !== 'good') return false
      res.writeHead(200, { 'content-type': 'text/plain' })
      res.end(`preview:${token}:${rest}:${setCookie}`)
      return true
    },
    hookPathOk: (p) => p === '/hooks/s3cret/event',
    async handleHook(event) {
      rig.hooks.push(event)
      return { handled: event }
    },
    qaPage: () => '<html>checklist</html>',
    qaState: () => ({ items: 3 }),
    qaSave(body) { rig.qaSaves.push(body); return { saved: true } },
    qaShot(target, bytes, contentType) { rig.qaShots.push({ target, bytes, contentType }); return `${target}-1.png` },
    qaShotPath: (name) => (name === 'known.png' ? join(dir, 'known.png') : null),
    sendFile(res, path) {
      res.writeHead(200, { 'content-type': 'image/png' })
      res.end(readFileSync(path))
    },
    snapshot: (deviceId) => ({ for: deviceId }),
    addClient(c) {
      const rec: ClientRec = Object.assign(c, { removed: false })
      rig.clients.push(rec)
      return () => { rec.removed = true }
    },
    redeemTicket(ticket) {
      const t = rig.tickets.get(ticket)
      if (!t) return null
      rig.tickets.delete(ticket)
      return t
    },
    relayPhone(term, ws, cols, rows) { rig.relays.push({ term, ws, cols, rows }) },
    started() {
      rig.startedCalls++
      return () => { rig.stopperCalls++ }
    },
    log: (...parts) => { rig.logs.push(parts) },
    debugOn: () => rig.debug.on,
    dbg: (area, event, fields) => { rig.dbgs.push({ area, event, fields }) },
    dbgError: (area, event, err, fields) => { rig.dbgErrors.push({ area, event, err, fields }) },
    exit: (code) => { rig.exits.push(code) },
    ...over,
  }

  const servers = openServers(host)
  const started = servers.start()
  const ls = lanServer as Server | null
  if (ls && !ls.listening) await new Promise<void>((r) => ls.once('listening', () => r()))
  await new Promise<void>((r) => setImmediate(r))
  const lanPort = ls ? (ls.address() as AddressInfo).port : 0

  return Object.assign(rig, {
    host, servers, started,
    api: started.apiPort,
    local: started.localPort,
    lan: lanPort,
    async close() {
      await started.close()
      rmSync(dir, { recursive: true, force: true })
    },
  })
}

export type Reply = { status: number; headers: IncomingHttpHeaders; text: string; json: any }

export function call(port: number, path: string, opts: { method?: string; headers?: Record<string, string>; body?: string | Buffer } = {}): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const headers: Record<string, string> = { ...opts.headers }
    if (opts.body !== undefined && !Object.keys(headers).some((h) => h.toLowerCase() === 'transfer-encoding')) {
      headers['content-length'] = String(Buffer.byteLength(opts.body))
    }
    const req = request({ host: '127.0.0.1', port, path, method: opts.method ?? 'GET', headers, agent: false }, (res) => {
      const chunks: Buffer[] = []
      res.on('data', (c: Buffer) => chunks.push(c))
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8')
        let json: any = undefined
        try { json = JSON.parse(text) } catch { json = undefined }
        resolve({ status: res.statusCode ?? 0, headers: res.headers, text, json })
      })
      res.on('error', reject)
    })
    req.on('error', reject)
    if (opts.body !== undefined) req.write(opts.body)
    req.end()
  })
}

export const bearer = (t: string) => ({ authorization: `Bearer ${t}` })
export const cert = (device: string, fp: string) => ({ [CERT_HEADER]: `${device}:${fp}` })

/** Opens a WebSocket; resolves with it once open, or with the HTTP status of a refused upgrade. */
export function openWs(port: number, path: string, headers: Record<string, string> = {}): Promise<{ ws: WebSocket; messages: string[]; refused?: number }> {
  return new Promise((resolve) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}${path}`, { headers })
    const messages: string[] = []
    ws.on('message', (d) => messages.push(d.toString()))
    ws.on('open', () => resolve({ ws, messages }))
    ws.on('unexpected-response', (_req, res) => {
      resolve({ ws, messages, refused: res.statusCode })
      res.resume()
    })
    ws.on('error', () => {})
  })
}

export function waitFor(cond: () => boolean, ms = 3000, label = ''): Promise<void> {
  const where = new Error('timed out waiting ' + label)
  return new Promise((resolve, reject) => {
    const t0 = Date.now()
    const tick = () => {
      if (cond()) return resolve()
      if (Date.now() - t0 > ms) return reject(where)
      setTimeout(tick, 5)
    }
    tick()
  })
}

export function closed(ws: WebSocket): Promise<{ code: number; reason: string }> {
  return new Promise((resolve) => {
    if (ws.readyState === ws.CLOSED) return resolve({ code: -1, reason: '' })
    ws.once('close', (code, reason) => resolve({ code, reason: reason.toString() }))
  })
}

export function ensure<T>(v: T | undefined | null): T {
  if (v === undefined || v === null) throw new Error('missing')
  return v
}

export { Refusal }
export type { Duplex, ServerResponse }
