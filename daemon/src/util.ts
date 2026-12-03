// The server's shared helpers: folders and ports, the everyday log, safe state files, small text and crypto
// helpers, finding Claude Code and its version, and the time zone. Every export is contract (see SPEC.md).
import { homedir, hostname } from 'node:os'
import {
  appendFileSync,
  chmodSync,
  closeSync,
  existsSync,
  fchmodSync,
  fsyncSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  readlinkSync,
  realpathSync,
  renameSync,
  statSync,
  unlinkSync,
  writeSync,
} from 'node:fs'
import { basename, dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { execFileSync } from 'node:child_process'
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto'
import { THIS_OS, ON_COMPUTER, places, claudeSpots, userShell, underWindows, onDriveMount } from './platform.ts'

// ---------------------------------------------------------------------------------------------------------------
// 1. The program path: this process's own node folder goes at the end of PATH when it isn't there yet.

{
  const nodeDir = dirname(process.execPath)
  const entries = (process.env.PATH ?? '').split(':')
  if (!entries.includes(nodeDir)) {
    process.env.PATH = [...entries.filter((e) => e !== ''), nodeDir].join(':')
  }
}

// ---------------------------------------------------------------------------------------------------------------
// 2. The constants

export const HOME: string = homedir()

const where = places(THIS_OS, process.env, HOME)
export const STATE_DIR: string = where.support
export const JOURNAL_DIR: string = where.logs

export const CLAUDE_DIR: string = process.env.CLAUDE_CONFIG_DIR !== undefined ? process.env.CLAUDE_CONFIG_DIR : join(HOME, '.claude')

export const LOOPBACK_PORT: number = process.env.HYPERNOVA_API_PORT !== undefined ? Number(process.env.HYPERNOVA_API_PORT) : 47321
export const CLI_PORT: number = process.env.HYPERNOVA_LOCAL_PORT !== undefined ? Number(process.env.HYPERNOVA_LOCAL_PORT) : 47322

const readOwnVersion = (): string => {
  try {
    const file = join(dirname(fileURLToPath(import.meta.url)), '..', 'package.json')
    const v: unknown = (JSON.parse(readFileSync(file, 'utf8')) as { version?: unknown } | null)?.version
    return typeof v === 'string' && v !== '' ? v : '0.0.0'
  } catch {
    return '0.0.0'
  }
}
export const APP_RELEASE: string = readOwnVersion()

export const MCP_REVISION: number = 1
export const LOG_CAP_BYTES: number = 5 * 1024 * 1024

const LOG_PATH = join(JOURNAL_DIR, 'daemon.log')

// ---------------------------------------------------------------------------------------------------------------
// 3. The folders (made at import; the log folder and file are the owner's alone)

mkdirSync(STATE_DIR, { recursive: true, mode: 0o700 })
mkdirSync(JOURNAL_DIR, { recursive: true, mode: 0o700 })
try {
  chmodSync(JOURNAL_DIR, 0o700)
} catch {}
try {
  closeSync(openSync(LOG_PATH, 'a', 0o600))
} catch {}
try {
  chmodSync(LOG_PATH, 0o600)
} catch {}

// ---------------------------------------------------------------------------------------------------------------
// The everyday log

export function cycleLog(file: string, max: number = LOG_CAP_BYTES): boolean {
  try {
    if (statSync(file).size < max) return false
    renameSync(file, `${file}.1`)
  } catch {
    return false
  }
  // The roll happened; what follows is best effort.
  try {
    closeSync(openSync(file, 'a', 0o600))
    chmodSync(file, 0o600)
  } catch {}
  try {
    chmodSync(`${file}.1`, 0o600)
  } catch {}
  return true
}

const ROLL_EVERY = 200
let linesWritten = 0

const partText = (p: unknown): string => {
  if (typeof p === 'string') return p
  if (p instanceof Error) return p.stack ? p.stack : p.message
  try {
    const s = JSON.stringify(p)
    return s === undefined ? String(p) : s
  } catch {
    try {
      return String(p)
    } catch {
      return '[unprintable]'
    }
  }
}

export function log(...parts: unknown[]): void {
  try {
    if (linesWritten % ROLL_EVERY === 0) cycleLog(LOG_PATH)
    linesWritten++
    const line = `${new Date().toISOString()} ${parts.map(partText).join(' ')}`
    try {
      appendFileSync(LOG_PATH, line + '\n', { mode: 0o600 })
    } catch {}
    const env = process.env.HYPERNOVA_LOG_STDOUT
    if (process.stdout.isTTY || (env !== undefined && env !== '')) console.log(line)
  } catch {}
}

// ---------------------------------------------------------------------------------------------------------------
// State files

export function loadJson<T>(path: string, fallback: T): T {
  try {
    return JSON.parse(readFileSync(path, 'utf8')) as T
  } catch {
    return fallback
  }
}

/** Writes `data` to a fresh file next to `path` with exactly `mode`, then renames it over `path`. */
function writeAtomic(path: string, data: string, mode: number): void {
  const dir = dirname(path)
  if (!existsSync(dir)) mkdirSync(dir, { recursive: true, mode: 0o700 })
  const tmp = join(dir, `.${basename(path)}.${process.pid}.${randomBytes(6).toString('hex')}.tmp`)
  let fd: number | null = null
  try {
    fd = openSync(tmp, 'wx', mode)
    fchmodSync(fd, mode) // the umask may have taken bits away
    const buf = Buffer.from(data, 'utf8')
    let off = 0
    while (off < buf.length) off += writeSync(fd, buf, off, buf.length - off)
    fsyncSync(fd)
    closeSync(fd)
    fd = null
    renameSync(tmp, path)
  } catch (err) {
    if (fd !== null) {
      try {
        closeSync(fd)
      } catch {}
    }
    try {
      unlinkSync(tmp)
    } catch {}
    throw err
  }
}

export function storeJson(path: string, value: unknown, mode: number = 0o600): void {
  writeAtomic(path, JSON.stringify(value, null, 2) + '\n', mode)
}

export function storeText(path: string, text: string, mode: number = 0o600): void {
  writeAtomic(path, text, mode)
}

// ---------------------------------------------------------------------------------------------------------------
// Small helpers

export const freshToken = (bytes: number = 32): string => randomBytes(bytes).toString('base64url')

export const contentHash = (s: string): string => createHash('sha256').update(s, 'utf8').digest('hex')

export function sameSecret(a: string, b: string): boolean {
  try {
    const x = Buffer.from(String(a), 'utf8')
    const y = Buffer.from(String(b), 'utf8')
    if (x.length !== y.length) return false
    return timingSafeEqual(x, y)
  } catch {
    return false
  }
}

const MINUTE = 60_000

let macNameKept: { at: number; name: string } | null = null

export function computerName(): string {
  const now = Date.now()
  if (macNameKept && now - macNameKept.at <= MINUTE) return macNameKept.name
  let name = ''
  if (ON_COMPUTER) {
    try {
      name = execFileSync('/usr/sbin/scutil', ['--get', 'ComputerName'], {
        encoding: 'utf8',
        timeout: 5000,
        stdio: ['ignore', 'pipe', 'ignore'],
      }).trim()
    } catch {
      name = ''
    }
  }
  if (name === '') name = hostname()
  macNameKept = { at: now, name }
  return name
}

export function clipText(s: string | null | undefined, max: number): string | null {
  if (s === null || s === undefined) return null
  if (s.length <= max) return s
  if (max <= 0) return ''
  return s.slice(0, max - 1) + '…'
}

export function tail(s: string, max: number = 65536): string {
  if (s.length <= max) return s
  return '…\n' + (max > 0 ? s.slice(-max) : '')
}

export function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

export function workspaceSlug(cwd: string): string {
  return cwd.replace(/[^A-Za-z0-9]/g, '-')
}

/** Trailing slashes off; the root stays `/`. */
const withoutTrailingSlashes = (p: string): string => {
  const t = p.replace(/\/+$/, '')
  return t === '' && p !== '' ? '/' : t
}

export function workspaceNameOf(cwd: string, home: string = process.env.HOME ?? HOME): string {
  if (home !== '' && withoutTrailingSlashes(cwd) === withoutTrailingSlashes(home)) return 'Home'
  return basename(cwd)
}

// ---------------------------------------------------------------------------------------------------------------
// The time zone

const STARTING_ZONE: unknown = (() => {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone
  } catch {
    return undefined
  }
})()

