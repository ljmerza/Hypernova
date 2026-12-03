// A session's background commands: their records, their statuses, their counts, and
// every change sent to the phones. See NOTES.md for the design.

import type { DetachedRun, ShellKind, ShellStart, Shells, ShellsHost, ShellStatus, TaskFinish } from './contract.ts'
import { lookAtOutput, type FileEnd, type LookState } from './outputfile.ts'

export type * from './contract.ts'

const COMMAND_MAX = 300
const DESCRIPTION_MAX = 120
const PENDING_MAX = 200
const LIST_GRACE_MS = 2000
const UNTIL_GRACE_MS = 5000
const MONITOR_HOLD_MS = 12 * 60 * 60 * 1000
const LIST_FIRST = 30
const BATCH_MS = 1000

type Ended = 'done' | 'error' | 'stopped'

/**
 * The status as this module reasons about it: the words of SPEC.md, the same words the
 * inputs use. Change 2 renamed only what clients see; `view` translates.
 */
type Status = 'running' | Ended | 'unknown'

/** Change 2: the words clients see for each status and kind. */
const STATUS_OUT: Record<Status, ShellStatus> = {
  running: 'in_flight', done: 'finished', error: 'broke', stopped: 'halted', unknown: 'unclear',
}
const KIND_OUT: Record<'shell' | 'monitor', ShellKind> = { shell: 'process', monitor: 'monitor' }

/** Change 2: the message's topic. */
const TOPIC = 'process.changed'

type DetachedRecord = {
  id: string
  sessionId: string
  toolUseId: string | null
  kind: 'shell' | 'monitor'
  command: string | null
  description: string | null
  status: Status
  startedAt: number
  endedAt: number | null
  exitCode: number | null
  /** The file its output goes to, as its start named it. */
  output: string | null
  /** Its own end time (a Monitor's limit); 0 for none. */
  until: number
  /** True while its current end is Claude Code's word. */
  word: boolean
  /** When a list last named it; null for never. */
  namedAt: number | null
  /** Insertion order, to break ties in `list`. */
  seq: number
  look: LookState
}

type Unclaimed = { end: TaskFinish; at: number }

type Chat = {
  id: string
  cmds: Map<string, DetachedRecord>
  pending: Unclaimed[]
  processStart: number | null
  published: { shells: number; monitors: number }
  dirty: Set<string>
  urgent: boolean
  timerPending: boolean
  lastBatch: number
}

// ---------------------------------------------------------------- words

const GOING = new Set(['running', 'pending', 'queued', 'paused'])
const WORDS: Record<string, Ended> = {
  completed: 'done', done: 'done', success: 'done',
  failed: 'error', error: 'error',
  killed: 'stopped', stopped: 'stopped', cancelled: 'stopped', canceled: 'stopped', skipped: 'stopped',
}

type Word = { going: true } | { going: false; ended: Ended } | null

/** A status word: still going, an end, or null when not understood. */
export function readWord(word: unknown): Word {
  if (typeof word !== 'string') return null
  const w = word.trim().toLowerCase()
  if (GOING.has(w)) return { going: true }
  const ended = Object.hasOwn(WORDS, w) ? WORDS[w] : undefined
  return ended ? { going: false, ended } : null
}

const ID_RE = /^[A-Za-z0-9_-]{1,64}$/

export function acceptedId(id: unknown): id is string {
  return typeof id === 'string' && ID_RE.test(id)
}

const DIDNT_FINISH_RE = /didn.t finish before the previous session ended/

const EXIT_CODE_RE = /exit code (\d+)/

function exitCodeOf(summary: unknown): number | null {
  if (typeof summary !== 'string') return null
  const m = EXIT_CODE_RE.exec(summary)
  if (!m) return null
  const n = Number(m[1])
  return Number.isSafeInteger(n) ? n : null
}

function finite(n: unknown): n is number {
  return typeof n === 'number' && Number.isFinite(n)
}

// ---------------------------------------------------------------- the module

