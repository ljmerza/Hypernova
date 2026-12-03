// The holder ("keeper"): owns one agent's PTY, mirrors its screen in a headless emulator and serves
// clients (windows, phones, the daemon) over a unix socket. Started as `node keeper.ts <spec file>`.
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import http from 'node:http'
import { execFile } from 'node:child_process'
import { createRequire } from 'node:module'
import type { WebSocket as WsSocket, WebSocketServer as WsServer, RawData } from 'ws'
import {
  FRAME_BYTES, FRAME_JSON, packFrame, packJson, FrameReader,
  socketPathOf, metaPathOf, codexBridgePathOf, agentBusy,
  type KeeperSpec, type KeeperMeta, type KeeperState, type PeerKind,
} from './wire.ts'
import { locateBox, typedFromRow, splitForTyping, looksBusy, readMode, type BufferLine } from './screen.ts'
import { logDir, rotateLog, writeJsonFile, connectCodexSocket } from './host.ts'

// ---------------------------------------------------------------------------
// Timings and limits (all fixed by the contract)

export const WAITS = {
  waitForTty: 6000,
  metaDelay: 250,
  windowClosed: 30_000,
  moveDelay: 300,
  exitFlushMax: 1000,
  afterExit: 400,
  shutdownExit: 200,
  killAfter: 4000,
  idleTick: 60_000,
  idleWatched: 12 * 3600_000,
  idleOutput: 2 * 3600_000,
  suspendChecks: [300, 1200],
  trustPoll: 300,
  trustFor: 25_000,
  trustClaudeWait: 900,
  trustClaudeStep: 400,
  trustCodexWait: 600,
  maxUnread: 32 * 1024 * 1024,
}
const SCROLLBACK = 10_000
const SNAPSHOT_LINES = { phone: 2000, tty: 5000 } as const
const CAPS = ['replace', 'mode', 'queued', 'unqueue']

// ---------------------------------------------------------------------------
// Pure helpers (exported for unit tests)

/** One dimension of an incoming size. */
export function takeDim(v: unknown, min: number, max: number, fallback: number): number {
  let n: number
  if (typeof v === 'number') n = v
  else if (typeof v === 'string' && v.trim() !== '') n = Number(v)
  else return fallback
  if (!Number.isFinite(n) || !(n > 0)) return fallback
  return Math.min(max, Math.max(min, Math.floor(n)))
}
export const takeCols = (v: unknown, fallback: number): number => takeDim(v, 20, 500, fallback)
export const takeRows = (v: unknown, fallback: number): number => takeDim(v, 6, 300, fallback)

/** The holder's title from the terminal's title. */
export function cleanTitle(t: string): string {
  return String(t).replace(/^[^\p{L}\p{N}_/~.]+/u, '').trim()
}

/** The compared form of a text. */
export function compared(s: string): string {
  return String(s).replace(/\s/gu, '').replace(/^!/, '')
}

const PLAIN_MENTION = /(?:^|\s)@\S+$/u
const QUOTED_MENTION = /(?:^|\s)@"[^"\r\n]+"$/u
export function endsInMention(t: string): boolean {
  return PLAIN_MENTION.test(t) || QUOTED_MENTION.test(t)
}

