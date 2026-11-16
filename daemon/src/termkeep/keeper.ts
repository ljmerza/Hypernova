// The keeper process: owns the agent's PTY, mirrors its screen, serves clients on a unix socket.
// Started as `node keeper.ts <spec file>`.
import fs from 'node:fs'
import net from 'node:net'
import http from 'node:http'
import path from 'node:path'
import { execFile } from 'node:child_process'
import { logDir, rotateLog, writeJsonFile, connectCodexSocket } from './host.ts'
import {
  FRAME_BYTES, FRAME_JSON, FrameReader, packFrame, packJson, socketPathOf, metaPathOf, codexBridgePathOf, agentBusy,
} from './wire.ts'
import type { KeeperSpec, KeeperMeta, KeeperState, Role } from './wire.ts'
import { findBox, typedFromRow, splitForTyping, looksBusy, readMode } from './screen.ts'

// ---------------------------------------------------------------------------
// Start-up: the spec file first.

const specFile = process.argv[2]
let spec: KeeperSpec
try {
  spec = JSON.parse(fs.readFileSync(specFile, 'utf8'))
} finally {
  try { fs.unlinkSync(specFile) } catch {}
}
const id = spec.id
process.title = `hn-keeper ${id}`

const logFile = path.join(logDir, 'terminals.log')
let logReady = false
function log(text: string): void {
  try {
    if (!logReady) {
      logReady = true
      rotateLog(logFile)
    }
    fs.appendFileSync(logFile, `${new Date().toISOString()} [${id}] ${text}\n`, { mode: 0o600 })
  } catch {}
}

const isCodex = spec.agent === 'codex'

let ptyMod: any, xtermMod: any, serializeMod: any
try {
  ptyMod = await import('node-pty')
  xtermMod = await import('@xterm/headless')
  serializeMod = await import('@xterm/addon-serialize')
} catch (e: any) {
  log(`loading native modules failed: ${e?.stack || e}`)
  process.exit(1)
}
const ptySpawn: typeof import('node-pty').spawn = ptyMod.spawn ?? ptyMod.default.spawn
const Terminal = xtermMod.Terminal ?? xtermMod.default.Terminal
const SerializeAddon = serializeMod.SerializeAddon ?? serializeMod.default.SerializeAddon

process.on('SIGHUP', () => {})
process.on('SIGINT', () => {})
process.on('SIGTERM', () => end('SIGTERM'))
process.on('uncaughtException', e => log(`uncaught: ${(e as any)?.stack || e}`))
process.on('unhandledRejection', e => log(`unhandled rejection: ${(e as any)?.stack || e}`))

// ---------------------------------------------------------------------------
// Size and the emulator.

function clamp(v: unknown, lo: number, hi: number, d: number): number {
  const n = Number(v)
  if (Number.isFinite(n) && n > 0) return Math.max(lo, Math.min(hi, Math.floor(n)))
  return d
}

let cols = clamp(spec.cols, 20, 500, 100)
let rows = clamp(spec.rows, 6, 300, 30)
let title = ''
let sessionId: string | null = spec.sessionId ?? null
const createdAt = Date.now()

const term = new Terminal({ cols, rows, scrollback: 10000, allowProposedApi: true })
const serializer = new SerializeAddon()
term.loadAddon(serializer)
try {
  const g: any = await import('@xterm/addon-unicode-graphemes')
  const Addon = g.UnicodeGraphemesAddon ?? g.default.UnicodeGraphemesAddon
  term.loadAddon(new Addon())
  term.unicode.activeVersion = '15-graphemes'
} catch (e: any) {
  log(`unicode graphemes unavailable: ${e?.message || e}`)
}

term.onTitleChange((t: string) => {
  title = String(t).replace(/^[^\w/~.]*\s*/, '').trim()
  broadcastState()
})
term.onData((d: string) => {
  if (viewers() === 0 && running()) {
    try { pty.write(d) } catch {}
  }
})

// ---------------------------------------------------------------------------
// Clients.