const acceptedZone = (z: unknown): z is string => {
  if (typeof z !== 'string' || z === '') return false
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: z })
    return true
  } catch {
    return false
  }
}

export function localZone(): string {
  let zone: unknown = STARTING_ZONE
  try {
    if (lstatSync('/etc/localtime').isSymbolicLink()) {
      const m = /zoneinfo\/(.+)$/.exec(readlinkSync('/etc/localtime'))
      if (m) zone = m[1]
    }
  } catch {}
  return acceptedZone(zone) ? zone : 'UTC'
}

// ---------------------------------------------------------------------------------------------------------------
// Finding Claude Code

export function locateClaude(): string | null {
  const env = process.env.CLAUDE_BIN
  if (env && existsSync(env)) return env
  for (const p of claudeSpots(THIS_OS, HOME)) if (existsSync(p)) return p
  let found: string
  try {
    found = execFileSync(userShell(THIS_OS), ['-lc', 'command -v claude'], {
      encoding: 'utf8',
      timeout: 5000,
      stdio: ['ignore', 'pipe', 'ignore'],
    }).trim()
  } catch {
    return null
  }
  if (found === '') return null
  if (THIS_OS === 'linux' && underWindows() && onDriveMount(found)) return null
  return found
}

let claudeLook: { at: number; path: string | null } | null = null

