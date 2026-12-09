// `hn`: share a session from a shell. `node hn.ts <command> ...`
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import {
  supportDir, agentConfigDir, readJsonFile, findAgentBinary, isHiddenFolder, codexStartInfo, codexStateFile,
  isolatedCommand,
} from './host.ts'
import {
  FRAME_BYTES, FRAME_JSON, FrameReader, packFrame, packJson, socketPathOf, metaPathOf, termsDir, freshKeeperId,
  startKeeper, agentEnv, codexTuiArgsFor,
} from './wire.ts'
import type { KeeperMeta, KeeperSpec, TtyApp } from './wire.ts'

const NOT_FOR_ME = 97
const ESC = '\x1b'
const dim = (s: string) => `${ESC}[2m${s}${ESC}[0m`
export const RESET_MODES =
  `${ESC}[<u${ESC}[>4;0m${ESC}[?2004l${ESC}[?1004l${ESC}[?1000l${ESC}[?1002l${ESC}[?1003l${ESC}[?1006l${ESC}[?25h${ESC}[0m`

const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))

// ---------------------------------------------------------------------------
// Arguments

const NOT_INTERACTIVE_COMMANDS = new Set(
  'agents attach auth auto-mode doctor gateway import install logs mcp plugin plugins purge respawn rm setup-token stop kill ultrareview update upgrade config migrate-installer'
    .split(' '),
)
const NOT_INTERACTIVE_FLAGS = new Set(['-p', '--print', '-v', '--version', '-h', '--help', '--bg', '--background'])

export function isInteractive(args: string[]): boolean {
  const extra = readJsonFile<unknown>(path.join(supportDir, 'claude-commands.json'), [])
  const extraCommands = Array.isArray(extra) ? extra.filter(x => typeof x === 'string') : []
  if (args.length > 0 && (NOT_INTERACTIVE_COMMANDS.has(args[0]) || extraCommands.includes(args[0]))) return false
  for (const a of args) {
    if (NOT_INTERACTIVE_FLAGS.has(a) || a.startsWith('--output-format') || a.startsWith('--input-format')) return false
  }
  return true
}

const UUIDISH = /^[0-9a-fA-F-]{36}$/
export function sessionIdFromArgs(args: string[]): string | null {
  const fork = args.includes('--fork-session')
  for (let i = 0; i < args.length; i++) {
    const a = args[i]
    if (a === '--session-id' && i + 1 < args.length) return args[i + 1]
    if (a.startsWith('--session-id=')) return a.slice('--session-id='.length)
    if ((a === '-r' || a === '--resume') && !fork && typeof args[i + 1] === 'string' && UUIDISH.test(args[i + 1])) return args[i + 1]
  }
  return null
}

export function terminalFromEnv(env: NodeJS.ProcessEnv): TtyApp {
  if (env.ALACRITTY_SOCKET || env.ALACRITTY_WINDOW_ID || env.ALACRITTY_LOG) {
    return { app: 'alacritty', socket: env.ALACRITTY_SOCKET || null }
  }
  if (env.KITTY_WINDOW_ID) return { app: 'kitty' }
  const byProgram: Record<string, string> = {
    Apple_Terminal: 'terminal', 'iTerm.app': 'iterm', ghostty: 'ghostty', WezTerm: 'wezterm', vscode: 'vscode', WarpTerminal: 'warp',
  }
  const p = env.TERM_PROGRAM
  return { app: p && Object.hasOwn(byProgram, p) ? byProgram[p] : null }
}

// ---------------------------------------------------------------------------
// Sessions

type Chat = KeeperMeta

function alive(pid: number): boolean {
  try {
    process.kill(pid, 0)
    return true
  } catch (e: any) {
    return e?.code === 'EPERM'
  }
}

export function listChats(): Chat[] {
  let names: string[] = []
  try { names = fs.readdirSync(termsDir) } catch {}
  const out: Chat[] = []
  for (const n of names) {
    if (!n.endsWith('.json')) continue
    const m = readJsonFile<any>(path.join(termsDir, n), null)
    if (!m || typeof m !== 'object' || typeof m.pid !== 'number') continue
    if (isHiddenFolder(m.cwd)) continue
    if (!alive(m.pid)) continue
    if (m.childPid && m.agent !== 'codex') {
      const reg = readJsonFile<any>(path.join(agentConfigDir, 'sessions', `${m.childPid}.json`), null)
      if (reg && typeof reg.sessionId === 'string') m.sessionId = reg.sessionId
    }
    out.push(m)
  }
  out.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
  return out
}

