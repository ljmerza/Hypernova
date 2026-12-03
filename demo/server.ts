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

/**
 * A refusal, thrown with today's code. Answered with its status as { refusal: { cause, sentence } } on an /api/
 * path (the code renamed by NEW_CODES) and as { error: { code, message } } anywhere else.
 */
class Refusal extends Error {
  status: number
  code: string
  extra: Obj
  constructor(status: number, code: string, message: string, extra: Obj = {}) {
    super(message)
    this.status = status
    this.code = code
    this.extra = extra
  }
}
/** The error.code rows of wire/mapping.tsv the demo can answer; a code with no row keeps its name. */
const NEW_CODES: Record<string, string> = {
  device_cert_required: 'certificate_needed',
  wrong_device: 'other_phone',
  unauthorized: 'not_signed',
  code_expired: 'pairing_code_spent',
  no_tls: 'needs_https',
  bad_csr: 'cert_request_wrong',
}
const isApi = (path: string): boolean => path.startsWith('/api/')
/** A refusal's JSON body for a request to [path]. */
function refusalBody(path: string, code: string, message: string, extra: Obj = {}): Obj {
  return isApi(path) ? { refusal: { cause: NEW_CODES[code] ?? code, sentence: message, ...extra } } : { error: { code, message } }
}

/** The protocol this demo speaks on /api/ (the Protocol header the app sends). */
const WIRE_VERSION = 2
/** Whether a request to [method] [path] must carry the Protocol header: every /api/ request but GET /api/health. */
const needsProtocol = (method: string, path: string): boolean => isApi(path) && !(method === 'GET' && path === '/api/health')
/** The 426 refusal for a Protocol header (as Node joins it), or null when it is the demo's own version. */
function protocolRefusal(header: string | string[] | undefined): Refusal | null {
  const raw = Array.isArray(header) ? header.join(', ') : (header ?? '')
  const n = /^[0-9]+$/.test(raw) ? Number(raw) : NaN
  if (n === WIRE_VERSION) return null
  const extra = { wireVersion: WIRE_VERSION }
  if (n > WIRE_VERSION) return new Refusal(426, 'server_too_old', 'This app speaks a newer protocol than this server. Update the server to use it.', extra)
  return new Refusal(426, 'app_too_old', 'This server speaks a newer protocol than this app. Update the app to use it.', extra)
}
const notInDemo = (message: string): Refusal => new Refusal(404, 'not_in_demo', message)
/** The not_in_demo message for a method other than GET (CHANGE-1 wording). */
const GET_ONLY = 'This demo server answers reads only and never changes anything'