export function knownClaude(): string | null {
  const now = Date.now()
  if (claudeLook && now - claudeLook.at <= MINUTE) return claudeLook.path
  const path = locateClaude()
  claudeLook = { at: Date.now(), path }
  return path
}

let keptVersion: string | null = null

export function forgetClaudeVersion(): void {
  keptVersion = null
  claudeLook = null
}

const askVersion = (bin: string): string | null => {
  try {
    return execFileSync(bin, ['--version'], { encoding: 'utf8', timeout: 10_000, stdio: ['ignore', 'pipe', 'ignore'] })
  } catch {
    return null
  }
}

export function claudeRelease(): string | null {
  if (keptVersion) return keptVersion
  const bin = knownClaude()
  if (bin === null) return null
  const out = askVersion(bin)
  if (out === null) return null
  const word = out.trim().split(' ')[0] ?? ''
  if (word === '') return null
  keptVersion = word
  return word
}

const installs = new Map<string, string | null>()
const VERSION_NAME = /^\d+\.\d+\.\d+$/

export function installedClaudeVersion(): string | null {
  const bin = knownClaude()
  if (bin === null) return null
  let real = bin
  let mtime = ''
  try {
    real = realpathSync(bin)
    mtime = String(statSync(real).mtimeMs)
  } catch {
    real = bin
    mtime = ''
  }
  const key = `${real}\u0000${mtime}`
  if (installs.has(key)) return installs.get(key) ?? null
  let answer: string | null
  if (VERSION_NAME.test(basename(real))) {
    answer = basename(real)
  } else {
    const out = askVersion(bin)
    answer = out === null ? null : (/\d+\.\d+\.\d+/.exec(out)?.[0] ?? null)
  }
  installs.set(key, answer)
  return answer
}

const leadingVersion = (s: string): [number, number, number] | null => {
  const m = /^(\d+)\.(\d+)\.(\d+)/.exec(s.trim())
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null
}

export function outdatedClaude(runs: unknown, installed: string | null): { runs: string; installed: string } | undefined {
  if (typeof runs !== 'string' || typeof installed !== 'string') return undefined
  const r = leadingVersion(runs)
  const i = leadingVersion(installed)
  if (!r || !i) return undefined
  for (let k = 0; k < 3; k++) {
    if (r[k]! < i[k]!) return { runs: runs.trim(), installed }
    if (r[k]! > i[k]!) return undefined
  }
  return undefined
}