function folderOf(s: Chat): string {
  return path.basename(String(s.cwd ?? ''))
}

export function ageText(ms: number): string {
  const s = Math.max(0, ms / 1000)
  if (s < 90) return `${Math.round(s)}s`
  if (s < 90 * 60) return `${Math.round(s / 60)}m`
  if (s < 36 * 3600) return `${Math.round(s / 3600)}h`
  return `${Math.round(s / 86400)}d`
}

function lsLine(s: Chat, now: number): string {
  const agent = s.agent === 'codex' ? 'codex  ' : ''
  let where = s.tty > 0 ? 'window open' : 'no window'
  if (s.phone > 0) where += ', on a phone'
  const sid = typeof s.sessionId === 'string' && s.sessionId ? `  (session ${s.sessionId.slice(0, 8)})` : ''
  return `${s.id}  ${agent}${folderOf(s).padEnd(20)} ${ageText(now - Number(s.createdAt)).padStart(4)}  ${where}${sid}\n`
}

function cmdLs(): number {
  const all = listChats()
  if (all.length === 0) {
    process.stdout.write('No shared terminals are running.\n')
    return 0
  }
  const now = Date.now()
  process.stdout.write(all.map(s => lsLine(s, now)).join(''))
  return 0
}

// ---------------------------------------------------------------------------
// Connecting

function dialOnce(p: string): Promise<net.Socket | null> {
  return new Promise(resolve => {
    const s = net.connect(p)
    const fail = () => { s.destroy(); resolve(null) }
    s.once('error', fail)
    s.once('connect', () => {
      s.off('error', fail)
      resolve(s)
    })
  })
}

export async function dialWithin(id: string, ms: number, pid?: number | null): Promise<net.Socket | null> {
  const t0 = Date.now()
  const p = socketPathOf(id)
  for (;;) {
    if (pid && Date.now() - t0 >= 150 && !alive(pid)) return null
    if (fs.existsSync(p)) {
      const s = await dialOnce(p)
      if (s) return s
    }
    if (Date.now() - t0 >= ms) return null
    await sleep(40)
  }
}

// ---------------------------------------------------------------------------
// Attaching

function windowSize(): { cols: number; rows: number } {
  const o = process.stdout
  return { cols: (o.isTTY && o.columns) || 100, rows: (o.isTTY && o.rows) || 30 }
}

function leave(code: number, opts: { reset?: boolean; text?: string } = {}): never {
  let out = ''
  if (opts.reset) out += RESET_MODES
  if (opts.text !== undefined) out += opts.text
  if (out) {
    try { fs.writeSync(1, out) } catch {}
  }
  process.exit(code)
}

const DETACH_KITTY = Buffer.from('\x1b[92;5u')
function detachAt(chunk: Buffer): number {
  const a = chunk.indexOf(0x1c)
  const b = chunk.indexOf(DETACH_KITTY)
  if (a < 0) return b
  if (b < 0) return a
  return Math.min(a, b)
}