type Client = {
  sock: net.Socket
  role: Role
  cols: number
  rows: number
  at: number
  hello: boolean
  detached: boolean
  queue: Buffer[] | null // non-null while a snapshot is being prepared
  exitSent: boolean
}
const clients = new Set<Client>()

function viewers(role?: Role): number {
  let n = 0
  for (const c of clients) {
    if (role ? c.role === role : c.role !== 'control') n++
  }
  return n
}

function writeDirect(c: Client, buf: Buffer): void {
  if (c.sock.destroyed) return
  if (c.sock.writableLength > 32 * 1024 * 1024) {
    log(`a ${c.role} client stopped reading; dropping it`)
    c.sock.destroy()
    return
  }
  try { c.sock.write(buf) } catch {}
}

function send(c: Client, buf: Buffer): void {
  if (c.sock.destroyed) return
  if (c.queue) c.queue.push(buf)
  else writeDirect(c, buf)
}

// ---------------------------------------------------------------------------
// State and the meta file.

let shuttingDown = false

function state(): KeeperState {
  const s: KeeperState = {
    cols, rows, title, childPid: running() ? pty.pid : null, tty: viewers('tty'), phone: viewers('phone'), started: running(),
  }
  if (isCodex) s.sessionId = sessionId
  return s
}

function broadcastState(): void {
  const buf = packJson({ t: 'state', ...state() })
  for (const c of clients) send(c, buf)
  saveSoon()
}

let saveTimer: NodeJS.Timeout | null = null
function saveSoon(): void {
  if (saveTimer) return
  saveTimer = setTimeout(() => {
    saveTimer = null
    saveMeta()
  }, 250)
}

function saveMeta(): void {
  if (shuttingDown) return
  const s = state()
  const meta: KeeperMeta = {
    v: 1, id, pid: process.pid, childPid: s.childPid, cwd: spec.cwd, args: spec.args, origin: spec.origin,
    sessionId, createdAt, terminal: spec.terminal ?? { app: null }, title, tty: s.tty, phone: s.phone,
  }
  if (isCodex) meta.agent = 'codex'
  try { writeJsonFile(metaPathOf(id), meta) } catch (e: any) { log(`saving meta failed: ${e?.message || e}`) }
}

// ---------------------------------------------------------------------------
// The agent.

let pty: import('node-pty').IPty = null as any
let agentStarted = false
let exitInfo: { code: number; signal: number | null; note?: string; fallback?: true } | null = null
let lastOutputAt = Date.now()
let lastViewerAt = Date.now()
let waitTimer: NodeJS.Timeout | null = null

function running(): boolean {
  return agentStarted && exitInfo === null
}

function resolveProgram(file: string, env: Record<string, string>): string {
  const ok = (f: string) => {
    try {
      const st = fs.statSync(f)
      fs.accessSync(f, fs.constants.X_OK)
      return st.isFile()
    } catch {
      return false
    }
  }
  if (file.includes('/')) {
    const f = path.resolve(spec.cwd || '.', file)
    if (ok(f)) return file
    throw new Error(`${file}: no such program`)
  }
  for (const dir of (env.PATH ?? process.env.PATH ?? '').split(':')) {
    if (dir && ok(path.join(dir, file))) return file
  }
  throw new Error(`${file}: not found`)
}

function start(): void {
  if (agentStarted || exitInfo) return
  if (waitTimer) { clearTimeout(waitTimer); waitTimer = null }
  agentStarted = true
  try {
    resolveProgram(spec.file, spec.env ?? {})
    pty = ptySpawn(spec.file, spec.args ?? [], {
      name: 'xterm-256color', cols, rows, cwd: spec.cwd, env: spec.env,
    })
  } catch (e: any) {
    log(`starting the agent failed: ${e?.message || e}`)
    finish(127, null, `Starting the agent failed: ${e?.message || e}`, true)
    return
  }
  log(`agent started: pid ${pty.pid}, ${spec.file} ${JSON.stringify(spec.args)}`)
  pty.onData((d: string) => {
    lastOutputAt = Date.now()
    term.write(d)
    const buf = packFrame(FRAME_BYTES, Buffer.from(d, 'utf8'))
    for (const c of clients) if (c.role !== 'control') send(c, buf)
  })
  pty.onExit(({ exitCode, signal }) => finish(exitCode, signal ? signal : null))
  if (spec.autoTrust) void watchTrust()
  broadcastState()
}

