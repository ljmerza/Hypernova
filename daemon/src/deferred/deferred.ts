// Deferred messages: one message, one target session, one condition.
// See NOTES.md for the design account and the readings chosen where the spec is open.

import fs from 'node:fs'
import path from 'node:path'
import { randomUUID } from 'node:crypto'

export type When =
  | { kind: 'idle' }
  | { kind: 'limit' }
  | { kind: 'at'; at: number }
  | { kind: 'repeat'; days: number[]; time: string }

export type Status = 'waiting' | 'ready' | 'held' | 'sent' | 'failed'

export type NewSession = { folder: string; agent: 'claude' | 'codex'; permissionMode: string | null; title: string | null }

export type Deferred = {
  id: string
  sessionId: string | null          // exactly one of sessionId and newSession is set
  newSession: NewSession | null
  lastSessionId: string | null      // for a new-session item: the session its last delivery started
  text: string; when: When
  status: Status; why: string | null
  createdAt: number; updatedAt: number
  nextAt: number | null
  lastSentAt: number | null; timesSent: number
  failuresInARow: number
}

export type SessionView = {
  exists: boolean
  busy: boolean
  needsPerson: boolean
  limitedUntil: number | null
}

export type DeliverResult =
  | { ok: true; sessionId?: string }
  | { ok: false; code: 'busy' | 'needs_person' | 'limited' | 'gone' | 'refused' | 'error'; message?: string }

export type DeferredOptions = {
  storeFile: string
  deliver: (item: { id: string; sessionId: string | null; newSession: NewSession | null; text: string }) => Promise<DeliverResult>
  session: (sessionId: string) => SessionView
  nextLimitReset?: () => number | null
  accountLimitedUntil?: () => number | null   // set while a usage limit stops work on the account, with the reset when known
  onChange?: (list: Deferred[]) => void
  onHeld?: (item: Deferred) => void
  warn?: (message: string) => void
  now?: () => number
  setTimer?: (fn: () => void, ms: number) => { cancel(): void }
}

export type DeferredStore = {
  list(sessionId?: string): Deferred[]
  add(input: { sessionId?: string; newSession?: NewSession; text: string; when: When }): Deferred
  edit(id: string, change: { text?: string; when?: When; newSession?: NewSession }): Deferred
  cancel(id: string): boolean
  retry(id: string): Deferred
  pauseAll(paused: boolean): void
  paused(): boolean
  sessionWentIdle(sessionId: string): void
  sessionChanged(sessionId: string): void
  limitReset(at?: number): void
  start(): void
  stop(): void
  flush(): void
}

export class DeferredError extends Error {
  code: string
  constructor(code: string, message?: string) {
    super(message ?? code)
    this.name = 'DeferredError'
    this.code = code
  }
}

// ---------------------------------------------------------------------------
// Constants

const MINUTE = 60_000
const SIXTY_MINUTES = 60 * MINUTE
const DAY = 24 * SIXTY_MINUTES

export const BOUNDS = {
  maxText: 100_000,
  perSession: 20,
  total: 200,
  pastTolerance: MINUTE,          // an 'at' more than this far in the past is in_the_past
  retryDelays: [MINUTE, 5 * MINUTE, 30 * MINUTE],
  oneTimeMaxFailures: 4,
  repeatMaxFailures: 3,
  missedAfter: 12 * SIXTY_MINUTES,         // an 'at' overdue by more than this is held as missed
  repeatLateGrace: 5 * MINUTE,    // a running timer that fires later than this skips the occurrence
  sentKeep: DAY,
  sentSettle: 5 * MINUTE,        // see sentGateExpired
  maxTimer: DAY,
}

// ---------------------------------------------------------------------------
// Local-calendar helpers

const TIME_RE = /^([01]\d|2[0-3]):([0-5]\d)$/

/** A monotonic key for a wall-clock reading (treats the local fields as if UTC). */
function wallKeyOf(ms: number): number {
  const d = new Date(ms)
  return Date.UTC(d.getFullYear(), d.getMonth(), d.getDate(), d.getHours(), d.getMinutes(), d.getSeconds(), d.getMilliseconds())
}

/**
 * The instant at which local wall time y-mo-d H:M happens. If it happens twice (clocks going back), the
 * first. If it doesn't happen (clocks going forward), the first valid moment after it, i.e. the transition.
 */
export function localInstant(y: number, mo: number, d: number, H: number, M: number): number {
  const c = new Date(y, mo, d, H, M, 0, 0)
  const target = Date.UTC(y, mo, d, H, M)
  if (wallKeyOf(c.getTime()) === target) return c.getTime()
  // In a gap the engine moves the time forward past the gap; search back for the transition instant.
  let lo = c.getTime() - 6 * SIXTY_MINUTES
  let hi = c.getTime()
  if (wallKeyOf(hi) < target) {
    // Unexpected engine behaviour; fall back to scanning forward.
    hi = lo = c.getTime()
    while (wallKeyOf(hi) < target) hi += 15 * MINUTE
  }
  if (wallKeyOf(lo) >= target) return c.getTime()
  while (hi - lo > 1) {
    const mid = Math.floor((lo + hi) / 2)
    if (wallKeyOf(mid) >= target) hi = mid
    else lo = mid
  }
  return hi
}