const isObj = (v: unknown): v is Obj => !!v && typeof v === 'object' && !Array.isArray(v)
const SAFE_ID = /^[A-Za-z0-9_-]+$/
/** /api/stats?span= values (the GET /v2/activity query.period rows) and the activity-<file>.json each reads. */
const SPANS: Record<string, string> = { today: 'day', last7: 'week', last30: 'month', sinceJanuary: 'year', lifetime: 'lifetime' }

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

  const identity = tls.serverKeys()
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
  const computer = async (): Promise<Json> => (await snapshotFile()).computer ?? null
  async function computerHandle(): Promise<string> {
    const c = await computer()
    return isObj(c) && typeof c.handle === 'string' ? c.handle : name
  }

  async function overviewFor(device: Device | null): Promise<Obj> {
    const s = await snapshotFile()
    // The Lan rows of wire/mapping.tsv (CHANGE-4): listenOn is the port, certHash the identity's fingerprint.
    return { ...s, localNet: { listenOn: port, ips: [address], certHash: identity!.fingerprint, hasDeviceCertificate: store.hasPhoneCredential(device) } }
  }

  // ----- the pairing code

  let code = ''
  let link = ''
  async function newCode(): Promise<void> {
    code = util.freshToken(16)
    let n: string
    try {
      n = await computerHandle()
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
    const d = store.phoneForCredential(tls.credentialFingerprint(peer.raw))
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
    if (needsProtocol(method, path)) {
      const refused = protocolRefusal(req.headers.protocol)
      if (refused) throw refused
    }
    const open =
      (method === 'GET' && path === '/v1/health') ||
      (method === 'GET' && path === '/api/health') ||
      (method === 'POST' && path === '/api/link-phone') ||
      (method === 'POST' && path === '/api/phones/certificate')
    const tokenDevice = store.phoneForToken(bearer(req))
    if (!open) {
      const certified = certifiedDevice(req.socket)
      if (!certified) throw new Refusal(401, 'device_cert_required', 'This route needs your device certificate on the local network.')
      if (tokenDevice && tokenDevice.id !== certified.id) throw new Refusal(401, 'wrong_device', 'That token belongs to another device.')
    }

    if (path === '/v1/health') return { ok: true, protocol: 1, name: await computerHandle() }
    if (method === 'GET' && path === '/api/health') {
      const c = await computer()
      const latestApk = isObj(c) && c.latestApk !== undefined ? c.latestApk : null
      return { success: true, wireVersion: WIRE_VERSION, handle: await computerHandle(), latestApk }
    }

    if (method === 'POST' && path === '/api/link-phone') {
      if (asText(body.passcode) !== code) throw new Refusal(403, 'code_expired', 'This pairing code has expired or was already used.')
      await newCode()
      const installId = typeof body.appCopyRef === 'string' ? body.appCopyRef : undefined
      if (installId !== undefined) {
        for (const d of store.listPhones()) if (d.installId === installId) store.removePhone(d.id)
      }
      const now = Date.now()
      const token = util.freshToken(32)
      const device = store.storePhone(
        {
          id: util.freshToken(8),
          name: cut(asText(body.phoneName) || 'Phone', NAME_MAX),
          model: cut(asText(body.llm) ?? '', NAME_MAX),
          createdAt: now,
          lastSeenAt: now,
          ...(installId !== undefined ? { installId } : {}),
        },
        token,
      )
      return { secret: token, phoneRef: device.id, computer: await computer() }
    }

    const device = tokenDevice
    if (!device) throw new Refusal(401, 'unauthorized', 'This phone is not paired with this server.')

    if (method === 'POST' && path === '/api/phones/certificate') {
      try {
        const issued = tls.issuePhoneCredential(device.id, asText(body.certRequest) ?? '')
        store.setPhoneCredential(device.id, issued.certFingerprint, issued.expiresAt)
        return { certificate: issued.cert.toString('base64'), authority: issued.ca.toString('base64'), certHash: issued.fingerprint }
      } catch (e) {
        if (e instanceof tls.CertFault) throw new Refusal(e.code === 'needs_https' ? 503 : 400, e.code, e.message)
        throw e
      }
    }
    if (method === 'POST' && path === '/api/allowance/recheck') return { allowance: (await snapshotFile()).allowance ?? null }
    if (method !== 'GET') throw notInDemo(GET_ONLY)

    if (path === '/api/overview') return await overviewFor(device)
    if (path === '/api/allowance') return (await snapshotFile()).allowance ?? null
    if (path === '/api/stats') {
      const span = query.get('span') || 'last7'
      const file = Object.hasOwn(SPANS, span) ? SPANS[span] : undefined
      if (!file) throw new Refusal(400, 'bad_period', 'No such period.')
      return await reply(`activity-${file}.json`)
    }
    if (path === '/api/later') return { scheduled: [] }
    if (path === '/api/llms') return await reply('models.json')
    if (path === '/api/shortcuts') return await reply('commands.json')

    const m = /^\/api\/chats\/([A-Za-z0-9_-]+)\/(.+)$/.exec(path)
    if (m) return await chatRoute(m[1]!, m[2]!, query)
    throw notInDemo(`The demo has no ${path}.`)
  }

  /** /api/chats/<id>/<what>: the files keep their old names, under sessions/<id>/. */
  async function chatRoute(id: string, what: string, query: URLSearchParams): Promise<Json> {
    const dir = `sessions/${id}`
    switch (what) {
      case 'posts': {
        const r = await reply(`${dir}/events.json`, () => ({ posts: [] }))
        const most = Number(query.get('most'))
        if (isObj(r) && Array.isArray(r.posts) && Number.isFinite(most) && most > 0) {
          return { ...r, posts: r.posts.slice(Math.max(0, r.posts.length - Math.ceil(most))) }
        }
        return r
      }
      case 'workers':
        return await reply(`${dir}/agents.json`, () => ({ workers: [], pipelines: [], processes: [] }))
      case 'spend':
        return await reply(`${dir}/usage.json`)
      case 'checklist':
        return await reply(`${dir}/todos.json`, () => ({ checklist: [], revisedTime: null }))
      case 'git-status':
        return await reply(`${dir}/changes.json`)
      case 'git-status/patch': {
        const p = query.get('location')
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
            if (isObj(d) && d.location === p) return d
          }
        }
        throw new Refusal(404, 'unchanged', 'That file has no changes.')
      }
    }
    const a = /^workers\/([A-Za-z0-9_-]+)\/posts$/.exec(what)
    if (a) return await reply(`${dir}/agent-${a[1]}-events.json`, () => ({ posts: [], pageMark: null, whole: true }))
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
        send(res, e.status, refusalBody(path, e.code, e.message, e.extra))
        return
      }
      console.error(`${name}: the request ${method} ${path} failed with this error:`, e)
      if (!res.headersSent) send(res, 500, refusalBody(path, 'demo_failed', String(e)))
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
    if (needsProtocol(req.method ?? 'GET', path)) {
      const refused = protocolRefusal(req.headers.protocol)
      if (refused) {
        const body = JSON.stringify(refusalBody(path, refused.code, refused.message, refused.extra))
        socket.end(
          `HTTP/1.1 426 Upgrade Required\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`,
        )
        return
      }
    }
    const certified = certifiedDevice(req.socket)
    const token = bearer(req) || new URLSearchParams(q < 0 ? '' : url.slice(q + 1)).get('secret') || ''
    const tokenDevice = store.phoneForToken(token)
    if (path !== '/api/live' || !certified || !tokenDevice || tokenDevice.id !== certified.id) {
      socket.end('HTTP/1.1 401 Unauthorized\r\n\r\n')
      return
    }
    wss.handleUpgrade(req, socket, head, (client) => void onFeed(client, certified))
  }

  async function onFeed(client: WebSocket, device: Device): Promise<void> {
    client.on('error', () => {})
    process.stdout.write(`${name}: the phone ${device.name} has connected over mutual TLS\n`)
    const timer = setInterval(() => {
      if (client.readyState === client.OPEN) client.send(JSON.stringify({ topic: 'beat.sent' }))
    }, PING_MS)
    client.on('close', () => clearInterval(timer))
    try {
      const overview = await overviewFor(device)
      if (client.readyState === client.OPEN) client.send(JSON.stringify({ topic: 'overview.full', overview }))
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