/** What gets typed for a pasted text. */
export function textToType(text: string): string {
  let t = String(text).replace(/\x1b\[20[01]~/g, '').replace(/\r\n?/g, '\n')
  if (endsInMention(t)) t += ' '
  return t
}

const FOLD = /^(?:(\/\S+)\s+)?\[Pasted text #\d+[^\n]*\]$/u
/** Whether the box's text is our own leftover, given the last text this holder typed. */
export function isOwnLeftover(boxText: string, lastTyped: string | null): boolean {
  if (lastTyped === null) return false
  const last = compared(lastTyped)
  if (compared(boxText) === last) return true
  const m = FOLD.exec(boxText.trim())
  if (!m) return false
  if (m[1] !== undefined) return last.startsWith(compared(m[1]))
  return [...last].length > 200
}

/** Whether the box shows a typed text (the "seeing" rule). */
export function boxShows(boxText: string, typed: string): boolean {
  const want = [...compared(typed)].slice(0, 20).join('')
  return compared(boxText).startsWith(want) || boxText.includes('[Pasted text')
}

/** The idle rule, checked once a minute. */
export function idleDue(now: number, lastWatched: number, lastOutput: number, viewers: number, running: boolean): boolean {
  return viewers === 0 && running && now - lastWatched >= WAITS.idleWatched && now - lastOutput >= WAITS.idleOutput
}

/** Finds the program to run: a path to it, or why it can't be. */
export function findProgram(file: string, cwd: string, pathVar: string | undefined): { path: string } | { reason: string } {
  const runnable = (p: string): boolean => {
    try {
      if (!fs.statSync(p).isFile()) return false
      fs.accessSync(p, fs.constants.X_OK)
      return true
    } catch {
      return false
    }
  }
  if (file.includes('/')) {
    const p = path.resolve(cwd, file)
    return runnable(p) ? { path: p } : { reason: `${file}: no such program` }
  }
  if (file !== '') {
    for (const dir of (pathVar ?? '').split(':')) {
      if (dir === '') continue
      const p = path.resolve(cwd, dir, file)
      if (runnable(p)) return { path: p }
    }
  }
  return { reason: `${file}: not found` }
}

const sleep = (ms: number): Promise<void> => new Promise(r => setTimeout(r, ms))

// ---------------------------------------------------------------------------
// Types for the dynamically loaded packages (loaded at start-up so a failure can exit 1)

type PtyHandle = {
  pid: number
  onData(cb: (d: string) => void): unknown
  onExit(cb: (e: { exitCode: number; signal?: number }) => void): unknown
  write(d: string): void
  resize(cols: number, rows: number): void
  kill(signal?: string): void
}
type PtyModule = { spawn(file: string, args: string[], opts: Record<string, unknown>): PtyHandle }
type BufLine = BufferLine & { isWrapped: boolean; translateToString(trimRight?: boolean): string }
type Emulator = {
  cols: number; rows: number
  buffer: { active: { viewportY: number; getLine(y: number): BufLine | undefined } }
  modes: { bracketedPasteMode: boolean }
  unicode: { activeVersion: string }
  write(d: string, cb?: () => void): void
  resize(cols: number, rows: number): void
  onData(cb: (d: string) => void): unknown
  onTitleChange(cb: (t: string) => void): unknown
  loadAddon(a: unknown): void
}
type Serializer = { serialize(o?: { scrollback?: number }): string }

type Attached = {
  n: number
  sock: net.Socket
  role: PeerKind
  hello: boolean
  cols: number
  rows: number
  use: number
  detached: boolean
  held: Buffer[] | null
  exitSent: boolean
  gone: boolean
}
type End = { code: number; signal: number | null; note?: string; fallback?: boolean }
type Box = { text: string; above: string[]; below: string[] }
type PasteResult = { ok: boolean; reason?: string; text?: string; queued?: boolean }
type ModeResult = { ok: boolean; mode?: string | null; reason?: string }

class NotStarted extends Error {}

// ---------------------------------------------------------------------------
// The holder

let id = '?'
let logStarted = false
function log(words: string): void {
  try {
    const file = path.join(logDir, 'terminals.log')
    if (!logStarted) {
      logStarted = true
      rotateLog(file)
    }
    fs.appendFileSync(file, `${new Date().toISOString()} [${id}] ${words}\n`, { mode: 0o600 })
  } catch {}
}
const errText = (e: unknown): string => (e instanceof Error ? e.message : String(e))

async function main(): Promise<void> {
  // 1. The spec.
  const specFile = process.argv[2] ?? ''
  let spec: KeeperSpec
  try {
    spec = JSON.parse(fs.readFileSync(specFile, 'utf8')) as KeeperSpec
    if (spec === null || typeof spec !== 'object' || typeof spec.id !== 'string') throw new Error('not a spec')
  } catch (e) {
    try { fs.rmSync(specFile, { force: true }) } catch {}
    log(`could not read the spec file: ${errText(e)}`)
    process.exit(1)
  }
  try { fs.rmSync(specFile, { force: true }) } catch {}
  id = spec.id

  // 2. The title.
  try { process.title = `hn-keeper ${id}` } catch {}

  // 3. The packages.
  const require = createRequire(import.meta.url)
  let ptyMod: PtyModule
  let TerminalCtor: new (o: Record<string, unknown>) => Emulator
  let SerializeCtor: new () => Serializer & object
  try {
    ptyMod = require('node-pty') as PtyModule
    TerminalCtor = require('@xterm/headless').Terminal
    SerializeCtor = require('@xterm/addon-serialize').SerializeAddon
  } catch (e) {
    log(`could not load a package: ${errText(e)}`)
    process.exit(1)
  }

  // 4. Signals and stray errors.
  process.on('SIGHUP', () => {})
  process.on('SIGINT', () => {})
  process.on('SIGTERM', () => {
    log('got SIGTERM')
    endSession('asked (SIGTERM)')
  })
  process.on('uncaughtException', e => log(`uncaught exception: ${errText(e)}`))
  process.on('unhandledRejection', e => log(`unhandled rejection: ${errText(e)}`))

  // 5. The emulator.
  const codex = spec.agent === 'codex'
  let cols = takeCols(spec.cols, 100)
  let rows = takeRows(spec.rows, 30)
  const term = new TerminalCtor({ cols, rows, scrollback: SCROLLBACK, allowProposedApi: true })
  const serializer = new SerializeCtor()
  term.loadAddon(serializer)
  try {
    const { UnicodeGraphemesAddon } = require('@xterm/addon-unicode-graphemes')
    term.loadAddon(new UnicodeGraphemesAddon())
    term.unicode.activeVersion = '15-graphemes'
  } catch (e) {
    log(`unicode graphemes unavailable, using ${safeUnicode()}: ${errText(e)}`)
  }
  function safeUnicode(): string {
    try { return String(term.unicode.activeVersion) } catch { return '6' }
  }

  // ------------------------------------------------------------------ state
  const createdAt = Date.now()
  let title = ''
  let sessionId: string | null = typeof spec.sessionId === 'string' ? spec.sessionId : null
  let pty: PtyHandle | null = null
  let childPid: number | null = null
  let agentStarted = false
  let ended: End | null = null
  let exitBroadcast = false
  let shuttingDown = false
  let ending = false
  let lastOutput = Date.now()
  let lastWatched = Date.now()
  let useSeq = 0
  let clientSeq = 0
  let lastTyped: string | null = null
  let closeTimer: NodeJS.Timeout | null = null
  let metaTimer: NodeJS.Timeout | null = null
  const clients = new Set<Attached>()
  let waitTimer: NodeJS.Timeout | null = null
  let closeBridge: (() => void) | null = null
  let server: net.Server

  const running = (): boolean => pty !== null && ended === null
  const isViewer = (c: Attached): boolean => c.hello && (c.role === 'tty' || c.role === 'phone')
  const viewers = (): Attached[] => [...clients].filter(isViewer)
  const count = (r: PeerKind): number => [...clients].filter(c => c.hello && c.role === r).length

  function state(): KeeperState {
    const s: KeeperState = {
      cols, rows, title, childPid, tty: count('tty'), phone: count('phone'), started: agentStarted && ended === null,
    }
    if (codex) s.sessionId = sessionId
    return s
  }

  function writeMeta(): void {
    if (shuttingDown) return
    const m: KeeperMeta = {
      v: 1, id, pid: process.pid, childPid, cwd: spec.cwd, args: spec.args, origin: spec.origin, sessionId,
      createdAt, terminal: spec.terminal ?? { app: null }, title, tty: count('tty'), phone: count('phone'),
    }
    if (codex) m.agent = 'codex'
    try {
      writeJsonFile(metaPathOf(id), m)
    } catch (e) {
      log(`could not write the meta file: ${errText(e)}`)
    }
  }
  function scheduleMeta(): void {
    if (shuttingDown || metaTimer) return
    metaTimer = setTimeout(() => {
      metaTimer = null
      writeMeta()
    }, WAITS.metaDelay)
  }
  function sendState(): void {
    const frame = packJson({ t: 'state', ...state() })
    for (const c of clients) send(c, frame)
    scheduleMeta()
  }

  // ------------------------------------------------------------------ writing to clients
  function writeNow(c: Attached, frame: Buffer): void {
    if (c.gone || c.sock.destroyed) return
    c.sock.write(frame)
    if (c.sock.writableLength > WAITS.maxUnread) {
      log(`client ${c.n} (${c.role}) stopped reading; dropping it`)
      c.sock.destroy()
    }
  }
  function send(c: Attached, frame: Buffer): void {
    if (c.gone || c.sock.destroyed) return
    if (c.held) c.held.push(frame)
    else writeNow(c, frame)
  }

  // ------------------------------------------------------------------ the screen
  function visibleRows(): (BufLine | undefined)[] {
    const b = term.buffer.active
    const out: (BufLine | undefined)[] = []
    for (let y = 0; y < term.rows; y++) out.push(b.getLine(b.viewportY + y))
    return out
  }
  // Change 2: only the emulator's own right trim (cells never written to); spaces the program wrote stay.
  const plainLines = (): string[] => visibleRows().map(l => (l ? l.translateToString(true) : ''))
  const plainText = (): string => plainLines().join('\n')
  function unwrapped(): string {
    const r = visibleRows()
    let out = ''
    for (let y = 0; y < r.length; y++) {
      const l = r[y]
      const next = r[y + 1]
      const goesOn = next !== undefined && next.isWrapped
      const s = l ? (goesOn ? l.translateToString(false) : l.translateToString(true)) : ''
      if (y > 0 && !(l && l.isWrapped)) out += '\n'
      out += s
    }
    return out
  }
  function readBox(): Box | null {
    if (!running()) return null
    const r = visibleRows()
    const lines = r.map(l => (l ? l.translateToString(true) : ''))
    const at = locateBox(lines)
    if (!at) return null
    const parts: string[] = []
    for (let i = at.top + 1; i < at.bottom; i++) {
      const row = r[i]
      let s = row ? typedFromRow(row).trimEnd() : ''
      if (i === at.top + 1) s = s.replace(/^\s*[❯>!]? ?/u, '')
      parts.push(s)
    }
    return { text: parts.join('\n').trim(), above: at.above, below: at.below }
  }

  // ------------------------------------------------------------------ sizes
  function workOutSize(): boolean {
    let best: Attached | null = null
    for (const c of viewers()) {
      if (!(c.cols > 0 && c.rows > 0)) continue
      if (!best || c.use > best.use || (c.use === best.use && c.n > best.n)) best = c
    }
    if (!best || (best.cols === cols && best.rows === rows)) return false
    cols = best.cols
    rows = best.rows
    term.resize(cols, rows)
    if (running() && pty) {
      try { pty.resize(cols, rows) } catch (e) { log(`resizing the agent's terminal failed: ${errText(e)}`) }
    }
    return true
  }

  // ------------------------------------------------------------------ the agent
  function startAgent(): void {
    if (agentStarted || ended) return
    agentStarted = true
    if (waitTimer) { clearTimeout(waitTimer); waitTimer = null }
    const found = findProgram(String(spec.file ?? ''), spec.cwd, spec.env?.PATH ?? process.env.PATH)
    if ('reason' in found) {
      agentEnded({ code: 127, signal: null, note: `Starting the agent failed: ${found.reason}`, fallback: true })
      return
    }
    try {
      pty = ptyMod.spawn(found.path, Array.isArray(spec.args) ? spec.args.map(String) : [], {
        name: 'xterm-256color', cols, rows, cwd: spec.cwd, env: spec.env ?? {},
      })
    } catch (e) {
      pty = null
      agentEnded({ code: 127, signal: null, note: `Starting the agent failed: ${errText(e)}`, fallback: true })
      return
    }
    const p = pty
    childPid = p.pid
    lastOutput = Date.now()
    log(`agent started, pid ${childPid}`)
    p.onData(d => {
      if (p !== pty) return
      lastOutput = Date.now()
      term.write(d)
      const frame = packFrame(FRAME_BYTES, d)
      for (const c of clients) if (isViewer(c)) send(c, frame)
    })
    p.onExit(e => {
      const sig = typeof e.signal === 'number' && e.signal > 0 ? e.signal : null
      agentEnded({ code: typeof e.exitCode === 'number' ? e.exitCode : 0, signal: sig })
    })
    if (spec.autoTrust) watchTrust()
    sendState()
  }

  function agentEnded(end: End): void {
    if (ended) return
    ended = end
    childPid = null
    log(`agent ended: code ${end.code}, signal ${end.signal}${end.note ? `, ${end.note}` : ''}`)
    sendState()
    let done = false
    const go = (): void => {
      if (done) return
      done = true
      exitBroadcast = true
      for (const c of clients) sendExit(c)
      setTimeout(shutdown, WAITS.afterExit)
    }
    term.write('', go)
    setTimeout(go, WAITS.exitFlushMax)
  }

  function sendExit(c: Attached): void {
    if (!ended || c.exitSent) return
    c.exitSent = true
    const m: Record<string, unknown> = { t: 'exit', code: ended.code, signal: ended.signal }
    if (ended.note !== undefined) m.note = ended.note
    if (ended.fallback !== undefined) m.fallback = ended.fallback
    if (c.role === 'control') m.text = unwrapped()
    send(c, packJson(m))
  }

  function endSession(reason: string): void {
    if (!running() || !pty) {
      log(`ending the session: ${reason}`)
      shutdown()
      return
    }
    if (ending) return
    ending = true
    log(`ending the session: ${reason}`)
    const pid = pty.pid
    try { process.kill(pid, 'SIGHUP') } catch {}
    const t = setTimeout(() => {
      if (ended) return
      try {
        process.kill(pid, 0)
        log('the agent outlived SIGHUP; killing it')
        process.kill(pid, 'SIGKILL')
      } catch {}
    }, WAITS.killAfter)
    t.unref()
  }

  function shutdown(): void {
    if (shuttingDown) return
    shuttingDown = true
    if (metaTimer) { clearTimeout(metaTimer); metaTimer = null }
    log('shutting down')
    for (const c of clients) {
      try { c.sock.end() } catch {}
    }
    try { server.close() } catch {}
    try { closeBridge?.() } catch {}
    for (const f of [socketPathOf(id), metaPathOf(id), ...(codex ? [codexBridgePathOf(id)] : [])]) {
      try { fs.rmSync(f, { force: true }) } catch {}
    }
    setTimeout(() => process.exit(0), WAITS.shutdownExit)
  }

  // The terminal's own answers when no viewer can give them.
  term.onData(d => {
    if (running() && pty && viewers().length === 0) {
      try { pty.write(d) } catch {}
    }
  })
  term.onTitleChange(t => {
    const next = cleanTitle(t)
    if (next === title) return
    title = next
    sendState()
  })

  // ------------------------------------------------------------------ the suspend check
  function suspendCheck(): void {
    for (const ms of WAITS.suspendChecks) {
      setTimeout(() => {
        if (!running() || childPid === null) return
        const pid = childPid
        execFile('/bin/ps', ['-o', 'stat=', '-p', String(pid)], (err, out) => {
          if (err && !out) return
          if (String(out).trim().startsWith('T') && running() && childPid === pid) {
            try { process.kill(pid, 'SIGCONT') } catch {}
            log('the agent was stopped (Ctrl+Z); continued it')
          }
        })
      }, ms)
    }
  }
  const hasSuspend = (s: string): boolean => s.includes('\x1a') || s.includes('122;5u')

  // ------------------------------------------------------------------ the trust prompt
  function watchTrust(): void {
    const kind = codex ? 'codex' : path.basename(String(spec.file)) === 'claude' ? 'claude' : null
    if (!kind) return
    const since = Date.now()
    const timer = setInterval(() => {
      if (!running() || Date.now() - since > WAITS.trustFor) {
        clearInterval(timer)
        return
      }
      const text = plainText()
      if (kind === 'claude' && text.includes('Yes, I trust this folder')) {
        clearInterval(timer)
        void answerClaudeTrust()
      } else if (kind === 'codex' && text.includes('Trust this folder?')) {
        clearInterval(timer)
        void answerCodexTrust()
      }
    }, WAITS.trustPoll)
    timer.unref()
  }
  async function answerClaudeTrust(): Promise<void> {
    await sleep(WAITS.trustClaudeWait)
    for (let i = 0; i < 6 && running(); i++) {
      if (plainLines().some(l => /❯\s+(?:\d+\.\s+)?Yes, I trust this folder/u.test(l))) {
        writeAgent('\r')
        log('answered the trust prompt')
        return
      }
      writeAgent('\x1b[B')
      await sleep(WAITS.trustClaudeStep)
    }
    log('could not find the trust answer under the cursor; left the prompt alone')
  }
  async function answerCodexTrust(): Promise<void> {
    await sleep(WAITS.trustCodexWait)
    if (running() && plainLines().some(l => /›\s+1\.\s+Trust and continue/u.test(l))) {
      writeAgent('\r')
      log("answered Codex's trust prompt")
    } else {
      log("could not answer Codex's trust prompt")
    }
  }

  function writeAgent(s: string): void {
    if (!running() || !pty) throw new NotStarted()
    pty.write(s)
  }

  // ------------------------------------------------------------------ typing
  let opChain: Promise<void> = Promise.resolve()
  function enqueueOp(c: Attached, answerType: 'pasted' | 'moded', msgId: unknown, run: () => Promise<PasteResult | ModeResult>): void {
    opChain = opChain.then(async () => {
      let result: PasteResult | ModeResult
      try {
        result = await run()
      } catch (e) {
        if (!(e instanceof NotStarted)) log(`typing failed: ${errText(e)}`)
        result = { ok: false, reason: 'not_started' }
      }
      send(c, packJson({ t: answerType, id: msgId === undefined ? null : msgId, ...result }))
    })
  }
  /** Looks at once, then every `step` ms, until `ok` or `total` ms passed. Throws NotStarted when the agent is gone. */
  async function waitFor(ok: () => boolean, total: number, step = 100): Promise<boolean> {
    const t0 = Date.now()
    for (;;) {
      if (!running()) throw new NotStarted()
      if (ok()) return true
      if (Date.now() - t0 >= total) return false
      await sleep(step)
    }
  }
  const registryBusy = (): boolean => (childPid !== null ? agentBusy(childPid) : false)
  const cut500 = (s: string): string => [...s].slice(0, 500).join('')

  async function clearBox(): Promise<boolean> {
    const t0 = Date.now()
    while (Date.now() - lastOutput < 800 && Date.now() - t0 < 1500) await sleep(100)
    if (!running()) throw new NotStarted()
    const b = readBox()
    if (!b || b.text === '' || Date.now() - lastOutput < 800 || registryBusy() || looksBusy(b)) return false
    writeAgent('\x03')
    const t1 = Date.now()
    for (;;) {
      await sleep(100)
      if (!running()) throw new NotStarted()
      const n = readBox()
      if (!n) return false
      if (n.text === '') return true
      if (Date.now() - t1 >= 1500) return false
    }
  }

  async function paste(text: string, replace: boolean): Promise<PasteResult> {
    if (!running()) return { ok: false, reason: 'not_started' }
    const box = readBox()
    if (!box) return { ok: false, reason: 'no_input' }
    const queued = registryBusy() || looksBusy(box)
    if (box.text !== '') {
      if (!replace && !isOwnLeftover(box.text, lastTyped)) return { ok: false, reason: 'busy_input', text: cut500(box.text) }
      if (!(await clearBox())) return { ok: false, reason: 'busy_input', text: cut500(box.text) }
    }
    const typed = textToType(text)
    lastTyped = typed
    if (term.modes.bracketedPasteMode) {
      const pieces = splitForTyping(typed)
      for (let i = 0; i < pieces.length; i++) {
        if (i > 0) {
          const prev = compared(pieces[i - 1])
          await waitFor(() => {
            const b = readBox()
            return b !== null && compared(b.text).startsWith(prev)
          }, 2000)
        }
        writeAgent(`\x1b[200~${pieces[i]}\x1b[201~`)
      }
    } else {
      writeAgent(typed.replace(/\n/g, ' '))
    }
    const seen = await waitFor(() => {
      const b = readBox()
      return b !== null && boxShows(b.text, typed)
    }, 2000)
    if (!seen) return { ok: false, reason: 'not_seen' }
    writeAgent('\r')
    const sent = await waitFor(() => {
      const b = readBox()
      return b === null || b.text === '' || !boxShows(b.text, typed)
    }, 6000)
    return sent ? { ok: true, queued } : { ok: false, reason: 'not_sent' }
  }

  async function unqueue(): Promise<PasteResult> {
    if (!running()) return { ok: false, reason: 'not_started' }
    const box = readBox()
    if (!box) return { ok: false, reason: 'no_input' }
    if (box.text !== '') return { ok: false, reason: 'busy_input', text: cut500(box.text) }
    writeAgent('\x1b[A')
    await waitFor(() => {
      const b = readBox()
      return b === null || b.text !== ''
    }, 1500)
    for (let i = 0; i < 200; i++) {
      if (!running()) return { ok: false, reason: 'not_started' }
      const b = readBox()
      if (!b) return { ok: false, reason: 'no_input' }
      if (b.text === '') return { ok: true }
      writeAgent('\x15')
      await sleep(60)
    }
    return { ok: false, reason: 'not_sent' }
  }

  async function cycleTo(want: unknown): Promise<boolean> {
    for (let press = 0; ; press++) {
      if (!running()) return false
      const b = readBox()
      if (!b) return false
      const now = readMode(b.below)
      if (now === want) return true
      if (press >= 6) return false
      writeAgent('\x1b[Z')
      await waitFor(() => {
        const n = readBox()
        return n === null || readMode(n.below) !== now
      }, 1000, 80)
    }
  }

  async function setMode(want: unknown): Promise<ModeResult> {
    if (!running()) return { ok: false, reason: 'not_started' }
    const box = readBox()
    if (!box) return { ok: false, reason: 'no_input' }
    const start = readMode(box.below)
    if (await cycleTo(want)) return { ok: true, mode: want as string }
    if (start !== null) await cycleTo(start)
    if (!running()) return { ok: false, reason: 'not_started' }
    const b = readBox()
    if (!b) return { ok: false, reason: 'no_input', mode: null }
    return { ok: false, reason: 'unavailable', mode: readMode(b.below) }
  }

  // ------------------------------------------------------------------ clients
  function onMessage(c: Attached, m: Record<string, unknown>): void {
    switch (m.t) {
      case 'hello': return onHello(c, m)
      case 'resize': {
        c.cols = takeCols(m.cols, c.cols)
        c.rows = takeRows(m.rows, c.rows)
        used(c)
        return
      }
      case 'detach': c.detached = true; return
      case 'paste': {
        const text = typeof m.text === 'string' ? m.text : m.text === undefined || m.text === null ? '' : String(m.text)
        enqueueOp(c, 'pasted', m.id, () => paste(text, m.replace === true))
        return
      }
      case 'unqueue': enqueueOp(c, 'pasted', m.id, unqueue); return
      case 'mode': enqueueOp(c, 'moded', m.id, () => setMode(m.mode)); return
      case 'keys': {
        if (running() && pty && typeof m.data === 'string') {
          pty.write(m.data)
          if (hasSuspend(m.data)) suspendCheck()
        }
        return
      }
      case 'kill': endSession('asked'); return
      case 'move': {
        const to = typeof m.to === 'string' ? m.to : null
        const text = typeof m.text === 'string' ? m.text : null
        const frame = packJson({ t: 'moved', to, text })
        for (const v of viewers()) send(v, frame)
        log(`the conversation moves to ${to}`)
        setTimeout(() => endSession('moved'), WAITS.moveDelay)
        return
      }
      case 'screen': send(c, packJson({ t: 'screen', text: plainText(), title })); return
      default: return
    }
  }

  function used(c: Attached): void {
    c.use = ++useSeq
    if (!isViewer(c)) return
    if (workOutSize()) sendState()
  }

  function onHello(c: Attached, m: Record<string, unknown>): void {
    if (c.hello) return
    c.hello = true
    c.role = m.role === 'tty' || m.role === 'phone' ? m.role : 'control'
    c.cols = takeCols(m.cols, 0)
    c.rows = takeRows(m.rows, 0)
    writeNow(c, packJson({ t: 'hello', v: 1, id, caps: CAPS, unicode: safeUnicode(), ...state() }))
    const viewer = isViewer(c)
    const wantsSnapshot = viewer && m.snapshot === true
    if (wantsSnapshot) c.held = []
    if (viewer) {
      if (closeTimer) { clearTimeout(closeTimer); closeTimer = null }
      lastWatched = Date.now()
      // A window always takes the screen; a phone only when no window is there (else it watches).
      if (c.role === 'tty' || ![...clients].some(o => o !== c && o.hello && o.role === 'tty')) c.use = ++useSeq
      workOutSize()
    }
    if (wantsSnapshot) {
      const lines = c.role === 'phone' ? SNAPSHOT_LINES.phone : SNAPSHOT_LINES.tty
      term.write('', () => {
        let data = ''
        try { data = serializer.serialize({ scrollback: lines }) } catch (e) { log(`snapshot failed: ${errText(e)}`) }
        const held = c.held ?? []
        c.held = null
        writeNow(c, packJson({ t: 'snapshot', data }))
        for (const f of held) writeNow(c, f)
      })
    }
    if (c.role === 'tty') startAgent()
    if (ended && exitBroadcast) sendExit(c)
    sendState()
  }

  function onClose(c: Attached): void {
    if (c.gone) return
    c.gone = true
    clients.delete(c)
    if (shuttingDown) return
    const wasViewer = isViewer(c)
    if (wasViewer) lastWatched = Date.now()
    if (spec.origin === 'terminal' && wasViewer && c.role === 'tty' && !c.detached && viewers().length === 0) {
      if (closeTimer) clearTimeout(closeTimer)
      closeTimer = setTimeout(() => {
        closeTimer = null
        if (viewers().length === 0) endSession('its window closed')
      }, WAITS.windowClosed)
    }
    if (c.hello) {
      workOutSize()
      sendState()
    }
  }

  server = net.createServer(sock => {
    const c: Attached = {
      n: ++clientSeq, sock, role: 'control', hello: false, cols: 0, rows: 0, use: 0,
      detached: false, held: null, exitSent: false, gone: false,
    }
    if (shuttingDown) {
      sock.destroy()
      return
    }
    clients.add(c)
    sock.on('error', () => {})
    sock.on('close', () => onClose(c))
    const reader = new FrameReader((type, payload) => {
      if (c.gone) return
      if (type === FRAME_BYTES) {
        if (!isViewer(c) || !running() || !pty) return
        const s = payload.toString('utf8')
        pty.write(s)
        used(c)
        if (hasSuspend(s)) suspendCheck()
      } else if (type === FRAME_JSON) {
        let m: unknown
        try { m = JSON.parse(payload.toString('utf8')) } catch { return }
        if (m === null || typeof m !== 'object' || Array.isArray(m)) return
        onMessage(c, m as Record<string, unknown>)
      }
    })
    sock.on('data', chunk => {
      if (c.gone) return
      try {
        reader.push(chunk as Buffer)
      } catch (e) {
        log(`client ${c.n} broke the frame format (${errText(e)}); closing it`)
        sock.destroy()
      }
    })
  })

  // ------------------------------------------------------------------ Codex's bridge
  if (codex) {
    try {
      closeBridge = await startBridge()
    } catch (e) {
      log(`could not start the Codex bridge: ${errText(e)}`)
      process.exit(1)
    }
  }

  function startBridge(): Promise<() => void> {
    const { WebSocketServer, WebSocket } = require('ws') as typeof import('ws')
    const where = codexBridgePathOf(id)
    try { fs.rmSync(where, { force: true }) } catch {}
    const httpServer = http.createServer((_req, res) => {
      res.writeHead(426)
      res.end()
    })
    const wss: WsServer = new WebSocketServer({ server: httpServer, maxPayload: 64 * 1024 * 1024 })
    wss.on('error', e => log(`codex bridge: ${errText(e)}`))
    wss.on('connection', (ws: WsSocket) => bridgeConnection(ws, WebSocket.OPEN))
    return new Promise((resolve, reject) => {
      httpServer.once('error', reject)
      httpServer.listen(where, () => {
        httpServer.removeListener('error', reject)
        httpServer.on('error', e => log(`codex bridge: ${errText(e)}`))
        try { fs.chmodSync(where, 0o600) } catch (e) { log(`could not chmod the bridge socket: ${errText(e)}`) }
        log('codex bridge listening')
        resolve(() => {
          for (const ws of wss.clients) { try { ws.terminate() } catch {} }
          try { wss.close() } catch {}
          try { httpServer.close() } catch {}
        })
      })
    })
  }

  function bridgeConnection(down: WsSocket, OPEN: number): void {
    const early: { data: RawData; binary: boolean }[] = []
    const asked = new Map<string, string>()
    let closed = false
    let up: WsSocket
    const closeBoth = (): void => {
      if (closed) return
      closed = true
      for (const s of [down, up]) {
        if (!s) continue
        try {
          if (s.readyState === OPEN) s.close()
          else s.terminate()
        } catch {}
      }
    }
    down.on('error', () => closeBoth())
    down.on('close', () => closeBoth())
    try {
      up = connectCodexSocket(String(spec.codexSocket ?? ''))
    } catch (e) {
      log(`could not reach Codex's server: ${errText(e)}`)
      closeBoth()
      return
    }
    let opened = false
    up.on('open', () => {
      opened = true
      if (closed) { closeBoth(); return }
      for (const m of early) up.send(m.data as Buffer, { binary: m.binary })
      early.length = 0
    })
    up.on('error', e => {
      if (!opened) log(`could not reach Codex's server: ${errText(e)}`)
      closeBoth()
    })
    up.on('close', () => closeBoth())
    up.on('message', (data, isBinary) => {
      if (!isBinary) watchAnswers(data, asked)
      if (down.readyState === OPEN) down.send(data as Buffer, { binary: isBinary })
    })
    down.on('message', (data, isBinary) => {
      if (!isBinary) watchRequests(data, asked)
      if (closed) return
      if (opened && up.readyState === OPEN) up.send(data as Buffer, { binary: isBinary })
      else early.push({ data, binary: isBinary })
    })
  }

  const rawText = (d: RawData): string =>
    Array.isArray(d) ? Buffer.concat(d).toString('utf8') : Buffer.from(d as Buffer).toString('utf8')
  function parseAll(d: RawData): Record<string, unknown>[] {
    try {
      const v: unknown = JSON.parse(rawText(d))
      const all = Array.isArray(v) ? v : [v]
      return all.filter((x): x is Record<string, unknown> => x !== null && typeof x === 'object' && !Array.isArray(x))
    } catch {
      return []
    }
  }
  function watchRequests(d: RawData, asked: Map<string, string>): void {
    for (const o of parseAll(d)) {
      if (typeof o.method !== 'string' || o.id === null || o.id === undefined) continue
      if (asked.size > 10_000) asked.clear()
      asked.set(JSON.stringify(o.id), o.method)
    }
  }
  function watchAnswers(d: RawData, asked: Map<string, string>): void {
    for (const o of parseAll(d)) {
      if (o.id === null || o.id === undefined || 'method' in o) continue
      const key = JSON.stringify(o.id)
      const method = asked.get(key)
      if (method === undefined) continue
      asked.delete(key)
      if (method !== 'thread/start' && method !== 'thread/resume' && method !== 'thread/fork') continue
      if (typeof o.id === 'string' && o.id.startsWith('temporary-')) continue
      const r = o.result as { thread?: { id?: unknown } } | undefined
      const thread = r && typeof r === 'object' && r.thread && typeof r.thread === 'object' ? r.thread.id : undefined
      if (typeof thread !== 'string' || thread.startsWith('temporary-')) continue
      if (thread === sessionId) continue
      sessionId = thread
      log(`Codex runs thread ${thread}`)
      sendState()
      writeMeta()
    }
  }

  // ------------------------------------------------------------------ listening
  const sockPath = socketPathOf(id)
  try { fs.rmSync(sockPath, { force: true }) } catch {}
  server.on('error', e => {
    log(`could not listen: ${errText(e)}`)
    process.exit(1)
  })
  server.listen(sockPath, () => {
    server.removeAllListeners('error')
    server.on('error', e => log(`socket server: ${errText(e)}`))
    try { fs.chmodSync(sockPath, 0o600) } catch (e) { log(`could not chmod the socket: ${errText(e)}`) }
    log(`listening (pid ${process.pid}, origin ${spec.origin}${codex ? ', codex' : ''})`)
    writeMeta()
    if (!spec.waitForTty) {
      startAgent()
    } else {
      waitTimer = setTimeout(() => {
        waitTimer = null
        if (!agentStarted) {
          log('no window came to start the agent; giving up')
          shutdown()
        }
      }, WAITS.waitForTty)
    }
  })

  // ------------------------------------------------------------------ idle
  const idle = setInterval(() => {
    const v = viewers().length
    if (v > 0) lastWatched = Date.now()
    if (idleDue(Date.now(), lastWatched, lastOutput, v, running())) endSession('idle')
  }, WAITS.idleTick)
  idle.unref()
}

if (import.meta.main) {
  main().catch(e => {
    log(`start-up failed: ${errText(e)}`)
    process.exit(1)
  })
}
