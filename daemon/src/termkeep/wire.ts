// The wire format, file formats, paths, how a keeper is started, the agent's environment.
import fs from 'node:fs'
import path from 'node:path'
import { spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { supportDir, agentConfigDir } from './host.ts'

export const FRAME_BYTES = 1
export const FRAME_JSON = 2
export const MAX_FRAME = 32 * 1024 * 1024

export const termsDir: string = path.join(supportDir, 'terms')
fs.mkdirSync(termsDir, { recursive: true, mode: 0o700 })
try { fs.chmodSync(termsDir, 0o700) } catch {}

// ---------------------------------------------------------------------------
// Frames

export function packFrame(type: number, payload: Buffer | string): Buffer {
  const body = typeof payload === 'string' ? Buffer.from(payload, 'utf8') : payload
  if (body.length > MAX_FRAME) throw new Error(`frame too large: ${body.length} bytes`)
  const head = Buffer.alloc(5)
  head[0] = type & 0xff
  head.writeUInt32BE(body.length, 1)
  return Buffer.concat([head, body])
}

export function packJson(o: object): Buffer {
  return packFrame(FRAME_JSON, JSON.stringify(o))
}

export class FrameReader {
  private onFrame: (type: number, payload: Buffer) => void
  private buf: Buffer = Buffer.alloc(0)

  constructor(onFrame: (type: number, payload: Buffer) => void) {
    this.onFrame = onFrame
  }

  push(chunk: Buffer): void {
    this.buf = this.buf.length === 0 ? chunk : Buffer.concat([this.buf, chunk])
    while (this.buf.length >= 5) {
      const len = this.buf.readUInt32BE(1)
      if (len > MAX_FRAME) {
        this.buf = Buffer.alloc(0)
        throw new Error(`frame too large: ${len} bytes`)
      }
      if (this.buf.length < 5 + len) break
      const type = this.buf[0]
      const payload = Buffer.from(this.buf.subarray(5, 5 + len))
      this.buf = this.buf.subarray(5 + len)
      this.onFrame(type, payload)
    }
  }
}

// ---------------------------------------------------------------------------
// Paths

let socksDirCache: string | null = null
function socksDir(): string {
  if (socksDirCache) return socksDirCache
  if ((termsDir + '/').length + 16 < 100) {
    socksDirCache = termsDir
    return termsDir
  }
  const uid = typeof process.getuid === 'function' ? process.getuid() : 0
  const d = `/tmp/hypernova-${uid}`
  try { fs.mkdirSync(d, { mode: 0o700 }) } catch (e: any) { if (e?.code !== 'EEXIST') throw e }
  const st = fs.lstatSync(d)
  if (!st.isDirectory() || st.uid !== uid || (st.mode & 0o077) !== 0) {
    throw new Error(`${d} is not a private folder owned by this user`)
  }
  socksDirCache = d
  return d
}

export const socketPathOf = (id: string): string => path.join(socksDir(), `${id}.sock`)
export const metaPathOf = (id: string): string => path.join(termsDir, `${id}.json`)
export const codexBridgePathOf = (id: string): string => path.join(socksDir(), `${id}.cx.sock`)
export const specPathOf = (id: string): string => path.join(termsDir, `${id}.spec`)
export const freshKeeperId = (): string => {
  const b = Buffer.alloc(5)
  for (let i = 0; i < 5; i++) b[i] = Math.floor(Math.random() * 256)
  return b.toString('hex')
}

// ---------------------------------------------------------------------------
// Types

export type Role = 'tty' | 'phone' | 'control'
export type TerminalApp = { app: string | null; socket?: string | null }
export type KeeperSpec = {
  id: string; cwd: string; file: string; args: string[]; env: Record<string, string>; cols: number; rows: number
  origin: 'terminal' | 'hypernova'
  sessionId: string | null
  terminal: TerminalApp
  waitForTty: boolean
  autoTrust: boolean
  agent?: 'codex'
  codexSocket?: string
}
export type KeeperMeta = {
  v: 1; id: string; pid: number; childPid: number | null; cwd: string; args: string[]
  origin: 'terminal' | 'hypernova'
  sessionId: string | null; createdAt: number; terminal: TerminalApp; title: string; tty: number; phone: number
  agent?: 'codex'
}
export type KeeperState = {
  cols: number; rows: number; title: string; childPid: number | null; tty: number; phone: number; started: boolean
  sessionId?: string | null
}

// ---------------------------------------------------------------------------
// Starting a keeper

const PASSED_ENV = ['HOME', 'USER', 'LOGNAME', 'PATH', 'LANG', 'TMPDIR', 'HYPERNOVA_SUPPORT', 'HYPERNOVA_LOGS']
export const keeperScript: string = path.join(path.dirname(fileURLToPath(import.meta.url)), 'keeper.ts')

export function startKeeper(spec: KeeperSpec, nodePath: string = process.execPath): number | null {
  const specFile = specPathOf(spec.id)
  const fd = fs.openSync(specFile, 'w', 0o600)
  try {
    fs.fchmodSync(fd, 0o600)
    fs.writeSync(fd, JSON.stringify(spec))
  } finally {
    fs.closeSync(fd)
  }
  const env: Record<string, string> = {}
  for (const k of PASSED_ENV) {
    const v = process.env[k]
    if (v !== undefined) env[k] = v
  }
  const child = spawn(nodePath, ['--disable-warning=ExperimentalWarning', keeperScript, specFile], {
    detached: true,
    stdio: 'ignore',
    cwd: spec.cwd,
    env,
  })
  child.on('error', () => {})
  child.unref()
  return child.pid ?? null
}

// ---------------------------------------------------------------------------
// The agent's environment

const DROPPED_ENV = new Set([
  'CLAUDECODE', 'CLAUDE_CODE_SESSION_ID', 'CLAUDE_CODE_CHILD_SESSION', 'CLAUDE_CODE_MESSAGING_SOCKET',
  'CLAUDE_CODE_MESSAGING_TOKEN', 'CLAUDE_PID', 'CLAUDE_CODE_ENTRYPOINT', 'CLAUDE_CODE_SESSION_ATTENDED',
  'CLAUDE_EFFORT', 'CLAUDE_CODE_EXECPATH',
])

export function agentEnv(base: NodeJS.ProcessEnv, id: string, extra?: Record<string, string>): Record<string, string> {
  const out: Record<string, string> = {}
  for (const [k, v] of Object.entries(base)) {
    if (v === undefined) continue
    if (DROPPED_ENV.has(k) || k.startsWith('HYPERNOVA_')) continue
    out[k] = v
  }
  out.TERM = 'xterm-256color'
  out.COLORTERM = base.COLORTERM ?? 'truecolor'
  out.LANG = base.LANG ?? 'en_US.UTF-8'
  if (extra) Object.assign(out, extra)
  out.HYPERNOVA_TERM = id
  return out
}

export function agentBusy(childPid: number | null | undefined): boolean {
  if (childPid === null || childPid === undefined) return false
  try {
    const j = JSON.parse(fs.readFileSync(path.join(agentConfigDir, 'sessions', `${childPid}.json`), 'utf8'))
    return j !== null && typeof j === 'object' && j.status === 'busy'
  } catch {
    return false
  }
}

export function codexTuiArgsFor(id: string, args: string[], cwd: string): string[] {
  const remote = ['--remote', `unix://${codexBridgePathOf(id)}`]
  const hasCd = args.some(a => a === '-C' || a === '--cd' || a.startsWith('--cd='))
  const cdPart = hasCd ? [] : ['--cd', cwd]
  if (args[0] === 'resume' || args[0] === 'fork') return [args[0], ...remote, ...cdPart, ...args.slice(1)]
  return [...remote, ...cdPart, ...args]
}