function finish(code: number, signal: number | null, note?: string, fallback = false): void {
  if (exitInfo) return
  exitInfo = { code, signal }
  if (note !== undefined) exitInfo.note = note
  if (fallback) exitInfo.fallback = true
  log(`agent ended: code ${code}, signal ${signal}${note ? `, ${note}` : ''}`)
  broadcastState()
  let done = false
  const deliver = () => {
    if (done) return
    done = true
    for (const c of clients) sendExit(c)
    setTimeout(shutdown, 400)
  }
  term.write('', deliver)
  setTimeout(deliver, 1000)
}

function sendExit(c: Client): void {
  if (!exitInfo || c.exitSent) return
  c.exitSent = true
  const m: any = { t: 'exit', ...exitInfo }
  if (c.role === 'control') m.text = screenUnwrapped()
  send(c, packJson(m))
}

function end(why: string): void {
  if (!running()) {
    shutdown()
    return
  }
  log(`ending: ${why}`)
  const pid = pty.pid
  try { process.kill(pid, 'SIGHUP') } catch {}
  setTimeout(() => {
    try { process.kill(pid, 'SIGKILL') } catch {}
  }, 4000).unref()
}

let server: net.Server | null = null
let bridge: { close(): void } | null = null

function shutdown(): void {
  if (shuttingDown) return
  shuttingDown = true
  log('shutting down')
  for (const c of clients) {
    try { c.sock.end() } catch {}
  }
  try { server?.close() } catch {}
  try { bridge?.close() } catch {}
  try { fs.unlinkSync(socketPathOf(id)) } catch {}
  try { fs.unlinkSync(metaPathOf(id)) } catch {}
  if (isCodex) try { fs.unlinkSync(codexBridgePathOf(id)) } catch {}
  setTimeout(() => process.exit(0), 200)
}

// ---------------------------------------------------------------------------
// Size.

function resizeToActive(): void {
  let best: Client | null = null
  for (const c of clients) {
    if (c.role === 'control' || c.cols <= 0 || c.at <= 0) continue
    if (!best || c.at > best.at) best = c
  }
  if (!best || (best.cols === cols && best.rows === rows)) return
  cols = best.cols
  rows = best.rows
  try { term.resize(cols, rows) } catch {}
  if (running()) try { pty.resize(cols, rows) } catch {}
  broadcastState()
}

// ---------------------------------------------------------------------------
// Reading the screen.

function screenRows(): any[] {
  const buf = term.buffer.active
  const out: any[] = []
  for (let y = 0; y < rows; y++) out.push(buf.getLine(buf.baseY + y))
  return out
}

function plainLines(): string[] {
  return screenRows().map(l => (l ? l.translateToString(true) : ''))
}

function screenText(): string {
  return plainLines().join('\n')
}

function screenUnwrapped(): string {
  const r = screenRows()
  const out: string[] = []
  for (let i = 0; i < r.length; i++) {
    const line = r[i]
    if (!line) { out.push(''); continue }
    const next = r[i + 1]
    const s = line.translateToString(!(next && next.isWrapped))
    if (line.isWrapped && out.length > 0) out[out.length - 1] += s
    else out.push(s)
  }
  return out.join('\n')
}

type Box = { text: string; above: string[]; below: string[] }
function readBox(): Box | null {
  const lines = plainLines()
  const at = findBox(lines)
  if (!at) return null
  const r = screenRows()
  const parts: string[] = []
  for (let i = at.top + 1; i < at.bottom; i++) {
    let s = r[i] ? typedFromRow(r[i]) : ''
    if (i === at.top + 1) s = s.replace(/^\s*[❯>!] ?/, '')
    parts.push(s.trimEnd())
  }
  return { text: parts.join('\n').trim(), above: at.above, below: at.below }
}

