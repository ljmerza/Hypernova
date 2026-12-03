// Four small services: the usage meter from Claude Code's status-line files, project folders,
// serving a file as an HTTP answer, and previews (short-lived links to a folder's page or a dev server).
import type { ClientRequest, IncomingMessage, ServerResponse, OutgoingHttpHeaders } from 'node:http'
import { request as httpRequest } from 'node:http'
import {
  closeSync,
  constants as fsConstants,
  createReadStream,
  existsSync,
  fstatSync,
  mkdirSync,
  openSync,
  readdirSync,
  readFileSync,
  readSync,
  realpathSync,
  statSync,
  unlinkSync,
} from 'node:fs'
import { spawnSync } from 'node:child_process'
import { basename, dirname, isAbsolute, join, relative, resolve, sep } from 'node:path'
import { MACHINE } from './platform.ts'
import { LOOPBACK_PORT, CLI_PORT, STATE_DIR, log, freshToken } from './util.ts'
import { enclosurePath } from './attachments.ts'
import { paysByPlan, settings } from './store.ts'
import { fanOut, getChat, noteStatusEffort, noteStatusLlm, offerAllowance, workspacesFromChats } from './hub.ts'
import { FileError, openablePath, isSecretPlace, tooWide } from './files.ts'
import { isSecretFile } from './secretfiles.ts'
import { typeForPath, noExtension, sniff } from './mime.ts'
import { askSigninCheck } from './account.ts'

export { openablePath as allowedPath } from './files.ts'

const SECOND = 1000
const MINUTE = 60 * SECOND
const SIXTY_MINUTES = 60 * MINUTE

// =================================================================================================================
// Usage from the status-line files

const STATUS_PROBE_HOME = join(STATE_DIR, 'statusline')

const TEMP_MAX_AGE = 60 * SECOND
const STATUS_MAX_AGE = 6 * SIXTY_MINUTES
const FRESH_AGE = 10 * MINUTE
const PLAN_GONE_AFTER = 30 * MINUTE
const CHECK_EVERY = 30 * MINUTE

/** The usage meter's window as the hub takes it (the wire's `Window` rows): Claude Code's file keeps its own names. */
type Bucket = { percentUsed: number; refillTime: number }

/** Per session: the last API time seen and when its numbers were last true. */
const sessionsSeen = new Map<string, { api: number; at: number }>()
/** The newest modification time of any read file that had limits, across rounds. */
let limitsLastSeen: number | null = null
/** When the plan check was last asked for. */
let lastPlanCheck: number | null = null

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

const bucketOf = (w: unknown): Bucket | null => {
  if (!isObject(w)) return null
  const used = w.used_percentage
  if (used === null || used === undefined) return null
  const percentUsed = Number(used)
  if (!Number.isFinite(percentUsed)) return null
  const resets = Number(w.resets_at)
  return { percentUsed, refillTime: Number.isFinite(resets) ? resets * 1000 : 0 }
}

const changedAt = (p: string): number | null => {
  try {
    return statSync(p).mtimeMs
  } catch {
    return null
  }
}

