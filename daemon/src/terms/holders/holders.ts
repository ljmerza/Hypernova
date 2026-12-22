// The server's side of the holders ("keepers"): finds them, keeps one control connection to each,
// puts each on the session it runs, talks to them, starts new ones and relays phones to them.
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import crypto from 'node:crypto'
import {
  FRAME_BYTES, FRAME_JSON, FrameReader, packFrame, packJson, termsDir, socketPathOf, metaPathOf,
  freshKeeperId, startKeeper, agentEnv, codexTuiArgsFor,
} from '../../termkeep/wire.ts'
import type { KeeperSpec, KeeperMeta, KeeperState } from '../../termkeep/wire.ts'
import type {
  HoldersHost, Holders, HolderInfo, SessionTerm, SessionRec, KeysSent, LoginMethod, PhoneSocket, CodexFollower,
  StartHolderOptions, StartTermSessionOptions, StartCodexTermOptions, RegistryEntry,
} from './contract.ts'

export type * from './contract.ts'

// ---------------------------------------------------------------------------
// Timings and limits (required values).

const SCREEN_TIMEOUT_MS = 2000
const REQUEST_TIMEOUT_MS = 12000
const WAIT_FOR_MS = 4000
const WAIT_STEP_MS = 80
const END_WAIT_MS = 6000
const STALE_SPEC_MS = 60_000
const FOLLOW_EVERY_MS = 5000
const TICKET_MS = 60_000
const PHONE_BEHIND_BYTES = 8 * 1024 * 1024
const MOVE_WAIT_MS = 4000
const MOVE_STEP_MS = 80
const SESSION_COLS = 100
const SESSION_ROWS = 34
const LOGIN_COLS = 500
const LOGIN_ROWS = 40
/** After the control connection closes with the holder's process still there, look again this much later. */
const CLOSE_RECHECK_MS = 500
/** redrawFor: the other size held this long; then quiet this long, waited for at most so long; the whole at most. */
const REDRAW_STEP_MS = 200
const REDRAW_QUIET_MS = 150
const REDRAW_SETTLE_MS = 1000
const REDRAW_MAX_MS = 2500

/** What a holder id may look like: anything else is never turned into a path. */
const ID_RE = /^[A-Za-z0-9_-]{1,64}$/
const validId = (id: unknown): id is string => typeof id === 'string' && ID_RE.test(id)

// ---------------------------------------------------------------------------
// Pure helpers (also exported for tests and the second module).

export function bypassOk(args: string[] | undefined): boolean {
  if (!Array.isArray(args)) return true
  for (let i = 0; i < args.length; i++) {
    const a = args[i]
    if (a === '--dangerously-skip-permissions' || a === '--allow-dangerously-skip-permissions') return true
    if (a === '--permission-mode=bypassPermissions') return true
    if (a === '--permission-mode' && args[i + 1] === 'bypassPermissions') return true
  }
  return false
}

