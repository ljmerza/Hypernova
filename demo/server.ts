// The demo server: answers the phone app as a real server would, from the made-up replies in demo/data, so
// screenshots can be taken with nothing real behind them. SPEC.md is the contract; NOTES.md explains the choices.
//
//   node demo/server.ts                every server in demo/data
//   node demo/server.ts orion vega     just those
//
// Started plainly it is a launcher (one child per server); started with HYPERNOVA_DEMO_CHILD it is one server.
import { spawn, type ChildProcess } from 'node:child_process'
import { chmodSync, mkdirSync, readdirSync, renameSync, writeFileSync } from 'node:fs'
import { readFile, readdir } from 'node:fs/promises'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { createServer } from 'node:https'
import { createRequire } from 'node:module'
import { homedir } from 'node:os'
import { isAbsolute, join, relative, resolve as resolvePath } from 'node:path'
import type { Duplex } from 'node:stream'
import type { TLSSocket } from 'node:tls'
import { fileURLToPath } from 'node:url'
import type { WebSocket, WebSocketServer } from 'ws'
import { resolve } from './placeholders.ts'

type Json = null | boolean | number | string | Json[] | { [k: string]: Json }
type Obj = { [k: string]: Json }

const HERE = import.meta.dirname
const SELF = fileURLToPath(import.meta.url)
const DATA = join(HERE, 'data')
const DAEMON = join(HERE, '..', 'daemon')

const DEFAULT_PORT = 47341
const DEFAULT_ADDRESS = '10.0.2.2'
const PING_MS = 25_000
const NAME_MAX = 60

/** Every server: the sub-folders of demo/data, sorted by name. */
function allServers(): string[] {
  return readdirSync(DATA, { withFileTypes: true })
    .filter((e) => e.isDirectory())
    .map((e) => e.name)
    .sort()
}

function basePort(): number {
  const raw = process.env.HYPERNOVA_DEMO_PORT
  if (raw === undefined || raw === '') return DEFAULT_PORT
  const n = Number(raw)
  if (!Number.isInteger(n) || n < 1 || n > 65535) throw new Error(`HYPERNOVA_DEMO_PORT must be a usable port number, 1 to 65535, but it is "${raw}"`)
  return n
}

const demoHome = (): string => resolvePath(process.env.HYPERNOVA_DEMO_HOME || join(homedir(), '.cache', 'hypernova-demo'))

function checkNames(names: string[], servers: string[]): void {
  for (const n of names) {
    if (!servers.includes(n)) throw new Error(`${n}: no demo server has this name; the demo's servers are ${servers.join(', ')}`)
  }
}

// ---------------------------------------------------------------------------------------------- the launcher

function launch(asked: string[]): void {
  const servers = allServers()
  checkNames(asked, servers)
  const run = asked.length ? servers.filter((s) => asked.includes(s)) : servers
  const base = basePort()
  const home = demoHome()
  const children = new Map<string, ChildProcess>()
  const stopAll = (): void => {
    for (const c of children.values()) if (c.exitCode === null && c.signalCode === null) c.kill('SIGTERM')
  }
  for (const name of run) {
    const port = base + servers.indexOf(name)
    const child = spawn(process.execPath, [SELF], {
      stdio: 'inherit',
      env: {
        ...process.env,
        HYPERNOVA_DEMO_CHILD: name,
        HYPERNOVA_DEMO_CHILD_PORT: String(port),
        HYPERNOVA_SUPPORT: join(home, name),
        HYPERNOVA_LOGS: join(home, name, 'logs'),
      },
    })
    children.set(name, child)
    child.on('exit', (code, signal) => {
      if (code !== null && code !== 0) {
        process.stderr.write(`${name}: this demo server's process ended with exit code ${code}\n`)
        process.exitCode = code
      }
      if (signal === null) stopAll()
    })
  }
  for (const sig of ['SIGINT', 'SIGTERM'] as const) process.on(sig, stopAll)
}

// ------------------------------------------------------------------------------------------------ a server

type Store = typeof import('../daemon/src/store.ts')
type Tls = typeof import('../daemon/src/tls.ts')
type Util = typeof import('../daemon/src/util.ts')
type Device = import('../daemon/src/store.ts').Device