export function readStatusLine(): void {
  let names: string[]
  try {
    names = readdirSync(STATUS_PROBE_HOME)
  } catch {
    return
  }
  const now = Date.now()
  let freshSubscription = 0
  let freshSubscriptionWithLimits = 0

  for (const name of names) {
    const file = join(STATUS_PROBE_HOME, name)
    try {
      if (name.includes('.json.')) {
        const st = statSync(file)
        if (now - st.mtimeMs > TEMP_MAX_AGE) {
          try {
            unlinkSync(file)
          } catch {}
        }
        continue
      }
      if (!name.endsWith('.json')) continue
      const st = statSync(file)
      if (!st.isFile()) continue
      const mtime = st.mtimeMs
      const age = now - mtime
      if (age > STATUS_MAX_AGE) continue

      let data: unknown
      try {
        data = JSON.parse(readFileSync(file, 'utf8'))
      } catch {
        continue
      }
      if (!isObject(data)) continue

      const rawSid = data.session_id
      const sid = rawSid === undefined || rawSid === null ? '' : String(rawSid)
      const model = isObject(data.model) ? data.model.id : undefined
      const effort = isObject(data.effort) ? data.effort.level : undefined
      noteStatusLlm(sid, model, mtime)
      noteStatusEffort(sid, effort, mtime)

      // When the numbers were last true.
      const key = sid !== '' ? sid : name
      const apiRaw = isObject(data.cost) ? data.cost.total_api_duration_ms : undefined
      const api = typeof apiRaw === 'number' && Number.isFinite(apiRaw) ? apiRaw : null
      let kept = sessionsSeen.get(key)
      if (!kept) {
        const transcript = typeof data.transcript_path === 'string' && data.transcript_path !== '' ? changedAt(data.transcript_path) : null
        kept = { api: api ?? 0, at: transcript ?? mtime }
        sessionsSeen.set(key, kept)
      } else {
        if (api !== null && api > kept.api) kept.at = mtime
        if (api !== null) kept.api = api
      }

      const limits = data.rate_limits
      const hasLimits = isObject(limits) && (isObject(limits.five_hour) || isObject(limits.seven_day))
      if (hasLimits && (limitsLastSeen === null || mtime > limitsLastSeen)) limitsLastSeen = mtime

      if (isObject(limits)) {
        const noFive = !isObject(limits.five_hour) && isObject(limits.seven_day)
        offerAllowance(bucketOf(limits.five_hour), bucketOf(limits.seven_day), kept.at, false, noFive)
      }

      if (age < FRESH_AGE && paysByPlan(getChat(sid)?.backendRef)) {
        freshSubscription++
        if (hasLimits) freshSubscriptionWithLimits++
      }
    } catch {
      // One bad file never spoils the round.
    }
  }

  if (
    freshSubscription > 0 &&
    freshSubscriptionWithLimits === 0 &&
    limitsLastSeen !== null &&
    now - limitsLastSeen > PLAN_GONE_AFTER &&
    (lastPlanCheck === null || now - lastPlanCheck >= CHECK_EVERY)
  ) {
    lastPlanCheck = now
    try {
      askSigninCheck().catch(() => {})
    } catch {}
  }
}

// =================================================================================================================
// Projects

/** A project as the apps receive it (the wire's names: `Project` rows of the rename table). */
export type Workspace = { location: string; handle: string; recentTime: number | null; chatCount: number }

export function listWorkspaces(): Workspace[] {
  const home = process.env.HOME
  const out: Workspace[] = []
  const seen = new Set<string>()
  for (const [path, p] of workspacesFromChats()) {
    if (home && (path === home || resolve(path) === resolve(home))) continue
    if (seen.has(path)) continue
    seen.add(path)
    out.push({ location: path, handle: basename(path), recentTime: p.recentTime, chatCount: p.count })
  }
  const root = settings.projectsRoot
  try {
    for (const d of readdirSync(root, { withFileTypes: true })) {
      if (!d.isDirectory() || d.name.startsWith('.')) continue
      const path = join(root, d.name)
      if (seen.has(path)) continue
      seen.add(path)
      out.push({ location: path, handle: d.name, recentTime: changedAt(path), chatCount: 0 })
    }
  } catch {
    // A missing or unreadable root adds nothing.
  }
  // Array.prototype.sort is stable, so ties keep the order above.
  return out.sort((a, b) => (b.recentTime ?? 0) - (a.recentTime ?? 0))
}

const badRequest = (message: string): Error & { status: number } => Object.assign(new Error(message), { status: 400 })

