// The shared test kit: a throwaway world for one test file, a server with a paired phone, raw HTTP calls, a
// stand-in for the `claude` program, Claude Code's folder made ready, ending what a test started, and waiting.
//
// Call `throwaway` at the top of a test file, before anything loads a server module: those read the environment
// when first loaded. The server's modules are loaded here only inside `pairedDaemon`, for the same reason.
import { spawn } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync, chmodSync } from 'node:fs'
import { request, type OutgoingHttpHeaders } from 'node:http'
import { dirname, isAbsolute, join, resolve } from 'node:path'
import { after, before } from 'node:test'
import { callDaemon, protocolHeaders, scratchDir, sleep, unusedPort, type Got } from './e2e.ts'

export type { Got }

// ─── W. The throwaway world ─────────────────────────────────────────────────────────────────────────────────

export type ThrowawayOptions = {
  /** Resolve links in the folder's path (default true). */
  real?: boolean
  /** First delete every CLAUDE*, ANTHROPIC*, HYPERNOVA* and HN_* variable (default false). */
  clean?: boolean
  /** Also set TMPDIR (sub-path `tmp`), DISABLE_AUTOUPDATER=1 and CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC=1. */
  quiet?: boolean
  /** Sub-paths of the scratch folder ('' is the folder itself). `false` leaves that variable as it was. */
  support?: string
  logs?: string
  home?: string
  claude?: string | false
  zdot?: string | false
  /** CODEX_HOME is set only when this names a sub-path. */
  codex?: string | false
  /** Two free loopback ports for the API and local listeners; a number is the local-network port (else 0). */
  ports?: boolean | number
  /** More variables, set last, exactly as given. */
  env?: Record<string, string>
  /** More sub-paths to create. */
  make?: string[]
  /** Replaces the default list of folders to create: place names (`home`, `tmp`, …) or sub-paths. */
  made?: string[]
}

export type Place = {
  dir: string
  support: string
  logs: string
  home: string
  claude: string | undefined
  zdot: string | undefined
  codex: string | undefined
  tmp: string | undefined
  api: number | undefined
  local: number | undefined
  at: (...parts: string[]) => string
}

const AGENT_PREFIXES = ['CLAUDE', 'ANTHROPIC', 'HYPERNOVA', 'HN_']
const REAL_SERVER_PORTS = [47321, 47322, 47323]