// ---------------------------------------------------------------------------
// Typing.

type Result = { ok: boolean; reason?: string; text?: string; queued?: boolean }
class Gone extends Error {}
const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))
async function wait(ms: number): Promise<void> {
  await sleep(ms)
  if (!running()) throw new Gone()
}
const cmp = (s: string) => s.replace(/\s+/g, '').replace(/^!/, '')

let typing: Promise<unknown> = Promise.resolve()
function enqueueTyping<T>(fn: () => Promise<T>, onGone: T): Promise<T> {
  const p = typing.then(fn).catch(e => {
    if (!(e instanceof Gone)) log(`typing failed: ${e?.stack || e}`)
    return onGone
  })
  typing = p
  return p
}

let lastTyped: string | null = null

function ownLeftover(text: string): boolean {
  if (lastTyped === null) return false
  const t = cmp(text)
  if (t === lastTyped) return true
  const m = /^(?:(\/\S+) )?\[Pasted text #\d+.*\]$/s.exec(text.trim())
  if (m) {
    if (m[1] !== undefined) return lastTyped.startsWith(cmp(m[1]))
    return lastTyped.length > 200
  }
  return false
}

async function clearBox(): Promise<boolean> {
  for (let i = 0; i < 15 && Date.now() - lastOutputAt < 800; i++) await wait(100)
  const b = readBox()
  if (!running() || !b || !b.text || Date.now() - lastOutputAt < 800 || agentBusy(pty.pid) || looksBusy(b)) return false
  pty.write('\x03')
  for (let i = 0; i < 15; i++) {
    await wait(100)
    const n = readBox()
    if (!n) return false
    if (!n.text) return true
  }
  return false
}

async function paste(text: string, replace: boolean): Promise<Result> {
  if (!running()) return { ok: false, reason: 'not_started' }
  const b = readBox()
  if (!b) return { ok: false, reason: 'no_input' }
  const queued = agentBusy(pty.pid) || looksBusy(b)
  if (b.text) {
    if (!((replace || ownLeftover(b.text)) && (await clearBox()))) {
      return { ok: false, reason: 'busy_input', text: b.text.slice(0, 500) }
    }
  }
  let clean = String(text).replace(/\x1b\[20[01]~/g, '').replace(/\r\n?/g, '\n')
  if (/(^|\s)@\S+$/.test(clean) || /(^|\s)@"[^"\r\n]+"$/.test(clean)) clean += ' '
  lastTyped = cmp(clean)

  if (term.modes.bracketedPasteMode) {
    const pieces = splitForTyping(clean)
    for (let i = 0; i < pieces.length; i++) {
      if (i > 0) {
        const prev = cmp(pieces[i - 1])
        for (let k = 0; k < 20; k++) {
          const n = readBox()
          if (n && cmp(n.text).startsWith(prev)) break
          await wait(100)
        }
      }
      if (!running()) throw new Gone()
      pty.write(`\x1b[200~${pieces[i]}\x1b[201~`)
    }
  } else {
    pty.write(clean.replace(/\n/g, ' '))
  }

  const head = cmp(clean).slice(0, 20)
  const shows = (n: Box | null) => !!n && (cmp(n.text).startsWith(head) || n.text.includes('[Pasted text'))
  let seen = false
  for (let k = 0; k <= 20; k++) {
    if (shows(readBox())) { seen = true; break }
    if (k < 20) await wait(100)
  }
  if (!seen) return { ok: false, reason: 'not_seen' }

  pty.write('\r')
  for (let k = 0; k < 60; k++) {
    await wait(100)
    const n = readBox()
    if (!n || !n.text || !shows(n)) return { ok: true, queued }
  }
  return { ok: false, reason: 'not_sent' }
}

async function unqueue(): Promise<Result> {
  if (!running()) return { ok: false, reason: 'not_started' }
  const b = readBox()
  if (!b) return { ok: false, reason: 'no_input' }
  if (b.text) return { ok: false, reason: 'busy_input', text: b.text.slice(0, 500) }
  pty.write('\x1b[A')
  for (let k = 0; k < 15; k++) {
    await wait(100)
    const n = readBox()
    if (!n || n.text) break
  }
  for (let k = 0; k < 200; k++) {
    const n = readBox()
    if (!n) return { ok: false, reason: 'no_input' }
    if (!n.text) return { ok: true }
    if (!running()) return { ok: false, reason: 'not_started' }
    pty.write('\x15')
    await wait(60)
  }
  return { ok: false, reason: 'not_sent' }
}

type ModeResult = { ok: boolean; mode?: string | null; reason?: string }

async function cycleTo(target: string): Promise<boolean> {
  for (let i = 0; i < 6; i++) {
    const b = readBox()
    if (!b || !running()) return false
    const shown = readMode(b.below)
    if (shown === target) return true
    pty.write('\x1b[Z')
    for (let k = 0; k < 12; k++) {
      await wait(80)
      const n = readBox()
      if (!n || readMode(n.below) !== shown) break
    }
  }
  return false
}

async function mode(want: string): Promise<ModeResult> {
  if (!running()) return { ok: false, reason: 'not_started' }
  const b = readBox()
  if (!b) return { ok: false, reason: 'no_input' }
  const startMode = readMode(b.below)
  if (await cycleTo(want)) return { ok: true, mode: want }
  if (startMode) await cycleTo(startMode)
  const n = readBox()
  return { ok: false, reason: n ? 'unavailable' : 'no_input', mode: n ? readMode(n.below) : null }
}

// ---------------------------------------------------------------------------
// Trust prompts.

async function watchTrust(): Promise<void> {
  const claude = !isCodex && path.basename(spec.file) === 'claude'
  if (!claude && !isCodex) return
  const deadline = Date.now() + 25000
  while (Date.now() < deadline && running()) {
    const text = screenText()
    if (claude && text.includes('Yes, I trust this folder')) {
      await sleep(900)
      for (let i = 0; i < 6 && running(); i++) {
        if (plainLines().some(l => /❯\s+(?:\d+\.\s+)?Yes, I trust this folder/.test(l))) {
          pty.write('\r')
          log('accepted the folder trust prompt')
          return
        }
        pty.write('\x1b[B')
        await sleep(400)
      }
      log('could not find the folder trust option')
      return
    }
    if (isCodex && text.includes('Trust this folder?')) {
      await sleep(600)
      if (running() && plainLines().some(l => /›\s+1\.\s+Trust and continue/.test(l))) {
        pty.write('\r')
        log('accepted the Codex folder trust prompt')
      } else {
        log('could not accept the Codex folder trust prompt')
      }
      return
    }
    await sleep(300)
  }
}

// ---------------------------------------------------------------------------
// Suspend check.

function suspendCheck(): void {
  for (const ms of [300, 1200]) {
    setTimeout(() => {
      if (!running()) return
      const pid = pty.pid
      execFile('/bin/ps', ['-o', 'stat=', '-p', String(pid)], (err, out) => {
        if (err) return
        if (String(out).trim().startsWith('T')) {
          try { process.kill(pid, 'SIGCONT') } catch {}
          log('continued a stopped agent')
        }
      })
    }, ms)
  }
}

// ---------------------------------------------------------------------------
// Connections.

let closeTimer: NodeJS.Timeout | null = null

function onConnection(sock: net.Socket): void {
  const c: Client = { sock, role: 'control', cols: 0, rows: 0, at: 0, hello: false, detached: false, queue: null, exitSent: false }
  sock.on('error', () => {})
  const reader = new FrameReader((type, payload) => onFrame(c, type, payload))
  sock.on('data', (chunk: Buffer) => {
    try {
      reader.push(chunk)
    } catch (e: any) {
      log(`dropping a client: ${e?.message || e}`)
      sock.destroy()
    }
  })
  sock.on('close', () => onClose(c))
}

function onClose(c: Client): void {
  if (!clients.has(c)) return
  clients.delete(c)
  if (c.role !== 'control') lastViewerAt = Date.now()
  if (spec.origin === 'terminal' && c.role === 'tty' && !c.detached && viewers() === 0 && !shuttingDown) {
    if (closeTimer) clearTimeout(closeTimer)
    closeTimer = setTimeout(() => {
      closeTimer = null
      if (viewers() === 0) end('its window closed')
    }, 30000)
  }
  resizeToActive()
  broadcastState()
}

function onFrame(c: Client, type: number, payload: Buffer): void {
  if (type === FRAME_BYTES) {
    if (c.role === 'control' || !running()) return
    pty.write(payload.toString('utf8'))
    c.at = Date.now()
    resizeToActive()
    if (payload.includes(0x1a) || payload.includes('122;5u')) suspendCheck()
    return
  }
  if (type !== FRAME_JSON) return
  let m: any
  try {
    m = JSON.parse(payload.toString('utf8'))
  } catch {
    return
  }
  if (!m || typeof m !== 'object') return
  switch (m.t) {
    case 'hello': return onHello(c, m)
    case 'resize':
      c.cols = clamp(m.cols, 20, 500, c.cols)
      c.rows = clamp(m.rows, 6, 300, c.rows)
      c.at = Date.now()
      resizeToActive()
      return
    case 'detach':
      c.detached = true
      return
    case 'paste': {
      const mid = m.id ?? null
      void enqueueTyping(() => paste(typeof m.text === 'string' ? m.text : String(m.text ?? ''), m.replace === true),
        { ok: false, reason: 'not_started' } as Result)
        .then(r => send(c, packJson({ t: 'pasted', id: mid, ...r })))
      return
    }
    case 'unqueue': {
      const mid = m.id ?? null
      void enqueueTyping(unqueue, { ok: false, reason: 'not_started' } as Result)
        .then(r => send(c, packJson({ t: 'pasted', id: mid, ...r })))
      return
    }
    case 'mode': {
      const mid = m.id ?? null
      void enqueueTyping(() => mode(String(m.mode)), { ok: false, reason: 'not_started' } as ModeResult)
        .then(r => send(c, packJson({ t: 'moded', id: mid, ...r })))
      return
    }
    case 'keys':
      if (running() && typeof m.data === 'string') pty.write(m.data)
      return
    case 'kill':
      end('asked')
      return
    case 'move': {
      const msg = packJson({ t: 'moved', to: typeof m.to === 'string' ? m.to : null, text: typeof m.text === 'string' ? m.text : null })
      for (const o of clients) if (o.role !== 'control') send(o, msg)
      setTimeout(() => end('moved'), 300)
      return
    }
    case 'screen':
      send(c, packJson({ t: 'screen', text: screenText(), title }))
      return
  }
}

function onHello(c: Client, m: any): void {
  if (c.hello) return
  c.hello = true
  c.role = m.role === 'tty' || m.role === 'phone' ? m.role : 'control'
  c.cols = clamp(m.cols, 20, 500, 0)
  c.rows = clamp(m.rows, 6, 300, 0)
  c.at = c.role === 'tty' || (c.role === 'phone' && viewers('tty') === 0) ? Date.now() : 0
  clients.add(c)
  writeDirect(c, packJson({
    t: 'hello', v: 1, id, caps: ['replace', 'mode', 'queued', 'unqueue'], unicode: String(term.unicode.activeVersion), ...state(),
  }))
  if (c.role !== 'control') {
    lastViewerAt = Date.now()
    if (closeTimer) { clearTimeout(closeTimer); closeTimer = null }
    resizeToActive()
    if (m.snapshot === true) {
      c.queue = []
      term.write('', () => {
        writeDirect(c, packJson({ t: 'snapshot', data: serializer.serialize({ scrollback: c.role === 'phone' ? 2000 : 5000 }) }))
        const q = c.queue ?? []
        c.queue = null
        for (const b of q) writeDirect(c, b)
      })
    }
  }
  if (c.role === 'tty') start()
  if (exitInfo) sendExit(c)
  broadcastState()
}

// ---------------------------------------------------------------------------
// Codex bridge.

async function startBridge(): Promise<void> {
  const { WebSocketServer, WebSocket } = await import('ws')
  const p = codexBridgePathOf(id)
  try { fs.unlinkSync(p) } catch {}
  const httpServer = http.createServer((_req, res) => { res.writeHead(426); res.end() })
  const wss = new WebSocketServer({ server: httpServer, maxPayload: 64 * 1024 * 1024 })
  const THREAD_METHODS = new Set(['thread/start', 'thread/resume', 'thread/fork'])
  wss.on('connection', (down: any) => {
    const pending = new Map<string, string>()
    const waiting: [any, boolean][] = []
    let up: any
    const closeBoth = () => {
      try { down.terminate() } catch {}
      try { up?.terminate() } catch {}
    }
    try {
      up = connectCodexSocket(spec.codexSocket ?? '')
    } catch (e: any) {
      log(`codex upstream failed: ${e?.message || e}`)
      closeBoth()
      return
    }
    const parse = (data: any, isBinary: boolean): any => {
      if (isBinary) return null
      try { return JSON.parse(String(data)) } catch { return null }
    }
    down.on('message', (data: any, isBinary: boolean) => {
      const m = parse(data, isBinary)
      if (m && typeof m === 'object' && typeof m.method === 'string' && m.id != null) pending.set(JSON.stringify(m.id), m.method)
      if (up.readyState === WebSocket.OPEN) up.send(data, { binary: isBinary })
      else waiting.push([data, isBinary])
    })
    up.on('open', () => {
      for (const [d, b] of waiting.splice(0)) up.send(d, { binary: b })
    })
    up.on('message', (data: any, isBinary: boolean) => {
      const m = parse(data, isBinary)
      if (m && typeof m === 'object' && m.id != null && m.method === undefined) {
        const key = JSON.stringify(m.id)
        const method = pending.get(key)
        pending.delete(key)
        const tid = m.result?.thread?.id
        if (method && THREAD_METHODS.has(method) && !String(m.id).startsWith('temporary-') &&
            typeof tid === 'string' && !tid.startsWith('temporary-')) {
          if (tid !== sessionId) {
            sessionId = tid
            log(`codex thread ${tid}`)
            broadcastState()
            saveMeta()
          }
        }
      }
      try { down.send(data, { binary: isBinary }) } catch {}
    })
    down.on('close', closeBoth)
    down.on('error', closeBoth)
    up.on('close', closeBoth)
    up.on('error', closeBoth)
  })
  await new Promise<void>((resolve, reject) => {
    httpServer.once('error', reject)
    httpServer.listen(p, () => {
      httpServer.off('error', reject)
      resolve()
    })
  })
  fs.chmodSync(p, 0o600)
  httpServer.on('error', e => log(`codex bridge error: ${e?.message || e}`))
  bridge = {
    close() {
      for (const ws of wss.clients) try { ws.terminate() } catch {}
      try { wss.close() } catch {}
      try { httpServer.close() } catch {}
    },
  }
}

// ---------------------------------------------------------------------------
// Go.

if (isCodex) {
  try {
    await startBridge()
  } catch (e: any) {
    log(`starting the codex bridge failed: ${e?.message || e}`)
    process.exit(1)
  }
}

const sockPath = socketPathOf(id)
try { fs.unlinkSync(sockPath) } catch {}
server = net.createServer(onConnection)
server.on('error', e => {
  log(`server error: ${e?.message || e}`)
  process.exit(1)
})
server.listen(sockPath, () => {
  try { fs.chmodSync(sockPath, 0o600) } catch {}
  saveMeta()
  log(`keeper listening, pid ${process.pid}`)
  if (!spec.waitForTty) start()
  else {
    waitTimer = setTimeout(() => {
      waitTimer = null
      if (!agentStarted) {
        log('no window attached in 6 seconds; giving up')
        shutdown()
      }
    }, 6000)
  }
})

setInterval(() => {
  if (viewers() > 0) {
    lastViewerAt = Date.now()
    return
  }
  if (running() && Date.now() - lastViewerAt > 12 * 3600 * 1000 && Date.now() - lastOutputAt > 2 * 3600 * 1000) end('idle')
}, 60000).unref()