export function createWorkspace(name: string, git: boolean): Workspace {
  const clean = String(name ?? '')
    .trim()
    .replace(/[/\\:]/g, '-')
    .replace(/^\.+/, '')
  if (!clean) throw badRequest('Give the project a name.')
  const path = join(settings.projectsRoot, clean)
  if (!existsSync(path)) {
    mkdirSync(path, { recursive: true })
    if (git) {
      try {
        spawnSync('git', ['init', '-q'], { cwd: path, timeout: 10 * SECOND, stdio: 'ignore' })
      } catch {}
    }
    log('project created', path)
  }
  fanOut({ topic: 'workspaces.changed', workspaces: listWorkspaces() })
  return { location: path, handle: clean, recentTime: Date.now(), chatCount: 0 }
}

// =================================================================================================================
// Serving a file

const MiB = 1024 * 1024
const SNIFF_BYTES = 8192

const endEmpty = (res: ServerResponse, status: number): void => {
  res.writeHead(status, { 'content-length': 0 })
  res.end()
}

export function serveDocument(res: ServerResponse, full: string, maxBytes: number = 20 * MiB): void {
  sendFileAt(res, full, maxBytes, false)
}

/**
 * Answers with [full]. With [noFollow], a symbolic link swapped in at the last part of the path isn't followed
 * (previews pass the real path they checked). Opening without blocking means a FIFO can't hang the answer.
 */
function sendFileAt(res: ServerResponse, full: string, maxBytes: number, noFollow: boolean): void {
  let fd: number
  try {
    const flags = fsConstants.O_RDONLY | (fsConstants.O_NONBLOCK ?? 0) | (noFollow ? (fsConstants.O_NOFOLLOW ?? 0) : 0)
    fd = openSync(full, flags)
  } catch {
    return endEmpty(res, 404)
  }
  let size: number
  try {
    const st = fstatSync(fd)
    if (st.isDirectory()) {
      closeSync(fd)
      const index = join(full, 'index.html')
      let isFile = false
      try {
        isFile = statSync(index).isFile()
      } catch {}
      if (!isFile) return endEmpty(res, 404)
      return sendFileAt(res, index, maxBytes, noFollow)
    }
    if (!st.isFile()) {
      closeSync(fd)
      return endEmpty(res, 404)
    }
    size = st.size
  } catch {
    try {
      closeSync(fd)
    } catch {}
    return endEmpty(res, 404)
  }

  if (size > maxBytes) {
    closeSync(fd)
    const body = JSON.stringify({ refusal: { cause: 'oversized', sentence: 'That file is too large to open on the phone.', byteCount: size, upper: maxBytes } })
    res.writeHead(413, { 'content-type': 'application/json', 'content-length': Buffer.byteLength(body) })
    res.end(body)
    return
  }

  let type = typeForPath(full)
  if (!type) {
    if (noExtension(full)) {
      try {
        const head = Buffer.alloc(Math.min(SNIFF_BYTES, size))
        const n = head.length ? readSync(fd, head, 0, head.length, 0) : 0
        type = sniff(head.subarray(0, n))
      } catch {
        type = 'application/octet-stream'
      }
    } else {
      type = 'application/octet-stream'
    }
  }

  res.writeHead(200, { 'content-type': type, 'content-length': size, 'cache-control': 'no-store' })
  if (size === 0) {
    closeSync(fd)
    res.end()
    return
  }
  const stream = createReadStream('', { fd, start: 0, end: size - 1, autoClose: true })
  let sent = 0
  stream.on('data', (chunk) => {
    sent += chunk.length
  })
  stream.on('error', () => {
    res.destroy()
  })
  stream.on('end', () => {
    // A file that shrank part way can't fill the promised length: cut the answer off rather than leave it hanging.
    if (sent === size) res.end()
    else res.destroy()
  })
  res.on('close', () => {
    if (!stream.destroyed) stream.destroy()
  })
  stream.pipe(res, { end: false })
}

// =================================================================================================================
// Previews

const PREVIEW_LIFE = 12 * SIXTY_MINUTES
const PREVIEW_MAX_BYTES = 200 * MiB
const SWEEP_ABOVE = 200
const COOKIE = 'hn_preview'