export async function throwaway(prefix: string, o: ThrowawayOptions = {}): Promise<Place> {
  const dir = scratchDir(prefix, o.real ?? true)
  removeAtExit(dir)
  const at = (...parts: string[]): string => join(dir, ...parts)
  const optional = (sub: string | false | undefined): string | undefined => (sub === undefined || sub === false ? undefined : at(sub))

  const place: Place = {
    dir,
    support: at(o.support ?? 'support'),
    logs: at(o.logs ?? 'logs'),
    home: at(o.home ?? 'home'),
    claude: optional(o.claude ?? 'claude'),
    zdot: optional(o.zdot ?? 'zdot'),
    codex: optional(o.codex),
    tmp: o.quiet ? at('tmp') : undefined,
    api: undefined,
    local: undefined,
    at,
  }
  // A variable the caller passed `false` for stays exactly as it was, even with `clean`.
  const kept: string[] = []
  if (o.claude === false) kept.push('CLAUDE_CONFIG_DIR')
  if (o.zdot === false) kept.push('ZDOTDIR')
  if (o.codex === false) kept.push('CODEX_HOME')
  if (o.clean) {
    for (const name of Object.keys(process.env)) {
      if (!kept.includes(name) && AGENT_PREFIXES.some((p) => name.startsWith(p))) delete process.env[name]
    }
  }

  const set: Record<string, string | undefined> = {
    HYPERNOVA_SUPPORT: place.support,
    HYPERNOVA_LOGS: place.logs,
    HOME: place.home,
    CLAUDE_CONFIG_DIR: place.claude,
    ZDOTDIR: place.zdot,
    CODEX_HOME: place.codex,
    TMPDIR: place.tmp,
  }
  if (o.quiet) Object.assign(set, { DISABLE_AUTOUPDATER: '1', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1' })
  if (o.ports !== undefined && o.ports !== false) {
    place.api = await freePort([])
    place.local = await freePort([place.api])
    Object.assign(set, {
      HYPERNOVA_API_PORT: `${place.api}`,
      HYPERNOVA_LOCAL_PORT: `${place.local}`,
      HYPERNOVA_LAN_PORT: o.ports === true ? '0' : `${o.ports}`,
    })
  }
  for (const [name, value] of Object.entries(set)) if (value !== undefined) process.env[name] = value
  Object.assign(process.env, o.env)

  const named: Record<string, string | undefined> = {
    support: place.support,
    logs: place.logs,
    home: place.home,
    claude: place.claude,
    zdot: place.zdot,
    codex: place.codex,
    tmp: place.tmp,
  }
  const folders = o.made
    ? o.made.map((name) => named[name] ?? at(name))
    : [place.home, place.claude, place.zdot, place.codex, place.tmp].filter((f) => f !== undefined)
  for (const folder of [...folders, ...(o.make ?? []).map((sub) => at(sub))]) mkdirSync(folder, { recursive: true })
  return place
}

const scratchFolders: string[] = []

/** Removes [dir] when the process exits, after every test and `after` hook of the file. */
function removeAtExit(dir: string): void {
  if (scratchFolders.push(dir) > 1) return
  process.on('exit', () => {
    for (const folder of scratchFolders) {
      try {
        rmSync(folder, { recursive: true, force: true })
      } catch {
        // Already gone, or not ours to remove any more: not an error.
      }
    }
  })
}

/** A free loopback port that is none of [taken] and none of a real server's. */
async function freePort(taken: number[]): Promise<number> {
  for (;;) {
    const port = await unusedPort()
    if (!taken.includes(port) && !REAL_SERVER_PORTS.includes(port)) return port
  }
}

// ─── D. A server with a paired phone ────────────────────────────────────────────────────────────────────────

export type PhoneOptions = { id?: string; name?: string; model?: string }

export type DaemonOptions = {
  /** `before` (default): a `before` hook opens the listeners; `now`: open at once; `later`: the file calls `open()`. */
  start?: 'before' | 'now' | 'later'
  /** The paired phone's token (default: fresh and random). */
  token?: string
  phone?: PhoneOptions
}

export type Daemon = {
  api: number
  local: number
  token: string
  /** With `start: 'now'`, the promise of the first `open()`; otherwise undefined. */
  ready: Promise<void> | undefined
  open: () => Promise<void>
  close: () => Promise<void>
  call: (method: string, path: string, body?: unknown) => Promise<Got>
  callAs: (token: string | null, method: string, path: string, body?: unknown) => Promise<Got>
  pair: (token: string, phone?: PhoneOptions) => Promise<void>
}

export function pairedDaemon(o: DaemonOptions = {}): Promise<Daemon> {
  let api: number
  let local: number
  try {
    api = portFromEnv('HYPERNOVA_API_PORT')
    local = portFromEnv('HYPERNOVA_LOCAL_PORT')
  } catch (error) {
    return Promise.reject(error)
  }
  const made = makeDaemon(api, local, o)
  // Registered at the call, so they belong where the caller called. At a file's top level node:test starts a
  // `before` hook at once (and its tests wait for it), so the hook waits for the handle itself.
  if ((o.start ?? 'before') === 'before') before(async () => (await made).open())
  after(async () => (await made.catch(() => undefined))?.close())
  return made
}

async function makeDaemon(api: number, local: number, o: DaemonOptions): Promise<Daemon> {
  const [{ openListeners }, { storePhone }] = await Promise.all([import('../../src/http.ts'), import('../../src/store.ts')])
  const pair = async (token: string, phone: PhoneOptions = {}): Promise<void> => {
    const now = Date.now()
    await storePhone({ id: phone.id ?? 'phone', name: phone.name ?? 'Phone', model: phone.model ?? 'Pixel', createdAt: now, lastSeenAt: now }, token)
  }
  const token = o.token ?? randomBytes(24).toString('hex')
  await pair(token, o.phone)

  let stop: (() => Promise<void>) | undefined
  let opening: Promise<void> | undefined
  const daemon: Daemon = {
    api,
    local,
    token,
    ready: undefined,
    open: () => {
      if (!opening) {
        stop = openListeners()
        opening = answering(api)
      }
      return opening
    },
    close: async () => {
      const closing = stop
      stop = undefined
      opening = undefined
      if (closing) await closing()
    },
    call: (method, path, body) => callDaemon(api, token, method, path, body),
    callAs: (as, method, path, body) => callDaemon(api, as, method, path, body),
    pair,
  }
  if (o.start === 'now') daemon.ready = daemon.open()
  return daemon
}

function portFromEnv(name: string): number {
  const value = process.env[name]
  if (!value) throw new Error(`pairedDaemon: ${name} is not set (an unset port means the server's real one)`)
  return Number(value)
}

/** Settles once GET /api/health on [port] answers 2xx, or after 100 tries 20 ms apart, whichever is first. */
async function answering(port: number): Promise<void> {
  for (let tries = 0; tries < 100; tries++) {
    if (tries > 0) await sleep(20)
    const got = await rawCall(port, { method: 'GET', path: '/api/health' }).catch(() => undefined)
    if (got && got.status >= 200 && got.status < 300) return
  }
}

// ─── R. A raw call ──────────────────────────────────────────────────────────────────────────────────────────

export type RawRequest = {
  method: string
  path: string
  /** Sent after the host and protocol headers, and after the bearer token: given ones win. */
  headers?: OutgoingHttpHeaders
  token?: string | null
  /** A string or buffer goes whole with its length; an array of buffers goes piece by piece, length unknown. */
  body?: string | Buffer | Buffer[]
}

export function rawCall(port: number, r: RawRequest): Promise<Got> {
  const headers: OutgoingHttpHeaders = { host: `127.0.0.1:${port}`, ...protocolHeaders(r.method, r.path) }
  if (r.token) headers.authorization = `Bearer ${r.token}`
  if (typeof r.body === 'string' || Buffer.isBuffer(r.body)) headers['content-length'] = Buffer.byteLength(r.body)
  Object.assign(headers, r.headers)
  return new Promise((done, fail) => {
    let answered = false
    // agent: false is a connection of this call's own, closed after it.
    const req = request({ host: '127.0.0.1', port, method: r.method, path: r.path, headers, agent: false }, (res) => {
      answered = true
      const parts: Buffer[] = []
      const finish = (): void => {
        const text = Buffer.concat(parts).toString('utf8')
        done({ status: res.statusCode ?? 0, headers: res.headers, text, json: parseJson(text) })
        req.destroy()
      }
      res.on('data', (part: Buffer) => parts.push(part))
      res.on('end', finish)
      res.on('close', finish)
      res.on('error', () => {})
    })
    // After an answer, a broken pipe or reset from the unsent rest of the body is not a failure.
    req.on('error', (error) => {
      if (!answered) fail(error)
    })
    if (Array.isArray(r.body)) {
      for (const piece of r.body) req.write(piece)
      req.end()
    } else {
      req.end(r.body)
    }
  })
}

function parseJson(text: string): any {
  if (!text) return null
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}

// ─── C. A stand-in for the `claude` program ─────────────────────────────────────────────────────────────────

export type StandInOptions = {
  /** The printed version (default 9.9.9). */
  version?: string
  /** The file's whole text. */
  script?: string
  /** A Node program the stand-in runs, with its arguments, for anything but `--version`. */
  runs?: string
  /** Where: a sub-path of the place's folder (default `claude-bin`) or an absolute path. */
  name?: string
  /** Set CLAUDE_BIN to the file (default true). */
  bin?: boolean
}

export function standInClaude(place: Pick<Place, 'dir'>, o: StandInOptions = {}): string {
  const name = o.name ?? 'claude-bin'
  const file = isAbsolute(name) ? name : join(place.dir, name)
  const line = `printf '%s\\n' ${shellQuote(`${o.version ?? '9.9.9'} (Claude Code)`)}`
  let text = `#!/bin/sh\n${line}\nexit 0\n`
  if (o.runs !== undefined) {
    const run = `exec ${shellQuote(process.execPath)} ${shellQuote(resolve(o.runs))} "$@"`
    text = `#!/bin/sh\nif [ "$1" = "--version" ]; then\n  ${line}\n  exit 0\nfi\n${run}\n`
  }
  if (o.script !== undefined) text = o.script
  mkdirSync(dirname(file), { recursive: true })
  rmSync(file, { force: true })
  writeFileSync(file, text)
  chmodSync(file, 0o755)
  if (o.bin !== false) process.env.CLAUDE_BIN = file
  return file
}

function shellQuote(text: string): string {
  return `'${text.replaceAll("'", `'\\''`)}'`
}

// ─── P. Claude Code's own folder, ready for a run ───────────────────────────────────────────────────────────

export type TrustOptions = { /** Mark each folder's own onboarding done (default true). */ onboarded?: boolean }

export function trustFolders(claudeDir: string, folders: string[], o: TrustOptions = {}): void {
  const config: Record<string, unknown> = { hasCompletedOnboarding: true }
  if (folders.length > 0) {
    const trusted = o.onboarded === false ? { hasTrustDialogAccepted: true } : { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true }
    config.projects = Object.fromEntries(folders.map((folder) => [folder, trusted]))
  }
  writeJson(join(claudeDir, '.claude.json'), config)
}

export function useProvider(claudeDir: string, url: string, more: Record<string, unknown> = {}): void {
  writeJson(join(claudeDir, 'settings.json'), { env: { ANTHROPIC_BASE_URL: url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, ...more })
}

function writeJson(file: string, value: unknown): void {
  mkdirSync(dirname(file), { recursive: true })
  writeFileSync(file, `${JSON.stringify(value, null, 2)}\n`)
}

// ─── K. Ending what a test started ──────────────────────────────────────────────────────────────────────────

/** SIGKILLs the `pid` of every `*.json` record in each folder that exists. Deletes nothing. */
export function endRecorded(folders: string[]): void {
  for (const folder of folders) {
    if (!existsSync(folder)) continue
    for (const name of readdirSync(folder)) {
      if (!name.endsWith('.json')) continue
      try {
        const pid: unknown = JSON.parse(readFileSync(join(folder, name), 'utf8'))?.pid
        // Only a real process id: 0 and negatives would name process groups.
        if (typeof pid === 'number' && Number.isInteger(pid) && pid > 0) process.kill(pid, 'SIGKILL')
      } catch {
        // Not JSON, not a file, or the process is already gone.
      }
    }
  }
}

/** Runs `[bin] daemon stop --any` in [cwd], silently, for at most 20 s; never rejects. */
export function stopAgentDaemon(bin: string, cwd: string): Promise<void> {
  return new Promise((done) => {
    const child = spawn(bin, ['daemon', 'stop', '--any'], { cwd, stdio: 'ignore', timeout: 20_000 })
    child.on('error', () => done())
    child.on('close', () => done())
  })
}

// ─── U. Waiting ─────────────────────────────────────────────────────────────────────────────────────────────

export type UntilOptions = {
  /** Give up after this long (default 10000). */
  ms?: number
  /** Ask again this long after the last answer (default 50). */
  every?: number
  /** A line of state for the failure's message. */
  detail?: () => string
}

export type Truthy<T> = Exclude<T, null | undefined | false | 0 | 0n | ''>

export async function until<T>(what: string, check: () => T | PromiseLike<T>, o: UntilOptions = {}): Promise<Truthy<Awaited<T>>> {
  const ms = o.ms ?? 10_000
  const started = Date.now()
  for (;;) {
    const got = await check()
    if (got) return got as Truthy<Awaited<T>>
    if (Date.now() - started >= ms) throw new Error(`gave up after ${ms} ms waiting for ${what}${o.detail ? `: ${o.detail()}` : ''}`)
    await sleep(o.every ?? 50)
  }
}