const SCROLL_RE = /^(?:\x1b\[<(?:6[4-9]|[78][0-9]|9[0-5]);[0-9]{1,4};[0-9]{1,4}M|\x1b\[5~|\x1b\[6~|\x1b\[1;5F)+$/

export function isScroll(data: unknown): boolean {
  return typeof data === 'string' && data.length >= 1 && data.length <= 4096 && SCROLL_RE.test(data)
}

// The phone's side of the relay speaks the wire's terminal-socket names (mapping.tsv, context
// `terminal socket`); the holders' own socket keeps its names. Holder tag → phone tag:
const PHONE_TAGS: Record<string, string> = {
  hello: 'tty.opened',
  state: 'tty.status',
  snapshot: 'tty.screen',
  exit: 'tty.closed',
  moved: 'tty.relocated',
  resize: 'tty.sized',
  scroll: 'scroll',
}
/** Holder key → phone key, for a message whose tag is one of the above (`t` itself becomes `topic`). */
const PHONE_KEYS: Record<string, string> = {
  cols: 'width',
  rows: 'height',
  title: 'heading',
  phone: 'handsetCols',
  code: 'exitStatus',
}
/**
 * Change 4 (`batch wire-last` rows): more keys renamed, only in the messages a holder sends a viewer
 * whose tag is renamed (Change 3's list). `tty` and `fallback` keep their names on purpose.
 */
const PHONE_MORE_KEYS: Record<string, string> = {
  childPid: 'programPid',
  started: 'isRunning',
  data: 'contents',
  signal: 'stoppedBy',
  note: 'remark',
  text: 'content',
  to: 'toward',
  sessionId: 'chatRef',
}
const PHONE_RENAMED_TAGS = new Set(['hello', 'state', 'snapshot', 'exit', 'moved'])

/**
 * A holder's JSON message as the phone gets it: `t` → `topic`, the tag and the keys under their
 * terminal-socket names, every other key as it is and in its place. A message with no tag, or a tag
 * not in the table, gets only `t` renamed; anything that isn't a JSON object passes as it came.
 */
function phoneText(text: string, m: unknown): string {
  if (!m || typeof m !== 'object' || Array.isArray(m)) return text
  const src = m as Record<string, unknown>
  const tag = typeof src.t === 'string' && Object.hasOwn(PHONE_TAGS, src.t) ? PHONE_TAGS[src.t] : null
  const more = tag !== null && PHONE_RENAMED_TAGS.has(src.t as string)
  const out: Record<string, unknown> = {}
  for (const k of Object.keys(src)) {
    if (k === 't') out.topic = tag ?? src.t
    else if (tag !== null && Object.hasOwn(PHONE_KEYS, k)) out[PHONE_KEYS[k]] = src[k]
    else if (more && Object.hasOwn(PHONE_MORE_KEYS, k)) out[PHONE_MORE_KEYS[k]] = src[k]
    else out[k] = src[k]
  }
  return JSON.stringify(out)
}

function pidAlive(pid: unknown): boolean {
  if (typeof pid !== 'number' || !Number.isInteger(pid) || pid <= 0) return false
  try {
    process.kill(pid, 0) // signal 0: only asks whether the process exists
    return true
  } catch (e: any) {
    return e?.code === 'EPERM'
  }
}

function holderMeta(file: string): KeeperMeta | null {
  try {
    const m = JSON.parse(fs.readFileSync(file, 'utf8'))
    if (!m || typeof m !== 'object' || Array.isArray(m)) return null
    if (typeof m.pid !== 'number') return null
    // One opened before the app was called Nebrio keeps writing the old word until it ends.
    if (m.origin === 'hypernova') m.origin = 'nebrio'
    return m as KeeperMeta
  } catch {
    return null
  }
}

function toBuffer(data: Buffer | ArrayBuffer | Buffer[]): Buffer {
  if (Buffer.isBuffer(data)) return data
  if (Array.isArray(data)) return Buffer.concat(data)
  return Buffer.from(data as ArrayBuffer)
}

const num = (v: unknown, d: number): number => (typeof v === 'number' && Number.isFinite(v) ? v : d)

/** A size as the holder will take it (its own clamp): [d] when not a positive number. */
function holderClamp(v: unknown, lo: number, hi: number, d: number): number {
  const n = Number(v)
  if (Number.isFinite(n) && n > 0) return Math.max(lo, Math.min(hi, Math.floor(n)))
  return d
}

function stateFrom(m: any): KeeperState {
  return {
    cols: num(m.cols, 0),
    rows: num(m.rows, 0),
    title: typeof m.title === 'string' ? m.title : '',
    childPid: typeof m.childPid === 'number' ? m.childPid : null,
    tty: num(m.tty, 0),
    phone: num(m.phone, 0),
    started: m.started === true,
  }
}

function sameTerm(a: SessionTerm | null | undefined, b: SessionTerm | null): boolean {
  if (!a || !b) return (a ?? null) === b
  return a.ref === b.ref && a.computerCols === b.computerCols && a.handsetCols === b.handsetCols &&
    (a.unqueue === true) === (b.unqueue === true)
}

/** A holder's origin (its own word, kept in its meta) as a session's `startedIn` word. */
function sessionOrigin(origin: unknown): unknown {
  if (origin === 'terminal') return 'tty'
  if (origin === 'nebrio') return 'this_app'
  return origin
}

function statusError(message: string, fields: Record<string, unknown>): Error {
  return Object.assign(new Error(message), fields)
}

// ---------------------------------------------------------------------------
// Internal records.

type ScreenWaiter = { resolve: (t: string | null) => void; timer: NodeJS.Timeout }
type RequestWaiter = { resolve: (t: KeysSent) => void; timer: NodeJS.Timeout }

type Conn = {
  sock: net.Socket
  open: boolean
  closed: boolean
  screens: ScreenWaiter[]
  requests: Map<string, RequestWaiter>
}

type Holder = {
  id: string
  meta: KeeperMeta
  state: KeeperState | null
  caps: string[]
  conn: Conn | null
  /** The Codex thread it last said on its connection. */
  saidSession: string | null
  /** The session it was last seen running (for /clear and /resume). */
  lastSession: string | null
}

type Ticket = { term: string; device: string | null; expires: number }

// ---------------------------------------------------------------------------

export function openHolders(host: HoldersHost): Holders {
  const known = new Map<string, Holder>()
  /** Ids that have ended, with how: an end is reported once, and an ended holder isn't known again. */
  const ended = new Map<string, { code: number | null; text: string | null }>()
  const waiters = new Map<string, ((code: number | null, text: string | null) => void)[]>()
  const debugs = new Map<string, (exit: number | null) => void>()
  const lastFollow = new Map<string, number>()
  const tickets = new Map<string, Ticket>()
  /** Per holder, its redraws: the running one first, then those waiting their turn. */
  const redraws = new Map<string, { key: string; promise: Promise<boolean> }[]>()
  let follower: CodexFollower | null = null
  let ptyLoad: Promise<boolean> | null = null
  let reqSeq = 0
  const reqSalt = crypto.randomBytes(4).toString('hex')

  // -------------------------------------------------------------------------
  // Finding holders

  function hidden(h: Holder): boolean {
    const cwd = h.meta.cwd
    try {
      return typeof cwd !== 'string' || host.isHidden(cwd)
    } catch {
      return true // when in doubt, it takes no part
    }
  }

  function holderGone(meta: KeeperMeta): boolean {
    if (!pidAlive(meta.pid)) return true
    try {
      return typeof meta.createdAt === 'number' && host.fromBeforeBoot(meta.createdAt)
    } catch {
      return false
    }
  }

  function scan(): void {
    let names: string[] = []
    try {
      names = fs.readdirSync(termsDir)
    } catch {
      names = []
    }
    const now = Date.now()
    const found = new Set<string>()
    for (const name of names) {
      if (name.endsWith('.spec')) {
        const f = path.join(termsDir, name)
        try {
          if (now - fs.statSync(f).mtimeMs > STALE_SPEC_MS) fs.unlinkSync(f)
        } catch {}
        continue
      }
      if (!name.endsWith('.json')) continue
      const id = name.slice(0, -'.json'.length)
      if (!validId(id)) continue
      const metaFile = metaPathOf(id)
      const meta = holderMeta(metaFile)
      if (!meta) {
        // Being written, or not ours to judge: left alone. A holder we knew keeps its last meta.
        if (known.has(id)) found.add(id)
        continue
      }
      if (holderGone(meta)) {
        try { fs.unlinkSync(metaFile) } catch {}
        try { fs.unlinkSync(socketPathOf(id)) } catch {}
        continue
      }
      if (ended.has(id)) continue // it said it ended and is shutting down
      found.add(id)
      const h = known.get(id)
      if (h) {
        h.meta = meta
      } else {
        known.set(id, { id, meta, state: null, caps: [], conn: null, saidSession: null, lastSession: null })
        if (meta.origin === 'terminal') {
          const app = meta.terminal && typeof meta.terminal.app === 'string' ? meta.terminal.app : null
          if (app && app !== host.terminalApp()) host.setTerminalApp(app)
        }
      }
    }
    for (const id of [...known.keys()]) {
      if (!found.has(id)) holderEnded(id, null, null, false)
    }
    for (const h of known.values()) if (!h.conn) connect(h)
    link()
  }

  function ensure(id: string): void {
    const h = known.get(id)
    if (!h) {
      scan()
      return
    }
    if (!h.conn) connect(h)
  }

  async function waitFor(id: string, ms: number = WAIT_FOR_MS): Promise<boolean> {
    const deadline = Date.now() + ms
    for (;;) {
      const h = known.get(id)
      if (!h) {
        if (validId(id) && fs.existsSync(metaPathOf(id))) scan()
      } else if (!h.conn) {
        connect(h)
      }
      if (known.get(id)?.conn?.open) return true
      if (Date.now() >= deadline) break
      await sleep(Math.min(WAIT_STEP_MS, Math.max(1, deadline - Date.now())))
    }
    return known.has(id)
  }

  function info(id: string): HolderInfo | null {
    const h = known.get(id)
    if (!h) return null
    return { meta: h.meta, state: h.state, caps: h.caps, connected: !!h.conn?.open }
  }

  function title(id: string): string {
    const h = known.get(id)
    if (!h) return ''
    const t = typeof h.state?.title === 'string' && h.state.title.trim() ? h.state.title : h.meta.title
    return typeof t === 'string' ? t.trim() : ''
  }

  function onExit(id: string, f: (code: number | null, text: string | null) => void): void {
    const done = ended.get(id)
    if (done && !known.has(id)) {
      // It has already ended: tell this waiter at once, as it would have been told.
      runWaiter(f, done.code, done.text)
      return
    }
    const list = waiters.get(id) ?? []
    list.push(f)
    waiters.set(id, list)
  }

  function runWaiter(f: (code: number | null, text: string | null) => void, code: number | null, text: string | null): void {
    try {
      f(code, text)
    } catch (e) {
      host.log('after a terminal ended', e)
    }
  }

  /** A holder ends: once per holder, however many of the signs arrive. */
  function holderEnded(id: string, code: number | null, text: string | null, relink: boolean = true): void {
    if (ended.has(id)) return
    ended.set(id, { code, text })
    const h = known.get(id)
    known.delete(id)
    if (h?.conn) closeConn(h.conn)
    if (relink) safeLink()
    const list = waiters.get(id) ?? []
    waiters.delete(id)
    for (const f of list) runWaiter(f, code, text)
    const d = debugs.get(id)
    debugs.delete(id)
    if (d) {
      try { d(code) } catch {}
    } else {
      try { host.debugExit(id, code) } catch {}
    }
  }

  // -------------------------------------------------------------------------
  // The control connection

  function connect(h: Holder): void {
    if (h.conn || !validId(h.id)) return
    const sock = net.createConnection(socketPathOf(h.id))
    const conn: Conn = { sock, open: false, closed: false, screens: [], requests: new Map() }
    h.conn = conn
    const reader = new FrameReader((type, payload) => onFrame(h, conn, type, payload))
    sock.on('connect', () => {
      if (conn.closed) return
      conn.open = true
      try { sock.write(packJson({ t: 'hello', v: 1, role: 'control' })) } catch {}
    })
    sock.on('data', (chunk: Buffer) => {
      if (conn.closed) return
      try {
        reader.push(chunk)
      } catch {
        sock.destroy()
      }
    })
    sock.on('error', () => {})
    sock.on('close', () => onConnClosed(h, conn))
  }

  function closeConn(conn: Conn): void {
    if (conn.closed) return
    conn.closed = true
    conn.open = false
    try { conn.sock.destroy() } catch {}
    for (const w of conn.screens.splice(0)) {
      clearTimeout(w.timer)
      w.resolve(null)
    }
    for (const [, w] of conn.requests) {
      clearTimeout(w.timer)
      w.resolve({ ok: false, reason: 'unreachable' })
    }
    conn.requests.clear()
  }

  function onConnClosed(h: Holder, conn: Conn): void {
    closeConn(conn)
    if (h.conn !== conn) return
    h.conn = null
    if (known.get(h.id) !== h) return
    if (!pidAlive(h.meta.pid)) {
      holderEnded(h.id, null, null)
      return
    }
    // The process may be on its way out (a holder closes its clients, then exits): look once more.
    const t = setTimeout(() => {
      if (known.get(h.id) === h && !h.conn && !pidAlive(h.meta.pid)) holderEnded(h.id, null, null)
    }, CLOSE_RECHECK_MS)
    t.unref()
  }

  function onFrame(h: Holder, conn: Conn, type: number, payload: Buffer): void {
    if (conn.closed || type !== FRAME_JSON) return
    let m: any
    try {
      m = JSON.parse(payload.toString('utf8'))
    } catch {
      return
    }
    if (!m || typeof m !== 'object' || Array.isArray(m)) return
    switch (m.t) {
      case 'hello':
        h.caps = Array.isArray(m.caps) ? m.caps.filter((c: unknown) => typeof c === 'string') : []
        takeState(h, m)
        safeLink()
        return
      case 'state':
        takeState(h, m)
        safeLink()
        return
      case 'screen': {
        const w = conn.screens.shift()
        if (!w) return
        clearTimeout(w.timer)
        w.resolve(typeof m.text === 'string' ? m.text : '')
        return
      }
      case 'pasted':
      case 'moded': {
        if (typeof m.id !== 'string') return
        const w = conn.requests.get(m.id)
        if (!w) return
        conn.requests.delete(m.id)
        clearTimeout(w.timer)
        const r: KeysSent = { ok: m.ok === true }
        if (m.reason !== undefined && m.reason !== null) r.reason = m.reason
        if (typeof m.text === 'string') r.text = m.text
        if (m.mode !== undefined) r.mode = typeof m.mode === 'string' ? m.mode : null
        if (typeof m.queued === 'boolean') r.queued = m.queued
        w.resolve(r)
        return
      }
      case 'exit':
        holderEnded(h.id, typeof m.code === 'number' ? m.code : null, typeof m.text === 'string' ? m.text : null)
        return
    }
  }

  function takeState(h: Holder, m: any): void {
    h.state = stateFrom(m)
    if (h.meta.agent === 'codex' && typeof m.sessionId === 'string' && m.sessionId) h.saidSession = m.sessionId
  }

  function sendTo(id: string, msg: object): boolean {
    const h = known.get(id)
    const conn = h?.conn
    if (!conn || !conn.open || conn.closed || conn.sock.destroyed) return false
    try {
      conn.sock.write(packJson(msg))
      return true
    } catch {
      return false
    }
  }

  // -------------------------------------------------------------------------
  // Sessions and linking

  function registry(pid: number | null | undefined): RegistryEntry | null {
    if (typeof pid !== 'number' || !Number.isInteger(pid) || pid <= 0) return null
    try {
      const j = JSON.parse(fs.readFileSync(path.join(host.claudeDir(), 'sessions', `${pid}.json`), 'utf8'))
      if (!j || typeof j !== 'object' || Array.isArray(j)) return null
      return j as RegistryEntry
    } catch {
      return null
    }
  }

  function childPidOf(h: Holder): number | null {
    if (typeof h.state?.childPid === 'number') return h.state.childPid
    if (typeof h.meta.childPid === 'number') return h.meta.childPid
    return null
  }

  function sessionOfHolder(h: Holder): string | null {
    if (h.meta.agent === 'codex') {
      if (h.saidSession) return h.saidSession
      return typeof h.meta.sessionId === 'string' && h.meta.sessionId ? h.meta.sessionId : null
    }
    const reg = registry(childPidOf(h))
    if (reg && typeof reg.sessionId === 'string' && reg.sessionId) return reg.sessionId
    return typeof h.meta.sessionId === 'string' && h.meta.sessionId ? h.meta.sessionId : null
  }

  function termFor(h: Holder): SessionTerm {
    const t: SessionTerm = {
      ref: h.id,
      computerCols: num(h.state?.tty, num(h.meta.tty, 0)),
      handsetCols: num(h.state?.phone, num(h.meta.phone, 0)),
    }
    if (h.caps.includes('unqueue')) t.unqueue = true
    return t
  }

  let linking = false
  let linkAgain = false

  function link(): void {
    if (linking) {
      linkAgain = true
      return
    }
    linking = true
    try {
      do {
        linkAgain = false
        linkOnce()
      } while (linkAgain)
    } finally {
      linking = false
    }
  }

  function safeLink(): void {
    try { link() } catch {}
  }

  function linkOnce(): void {
    // Who runs what; when two run the same session, the one known last wins.
    const runs = new Map<string, Holder>()
    const carry: [string, string][] = []
    for (const h of known.values()) {
      if (hidden(h)) continue
      const sid = sessionOfHolder(h)
      if (!sid) continue
      // 4. /clear and /resume: the holder now runs another session.
      if (h.lastSession && h.lastSession !== sid && host.linkCleared(h.lastSession, sid)) {
        host.moveHeld(h.lastSession, sid)
        carry.push([h.lastSession, sid])
      }
      h.lastSession = sid
      runs.delete(sid)
      runs.set(sid, h)
    }

    // 1. Every session the host lists.
    const listed = new Set<string>()
    for (const rec of host.listSessions()) {
      listed.add(rec.ref)
      setTermOf(rec, runs.get(rec.ref) ?? null)
    }

    for (const [sid, h] of runs) {
      if (h.meta.agent === 'codex') {
        // 3. Codex: follow it, at most once every 5 s per session.
        const f = follower
        const last = lastFollow.get(sid)
        if (f && (last === undefined || Date.now() - last >= FOLLOW_EVERY_MS)) {
          lastFollow.set(sid, Date.now())
          try {
            void Promise.resolve(f.follow(sid, h.meta.cwd, h.meta.origin)).catch(() => {})
          } catch {}
        }
        const rec = host.getSession(sid)
        if (rec) {
          const tty = termFor(h)
          if (!sameTerm(rec.tty, tty)) host.upsertSession(sid, { tty })
        }
        continue
      }
      // 2. A Claude Code session the host doesn't know yet.
      if (listed.has(sid) || host.getSession(sid)) continue
      const rec = host.upsertSession(sid, {
        workFolder: h.meta.cwd,
        startedIn: sessionOrigin(h.meta.origin),
        condition: h.state?.started ? 'resting' : 'launching',
        tty: termFor(h),
        recentTime: Date.now(),
      })
      if (rec) setTermOf(rec, h)
    }

    for (const [from, to] of carry) host.carryClearedTitle(from, to)
  }

  function setTermOf(rec: SessionRec, h: Holder | null): void {
    const tty = h ? termFor(h) : null
    const bypass = h ? bypassOk(h.meta.args) : host.isSdk(rec.ref)
    if (!sameTerm(rec.tty, tty) || rec.canSkipAsking !== bypass) {
      host.upsertSession(rec.ref, { tty, canSkipAsking: bypass })
    }
  }

  function sessionOf(id: string): string | null {
    const h = known.get(id)
    if (!h || hidden(h)) return null
    return sessionOfHolder(h)
  }

  function termOf(sessionId: string): string | null {
    const rec = host.getSession(sessionId)
    const t = rec?.tty
    return t && typeof t.ref === 'string' ? t.ref : null
  }

  // -------------------------------------------------------------------------
  // Talking to a holder

  function screen(id: string): Promise<string | null> {
    const conn = known.get(id)?.conn
    if (!conn || !conn.open || conn.closed) return Promise.resolve(null)
    return new Promise(resolve => {
      const w: ScreenWaiter = {
        resolve,
        timer: setTimeout(() => {
          const i = conn.screens.indexOf(w)
          if (i >= 0) conn.screens.splice(i, 1)
          resolve(null)
        }, SCREEN_TIMEOUT_MS),
      }
      conn.screens.push(w)
      if (!sendTo(id, { t: 'screen' })) {
        const i = conn.screens.indexOf(w)
        if (i >= 0) conn.screens.splice(i, 1)
        clearTimeout(w.timer)
        resolve(null)
      }
    })
  }

  async function termScreen(id: string): Promise<{ text: string; cols: number } | null> {
    if (!known.has(id)) return null
    const text = await screen(id)
    if (text === null) return null
    const c = known.get(id)?.state?.cols
    return { text, cols: typeof c === 'number' && c > 0 ? c : 100 }
  }

  function request(id: string, msg: Record<string, unknown>): Promise<KeysSent> {
    const conn = known.get(id)?.conn
    if (!conn || !conn.open || conn.closed) return Promise.resolve({ ok: false, reason: 'unreachable' })
    const rid = `hn-${reqSalt}-${++reqSeq}`
    return new Promise(resolve => {
      const w: RequestWaiter = {
        resolve,
        timer: setTimeout(() => {
          conn.requests.delete(rid)
          resolve({ ok: false, reason: 'unreachable' })
        }, REQUEST_TIMEOUT_MS),
      }
      conn.requests.set(rid, w)
      if (!sendTo(id, { ...msg, id: rid })) {
        conn.requests.delete(rid)
        clearTimeout(w.timer)
        resolve({ ok: false, reason: 'unreachable' })
      }
    })
  }

  const pressKeys = (id: string, data: string): boolean => sendTo(id, { t: 'keys', data })
  const endTerm = (id: string): boolean => sendTo(id, { t: 'kill' })
  const moveTerm = (from: string, to: string | null, text?: string): boolean =>
    sendTo(from, { t: 'move', to, text: text ?? null })

  function stopTerm(id: string, pid: number | null): void {
    if (endTerm(id)) return
    const p = known.get(id)?.meta.pid ?? pid
    if (typeof p === 'number' && Number.isInteger(p) && p > 0) {
      try { process.kill(p, 'SIGTERM') } catch {}
    }
  }

  function endTermAndWait(id: string, ms: number = END_WAIT_MS): Promise<boolean> {
    const h = known.get(id)
    if (!h) return Promise.resolve(true)
    const pid = h.meta.pid
    return new Promise(resolve => {
      let done = false
      const finish = (v: boolean) => {
        if (done) return
        done = true
        clearTimeout(timer)
        clearInterval(poll)
        resolve(v)
      }
      onExit(id, () => finish(true))
      const timer = setTimeout(() => finish(!known.has(id) || !pidAlive(pid)), ms)
      // Without an open connection, the end shows only as the process going away.
      const poll = setInterval(() => {
        const k = known.get(id)
        if (!k) return finish(true)
        if (!k.conn && !pidAlive(pid)) holderEnded(id, null, null)
      }, 100)
      stopTerm(id, null)
    })
  }

  // -------------------------------------------------------------------------
  // Starting holders

  function start(o: StartHolderOptions, more?: { agent: 'codex'; codexSocket: string }, id: string = freshKeeperId()): { id: string; pid: number | null } {
    const spec: KeeperSpec = {
      id,
      cwd: o.cwd,
      file: o.file,
      args: o.args,
      env: agentEnv(process.env, id, o.env),
      cols: o.cols,
      rows: o.rows,
      origin: o.origin,
      sessionId: o.sessionId,
      terminal: { app: host.terminalApp() },
      waitForTty: false,
      autoTrust: o.autoTrust,
    }
    if (more) {
      spec.agent = more.agent
      spec.codexSocket = more.codexSocket
    }
    return { id, pid: startKeeper(spec) }
  }

  function noteDebug(id: string, file: string, args: readonly string[], fields: Record<string, unknown>): void {
    try {
      const d = host.debugProc(file, args, fields)
      if (d) debugs.set(id, d)
    } catch {}
  }

  function noClaude(withCode: boolean): Error {
    const fields: Record<string, unknown> = { status: 409 }
    if (withCode) fields.code = 'no_claude'
    return statusError(`Claude Code isn’t installed on this ${host.machineWord()}.`, fields)
  }

  function startHolder(o: StartHolderOptions): { id: string; pid: number | null } {
    return start(o)
  }

  function startTermSession(o: StartTermSessionOptions): string {
    const claude = host.findClaude()
    if (!claude) throw noClaude(false)
    const { id } = start({
      file: claude, cwd: o.cwd, args: o.args, env: o.env ?? {}, cols: SESSION_COLS, rows: SESSION_ROWS,
      origin: o.origin, sessionId: o.sessionId, autoTrust: true,
    })
    host.log('started shared terminal', id, 'for', String(o.sessionId ?? '').slice(0, 8), 'in', o.cwd)
    noteDebug(id, claude, o.args, { term: id, session: o.sessionId })
    return id
  }

  function startLoginTerm(method: LoginMethod): { termId: string; pid: number | null } {
    const claude = host.findClaude()
    if (!claude) throw noClaude(true)
    const args = method === 'console' ? ['auth', 'login', '--console'] : ['auth', 'login', '--claudeai']
    const { id, pid } = start({
      file: claude, cwd: host.homeDir(), args, env: host.defaultProviderEnv(), cols: LOGIN_COLS, rows: LOGIN_ROWS,
      origin: 'nebrio', sessionId: null, autoTrust: false,
    })
    host.log('started a sign-in terminal', id)
    noteDebug(id, claude, args, { term: id })
    return { termId: id, pid }
  }

  function endLoginTerms(): void {
    let names: string[] = []
    try {
      names = fs.readdirSync(termsDir)
    } catch {
      return
    }
    for (const name of names) {
      if (!name.endsWith('.json')) continue
      const id = name.slice(0, -'.json'.length)
      if (!validId(id)) continue
      const meta = holderMeta(metaPathOf(id))
      if (!meta || !Array.isArray(meta.args) || meta.args[0] !== 'auth' || meta.args[1] !== 'login') continue
      if (holderGone(meta)) continue
      if (endTerm(id)) continue
      killThroughSocket(id, meta.pid)
    }
  }

  /** Ends a holder we have no open connection to, through its own socket; by its pid only if that fails. */
  function killThroughSocket(id: string, pid: number): void {
    const sock = net.createConnection(socketPathOf(id))
    let sent = false
    sock.on('connect', () => {
      sent = true
      sock.end(Buffer.concat([packJson({ t: 'hello', v: 1, role: 'control' }), packJson({ t: 'kill' })]))
    })
    sock.on('data', () => {})
    sock.on('error', () => {
      if (!sent && pidAlive(pid)) {
        try { process.kill(pid, 'SIGTERM') } catch {}
      }
    })
  }

  function startCodexTerm(o: StartCodexTermOptions): string {
    const bin = host.codexBinary()
    const sock = host.codexSocket()
    if (!bin || !sock) throw host.codexError(409, 'codex_unavailable', 'Codex isn’t reachable on this computer right now.')
    const id = freshKeeperId()
    const args = codexTuiArgsFor(id, o.args, o.cwd)
    start({
      file: bin, cwd: o.cwd, args, env: o.env ?? {}, cols: SESSION_COLS, rows: SESSION_ROWS,
      origin: o.origin, sessionId: o.sessionId, autoTrust: o.autoTrust,
    }, { agent: 'codex', codexSocket: sock }, id)
    host.log('started a codex terminal', id, o.sessionId ? 'for ' + o.sessionId.slice(0, 8) : '', 'in', o.cwd)
    noteDebug(id, bin, args, { term: id, session: o.sessionId })
    return id
  }

  async function openCodexTerminal(sessionId: string): Promise<string> {
    let running: Holder | null = null
    for (const h of known.values()) {
      if (h.meta.agent === 'codex' && !hidden(h) && sessionOfHolder(h) === sessionId) running = h
    }
    if (running) {
      ensure(running.id)
      return running.id
    }
    const thread = host.codexThread(sessionId)
    if (!thread) throw host.codexError(404, 'no_session', 'That session no longer exists.')
    if (!thread.started) throw host.codexError(409, 'not_started', 'Codex hasn’t started this conversation yet. Send a message first.')
    await host.codexReady()
    const id = startCodexTerm({
      sessionId, cwd: thread.cwd, args: ['resume', sessionId], origin: 'nebrio', autoTrust: true,
    })
    if (!(await waitFor(id, WAIT_FOR_MS))) {
      throw host.codexError(409, 'terminal_busy', 'The terminal didn’t start. Try again in a moment.')
    }
    link()
    return id
  }

  async function sharedTerminalsAvailable(): Promise<boolean> {
    if (!ptyLoad) {
      ptyLoad = (async () => {
        try {
          await host.loadPty()
          return true
        } catch (e) {
          host.log('shared terminals unavailable: node-pty failed to load', e)
          return false
        }
      })()
    }
    return (await ptyLoad) && host.findClaude() !== null
  }

  // -------------------------------------------------------------------------
  // Phones

  function terminalTicket(termId: string, device: string | null): string {
    const now = Date.now()
    for (const [k, t] of tickets) if (now >= t.expires) tickets.delete(k)
    const ticket = crypto.randomBytes(24).toString('base64url') // 192 random bits
    tickets.set(ticket, { term: termId, device: typeof device === 'string' ? device : null, expires: now + TICKET_MS })
    return ticket
  }

  function redeemTicket(ticket: string): { term: string; device: string | null } | null {
    if (typeof ticket !== 'string') return null
    const t = tickets.get(ticket)
    tickets.delete(ticket)
    if (!t || Date.now() >= t.expires || !known.has(t.term)) return null
    return { term: t.term, device: t.device }
  }

  /** A known `claude attach` holder (not a Codex one): the only kind `redrawFor` acts on. */
  function redrawApplies(id: string): boolean {
    const h = known.get(id)
    return !!h && validId(id) && Array.isArray(h.meta.args) && h.meta.args[0] === 'attach' && h.meta.agent !== 'codex'
  }

  function redrawFor(termId: string, size?: { cols: number; rows: number }): Promise<boolean> {
    if (!redrawApplies(termId)) return Promise.resolve(false)
    const st = known.get(termId)?.state
    const base = st && st.cols > 0 && st.rows > 0 ? { cols: st.cols, rows: st.rows } : { cols: SESSION_COLS, rows: SESSION_ROWS }
    const cols = holderClamp(size?.cols, 20, 500, base.cols)
    const rows = holderClamp(size?.rows, 6, 300, base.rows)
    const key = `${cols}x${rows}`
    const chain = redraws.get(termId) ?? []
    const last = chain[chain.length - 1]
    if (last && last.key === key) return last.promise
    const entry = { key, promise: Promise.resolve(false) }
    entry.promise = (last ? last.promise : Promise.resolve(true))
      .then(() => (redrawApplies(termId) ? redrawOnce(termId, cols, rows) : false))
      .then(ok => {
        const c = redraws.get(termId)
        const i = c ? c.indexOf(entry) : -1
        if (c && i >= 0) c.splice(i, 1)
        if (c && c.length === 0) redraws.delete(termId)
        return ok
      })
    chain.push(entry)
    redraws.set(termId, chain)
    return entry.promise
  }

  /** One redraw: a viewer of our own takes another size, then [cols] by [rows], then leaves once quiet. */
  function redrawOnce(id: string, cols: number, rows: number): Promise<boolean> {
    return new Promise(resolve => {
      const other = rows <= 6 ? rows + 1 : rows - 1
      let done = false
      let step: NodeJS.Timeout | undefined
      let quiet: NodeJS.Timeout | undefined
      let settle: NodeJS.Timeout | undefined
      let resized = false
      const sock = net.createConnection(socketPathOf(id))
      const finish = (ok: boolean) => {
        if (done) return
        done = true
        clearTimeout(overall)
        clearTimeout(step)
        clearTimeout(quiet)
        clearTimeout(settle)
        try { sock.destroy() } catch {}
        resolve(ok)
      }
      const overall = setTimeout(() => finish(false), REDRAW_MAX_MS)
      const armQuiet = () => {
        clearTimeout(quiet)
        quiet = setTimeout(() => finish(true), REDRAW_QUIET_MS)
      }
      sock.on('connect', () => {
        if (done) return
        try {
          sock.write(Buffer.concat([
            packJson({ t: 'hello', v: 1, role: 'phone', cols, rows: other, snapshot: false }),
            packJson({ t: 'resize', cols, rows: other }),
          ]))
        } catch {
          finish(false)
          return
        }
        step = setTimeout(() => {
          try {
            sock.write(packJson({ t: 'resize', cols, rows }))
          } catch {
            finish(false)
            return
          }
          resized = true
          armQuiet()
          settle = setTimeout(() => finish(true), REDRAW_SETTLE_MS)
        }, REDRAW_STEP_MS)
      })
      sock.on('data', () => {
        if (resized && !done) armQuiet()
      })
      sock.on('error', () => finish(false))
      sock.on('close', () => finish(false))
    })
  }

  function relayPhone(termId: string, ws: PhoneSocket, cols: number, rows: number): void {
    let size = { cols, rows }
    let current: net.Socket | null = null
    let phoneGone = false
    /** While a redraw runs before connecting: what the phone sends, kept in order. */
    let pending: [Buffer | ArrayBuffer | Buffer[], boolean][] | null = null

    const phoneOpen = () => !phoneGone && ws.readyState === ws.OPEN
    const closePhone = (code: number, reason: string) => {
      if (ws.readyState === ws.OPEN) {
        try { ws.close(code, reason) } catch {}
      }
    }
    const leave = () => {
      const s = current
      current = null
      if (s) try { s.destroy() } catch {}
    }
    const toPhone = (sock: net.Socket, data: string | Buffer, binary: boolean) => {
      if (sock !== current || !phoneOpen()) return
      if (ws.bufferedAmount > PHONE_BEHIND_BYTES) {
        leave()
        closePhone(4008, 'behind')
        return
      }
      try { ws.send(data, { binary }) } catch {}
    }

    const attach = (id: string) => {
      if (!validId(id)) {
        closePhone(1011, 'unavailable')
        return
      }
      const sock = net.createConnection(socketPathOf(id))
      current = sock
      // Written now, so it goes first whatever the phone says while this connects.
      sock.write(packJson({ t: 'hello', v: 1, role: 'phone', cols: size.cols, rows: size.rows, snapshot: true }))
      const reader = new FrameReader((type, payload) => {
        if (sock !== current) return
        if (type === FRAME_BYTES) {
          toPhone(sock, payload, true)
          return
        }
        if (type !== FRAME_JSON) return
        const text = payload.toString('utf8')
        let m: any
        try {
          m = JSON.parse(text)
        } catch {
          return
        }
        if (m && typeof m === 'object' && m.t === 'moved' && typeof m.to === 'string') {
          leave()
          void follow(m.to)
          return
        }
        toPhone(sock, phoneText(text, m), false)
      })
      sock.on('data', (chunk: Buffer) => {
        if (sock !== current) return
        try {
          reader.push(chunk)
        } catch (e) {
          sock.destroy(e as Error)
        }
      })
      sock.on('error', () => {
        if (sock !== current) return
        current = null
        closePhone(1011, 'unavailable')
      })
      sock.on('close', () => {
        if (sock !== current) return
        current = null
        closePhone(1000, 'ended')
      })
    }

    const follow = async (to: string) => {
      const deadline = Date.now() + MOVE_WAIT_MS
      for (;;) {
        if (!phoneOpen()) return
        if (validId(to) && fs.existsSync(socketPathOf(to))) {
          // Known or not yet: a holder this server hasn't found is looked for, so its kind is known.
          try { ensure(to) } catch {}
          connectTo(to)
          return
        }
        if (Date.now() >= deadline) break
        await sleep(MOVE_STEP_MS)
      }
      if (phoneOpen()) closePhone(1000, 'ended')
    }

    /** Connects the phone's view; for a `claude attach` holder, after it is redrawn for the size it will have. */
    const connectTo = (id: string) => {
      if (!redrawApplies(id)) {
        attach(id)
        return
      }
      const st = known.get(id)?.state
      const target = st && st.tty > 0 && st.cols > 0 && st.rows > 0 ? { cols: st.cols, rows: st.rows } : { ...size }
      pending = []
      void redrawFor(id, target).then(() => {
        const kept = pending ?? []
        pending = null
        if (!phoneOpen()) return
        attach(id)
        for (const [data, isBinary] of kept) fromPhone(data, isBinary)
      })
    }

    const fromPhone = (data: Buffer | ArrayBuffer | Buffer[], isBinary: boolean) => {
      if (phoneGone) return
      if (pending) {
        pending.push([data, isBinary])
        return
      }
      const sock = current
      if (!sock || sock.destroyed || phoneGone) return
      let buf: Buffer
      try {
        buf = toBuffer(data)
      } catch {
        return
      }
      if (isBinary) {
        try { sock.write(packFrame(FRAME_BYTES, buf)) } catch {}
        return
      }
      let m: any
      try {
        m = JSON.parse(buf.toString('utf8'))
      } catch {
        return
      }
      if (!m || typeof m !== 'object' || Array.isArray(m)) return
      if (m.topic === PHONE_TAGS.resize) {
        const c = Number(m.width)
        const r = Number(m.height)
        if (!Number.isFinite(c) || !Number.isFinite(r)) return
        size = { cols: c, rows: r }
        try { sock.write(packJson({ t: 'resize', cols: c, rows: r })) } catch {}
        return
      }
      if (m.topic === PHONE_TAGS.scroll && isScroll(m.data)) {
        try { sock.write(packJson({ t: 'keys', data: m.data })) } catch {}
      }
    }
    ws.on('message', fromPhone)
    const phoneClosed = () => {
      phoneGone = true
      pending = null
      leave()
    }
    ws.on('close', phoneClosed)
    ws.on('error', phoneClosed)

    if (ws.readyState !== ws.OPEN) {
      phoneGone = true
      return
    }
    connectTo(termId)
  }

  // -------------------------------------------------------------------------

  return {
    scan,
    ensure,
    waitFor,
    has: (id: string) => known.has(id),
    ids: () => [...known.keys()],
    info,
    title,
    alive: (id: string, pid: number | null) => known.has(id) || (pid !== null && pid !== undefined && pidAlive(pid)),
    onExit,

    sessionOf,
    link,
    useCodexFollower: (f: CodexFollower) => { follower = f },
    termOf,
    childPid: (id: string) => {
      const h = known.get(id)
      return h ? childPidOf(h) : null
    },
    bypassAllowed: bypassOk,
    registry,

    screen,
    termScreen,
    request,
    pressKeys,
    endTerm,
    moveTerm,
    stopTerm,
    endTermAndWait,

    startHolder,
    startTermSession,
    startLoginTerm,
    endLoginTerms,
    startCodexTerm,
    openCodexTerminal,
    sharedTerminalsAvailable,

    terminalTicket,
    redeemTicket,
    relayPhone,
    isScroll,
    redrawFor,
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise(r => setTimeout(r, ms))
}