type PeekPage = ({ kind: 'folder'; root: string; entry: string } | { kind: 'port'; port: number }) & { expires: number }

const previews = new Map<string, PeekPage>()

function forgetExpired(now = Date.now()): void {
  for (const [token, p] of previews) if (p.expires <= now) previews.delete(token)
}

function keep(p: PeekPage): string {
  if (previews.size > SWEEP_ABOVE) forgetExpired()
  let token = freshToken(18)
  while (previews.has(token)) token = freshToken(18)
  previews.set(token, p)
  return token
}

const realOf = (p: string): string | null => {
  try {
    return realpathSync(p)
  } catch {
    return null
  }
}

export function openPeek(
  body: { path?: string; port?: number },
  base: string,
  allowed: (p: string) => string | null = openablePath,
): { url: string } {
  const b = body ?? {}
  if (b.port) {
    const port = b.port
    if (typeof port !== 'number' || !Number.isInteger(port) || port < 1 || port > 65535 || port === LOOPBACK_PORT || port === LOOPBACK_PORT + 1 || port === CLI_PORT) {
      throw badRequest('Not a valid port.')
    }
    const token = keep({ kind: 'port', port, expires: Date.now() + PREVIEW_LIFE })
    return { url: `${base}/p/${token}/` }
  }

  const asked = typeof b.path === 'string' && b.path !== '' ? b.path : null
  const viaAllowed = asked === null ? null : allowed(asked)
  const attachment = asked === null ? null : enclosurePath(asked)
  const found = viaAllowed ?? attachment
  if (asked === null || found === null) {
    throw new FileError(403, 'outside_projects', 'That file is outside the folders the phone can open.')
  }
  let isDir: boolean
  try {
    isDir = statSync(found).isDirectory()
  } catch {
    throw new FileError(404, 'not_found', `That file isn’t on the ${MACHINE} any more.`)
  }
  const isAttachment = attachment !== null
  if (!isAttachment && (isSecretFile(found) || isSecretFile(asked))) {
    throw new FileError(403, 'secret_file', `Files with keys and passwords stay on the ${MACHINE}.`)
  }
  const root = isDir ? found : dirname(found)
  const entry = isDir ? '' : basename(found)
  const realRoot = realOf(root)
  if (realRoot === null) throw new FileError(404, 'not_found', `That file isn’t on the ${MACHINE} any more.`)
  if (!isAttachment && tooWide(realRoot)) {
    throw new FileError(403, 'outside_projects', 'A page in that folder can’t be opened on the phone: the folder holds more than your project.')
  }
  const token = keep({ kind: 'folder', root: realRoot, entry, expires: Date.now() + PREVIEW_LIFE })
  return { url: `${base}/p/${token}/${encodeURIComponent(entry)}` }
}

const cookieHeader = (token: string): string => `${COOKIE}=${token}; Path=/; HttpOnly; SameSite=Lax; Max-Age=43200`

export function servePeek(req: IncomingMessage, res: ServerResponse, token: string, rest: string, setCookie: boolean): boolean {
  const p = previews.get(token)
  if (!p) return false
  if (p.expires <= Date.now()) {
    previews.delete(token)
    return false
  }
  const cookie = setCookie ? cookieHeader(token) : null
  if (p.kind === 'port') forward(req, res, p.port, rest, cookie)
  else serveFolder(res, p.root, p.entry, rest, cookie)
  return true
}

const notFound = (res: ServerResponse, cookie: string | null): void => {
  const headers: OutgoingHttpHeaders = { 'content-type': 'text/plain; charset=utf-8', 'content-length': 9 }
  if (cookie) headers['set-cookie'] = cookie
  res.writeHead(404, headers)
  res.end('Not found')
}