function attach(first: net.Socket, firstId: string, reattach: boolean): void {
  let current = first
  let id = firstId
  let moving = false
  let leaving = false
  let firstConn = true

  const stdin = process.stdin
  const stdout = process.stdout

  process.on('exit', () => {
    try { if (stdin.isTTY) stdin.setRawMode(false) } catch {}
  })
  process.on('SIGHUP', () => process.exit(0))
  process.on('SIGTERM', () => leave(0, { reset: true }))

  const sendTo = (buf: Buffer) => {
    if (!current.destroyed) try { current.write(buf) } catch {}
  }

  function bind(sock: net.Socket, isFirst: boolean): void {
    let movedAway = false // after `moved`, this connection's frames no longer count (its keeper is ending)
    const reader = new FrameReader((type, payload) => {
      if (sock !== current || movedAway) return
      if (type === FRAME_BYTES) {
        stdout.write(payload)
        return
      }
      if (type !== FRAME_JSON) return
      let m: any
      try { m = JSON.parse(payload.toString('utf8')) } catch { return }
      if (!m || typeof m !== 'object') return
      if (m.t === 'snapshot') {
        if (reattach || !isFirst) stdout.write(`${ESC}[H${ESC}[2J${ESC}[3J`)
        if (typeof m.data === 'string') stdout.write(m.data)
      } else if (m.t === 'moved') {
        moving = true
        movedAway = true
        void follow(m)
      } else if (m.t === 'exit') {
        if (m.fallback && !reattach && isFirst) {
          leaving = true
          leave(NOT_FOR_ME)
        }
        leaving = true
        const code = typeof m.code === 'number' ? m.code : 0
        if (typeof m.note === 'string' && m.note) leave(code, { reset: true, text: `\r\n${m.note}\r\n` })
        leave(code)
      }
    })
    sock.on('data', (chunk: Buffer) => {
      if (sock !== current) return
      try { reader.push(chunk) } catch { sock.destroy() }
    })
    sock.on('error', () => {})
    sock.on('close', () => {
      if (sock !== current || moving || leaving) return
      leave(1, {
        reset: true,
        text: `\r\n${dim(`[hn] The link to this session dropped. If it's still running, \`hn attach ${id}\` reopens it.`)}\r\n`,
      })
    })
    const { cols, rows } = windowSize()
    sock.write(packJson({ t: 'hello', v: 1, role: 'tty', cols, rows, snapshot: true }))
  }

  async function follow(m: any): Promise<void> {
    const to = typeof m.to === 'string' && m.to ? m.to : null
    if (!to) {
      leaving = true
      const text = typeof m.text === 'string' && m.text ? `\r\n${dim(`[hn] ${m.text}`)}\r\n` : undefined
      leave(0, { reset: true, text })
    }
    const next = await dialWithin(to, 4000)
    if (!next) {
      leaving = true
      leave(1, {
        reset: true,
        text: `\r\n${dim(`[hn] This conversation moved to another session. Open it from the app, or \`hn attach ${to}\`.`)}\r\n`,
      })
    }
    const old = current
    current = next
    id = to
    firstConn = false
    old.destroy()
    stdout.write(RESET_MODES)
    moving = false
    bind(next, firstConn)
  }

  bind(first, true)

  if (stdin.isTTY) stdin.setRawMode(true)
  const onInput = (chunk: Buffer) => {
    const at = detachAt(chunk)
    if (at < 0) {
      sendTo(packFrame(FRAME_BYTES, chunk))
      return
    }
    stdin.off('data', onInput)
    stdin.pause()
    if (at > 0) sendTo(packFrame(FRAME_BYTES, chunk.subarray(0, at)))
    let done = false
    const finish = () => {
      if (done) return
      done = true
      leaving = true
      try { current.end() } catch {}
      leave(0, {
        reset: true,
        text: `\r\n${dim(`[hn] Detached. Still running: reopen it from the app or with \`hn attach ${id}\`.`)}\r\n`,
      })
    }
    try { current.write(packJson({ t: 'detach' }), () => finish()) } catch {}
    setTimeout(finish, 500)
  }
  stdin.on('data', onInput)
  stdin.resume()

  stdout.on('resize', () => {
    const { cols, rows } = windowSize()
    sendTo(packJson({ t: 'resize', cols, rows }))
  })
}

// ---------------------------------------------------------------------------
// Commands

function bothTTY(): boolean {
  return !!process.stdin.isTTY && !!process.stdout.isTTY
}

async function cmdRun(args: string[]): Promise<void> {
  if (!bothTTY() || !isInteractive(args)) process.exit(NOT_FOR_ME)
  const program = process.env.HYPERNOVA_CLAUDE || findAgentBinary()
  if (!program) process.exit(NOT_FOR_ME)
  const id = freshKeeperId()
  const { cols, rows } = windowSize()
  const spec: KeeperSpec = {
    id, cwd: process.cwd(), file: program, args, env: agentEnv(process.env, id), cols, rows, origin: 'terminal',
    sessionId: sessionIdFromArgs(args), terminal: terminalFromEnv(process.env), waitForTty: true, autoTrust: false,
  }
  await startAndAttach(spec)
}

async function startAndAttach(spec: KeeperSpec): Promise<void> {
  let pid: number | null
  try {
    pid = startKeeper(spec)
  } catch {
    process.exit(NOT_FOR_ME)
  }
  if (!pid) process.exit(NOT_FOR_ME)
  const sock = await dialWithin(spec.id, 4000, pid)
  if (!sock) process.exit(NOT_FOR_ME)
  attach(sock, spec.id, false)
}

async function cmdRunCodex(args: string[]): Promise<void> {
  if (!bothTTY()) process.exit(NOT_FOR_ME)
  const info = codexStartInfo(args)
  if (!info) process.exit(NOT_FOR_ME)
  const st = readJsonFile<any>(codexStateFile, null)
  const ok = !!st && typeof st === 'object' && st.ok === true
  const socket = ok && typeof st.socket === 'string' ? st.socket : ''
  const program = process.env.HYPERNOVA_CODEX || (ok && typeof st.binary === 'string' ? st.binary : '')
  if (!ok || !socket || !program || !fs.existsSync(socket)) process.exit(NOT_FOR_ME)
  const id = freshKeeperId()
  const cwd = process.cwd()
  const { cols, rows } = windowSize()
  const spec: KeeperSpec = {
    id, cwd, file: program, args: codexTuiArgsFor(id, args, cwd), env: agentEnv(process.env, id), cols, rows, origin: 'terminal',
    sessionId: info.resume, terminal: terminalFromEnv(process.env), waitForTty: true, autoTrust: false,
    agent: 'codex', codexSocket: socket,
  }
  await startAndAttach(spec)
}

async function cmdAttach(query: string | undefined): Promise<void> {
  if (!bothTTY()) {
    process.stderr.write('`hn attach` has to run in a terminal.\n')
    process.exit(2)
  }
  const all = listChats()
  const q = query !== undefined && query !== '' ? query.toLowerCase() : null
  const matches = q === null
    ? all.filter(s => !(s.tty > 0))
    : all.filter(s =>
      String(s.id).startsWith(q) ||
      (typeof s.sessionId === 'string' && s.sessionId.startsWith(q)) ||
      folderOf(s).toLowerCase() === q)
  if (matches.length !== 1) {
    if (all.length === 0) {
      process.stderr.write('No shared terminals are running.\n')
      process.exit(1)
    }
    const head = matches.length > 1 ? 'Several match. Pick one:' : q !== null ? `Nothing matches “${query}”. Running:` : 'Pick one:'
    const shown = matches.length > 0 ? matches : all
    let out = head + '\n'
    for (const s of shown) out += `  hn attach ${s.id}   ${folderOf(s)}${s.tty > 0 ? ' (window open)' : ''}\n`
    process.stderr.write(out)
    process.exit(1)
  }
  const s = matches[0]
  if (s.id === process.env.HYPERNOVA_TERM) {
    process.stderr.write("You're already inside that session.\n")
    process.exit(1)
  }
  const sock = fs.existsSync(metaPathOf(s.id)) ? await dialOnce(socketPathOf(s.id)) : null
  if (!sock) {
    process.stderr.write('That session has ended.\n')
    process.exit(1)
  }
  attach(sock, s.id, true)
}

async function cmdIsolated(words: string[]): Promise<void> {
  let code: number
  try {
    code = await isolatedCommand(words)
  } catch (e: any) {
    const msg = e instanceof Error ? e.message : String(e)
    try { fs.writeSync(2, `hn: ${msg}\n`) } catch {}
    process.exit(1)
  }
  process.exit(code)
}

const HN_GUIDE = `hn: share a terminal session with the app.

  hn run [args...]        start the agent in a shared session
  hn run-codex [args...]  start Codex in a shared session
  hn attach [query]       reopen a running session here (alias: a)
  hn ls                   list running sessions (alias: list)
  hn isolated ...         set up isolated sessions (the same as hypernova isolated)

Ctrl+\\ detaches a window and leaves the session running.
`

async function main(): Promise<void> {
  const [cmd, ...rest] = process.argv.slice(2)
  switch (cmd) {
    case 'run': return cmdRun(rest)
    case 'run-codex': return cmdRunCodex(rest)
    case 'attach':
    case 'a': return cmdAttach(rest[0])
    case 'ls':
    case 'list': process.exit(cmdLs())
    case 'isolated': return cmdIsolated(rest)
    default:
      process.stdout.write(HN_GUIDE)
      process.exit(cmd === undefined || cmd === 'help' || cmd === '-h' || cmd === '--help' ? 0 : 2)
  }
}

if (import.meta.main) await main()