/** A refusal: answered as { error: { code, message } } with its status. */
class Refusal extends Error {
  status: number
  code: string
  constructor(status: number, code: string, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}
const notInDemo = (message: string): Refusal => new Refusal(404, 'not_in_demo', message)
/** The not_in_demo message for a method other than GET (CHANGE-1 wording). */
const GET_ONLY = 'This demo server answers reads only and never changes anything'

const isObj = (v: unknown): v is Obj => !!v && typeof v === 'object' && !Array.isArray(v)
const SAFE_ID = /^[A-Za-z0-9_-]+$/
const PERIODS = ['day', 'week', 'month', 'year', 'lifetime']

/** Text of a value: a string as it is, a number or boolean written out, anything else undefined. */
function asText(v: unknown): string | undefined {
  if (typeof v === 'string') return v
  if (typeof v === 'number' || typeof v === 'boolean') return String(v)
  return undefined
}
/** At most [n] characters (code points, so a surrogate pair is never split). */
const cut = (s: string, n: number): string => Array.from(s).slice(0, n).join('')

/** The bearer token of a request's Authorization header, or ''. */
function bearer(req: IncomingMessage): string {
  const m = /^Bearer\s+(.+)$/i.exec(req.headers.authorization ?? '')
  return m ? m[1]!.trim() : ''
}

async function serve(name: string, port: number): Promise<void> {
  const home = demoHome()
  const folder = resolvePath(process.env.HYPERNOVA_SUPPORT ?? '')
  const rel = relative(home, folder)
  if (!rel || rel.startsWith('..') || isAbsolute(rel)) throw new Error(`This demo server won't run in ${folder}, since that folder is outside the demo's home ${home}`)
  checkNames([name], allServers())
  mkdirSync(folder, { recursive: true, mode: 0o700 })

  // Only now, with HYPERNOVA_SUPPORT set for this server, may the daemon's modules be loaded.
  const store: Store = await import('../daemon/src/store.ts')
  const tls: Tls = await import('../daemon/src/tls.ts')
  const util: Util = await import('../daemon/src/util.ts')
  const requireDaemon = createRequire(join(DAEMON, 'package.json'))
  const ws = requireDaemon('ws') as typeof import('ws')

  const identity = tls.serverIdentity()
  if (!identity) throw new Error(`${name}: can't serve without certificates, and none could be created in ${folder}`)

  const address = process.env.HYPERNOVA_DEMO_ADDRESS || DEFAULT_ADDRESS
  const dataDir = join(DATA, name)

  // ----- reply files

  /** A reply file (path under the server's data folder, with "/"), read now, placeholders resolved. */
  async function reply(file: string, fallback?: () => Json): Promise<Json> {
    let text: string
    try {
      text = await readFile(join(dataDir, ...file.split('/')), 'utf8')
    } catch (e) {
      const code = (e as NodeJS.ErrnoException).code
      if (code === 'ENOENT' || code === 'ENOTDIR') {
        if (fallback) return fallback()
        throw notInDemo(`The demo has no ${file}.`)
      }
      throw e
    }
    return resolve(JSON.parse(text) as Json)
  }
  async function snapshotFile(): Promise<Obj> {
    const s = await reply('snapshot.json')
    if (!isObj(s)) throw new Error('snapshot.json must hold a JSON object, and this one holds something else')
    return s
  }
  const mac = async (): Promise<Json> => (await snapshotFile()).mac ?? null
  async function macName(): Promise<string> {
    const m = await mac()
    return isObj(m) && typeof m.name === 'string' ? m.name : name
  }

  async function snapshotFor(device: Device | null): Promise<Obj> {
    const s = await snapshotFile()
    return { ...s, lan: { port, addresses: [address], fingerprint: identity!.fingerprint, deviceCert: store.hasDeviceCert(device) } }
  }

  // ----- the pairing code

  let code = ''
  let link = ''
  async function newCode(): Promise<void> {
    code = util.randomToken(16)
    let n: string
    try {
      n = await macName()
    } catch {
      n = name
    }
    const q = new URLSearchParams()
    q.set('v', '1')
    q.set('u', `https://${address}:${port}`)
    q.set('c', code)
    q.set('n', n)
    q.set('fp', identity!.fingerprint)
    q.set('lan', address)
    q.set('lp', String(port))
    link = `hypernova://pair?${q.toString()}`
    const file = join(folder, 'pair-link')
    const tmp = `${file}.${process.pid}.tmp`
    writeFileSync(tmp, link + '\n', { mode: 0o600 })
    chmodSync(tmp, 0o600)
    renameSync(tmp, file)
  }
  await newCode()

  // ----- who is asking

  /** The connection's certified device: its CA-checked certificate is a device's current one, named by its CN. */
  function certifiedDevice(socket: unknown): Device | null {
    const s = socket as Partial<TLSSocket>
    if (!s || typeof s.getPeerCertificate !== 'function' || !s.encrypted || !s.authorized) return null
    const peer = s.getPeerCertificate()
    if (!peer || !peer.raw) return null
    const d = store.deviceForCert(tls.certFingerprint(peer.raw))
    const cn = (peer.subject as { CN?: unknown } | undefined)?.CN
    return d && typeof cn === 'string' && d.id === cn ? d : null
  }

  // ----- requests

  function send(res: ServerResponse, status: number, value: unknown): void {
    const body = JSON.stringify(value)
    res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) })
    res.end(body)
  }

  async function readBody(req: IncomingMessage): Promise<Obj> {
    const chunks: Buffer[] = []
    for await (const c of req) chunks.push(c as Buffer)
    try {
      const v = JSON.parse(Buffer.concat(chunks).toString('utf8')) as unknown
      return isObj(v) ? v : {}
    } catch {
      return {}
    }
  }

  async function route(req: IncomingMessage, method: string, path: string, query: URLSearchParams): Promise<Json> {
    const body = await readBody(req)
    const open = (method === 'GET' && path === '/v1/health') || (method === 'POST' && path === '/v1/pair') || (method === 'POST' && path === '/v1/device/cert')
    const tokenDevice = store.deviceForToken(bearer(req))
    if (!open) {
      const certified = certifiedDevice(req.socket)
      if (!certified) throw new Refusal(401, 'device_cert_required', 'This route needs your device certificate on the local network.')
      if (tokenDevice && tokenDevice.id !== certified.id) throw new Refusal(401, 'wrong_device', 'That token belongs to another device.')
    }

    if (path === '/v1/health') return { ok: true, protocol: 1, name: await macName() }

    if (method === 'POST' && path === '/v1/pair') {
      if (asText(body.code) !== code) throw new Refusal(403, 'code_expired', 'This pairing code has expired or was already used.')
      await newCode()
      const installId = typeof body.installId === 'string' ? body.installId : undefined
      if (installId !== undefined) {
        for (const d of store.listDevices()) if (d.installId === installId) store.removeDevice(d.id)
      }
      const now = Date.now()
      const token = util.randomToken(32)
      const device = store.addDevice(
        {
          id: util.randomToken(8),
          name: cut(asText(body.deviceName) || 'Phone', NAME_MAX),
          model: cut(asText(body.model) ?? '', NAME_MAX),
          createdAt: now,
          lastSeenAt: now,
          ...(installId !== undefined ? { installId } : {}),
        },
        token,
      )
      return { token, deviceId: device.id, mac: await mac() }
    }

    const device = tokenDevice
    if (!device) throw new Refusal(401, 'unauthorized', 'This phone is not paired with this server.')

    if (method === 'POST' && path === '/v1/device/cert') {
      try {
        const issued = tls.issueDeviceCert(device.id, asText(body.csr) ?? '')
        store.setDeviceCert(device.id, issued.certFingerprint, issued.expiresAt)
        return { cert: issued.cert.toString('base64'), ca: issued.ca.toString('base64'), fingerprint: issued.fingerprint }
      } catch (e) {
        if (e instanceof tls.TlsError) throw new Refusal(e.code === 'no_tls' ? 503 : 400, e.code, e.message)
        throw e
      }
    }
    if (method === 'POST' && path === '/v1/usage/refresh') return { usage: (await snapshotFile()).usage ?? null }
    if (method !== 'GET') throw notInDemo(GET_ONLY)

    if (path === '/v1/snapshot') return await snapshotFor(device)
    if (path === '/v1/usage') return (await snapshotFile()).usage ?? null
    if (path === '/v2/activity') {
      const p = query.get('period') || 'week'
      if (!PERIODS.includes(p)) throw new Refusal(400, 'bad_period', 'No such period.')
      return await reply(`activity-${p}.json`)
    }
    if (path === '/v2/deferred') return { items: [] }
    if (path === '/v1/models') return await reply('models.json')
    if (path === '/v1/commands') return await reply('commands.json')

    const m = /^\/v1\/sessions\/([A-Za-z0-9_-]+)\/(.+)$/.exec(path)
    if (m) return await sessionRoute(m[1]!, m[2]!, query)
    throw notInDemo(`The demo has no ${path}.`)
  }

  async function sessionRoute(id: string, what: string, query: URLSearchParams): Promise<Json> {
    const dir = `sessions/${id}`
    switch (what) {
      case 'events': {
        const r = await reply(`${dir}/events.json`, () => ({ events: [] }))
        const limit = Number(query.get('limit'))
        if (isObj(r) && Array.isArray(r.events) && Number.isFinite(limit) && limit > 0) {
          return { ...r, events: r.events.slice(Math.max(0, r.events.length - Math.ceil(limit))) }
        }
        return r
      }
      case 'agents':
        return await reply(`${dir}/agents.json`, () => ({ agents: [], workflows: [], shells: [] }))
      case 'usage':
        return await reply(`${dir}/usage.json`)
      case 'todos':
        return await reply(`${dir}/todos.json`, () => ({ todos: [], updatedAt: null }))
      case 'changes':
        return await reply(`${dir}/changes.json`)
      case 'changes/diff': {
        const p = query.get('path')
        let files: string[] = []
        try {
          files = (await readdir(join(dataDir, 'sessions', id))).filter((f) => /^diff.*\.json$/.test(f)).sort()
        } catch (e) {
          const c = (e as NodeJS.ErrnoException).code
          if (c !== 'ENOENT' && c !== 'ENOTDIR') throw e
        }
        if (p !== null) {
          for (const f of files) {
            const d = await reply(`${dir}/${f}`)
            if (isObj(d) && d.path === p) return d
          }
        }
        throw new Refusal(404, 'unchanged', 'That file has no changes.')
      }
    }
    const a = /^agents\/([A-Za-z0-9_-]+)\/events$/.exec(what)
    if (a) return await reply(`${dir}/agent-${a[1]}-events.json`, () => ({ events: [], cursor: null, full: true }))
    throw notInDemo(`The demo has no ${what} for that session.`)
  }

  async function onRequest(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const method = req.method ?? 'GET'
    const url = req.url ?? '/'
    const q = url.indexOf('?')
    const path = q < 0 ? url : url.slice(0, q)
    const query = new URLSearchParams(q < 0 ? '' : url.slice(q + 1))
    try {
      send(res, 200, await route(req, method, path, query))
    } catch (e) {
      if (e instanceof Refusal) {
        if (e.code === 'not_in_demo') process.stdout.write(`${name}: the demo data has no reply for ${method} ${url}\n`)
        send(res, e.status, { error: { code: e.code, message: e.message } })
        return
      }
      console.error(`${name}: the request ${method} ${path} failed with this error:`, e)
      if (!res.headersSent) send(res, 500, { error: { code: 'demo_failed', message: String(e) } })
      else res.destroy()
    }
  }

  // ----- the feed

  const wss: WebSocketServer = new ws.WebSocketServer({ noServer: true, perMessageDeflate: true })

  function onUpgrade(req: IncomingMessage, socket: Duplex, head: Buffer): void {
    socket.on('error', () => {})
    const url = req.url ?? '/'
    const q = url.indexOf('?')
    const path = q < 0 ? url : url.slice(0, q)
    const certified = certifiedDevice(req.socket)
    const token = bearer(req) || new URLSearchParams(q < 0 ? '' : url.slice(q + 1)).get('token') || ''
    const tokenDevice = store.deviceForToken(token)
    if (path !== '/v1/ws' || !certified || !tokenDevice || tokenDevice.id !== certified.id) {
      socket.end('HTTP/1.1 401 Unauthorized\r\n\r\n')
      return
    }
    wss.handleUpgrade(req, socket, head, (client) => void onFeed(client, certified))
  }

  async function onFeed(client: WebSocket, device: Device): Promise<void> {
    client.on('error', () => {})
    process.stdout.write(`${name}: the phone ${device.name} has connected over mutual TLS\n`)
    const timer = setInterval(() => {
      if (client.readyState === client.OPEN) client.send(JSON.stringify({ t: 'ping' }))
    }, PING_MS)
    client.on('close', () => clearInterval(timer))
    try {
      const snapshot = await snapshotFor(device)
      if (client.readyState === client.OPEN) client.send(JSON.stringify({ t: 'snapshot', snapshot }))
    } catch (e) {
      console.error(`${name}: building the feed's first snapshot went wrong:`, e)
    }
  }

  // ----- listening

  const server = createServer(
    { key: identity.key, cert: identity.cert, ca: identity.ca, requestCert: true, rejectUnauthorized: false, minVersion: 'TLSv1.2' },
    (req, res) => void onRequest(req, res),
  )
  server.on('tlsClientError', () => {})
  server.on('upgrade', onUpgrade)
  server.on('error', (e: Error) => {
    process.stderr.write(`${name}: unable to open port ${port} for listening: ${e.message}\n`)
    process.exit(1)
  })
  server.listen(port, '127.0.0.1', () => {
    process.stdout.write(`${name}: serving at https://127.0.0.1:${port}; a new phone can pair with ${link}\n`)
  })

  let stopping = false
  const stop = (): void => {
    if (stopping) return
    stopping = true
    for (const c of wss.clients) c.terminate()
    wss.close()
    server.closeAllConnections()
    server.close(() => process.exit(0))
    setTimeout(() => process.exit(0), 2000).unref()
  }
  process.on('SIGTERM', stop)
  process.on('SIGINT', stop)
}

// ------------------------------------------------------------------------------------------------ start

const child = process.env.HYPERNOVA_DEMO_CHILD
if (child) {
  const port = Number(process.env.HYPERNOVA_DEMO_CHILD_PORT)
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error(`HYPERNOVA_DEMO_CHILD_PORT should hold this child's port number, 1 to 65535, yet holds "${process.env.HYPERNOVA_DEMO_CHILD_PORT}"`)
  await serve(child, port)
} else {
  launch(process.argv.slice(2))
}