/** Whether [real] is strictly inside [root] with no dotted part below it. */
const insideWithoutDots = (root: string, real: string): boolean => {
  const prefix = root.endsWith(sep) ? root : root + sep
  if (!real.startsWith(prefix)) return false
  const rel = relative(root, real)
  if (rel === '' || isAbsolute(rel)) return false
  return !rel.split(sep).some((part) => part === '' || part.startsWith('.'))
}

/** The checked real path to serve for [rest], or null when it must not be served. */
function previewTarget(root: string, entry: string, rest: string): string | null {
  const pathPart = rest.split('?')[0] ?? ''
  let decoded: string
  try {
    decoded = decodeURIComponent(pathPart)
  } catch {
    decoded = ''
  }
  if (decoded.includes('\0')) return null
  const want = decoded !== '' ? decoded : entry !== '' ? entry : 'index.html'

  const realRoot = realOf(root)
  if (realRoot === null) return null
  const asked = resolve(realRoot, want)
  // What was asked for must not name a secret either (the real path is checked below, too).
  if (isSecretFile(asked)) return null

  let real = realOf(asked)
  if (real === null) return null
  let st
  try {
    st = statSync(real)
  } catch {
    return null
  }
  if (st.isDirectory()) {
    real = realOf(join(real, 'index.html'))
    if (real === null) return null
    try {
      st = statSync(real)
    } catch {
      return null
    }
  }
  if (!st.isFile()) return null
  if (!insideWithoutDots(realRoot, real)) return null
  if (isSecretFile(real) || isSecretPlace(real)) return null
  return real
}

function serveFolder(res: ServerResponse, root: string, entry: string, rest: string, cookie: string | null): void {
  const real = previewTarget(root, entry, rest)
  if (real === null) return notFound(res, cookie)
  if (cookie) res.setHeader('set-cookie', cookie)
  sendFileAt(res, real, PREVIEW_MAX_BYTES, true)
}

const DROP_REQUEST = new Set(['host', 'authorization', 'cookie'])
const DROP_ANSWER = new Set(['connection', 'keep-alive'])

function forward(req: IncomingMessage, res: ServerResponse, port: number, rest: string, cookie: string | null): void {
  const headers: OutgoingHttpHeaders = {}
  for (const [k, v] of Object.entries(req.headers)) {
    if (v === undefined || DROP_REQUEST.has(k.toLowerCase())) continue
    headers[k] = v
  }
  headers.host = `127.0.0.1:${port}`

  const unreachable = (): void => {
    if (res.headersSent) {
      res.destroy()
      return
    }
    const body = `Nothing is running on port ${port} on the ${MACHINE} right now.`
    const h: OutgoingHttpHeaders = { 'content-type': 'text/plain', 'content-length': Buffer.byteLength(body) }
    if (cookie) h['set-cookie'] = cookie
    res.writeHead(502, h)
    res.end(body)
  }

  let upstream: ClientRequest
  try {
    upstream = httpRequest({ host: '127.0.0.1', port, method: req.method, path: '/' + rest, headers, agent: false })
  } catch {
    // A path or header Node refuses to send: nothing can be forwarded.
    req.resume()
    return unreachable()
  }
  let done = false

  upstream.on('response', (answer) => {
    const out: OutgoingHttpHeaders = {}
    for (const [k, v] of Object.entries(answer.headers)) {
      if (v === undefined || DROP_ANSWER.has(k.toLowerCase())) continue
      out[k] = v
    }
    if (cookie) {
      const theirs = out['set-cookie']
      out['set-cookie'] = theirs === undefined ? [cookie] : [...(Array.isArray(theirs) ? theirs : [String(theirs)]), cookie]
    }
    res.writeHead(answer.statusCode ?? 502, out)
    answer.on('error', () => res.destroy())
    answer.on('aborted', () => res.destroy())
    answer.pipe(res)
    answer.on('end', () => {
      done = true
    })
  })

  upstream.on('error', unreachable)

  // The client went away: cancel the forwarded request.
  res.on('close', () => {
    if (!done && !res.writableFinished) upstream.destroy()
  })

  req.pipe(upstream)
}