/** The first occurrence strictly after `after` of local `time` on one of `days`. */
export function nextFiring(days: number[], time: string, after: number): number | null {
  const m = TIME_RE.exec(time)
  if (!m || days.length === 0) return null
  const H = Number(m[1])
  const M = Number(m[2])
  const base = new Date(after)
  for (let i = 0; i <= 8; i++) {
    const noon = new Date(base.getFullYear(), base.getMonth(), base.getDate() + i, 12, 0, 0, 0)
    if (!days.includes(noon.getDay())) continue
    const t = localInstant(noon.getFullYear(), noon.getMonth(), noon.getDate(), H, M)
    if (t > after) return t
  }
  return null
}

// ---------------------------------------------------------------------------
// Validation

function validText(text: unknown): string {
  if (typeof text !== 'string') throw new DeferredError('bad_text', 'text must be a string')
  const t = text.trim()
  if (t.length < 1 || t.length > BOUNDS.maxText) throw new DeferredError('bad_text', `text must be 1 to ${BOUNDS.maxText} characters`)
  return t
}

function validWhen(when: unknown): When {
  if (!when || typeof when !== 'object') throw new DeferredError('bad_when', 'when is required')
  const w = when as Record<string, unknown>
  switch (w.kind) {
    case 'idle': return { kind: 'idle' }
    case 'limit': return { kind: 'limit' }
    case 'at':
      if (typeof w.at !== 'number' || !Number.isFinite(w.at)) throw new DeferredError('bad_when', 'at must be an epoch-ms time')
      return { kind: 'at', at: w.at }
    case 'repeat': {
      const days = w.days
      if (!Array.isArray(days) || days.length === 0) throw new DeferredError('bad_when', 'days must not be empty')
      if (!days.every(d => Number.isInteger(d) && d >= 0 && d <= 6)) throw new DeferredError('bad_when', 'days must be 0 to 6')
      if (new Set(days).size !== days.length) throw new DeferredError('bad_when', 'days must not repeat')
      if (typeof w.time !== 'string' || !TIME_RE.test(w.time)) throw new DeferredError('bad_when', 'time must be HH:MM, 24-hour')
      return { kind: 'repeat', days: [...days], time: w.time }
    }
    default:
      throw new DeferredError('bad_when', 'unknown kind')
  }
}

function validNewSession(ns: unknown): NewSession {
  if (!ns || typeof ns !== 'object') throw new DeferredError('bad_target', 'newSession must be an object')
  const n = ns as Record<string, unknown>
  if (typeof n.folder !== 'string' || n.folder.trim() === '' || !path.isAbsolute(n.folder)) {
    throw new DeferredError('bad_target', 'folder must be a non-empty absolute path')
  }
  if (n.agent !== 'claude' && n.agent !== 'codex') throw new DeferredError('bad_target', "agent must be 'claude' or 'codex'")
  const opt = (x: unknown, name: string): string | null => {
    if (x === undefined || x === null) return null
    if (typeof x !== 'string') throw new DeferredError('bad_target', `${name} must be a string or null`)
    return x
  }
  return { folder: n.folder, agent: n.agent, permissionMode: opt(n.permissionMode, 'permissionMode'), title: opt(n.title, 'title') }
}

function cloneNewSession(n: NewSession | null): NewSession | null {
  return n ? { folder: n.folder, agent: n.agent, permissionMode: n.permissionMode, title: n.title } : null
}

/** Folders are compared resolved, so '/a/b/' and '/a/b' share the per-folder limit. */
function folderKey(folder: string): string {
  return path.resolve(folder)
}

function cloneWhen(w: When): When {
  return w.kind === 'repeat' ? { kind: 'repeat', days: [...w.days], time: w.time } : { ...w }
}

// ---------------------------------------------------------------------------
// Internal record

type LaterRecord = Deferred & {
  inFlight: boolean        // marked in the store before deliver() is called
  backoff: boolean         // one-time item waiting out a retry delay (nextAt is the retry time)
  wakeAt: number | null    // held 'limited': when the known reset is due
  notified: string | null  // the status:why that onHeld was last told about
}

type Gate = null | 'sent' | 'busy' | 'needs_person' | 'limited'
type LaterGate = { inFlight: string | null; gate: Gate; sawBusy: boolean; gateSince: number }

/**
 * New-session items have no session; they all share one delivery lane under this key, so they go one at a time,
 * oldest first. The NULs keep it from colliding with a real session id.
 */
const NEW_LANE = '\u0000new-session\u0000'

function laneKey(r: { sessionId: string | null }): string {
  return r.sessionId ?? NEW_LANE
}

const STANDINGS: Status[] = ['waiting', 'ready', 'held', 'sent', 'failed']
const VIEW_HOLDS = new Set(['needs_person', 'limited'])

function isNum(x: unknown): x is number { return typeof x === 'number' && Number.isFinite(x) }
function numOrNull(x: unknown): number | null { return isNum(x) ? x : null }