export function openShells(host: ShellsHost): Shells {
  const sessions = new Map<string, Chat>()
  let seq = 0

  function session(id: string): Chat {
    let s = sessions.get(id)
    if (!s) {
      s = {
        id, cmds: new Map(), pending: [], processStart: null,
        published: { shells: 0, monitors: 0 },
        dirty: new Set(), urgent: false, timerPending: false, lastBatch: -Infinity,
      }
      sessions.set(id, s)
    }
    return s
  }

  function timeOf(t: unknown): number {
    return finite(t) ? t : host.now()
  }

  function keep(text: unknown, max: number, firstLine: boolean): string | null {
    if (typeof text !== 'string') return null
    let t = text.trim()
    if (firstLine) t = t.split(/\r\n|\r|\n/, 1)[0]!.trim()
    if (t.length === 0) return null
    const masked = host.mask(t)
    if (typeof masked !== 'string') return null
    const cut = host.shorten(masked, max)
    return typeof cut === 'string' && cut.length > 0 ? cut : null
  }
  const keepCommand = (t: unknown) => keep(t, COMMAND_MAX, true)
  const keepDescription = (t: unknown) => keep(t, DESCRIPTION_MAX, false)

  function view(r: DetachedRecord): DetachedRun {
    // Change 2: the new names and words, in the order of SPEC.md's `Shell`.
    return {
      ref: r.id,
      chatRef: r.sessionId,
      callRef: r.toolUseId,
      category: KIND_OUT[r.kind],
      invocation: r.command,
      about: r.description,
      progress: STATUS_OUT[r.status],
      launchTime: r.startedAt,
      closeTime: r.endedAt,
      exitStatus: r.exitCode,
    }
  }

  // ------------------------------------------------------------ out to the phones

  /** Marks a command changed; `now` when it must go out at once (new, or its status changed). */
  function touch(s: Chat, r: DetachedRecord, now: boolean): void {
    s.dirty.add(r.id)
    if (now) s.urgent = true
  }

  function flush(s: Chat): void {
    const ids = [...s.dirty]
    s.dirty.clear()
    s.urgent = false
    if (ids.length === 0) return
    s.lastBatch = host.now()
    for (const id of ids) {
      const r = s.cmds.get(id)
      if (r) host.send({ topic: TOPIC, process: view(r) })
    }
  }

  function drop(s: Chat): void {
    s.dirty.clear()
    s.urgent = false
  }

  /** Called at the end of every operation: sends what must go now, schedules the rest. */
  function out(s: Chat): void {
    if (s.dirty.size === 0) {
      s.urgent = false
      return
    }
    if (host.quiet()) return drop(s)
    if (s.urgent) return flush(s)
    if (s.timerPending) return
    const wait = s.lastBatch + BATCH_MS - host.now()
    if (!(wait > 0)) return flush(s)
    s.timerPending = true
    host.timer(() => {
      s.timerPending = false
      if (host.quiet()) return drop(s)
      flush(s)
    }, wait)
  }

  // ------------------------------------------------------------ ends

  /**
   * Applies an end. `word`: Claude Code's word (always applies); else a guess, which
   * never changes a command whose current end is Claude Code's word.
   */
  function applyEnd(s: Chat, r: DetachedRecord, status: Ended | 'unknown', exitCode: number | null, at: number, word: boolean): void {
    if (!word && r.word) return
    const before = r.status
    let endedAt: number | null
    if (status === 'unknown') endedAt = null
    else if (before === 'running' || before === 'unknown' || r.endedAt === null) endedAt = Math.max(at, r.startedAt)
    else endedAt = r.endedAt
    const code = exitCode !== null ? exitCode : r.exitCode
    const changed = status !== before || endedAt !== r.endedAt || code !== r.exitCode
    r.status = status
    r.endedAt = endedAt
    r.exitCode = code
    r.word = word
    if (changed) touch(s, r, status !== before)
  }

  function runAgain(s: Chat, r: DetachedRecord): void {
    if (r.status === 'running') return
    r.status = 'running'
    r.endedAt = null
    r.exitCode = null
    r.word = false
    touch(s, r, true)
  }

  function look(r: DetachedRecord, force: boolean): FileEnd | null {
    return lookAtOutput(r.output, r.id, r.look, force)
  }

  /** Looks at the output file and applies what it says; true when it ended the command. */
  function fileEnds(s: Chat, r: DetachedRecord, force: boolean): boolean {
    const end = look(r, force)
    if (!end) return false
    applyEnd(s, r, end.status, end.exitCode, end.at, false)
    return true
  }

  function applyNotification(s: Chat, r: DetachedRecord, end: TaskFinish, at: number): void {
    const w = readWord(end.status)
    const summary = typeof end.summary === 'string' ? end.summary : ''
    const said = typeof end.status === 'string' ? end.status.trim().toLowerCase() : ''
    if (said === 'stopped' && DIDNT_FINISH_RE.test(summary)) {
      // Claude Code resuming says it can't tell: not how the command ended.
      const ended = fileEnds(s, r, true)
      if (!ended && r.status === 'running') applyEnd(s, r, 'unknown', null, at, false)
      return
    }
    const status: Ended = w && !w.going ? w.ended : 'stopped'
    applyEnd(s, r, status, exitCodeOf(end.summary), at, true)
  }

  // ------------------------------------------------------------ counts

  function publish(sessionId: string): void {
    const s = session(sessionId)
    const state = host.sessionState(sessionId)
    let shells = 0
    let monitors = 0
    if (state !== null && state !== 'ended') {
      const now = host.now()
      for (const r of s.cmds.values()) {
        if (r.status !== 'running') continue
        shells++
        if (r.kind !== 'monitor') continue
        const timed = Number.isFinite(r.until) && r.until > 0
        if (timed || now < r.startedAt + MONITOR_HOLD_MS) monitors++
      }
    }
    if (shells === s.published.shells && monitors === s.published.monitors) return
    s.published = { shells, monitors }
    if (state === null) return
    host.setCounts(sessionId, { shellsRunning: shells || undefined, monitorsRunning: monitors || undefined })
  }

  // ------------------------------------------------------------ the calls

  function started(sessionId: string, start: ShellStart, at: number): void {
    if (!start || typeof start !== 'object' || !acceptedId(start.taskId)) return
    if (typeof sessionId !== 'string') return
    const s = session(sessionId)
    const t = timeOf(at)
    const id = start.taskId
    const until = finite(start.until) || start.until === Infinity ? Math.max(0, start.until) : 0
    const output = typeof start.output === 'string' && start.output.length > 0 ? start.output : null
    const toolUseId = typeof start.toolUseId === 'string' && start.toolUseId.length > 0 ? start.toolUseId : null
    let r = s.cmds.get(id)
    if (!r) {
      r = {
        id, sessionId, toolUseId,
        kind: start.monitor === true ? 'monitor' : 'shell',
        command: keepCommand(start.command),
        description: keepDescription(start.description),
        status: 'running', startedAt: t, endedAt: null, exitCode: null,
        output, until, word: false, namedAt: null, seq: seq++, look: { size: null },
      }
      s.cmds.set(id, r)
      touch(s, r, true)
    } else {
      let changed = false
      if (r.toolUseId === null && toolUseId !== null) { r.toolUseId = toolUseId; changed = true }
      if (r.command === null) {
        const c = keepCommand(start.command)
        if (c !== null) { r.command = c; changed = true }
      }
      if (r.description === null) {
        const d = keepDescription(start.description)
        if (d !== null) { r.description = d; changed = true }
      }
      if (r.output === null && output !== null) r.output = output
      if (r.until === 0 && until !== 0) r.until = until
      if (start.monitor === true && r.kind !== 'monitor') { r.kind = 'monitor'; changed = true }
      if (t < r.startedAt) {
        r.startedAt = t
        changed = true
      }
      if (changed) touch(s, r, false)
    }
    // Notifications that came before its start.
    if (s.pending.length > 0) {
      const mine = s.pending.filter(p => p.end.taskId === id)
      if (mine.length > 0) {
        s.pending = s.pending.filter(p => p.end.taskId !== id)
        for (const p of mine) applyNotification(s, r, p.end, p.at)
      }
    }
    out(s)
  }

  function notified(sessionId: string, end: TaskFinish, at: number): void {
    if (!end || typeof end !== 'object' || !acceptedId(end.taskId)) return
    if (typeof sessionId !== 'string') return
    const s = session(sessionId)
    const t = timeOf(at)
    const r = s.cmds.get(end.taskId)
    if (!r) {
      if (s.pending.length >= PENDING_MAX) s.pending = []
      s.pending.push({ end, at: t })
      return
    }
    applyNotification(s, r, end, t)
    out(s)
  }

  function stopped(sessionId: string, taskId: string, at: number): void {
    const s = sessions.get(sessionId)
    const r = s && acceptedId(taskId) ? s.cmds.get(taskId) : undefined
    if (!s || !r) return
    applyEnd(s, r, 'stopped', null, timeOf(at), true)
    out(s)
  }

  function ended(sessionId: string, taskId: string, status: 'done' | 'error' | 'stopped', at: number): void {
    if (status !== 'done' && status !== 'error' && status !== 'stopped') return
    const s = sessions.get(sessionId)
    const r = s && acceptedId(taskId) ? s.cmds.get(taskId) : undefined
    if (!s || !r) return
    applyEnd(s, r, status, null, timeOf(at), true)
    out(s)
  }

  function carried(sessionId: string, id: string): DetachedRecord | null {
    let best: DetachedRecord | null = null
    for (const other of sessions.values()) {
      if (other.id === sessionId) continue
      const r = other.cmds.get(id)
      if (r && (best === null || r.startedAt > best.startedAt)) best = r
    }
    return best
  }

  function listed(sessionId: string, tasks: unknown, now: number): void {
    if (!Array.isArray(tasks)) return
    if (typeof sessionId !== 'string') return
    const s = session(sessionId)
    const t = timeOf(now)
    const named = new Set<string>()
    for (const entry of tasks as unknown[]) {
      if (!entry || typeof entry !== 'object') continue
      const e = entry as Record<string, unknown>
      // CHANGE-1: from Claude Code 2.1.329 a running Monitor is listed as "monitor".
      if ((e.type !== 'shell' && e.type !== 'monitor') || !acceptedId(e.id)) continue
      const w = readWord(e.status)
      if (!w || !w.going) continue
      const id = e.id
      const asMonitor = e.type === 'monitor'
      named.add(id)
      let r = s.cmds.get(id)
      if (!r) {
        const from = carried(sessionId, id)
        r = {
          id, sessionId,
          toolUseId: from ? from.toolUseId : null,
          kind: from ? from.kind : asMonitor ? 'monitor' : 'shell',
          command: keepCommand(e.command) ?? (from ? from.command : null),
          description: keepDescription(e.description) ?? (from ? from.description : null),
          status: 'running',
          startedAt: from ? from.startedAt : t,
          endedAt: null, exitCode: null,
          output: from ? from.output : null,
          until: from ? from.until : 0,
          word: false, namedAt: t, seq: seq++, look: { size: null },
        }
        s.cmds.set(id, r)
        touch(s, r, true)
        continue
      }
      r.namedAt = t
      let changed = false
      if (r.command === null) {
        const c = keepCommand(e.command)
        if (c !== null) { r.command = c; changed = true }
      }
      if (r.description === null) {
        const d = keepDescription(e.description)
        if (d !== null) { r.description = d; changed = true }
      }
      if (changed) touch(s, r, false)
      // A "monitor" entry makes a known shell a monitor, sent at once; a "shell" entry
      // never turns a monitor back (older Claude Code calls every Monitor "shell").
      if (asMonitor && r.kind !== 'monitor') {
        r.kind = 'monitor'
        touch(s, r, true)
      }
      if (r.status !== 'running' && !r.word) runAgain(s, r)
    }
    for (const r of s.cmds.values()) {
      if (r.status !== 'running' || named.has(r.id)) continue
      if (r.startedAt > t - LIST_GRACE_MS) continue
      if (fileEnds(s, r, true)) continue
      applyEnd(s, r, 'done', null, t, false)
    }
    publish(sessionId)
    out(s)
  }

  function settle(sessionId: string, live: boolean): void {
    if (typeof sessionId !== 'string') return
    const s = session(sessionId)
    const now = host.now()
    const ps = s.processStart
    for (const r of s.cmds.values()) {
      if (r.status === 'unknown' && live === true && !r.word && ps !== null && r.startedAt >= ps) runAgain(s, r)
    }
    for (const r of s.cmds.values()) {
      if (r.status !== 'running') continue
      if (fileEnds(s, r, false)) continue
      if (r.until > 0 && now > r.until + UNTIL_GRACE_MS) {
        applyEnd(s, r, 'stopped', null, r.until, false)
        continue
      }
      const restarted = ps !== null && r.startedAt < ps && (r.namedAt === null || r.namedAt < ps)
      if (live !== true || restarted) applyEnd(s, r, 'unknown', null, now, false)
    }
    publish(sessionId)
    out(s)
  }

  function gone(sessionId: string): void {
    if (typeof sessionId !== 'string') return
    const s = session(sessionId)
    const now = host.now()
    for (const r of s.cmds.values()) {
      if (r.status !== 'running') continue
      if (fileEnds(s, r, true)) continue
      applyEnd(s, r, 'unknown', null, now, false)
    }
    publish(sessionId)
    out(s)
  }

  function noteProcess(sessionId: string, startedAt: unknown): void {
    if (typeof sessionId !== 'string' || !finite(startedAt)) return
    session(sessionId).processStart = startedAt
  }

  function recount(sessionId: string): void {
    if (typeof sessionId !== 'string') return
    publish(sessionId)
  }

  function list(sessionId: string): DetachedRun[] {
    const s = sessions.get(sessionId)
    if (!s) return []
    const all = [...s.cmds.values()].sort((a, b) => b.startedAt - a.startedAt || b.seq - a.seq)
    const first = all.slice(0, LIST_FIRST)
    const rest = all.slice(LIST_FIRST).filter(r => r.status === 'running' || r.status === 'unknown')
    return [...first, ...rest].map(view)
  }

  function running(sessionId: string): number {
    return sessions.get(sessionId)?.published.shells ?? 0
  }

  return { started, notified, stopped, ended, listed, settle, gone, noteProcess, recount, list, running }
}