function reviveRec(raw: unknown): LaterRecord | null {
  if (!raw || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  if (typeof r.id !== 'string' || !r.id) return null
  const sessionId = typeof r.sessionId === 'string' && r.sessionId ? r.sessionId : null
  let newSession: NewSession | null = null
  if (r.newSession !== undefined && r.newSession !== null) {
    try { newSession = validNewSession(r.newSession) } catch { return null }
  }
  if ((sessionId === null) === (newSession === null)) return null
  if (typeof r.text !== 'string' || !r.text.trim()) return null
  let when: When
  try { when = validWhen(r.when) } catch { return null }
  if (newSession && when.kind === 'idle') return null
  if (!STANDINGS.includes(r.status as Status)) return null
  if (!isNum(r.createdAt)) return null
  return {
    id: r.id, sessionId, newSession,
    lastSessionId: typeof r.lastSessionId === 'string' && r.lastSessionId ? r.lastSessionId : null,
    text: r.text, when,
    status: r.status as Status, why: typeof r.why === 'string' ? r.why : null,
    createdAt: r.createdAt, updatedAt: numOrNull(r.updatedAt) ?? r.createdAt,
    nextAt: numOrNull(r.nextAt), lastSentAt: numOrNull(r.lastSentAt),
    timesSent: isNum(r.timesSent) ? r.timesSent : 0,
    failuresInARow: isNum(r.failuresInARow) ? r.failuresInARow : 0,
    inFlight: r.inFlight === true, backoff: r.backoff === true,
    wakeAt: numOrNull(r.wakeAt), notified: typeof r.notified === 'string' ? r.notified : null,
  }
}

function toPublic(r: LaterRecord): Deferred {
  return {
    id: r.id, sessionId: r.sessionId, newSession: cloneNewSession(r.newSession), lastSessionId: r.lastSessionId,
    text: r.text, when: cloneWhen(r.when),
    status: r.status, why: r.why, createdAt: r.createdAt, updatedAt: r.updatedAt,
    nextAt: r.nextAt, lastSentAt: r.lastSentAt, timesSent: r.timesSent, failuresInARow: r.failuresInARow,
  }
}

function defaultSetTimer(fn: () => void, ms: number): { cancel(): void } {
  const h = setTimeout(fn, ms)
  h.unref?.()
  return { cancel: () => clearTimeout(h) }
}

// ---------------------------------------------------------------------------

export function openDeferred(options: DeferredOptions): DeferredStore {
  const now = options.now ?? Date.now
  const setTimer = options.setTimer ?? defaultSetTimer
  const storeFile = options.storeFile

  let items: LaterRecord[] = []
  let loaded = false
  let started = false
  let isPaused = false
  let timer: { cancel(): void } | null = null
  let changed = false      // something visible changed in this operation
  let dirty = false        // the file is behind memory
  let depth = 0
  let heldQueue: LaterRecord[] = []
  const sessions = new Map<string, LaterGate>()

  function warn(message: string): void {
    try {
      if (options.warn) options.warn(message)
      else console.warn(`[deferred] ${message}`)
    } catch { /* never let a logger break us */ }
  }

  function st(sessionId: string): LaterGate {
    let s = sessions.get(sessionId)
    if (!s) { s = { inFlight: null, gate: null, sawBusy: false, gateSince: 0 }; sessions.set(sessionId, s) }
    return s
  }

  /** What stands in for a session's view for a lane: for the new-session lane, only the account's limit. */
  function view(lane: string): SessionView | null {
    if (lane === NEW_LANE) return { exists: true, busy: false, needsPerson: false, limitedUntil: accountLimited() }
    return sessionView(lane)
  }

  function accountLimited(): number | null {
    if (!options.accountLimitedUntil) return null
    try {
      const x = options.accountLimitedUntil()
      return typeof x === 'number' && !Number.isNaN(x) ? x : null
    } catch (e) {
      warn(`accountLimitedUntil threw: ${String(e)}`)
      return null
    }
  }

  function sessionView(sessionId: string): SessionView | null {
    try {
      const v = options.session(sessionId)
      if (!v || typeof v !== 'object') return null
      return v
    } catch (e) {
      warn(`session(${sessionId}) threw: ${String(e)}`)
      return null
    }
  }

  function knownTime(x: number | null | undefined): x is number {
    return typeof x === 'number' && Number.isFinite(x) && x > 0
  }

  /** A usage limit is stopping this session. A known reset time that has passed no longer counts. */
  function limited(v: SessionView, t: number): boolean {
    if (v.limitedUntil === null || v.limitedUntil === undefined) return false
    if (knownTime(v.limitedUntil) && v.limitedUntil <= t) return false
    return true
  }

  function accountReset(): number | null {
    if (!options.nextLimitReset) return null
    try {
      const r = options.nextLimitReset()
      return knownTime(r) ? r : null
    } catch (e) {
      warn(`nextLimitReset threw: ${String(e)}`)
      return null
    }
  }

  /** The future time the limit in the way is known to reset: the session's own, else the account's. */
  function limitTime(v: SessionView | null, t: number): number | null {
    if (v && knownTime(v.limitedUntil) && v.limitedUntil > t) return v.limitedUntil
    const r = accountReset()
    return r !== null && r > t ? r : null
  }

  // ----- transactions ------------------------------------------------------

  function op<T>(fn: () => T): T {
    depth++
    try {
      return fn()
    } finally {
      depth--
      if (depth === 0) commit()
    }
  }

  function commit(): void {
    const didChange = changed
    changed = false
    const notify = heldQueue
    heldQueue = []
    if (didChange || dirty) save()
    if (didChange) {
      if (options.onChange) {
        try { options.onChange(listAll()) } catch (e) { warn(`onChange threw: ${String(e)}`) }
      }
    }
    for (const r of notify) {
      if (!items.includes(r) || (r.status !== 'held' && r.status !== 'failed')) continue
      if (r.notified !== `${r.status}:${r.why}`) continue
      if (options.onHeld) {
        try { options.onHeld(toPublic(r)) } catch (e) { warn(`onHeld threw: ${String(e)}`) }
      }
    }
    if (started) arm()
  }

  function touch(r: LaterRecord): void {
    r.updatedAt = now()
    changed = true
  }

  function setStatus(r: LaterRecord, status: Status, why: string | null = null): void {
    if (r.status === status && r.why === why) return
    r.status = status
    r.why = why
    if (status !== 'held' || why !== 'limited') r.wakeAt = null
    if (status === 'held' || status === 'failed') {
      const key = `${status}:${why}`
      if (r.notified !== key) {
        r.notified = key
        heldQueue.push(r)
      }
    } else if (status === 'waiting' || status === 'sent') {
      r.notified = null
    }
    touch(r)
  }

  function setNextAt(r: LaterRecord, at: number | null): void {
    if (r.nextAt === at) return
    r.nextAt = at
    touch(r)
  }

  function setWake(r: LaterRecord, at: number | null): void {
    if (at !== null && at <= now()) at = null // only a future reset is worth waking for
    if (r.wakeAt === at) return
    r.wakeAt = at
    changed = true
  }

  // ----- persistence -------------------------------------------------------

  function ensureLoaded(): void {
    if (loaded) return
    loaded = true
    let raw: string
    try {
      raw = fs.readFileSync(storeFile, 'utf8')
    } catch (e) {
      const code = (e as NodeJS.ErrnoException).code
      if (code !== 'ENOENT') warn(`could not read ${storeFile}: ${String(e)}; starting empty`)
      return
    }
    let data: unknown
    try {
      data = JSON.parse(raw)
      if (!data || typeof data !== 'object' || !Array.isArray((data as { items?: unknown }).items)) throw new Error('not a deferred store')
    } catch (e) {
      const aside = `${storeFile}.corrupt-${now()}`
      try { fs.renameSync(storeFile, aside) } catch { /* best effort */ }
      warn(`store ${storeFile} is corrupt (${String((e as Error).message ?? e)}); set aside as ${aside}, starting empty`)
      return
    }
    const d = data as { items: unknown[]; paused?: unknown }
    isPaused = d.paused === true
    const seen = new Set<string>()
    for (const one of d.items) {
      const r = reviveRec(one)
      if (!r || seen.has(r.id)) { warn('dropped an unreadable item from the store'); dirty = true; continue }
      seen.add(r.id)
      items.push(r)
    }
  }

  function save(): boolean {
    const body = JSON.stringify({
      version: 1,
      paused: isPaused,
      items: items.map(r => ({ ...toPublic(r), inFlight: r.inFlight, backoff: r.backoff, wakeAt: r.wakeAt, notified: r.notified })),
    })
    const tmp = `${storeFile}.tmp-${process.pid}`
    try {
      fs.mkdirSync(path.dirname(storeFile), { recursive: true })
      const fd = fs.openSync(tmp, 'w')
      try {
        fs.writeSync(fd, body)
        fs.fsyncSync(fd)
      } finally {
        fs.closeSync(fd)
      }
      fs.renameSync(tmp, storeFile)
      dirty = false
      return true
    } catch (e) {
      warn(`could not write ${storeFile}: ${String(e)}`)
      try { fs.unlinkSync(tmp) } catch { /* ignore */ }
      dirty = true
      return false
    }
  }

  // ----- conditions --------------------------------------------------------

  function sorted(list: LaterRecord[]): LaterRecord[] {
    return list
      .map((r, i) => ({ r, i }))
      .sort((a, b) => a.r.createdAt - b.r.createdAt || a.i - b.i)
      .map(x => x.r)
  }

  function listAll(sessionId?: string): Deferred[] {
    return sorted(items.filter(r => sessionId === undefined || (r.sessionId !== null && r.sessionId === sessionId))).map(toPublic)
  }

  /** Items that are still trying to go, in a state the session's view can change. */
  function active(r: LaterRecord): boolean {
    if (r.inFlight) return false
    return r.status === 'waiting' || r.status === 'ready' || (r.status === 'held' && VIEW_HOLDS.has(r.why ?? ''))
  }

  function nextRepeat(r: LaterRecord, t: number): number | null {
    return r.when.kind === 'repeat' ? nextFiring(r.when.days, r.when.time, t) : null
  }

  function evalLimit(r: LaterRecord, v: SessionView | null, t: number): void {
    const lt = limitTime(v, t)
    if (lt !== null) {
      setNextAt(r, lt)
      if (lt <= t) setStatus(r, 'ready')
      return
    }
    setNextAt(r, null)
    if (v && limited(v, t)) return // a limit is in the way, reset time unknown: wait for limitReset()
    if (!v) return
    setStatus(r, 'ready') // nothing in the way
  }

  /** Set status and nextAt from the condition alone, as for a new item. */
  function armCondition(r: LaterRecord, t: number): void {
    r.backoff = false
    r.wakeAt = null
    const w = r.when
    switch (w.kind) {
      case 'idle': {
        const v = view(laneKey(r))
        setNextAt(r, null)
        setStatus(r, v && v.exists && !v.busy ? 'ready' : 'waiting')
        break
      }
      case 'limit':
        setStatus(r, 'waiting')
        evalLimit(r, view(laneKey(r)), t)
        break
      case 'at':
        setNextAt(r, w.at)
        setStatus(r, w.at <= t ? 'ready' : 'waiting')
        break
      case 'repeat':
        setNextAt(r, nextFiring(w.days, w.time, t))
        setStatus(r, 'waiting')
        break
    }
  }

  /** Re-check what a session's view says for items that aren't going yet. */
  function evaluateSession(sessionId: string, v: SessionView | null, t: number): void {
    if (!v) return
    for (const r of items) {
      if (laneKey(r) !== sessionId || !active(r)) continue
      if (!v.exists) { failGone(r); continue }
      if (r.status === 'waiting' && r.when.kind === 'limit' && !r.backoff) evalLimit(r, v, t)
    }
  }

  function failGone(r: LaterRecord): void {
    setStatus(r, 'failed', 'session_gone')
  }

  // ----- delivery ----------------------------------------------------------

  function pumpAll(opts?: { ignoreLimit?: boolean }): void {
    const ids = new Set(items.map(laneKey))
    for (const id of ids) pump(id, opts)
  }

  function pump(sessionId: string, opts: { ignoreLimit?: boolean } = {}): void {
    if (!started || isPaused) return
    const s = st(sessionId)
    if (s.inFlight) return
    if (s.gate && !(s.gate === 'sent' && sentGateExpired(sessionId, s))) return
    const candidates = sorted(items.filter(r => laneKey(r) === sessionId && !r.inFlight &&
      (r.status === 'ready' || (r.status === 'held' && VIEW_HOLDS.has(r.why ?? '')))))
    if (candidates.length === 0) return
    const v = view(sessionId)
    if (!v) return
    const t = now()
    if (!v.exists) {
      for (const r of items) if (laneKey(r) === sessionId && active(r)) failGone(r)
      return
    }
    let chosen: LaterRecord | null = null
    for (const r of candidates) {
      if (v.needsPerson) { setStatus(r, 'held', 'needs_person'); continue }
      if (!opts.ignoreLimit && r.when.kind !== 'limit' && limited(v, t)) {
        setStatus(r, 'held', 'limited')
        setWake(r, limitTime(v, t))
        continue
      }
      setStatus(r, 'ready')
      if (!v.busy && !chosen) chosen = r
    }
    if (chosen) startDelivery(chosen)
  }

  /**
   * After a send, the next one waits for the session to finish (sessionWentIdle). As a safety valve, if
   * the host never says so, a view showing the session not busy a while after the send is accepted.
   */
  function sentGateExpired(sessionId: string, s: LaterGate): boolean {
    if (now() - s.gateSince < BOUNDS.sentSettle) return false
    const v = view(sessionId)
    if (!v || v.busy) return false
    s.gate = null
    return true
  }

  function startDelivery(r: LaterRecord): void {
    const s = st(laneKey(r))
    r.inFlight = true
    if (!save()) {
      // Without the in-flight mark on disk a crash could resend; don't go until the store is writable.
      r.inFlight = false
      warn(`not delivering ${r.id}: the store could not record it as in flight`)
      return
    }
    s.inFlight = r.id
    let p: Promise<DeliverResult>
    try {
      p = Promise.resolve(options.deliver({ id: r.id, sessionId: r.sessionId, newSession: cloneNewSession(r.newSession), text: r.text }))
    } catch (e) {
      p = Promise.resolve({ ok: false, code: 'error', message: String(e) })
    }
    p.then(
      res => res,
      (e): DeliverResult => ({ ok: false, code: 'error', message: String(e) }),
    ).then(res => op(() => finishDelivery(r, res)))
  }

  function finishDelivery(r: LaterRecord, res: DeliverResult): void {
    const lane = laneKey(r)
    const isNew = lane === NEW_LANE
    const s = st(lane)
    if (s.inFlight === r.id) s.inFlight = null
    const t = now()
    if (!items.includes(r)) {
      // Cancelled while it was being delivered: nothing more happens to it.
      pump(lane)
      return
    }
    r.inFlight = false
    changed = true
    if (!res || typeof res !== 'object') res = { ok: false, code: 'error', message: 'deliver returned nothing' }

    if (res.ok === true) {
      r.timesSent++
      r.lastSentAt = t
      r.failuresInARow = 0
      r.backoff = false
      if (r.when.kind === 'repeat') {
        setNextAt(r, nextRepeat(r, t))
        setStatus(r, 'waiting')
      } else {
        setNextAt(r, null)
        setStatus(r, 'sent')
      }
      touch(r)
      if (isNew) {
        // Each delivery started its own session; there is nothing to wait on before the next new-session item.
        const sid = (res as { sessionId?: unknown }).sessionId
        if (typeof sid === 'string' && sid) r.lastSessionId = sid
        pump(lane)
        return
      }
      s.gate = 'sent'
      s.gateSince = t
      s.sawBusy = false
      return
    }

    // With no session there is nothing to be busy or to need the person: those answers are failures.
    const code = isNew && (res.code === 'busy' || res.code === 'needs_person') ? 'error' : res.code
    if (isNew && code === 'gone') {
      setStatus(r, r.when.kind === 'repeat' ? 'held' : 'failed', 'folder_gone')
      if (r.when.kind === 'repeat') setNextAt(r, nextRepeat(r, t))
      else setNextAt(r, null)
      r.backoff = false
      pump(lane)
      return
    }
    switch (code) {
      case 'busy':
        setStatus(r, 'ready')
        s.gate = 'busy'
        return
      case 'needs_person':
        setStatus(r, 'held', 'needs_person')
        s.gate = 'needs_person'
        return
      case 'limited': {
        setStatus(r, 'held', 'limited')
        setWake(r, limitTime(view(lane), t))
        s.gate = 'limited'
        return
      }
      case 'gone':
        failGone(r)
        pump(lane)
        return
      default: {
        warn(`delivery of ${r.id} failed (${String(code)})${res.message ? `: ${res.message}` : ''}`)
        r.failuresInARow++
        touch(r)
        if (r.when.kind === 'repeat') {
          setNextAt(r, nextRepeat(r, t))
          if (r.failuresInARow >= BOUNDS.repeatMaxFailures) setStatus(r, 'held', 'repeat_stopped')
          else setStatus(r, 'waiting')
        } else if (r.failuresInARow >= BOUNDS.oneTimeMaxFailures) {
          r.backoff = false
          setStatus(r, 'failed', 'delivery_failed')
        } else {
          r.backoff = true
          setNextAt(r, t + BOUNDS.retryDelays[Math.min(r.failuresInARow, BOUNDS.retryDelays.length) - 1])
          setStatus(r, 'waiting')
        }
        pump(lane)
      }
    }
  }

  // ----- time --------------------------------------------------------------

  function dueAt(r: LaterRecord): number | null {
    if (r.inFlight) return null
    if (r.status === 'sent') return (r.lastSentAt ?? r.updatedAt) + BOUNDS.sentKeep
    if (r.status === 'waiting') return r.nextAt
    if (r.when.kind === 'repeat' && (r.status === 'ready' || r.status === 'held')) {
      const due = r.nextAt
      if (r.status === 'held' && r.why === 'limited' && r.wakeAt !== null) return due === null ? r.wakeAt : Math.min(due, r.wakeAt)
      return due
    }
    if (r.status === 'held' && r.why === 'limited') return r.wakeAt
    return null
  }

  function arm(): void {
    if (timer) { timer.cancel(); timer = null }
    if (!started) return
    const t = now()
    let soonest = t + BOUNDS.maxTimer
    for (const r of items) {
      const d = dueAt(r)
      if (d !== null && d < soonest) soonest = d
    }
    const ms = Math.max(0, Math.min(BOUNDS.maxTimer, soonest - t))
    timer = setTimer(() => { timer = null; tick() }, ms)
  }

  function tick(): void {
    if (!started) return
    op(() => {
      const t = now()
      for (const r of [...items]) {
        if (r.inFlight) continue
        if (r.status === 'sent') {
          if ((r.lastSentAt ?? r.updatedAt) + BOUNDS.sentKeep <= t) {
            items.splice(items.indexOf(r), 1)
            changed = true
          }
          continue
        }
        if (r.status === 'waiting' && r.nextAt !== null && r.nextAt <= t) {
          const overdue = t - r.nextAt
          if (r.when.kind === 'repeat') {
            setNextAt(r, nextRepeat(r, t))
            // A timer that fires very late (sleep, clock jump) doesn't catch up on the occurrence.
            if (overdue <= BOUNDS.repeatLateGrace) setStatus(r, 'ready')
          } else if (r.when.kind === 'at' && overdue > BOUNDS.missedAfter) {
            r.backoff = false
            setStatus(r, 'held', 'missed')
          } else {
            r.backoff = false
            setStatus(r, 'ready')
          }
          continue
        }
        if (r.when.kind === 'repeat' && (r.status === 'ready' || r.status === 'held') && r.nextAt !== null && r.nextAt <= t) {
          setNextAt(r, nextRepeat(r, t)) // merged: a repeat never queues copies of itself
        }
        if (r.status === 'held' && r.why === 'limited' && r.wakeAt !== null && r.wakeAt <= t) {
          r.wakeAt = null
          changed = true
          const s = st(laneKey(r))
          if (s.gate === 'limited') s.gate = null
        }
      }
      const t2 = now()
      for (const id of new Set(items.map(laneKey))) {
        if (items.some(r => laneKey(r) === id && active(r))) evaluateSession(id, view(id), t2)
      }
      pumpAll()
    })
  }

  function recoverOnStart(): void {
    const t = now()
    for (const r of items) {
      if (r.inFlight) {
        r.inFlight = false
        changed = true
        if (r.when.kind === 'repeat') {
          r.backoff = false
          setNextAt(r, nextRepeat(r, t))
          setStatus(r, 'waiting')
        } else {
          setStatus(r, 'held', 'unknown_delivery')
        }
        continue
      }
      if (r.status === 'sent' || r.status === 'failed') continue
      if (r.when.kind === 'repeat') {
        // A repeat never catches up on what came due while the server was off.
        if (r.status === 'ready' || (r.status === 'held' && VIEW_HOLDS.has(r.why ?? '')) || r.status === 'waiting') {
          if (r.status !== 'waiting') setStatus(r, 'waiting')
          if (r.nextAt === null || r.nextAt <= t) setNextAt(r, nextRepeat(r, t))
        } else if (r.nextAt !== null && r.nextAt <= t) {
          setNextAt(r, nextRepeat(r, t))
        }
        continue
      }
      if (r.status !== 'waiting') continue
      if (r.nextAt !== null && r.nextAt <= t && (r.backoff || r.when.kind === 'at')) {
        r.backoff = false
        if (r.when.kind === 'at' && t - r.nextAt > BOUNDS.missedAfter) setStatus(r, 'held', 'missed')
        else setStatus(r, 'ready')
        continue
      }
      if (r.backoff) continue
      if (r.when.kind === 'idle' && r.sessionId !== null) {
        const v = view(r.sessionId)
        if (v && v.exists && !v.busy) setStatus(r, 'ready')
      }
      // 'limit' is handled by evaluateSession below.
    }
  }

  // ----- the store ---------------------------------------------------------

  function find(id: string): LaterRecord | undefined {
    return items.find(r => r.id === id)
  }

  function checkRoom(target: { sessionId: string | null; newSession: NewSession | null }): void {
    const unfinished = items.filter(r => r.status !== 'sent')
    if (unfinished.length >= BOUNDS.total) throw new DeferredError('too_many', `at most ${BOUNDS.total} items altogether`)
    if (target.newSession) {
      const f = folderKey(target.newSession.folder)
      if (unfinished.filter(r => r.newSession && folderKey(r.newSession.folder) === f).length >= BOUNDS.perSession) {
        throw new DeferredError('too_many', `at most ${BOUNDS.perSession} new-session items per folder`)
      }
    } else if (unfinished.filter(r => r.sessionId === target.sessionId).length >= BOUNDS.perSession) {
      throw new DeferredError('too_many', `at most ${BOUNDS.perSession} items per session`)
    }
  }

  /** A new session has no session to wait for, so 'idle' can't be its condition. */
  function checkWhenForTarget(when: When, newSession: NewSession | null): void {
    if (newSession && when.kind === 'idle') throw new DeferredError('bad_when', "a new session has no session to wait for: 'idle' can't be used")
  }

  function checkNotPast(when: When, t: number): void {
    if (when.kind === 'at' && when.at < t - BOUNDS.pastTolerance) throw new DeferredError('in_the_past', 'that time has passed')
  }

  const store: DeferredStore = {
    list(sessionId?: string): Deferred[] {
      ensureLoaded()
      return listAll(sessionId)
    },

    add(input) {
      return op(() => {
        ensureLoaded()
        if (!input || typeof input !== 'object') throw new DeferredError('bad_text', 'input is required')
        const hasSession = input.sessionId !== undefined && input.sessionId !== null
        const hasNew = input.newSession !== undefined && input.newSession !== null
        if (hasSession === hasNew) throw new DeferredError('bad_target', 'give exactly one of sessionId and newSession')
        let sessionId: string | null = null
        let newSession: NewSession | null = null
        if (hasSession) {
          if (typeof input.sessionId !== 'string' || input.sessionId.trim() === '') {
            throw new DeferredError('not_found', 'sessionId is required')
          }
          sessionId = input.sessionId
        } else {
          newSession = validNewSession(input.newSession)
        }
        const text = validText(input.text)
        const when = validWhen(input.when)
        checkWhenForTarget(when, newSession)
        const t = now()
        checkNotPast(when, t)
        checkRoom({ sessionId, newSession })
        const r: LaterRecord = {
          id: randomUUID(), sessionId, newSession, lastSessionId: null, text, when,
          status: 'waiting', why: null, createdAt: t, updatedAt: t, nextAt: null,
          lastSentAt: null, timesSent: 0, failuresInARow: 0,
          inFlight: false, backoff: false, wakeAt: null, notified: null,
        }
        items.push(r)
        changed = true
        armCondition(r, t)
        evaluateSession(laneKey(r), view(laneKey(r)), t)
        pump(laneKey(r))
        return toPublic(r)
      })
    },

    edit(id, change) {
      return op(() => {
        ensureLoaded()
        const r = find(id)
        if (!r || r.status === 'sent') throw new DeferredError('not_found', 'no such item')
        if (r.inFlight) throw new DeferredError('in_flight', 'it is being delivered right now')
        if (!change || typeof change !== 'object') throw new DeferredError('bad_text', 'nothing to change')
        const t = now()
        const text = change.text !== undefined ? validText(change.text) : r.text
        let newSession = r.newSession
        if (change.newSession !== undefined) {
          if (!r.newSession) throw new DeferredError('bad_target', 'an item for an existing session cannot become a new-session item')
          newSession = validNewSession(change.newSession)
          if (folderKey(newSession.folder) !== folderKey(r.newSession.folder)) {
            checkRoom({ sessionId: null, newSession })
          }
        }
        let when = r.when
        if (change.when !== undefined) {
          when = validWhen(change.when)
          checkNotPast(when, t)
        }
        checkWhenForTarget(when, newSession)
        r.text = text
        r.when = when
        r.newSession = newSession
        r.why = null
        r.failuresInARow = 0
        r.notified = null
        touch(r)
        if (r.status !== 'waiting') r.status = 'waiting' // recalculated below from the condition
        armCondition(r, t)
        const s = st(laneKey(r))
        if (s.gate && s.gate !== 'sent') s.gate = null
        evaluateSession(laneKey(r), view(laneKey(r)), t)
        pump(laneKey(r))
        return toPublic(r)
      })
    },

    cancel(id) {
      return op(() => {
        ensureLoaded()
        const i = items.findIndex(r => r.id === id)
        if (i < 0) return false
        items.splice(i, 1)
        changed = true
        return true
      })
    },

    retry(id) {
      return op(() => {
        ensureLoaded()
        const r = find(id)
        if (!r || r.status === 'sent') throw new DeferredError('not_found', 'no such item')
        if (r.inFlight) throw new DeferredError('in_flight', 'it is being delivered right now')
        if (r.status !== 'held' && r.status !== 'failed') return toPublic(r)
        const t = now()
        const wasStopped = r.why === 'repeat_stopped' || r.why === 'folder_gone'
        r.failuresInARow = 0
        r.backoff = false
        r.wakeAt = null
        r.notified = null
        touch(r)
        if (r.when.kind === 'repeat' && wasStopped) {
          setNextAt(r, nextRepeat(r, t))
          setStatus(r, 'waiting')
        } else {
          setStatus(r, 'ready')
        }
        const s = st(laneKey(r))
        if (s.gate && s.gate !== 'sent') s.gate = null
        pump(laneKey(r))
        return toPublic(r)
      })
    },

    pauseAll(p) {
      op(() => {
        ensureLoaded()
        const want = p === true
        if (isPaused === want) return
        isPaused = want
        changed = true
        if (!isPaused) pumpAll()
      })
    },

    paused() {
      ensureLoaded()
      return isPaused
    },

    sessionWentIdle(sessionId) {
      if (sessionId === NEW_LANE) return
      op(() => {
        ensureLoaded()
        const s = st(sessionId)
        s.gate = null
        s.sawBusy = false
        const t = now()
        for (const r of items) {
          if (r.sessionId === sessionId && r.status === 'waiting' && r.when.kind === 'idle' && !r.backoff && !r.inFlight) {
            setStatus(r, 'ready')
          }
        }
        evaluateSession(sessionId, view(sessionId), t)
        pump(sessionId)
      })
    },

    sessionChanged(sessionId) {
      if (sessionId === NEW_LANE) return
      op(() => {
        ensureLoaded()
        const v = view(sessionId)
        const s = st(sessionId)
        if (v) {
          if (s.gate === 'sent') {
            if (v.busy) s.sawBusy = true
            else if (s.sawBusy) { s.gate = null; s.sawBusy = false }
          } else if (s.gate) {
            s.gate = null
          }
        }
        evaluateSession(sessionId, v, now())
        pump(sessionId)
      })
    },

    limitReset(at?: number) {
      op(() => {
        ensureLoaded()
        const t = now()
        if (isNum(at) && at > t) {
          // A reset announced for later: met at that time.
          for (const r of items) {
            if (r.inFlight) continue
            if (r.status === 'waiting' && r.when.kind === 'limit' && !r.backoff) {
              if (r.nextAt === null || at < r.nextAt) setNextAt(r, at)
            }
            if (r.status === 'held' && r.why === 'limited' && (r.wakeAt === null || at < r.wakeAt)) {
              r.wakeAt = at
              changed = true
            }
          }
          return
        }
        for (const r of items) {
          if (!r.inFlight && r.status === 'waiting' && r.when.kind === 'limit' && !r.backoff) setStatus(r, 'ready')
        }
        for (const s of sessions.values()) if (s.gate === 'limited') s.gate = null
        pumpAll({ ignoreLimit: true })
      })
    },

    start() {
      op(() => {
        ensureLoaded()
        if (started) return
        started = true
        recoverOnStart()
        const t = now()
        for (const id of new Set(items.map(laneKey))) {
          if (items.some(r => laneKey(r) === id && active(r))) evaluateSession(id, view(id), t)
        }
      })
      tick()
    },

    stop() {
      started = false
      if (timer) { timer.cancel(); timer = null }
      store.flush()
    },

    flush() {
      if (!loaded) return
      if (dirty || changed) {
        changed = false
        save()
      }
    },
  }

  return store
}
