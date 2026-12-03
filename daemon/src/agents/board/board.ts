// The agents board: every agent and workflow a Claude Code session started, what each
// does now, its tokens, and how it ended. See NOTES.md for the design.

import * as path from 'node:path'
import type {
  Worker, WorkerLink, WorkerStatus, Roster, BoardHost, LiveSession, TaskEnd, WireStatus, Pipeline, PipelineStage,
} from './contract.ts'
import {
  agentFileIn, isAgentId, isRunId, isSafeId, metaFileIn, runSummariesFolder, subagentsFolder,
} from '../files/where.ts'
import { dirTime, fileStat, readFolder, parseLine, readRange, readSmall, startsLine, takeLines, type LineState } from './files.ts'

export type * from './contract.ts'

// ---------------------------------------------------------------- limits

const ONE_SECOND = 1000
const ONE_MINUTE = 60 * ONE_SECOND
const SIXTY_MINUTES = 60 * ONE_MINUTE

const REPORT_MAX = 600
const LABEL_MAX = 120
const ACTIVITY_MAX = 200
const LONGEST_NAME = 80
const SUMMARY_MAX = 300
const PHASE_TITLE_MAX = 60
const PHASE_DETAIL_MAX = 200

const FRESH_SPAN_MS = 15 * ONE_MINUTE
const QUIET_LIVE_MS = 10 * ONE_MINUTE
const QUIET_ENDED_MS = 2 * ONE_MINUTE
const QUIET_API_ERROR_MS = 2 * ONE_MINUTE
const QUIET_BLOCKED_MS = 1 * ONE_MINUTE
const ON_TOOL_MAX_MS = 2 * SIXTY_MINUTES
const RETEST_MS = 1 * ONE_MINUTE
const WAIT_CAP_MS = 2 * SIXTY_MINUTES
const WAIT_MONITOR_EXTRA_MS = 10 * ONE_MINUTE
const WAIT_CAP_MAX_MS = 12 * SIXTY_MINUTES
const LIST_GRACE_MS = 2 * ONE_SECOND
const STOP_GRACE_MS = 2 * ONE_SECOND
const WORKFLOW_STILL_ENDED_MS = 2 * ONE_MINUTE
const WORKFLOW_STILL_LIVE_MS = 2 * SIXTY_MINUTES
const SDK_HOOK_HOLD_MS = 1500
const FIRST_TAIL = 256 * 1024
const FOLLOW_MAX = 2 * 1024 * 1024
const REPORT_TAIL = 64 * 1024
const JOURNAL_MAX = 4 * 1024 * 1024
const BATCH_MS = 1000
const LIST_FIRST = 60
const SAID_MAX = 5000
const SMALL_FILE_MAX = 1024 * 1024
const SUMMARY_FILE_MAX = 16 * 1024 * 1024

// ---------------------------------------------------------------- words

type Ended = 'done' | 'error' | 'stopped'
type Word = { going: true } | { going: false; ended: Ended } | null

const GOING = new Set(['running', 'pending', 'queued', 'paused'])
const END_WORDS: Record<string, Ended> = {
  completed: 'done', done: 'done', success: 'done',
  failed: 'error', error: 'error',
  killed: 'stopped', stopped: 'stopped', cancelled: 'stopped', canceled: 'stopped', skipped: 'stopped',
}

export function readWord(word: unknown): Word {
  if (typeof word !== 'string') return null
  const w = word.trim().toLowerCase()
  if (GOING.has(w)) return { going: true }
  const ended = Object.hasOwn(END_WORDS, w) ? END_WORDS[w] : undefined
  return ended ? { going: false, ended } : null
}

/** A notification's status: an end word as it says; still going or not understood: stopped. */
function endOf(word: unknown): Ended {
  const w = readWord(word)
  return w && !w.going ? w.ended : 'stopped'
}

function finite(n: unknown): n is number {
  return typeof n === 'number' && Number.isFinite(n)
}

function obj(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : null
}

function str(v: unknown): string | null {
  return typeof v === 'string' && v !== '' ? v : null
}

function isoTime(v: unknown): number | null {
  if (typeof v !== 'string') return null
  const t = Date.parse(v)
  return Number.isFinite(t) ? t : null
}

function pos(v: unknown): number {
  return typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : 0
}

// ---------------------------------------------------------------- records

type LastWord = 'tool' | 'working' | 'text' | 'report' | 'apiError' | null
type Work = { kind: 'command'; startedAt: number; until: number } | { kind: 'agent' }

type A = {
  id: string
  sessionId: string
  toolUseId: string | null
  parentAgentId: string | null
  workflowId: string | null
  phase: string | null
  label: string | null
  type: string | null
  model: string | null
  background: boolean
  status: WorkerStatus
  activity: string | null
  startedAt: number
  endedAt: number | null
  lastActivityAt: number
  tokens: number | null
  result: string | null
  superseded: boolean
  seq: number
  /** The tool count Claude Code reported. */
  reportedToolUses: number | null
  /** True while its current end is Claude Code's word. */
  word: boolean
  // its file
  file: string | null
  offset: number | null
  whole: boolean
  lines: LineState
  fileMtime: number | null
  callIds: Set<string>
  hooks: number
  lastHookAt: number | null
  lastWord: LastWord
  lastText: string | null
  reportFromFile: boolean
  tailRead: boolean
  // tokens' parts
  ctx: number
  outs: Map<string, number>
  outSum: number
  counted: boolean
  // waiting
  work: Map<string, Work>
  calls: Map<string, { name: string; input: Record<string, unknown> }>
  stops: Map<string, string>
  turnOver: boolean
  waitSaidAt: number | null
  notReported: boolean
  waited: boolean
  lastCheckAt: number | null
  /** Change 3: the last regular look that found it waiting with work still going; null for none. */
  workSeenAt: number | null
}

type W = {
  id: string
  sessionId: string
  toolUseId: string | null
  taskId: string | null
  name: string
  summary: string | null
  status: WorkerStatus
  phases: PipelineStage[]
  startedAt: number
  endedAt: number | null
  seq: number
  rTokens: number | null
  rToolUses: number | null
  rAgentCount: number | null
  restartAt: number
  folderSeen: number | null
  folderTime: number | null
  readOnce: boolean
  jOffset: number
  jLines: LineState
  jTime: number | null
  steps: Map<string, string[]>
}

type S = {
  id: string
  agents: Map<string, A>
  workflows: Map<string, W>
  taskToRun: Map<string, string>
  oldTasks: Map<string, { runId: string; toolUseId: string | null }>
  bgCalls: Set<string>
  failedCalls: Set<string>
  readMetas: Set<string>
  subSeen: number | null
  runsSeen: number | null
  sumSeen: number | null
  sumFiles: Map<string, number>
  published: number
  dirtyA: Set<string>
  dirtyW: Set<string>
  urgentA: Set<string>
  urgent: boolean
  timerPending: boolean
  lastBatch: number
  sent: Map<string, { json: string; status: WorkerStatus }>
  listed: boolean
}

type Where = { sess: LiveSession; sub: string; sum: string; live: boolean; blocked: boolean }

// ---------------------------------------------------------------- the board

export function openBoard(host: BoardHost): Roster {
  const sessions = new Map<string, S>()
  const said = new Set<string>()
  let quietDepth = 0
  let seq = 0

  const quiet = (): boolean => quietDepth > 0

  function now(): number {
    try {
      const t = host.now()
      return finite(t) ? t : Date.now()
    } catch {
      return Date.now()
    }
  }

  function withQuiet<T>(on: boolean, fn: () => T): T {
    if (on) quietDepth++
    try {
      return fn()
    } finally {
      if (on) quietDepth--
    }
  }

  function session(id: string): S {
    let s = sessions.get(id)
    if (!s) {
      s = {
        id, agents: new Map(), workflows: new Map(), taskToRun: new Map(), oldTasks: new Map(),
        bgCalls: new Set(), failedCalls: new Set(), readMetas: new Set(),
        subSeen: null, runsSeen: null, sumSeen: null, sumFiles: new Map(),
        published: 0, dirtyA: new Set(), dirtyW: new Set(), urgentA: new Set(), urgent: false,
        timerPending: false, lastBatch: -Infinity, sent: new Map(), listed: false,
      }
      sessions.set(id, s)
    }
    return s
  }

  function where(s: S): Where | null {
    let sess: LiveSession | undefined
    try {
      sess = host.getSession(s.id)
    } catch {
      return null
    }
    if (!sess || typeof sess.transcriptPath !== 'string') return null
    const blocked = obj(sess.blocked)
    return {
      sess,
      sub: subagentsFolder(sess.transcriptPath, s.id),
      sum: runSummariesFolder(sess.transcriptPath, s.id),
      live: sess.state !== 'ended',
      blocked: blocked !== null && blocked.kind !== 'model',
    }
  }

  // ------------------------------------------------------------ texts

  function keep(t: unknown, max: number): string | null {
    if (typeof t !== 'string') return null
    const s = t.trim()
    if (s === '') return null
    let masked: unknown
    try {
      masked = host.mask(s)
    } catch {
      return null
    }
    if (typeof masked !== 'string') return null
    const cut = host.shorten(masked, max)
    return typeof cut === 'string' && cut.length > 0 ? cut : null
  }

  function cut(t: unknown, max: number): string | null {
    if (typeof t !== 'string' || t.trim() === '') return null
    const c = host.shorten(t.trim(), max)
    return typeof c === 'string' && c.length > 0 ? c : null
  }

  function asText(v: unknown): string | null {
    if (v === undefined || v === null) return null
    try {
      const t = host.structuredAsText(v)
      return typeof t === 'string' ? t : null
    } catch {
      return null
    }
  }

  // ------------------------------------------------------------ log

  function logOnce(key: string, ...parts: unknown[]): void {
    if (quiet()) return
    if (said.has(key)) return
    if (said.size >= SAID_MAX) said.clear()
    said.add(key)
    host.log(...parts)
  }

  function logNow(...parts: unknown[]): void {
    if (quiet()) return
    try {
      host.log(...parts)
    } catch { /* nothing */ }
  }

  // ------------------------------------------------------------ records

  function newAgent(s: S, id: string, at: number): A {
    const t = finite(at) ? at : now()
    const a: A = {
      id, sessionId: s.id, toolUseId: null, parentAgentId: null, workflowId: null, phase: null,
      label: null, type: null, model: null, background: true, status: 'running', activity: null,
      startedAt: t, endedAt: null, lastActivityAt: t, tokens: null, result: null, superseded: false,
      seq: seq++, reportedToolUses: null, word: false,
      file: null, offset: null, whole: false, lines: { skip: false }, fileMtime: null,
      callIds: new Set(), hooks: 0, lastHookAt: null, lastWord: null, lastText: null,
      reportFromFile: false, tailRead: false,
      ctx: 0, outs: new Map(), outSum: 0, counted: false,
      work: new Map(), calls: new Map(), stops: new Map(),
      turnOver: false, waitSaidAt: null, notReported: false, waited: false, lastCheckAt: null,
      workSeenAt: null,
    }
    s.agents.set(id, a)
    touchA(s, a, true)
    return a
  }

  function agent(s: S, id: string, at: number): A {
    return s.agents.get(id) ?? newAgent(s, id, at)
  }

  function newWorkflow(s: S, id: string, at: number): W {
    const t = finite(at) ? at : now()
    const w: W = {
      id, sessionId: s.id, toolUseId: null, taskId: null, name: 'workflow', summary: null,
      status: 'running', phases: [], startedAt: t, endedAt: null, seq: seq++,
      rTokens: null, rToolUses: null, rAgentCount: null, restartAt: -Infinity,
      folderSeen: null, folderTime: null, readOnce: false, jOffset: 0, jLines: { skip: false }, jTime: null,
      steps: new Map(),
    }
    s.workflows.set(id, w)
    touchW(s, w, true)
    return w
  }

  function workflow(s: S, id: string, at: number): W {
    return s.workflows.get(id) ?? newWorkflow(s, id, at)
  }

  function rememberTask(s: S, w: W, taskId: unknown): void {
    if (!isSafeId(taskId)) return
    const t = taskId as string
    if (s.oldTasks.has(t) && s.oldTasks.get(t)!.runId === w.id) return
    if (w.taskId === null) w.taskId = t
    if (w.taskId === t) s.taskToRun.set(t, w.id)
  }

  // ------------------------------------------------------------ views

  function toolUsesOf(a: A): number | null {
    const v = a.reportedToolUses ?? Math.max(a.callIds.size, a.hooks)
    return v > 0 ? v : null
  }

  /** The word clients see for a status (Change 2). Inside the board, and in `agentOnBoard`, the old words stay. */
  const WIRE: Record<WorkerStatus, WireStatus> = { running: 'in_flight', done: 'finished', error: 'broke', stopped: 'halted' }

  function viewA(a: A): Worker {
    const v: Worker = {
      ref: a.id,
      chatRef: a.sessionId,
      callRef: a.toolUseId,
      parentWorkerRef: a.parentAgentId,
      pipelineRef: a.workflowId,
      stage: a.phase,
      caption: a.label ?? a.type ?? 'agent',
      variety: a.type ?? 'agent',
      llm: a.model,
      detached: a.background,
      progress: WIRE[a.status],
      busyWith: a.status === 'running' ? a.activity : null,
      launchTime: a.startedAt,
      closeTime: a.endedAt,
      recentTime: a.lastActivityAt,
      units: a.tokens,
      callCount: toolUsesOf(a),
      finalWords: a.result,
    }
    if (a.superseded) v.outdated = true
    return v
  }

  function countedOf(s: S, w: W): A[] {
    const out: A[] = []
    for (const a of s.agents.values()) if (a.workflowId === w.id && !a.superseded) out.push(a)
    out.sort((x, y) => x.startedAt - y.startedAt || x.seq - y.seq)
    return out
  }

  function viewW(s: S, w: W): Pipeline {
    const counted = countedOf(s, w)
    const stages = w.phases.map(p => ({ heading: p.title, subline: p.detail }))
    const titles = new Set(stages.map(p => p.heading))
    for (const a of counted) {
      if (a.phase !== null && !titles.has(a.phase)) {
        titles.add(a.phase)
        stages.push({ heading: a.phase, subline: null })
      }
    }
    let tokens: number | null = null
    let toolUses: number | null = null
    for (const a of counted) {
      if (a.tokens !== null) tokens = (tokens ?? 0) + a.tokens
      const t = toolUsesOf(a)
      if (t !== null) toolUses = (toolUses ?? 0) + t
    }
    return {
      ref: w.id,
      chatRef: w.sessionId,
      callRef: w.toolUseId,
      backgroundRef: w.taskId,
      handle: w.name,
      gist: w.summary,
      progress: WIRE[w.status],
      stages,
      workerCount: Math.max(w.rAgentCount ?? 0, counted.length),
      finishedCount: counted.filter(a => a.status === 'done').length,
      brokeCount: counted.filter(a => a.status === 'error').length,
      launchTime: w.startedAt,
      closeTime: w.endedAt,
      units: w.rTokens ?? tokens,
      callCount: w.rToolUses ?? toolUses,
    }
  }

  // ------------------------------------------------------------ out to the phones

  function touchA(s: S, a: A, urgent: boolean): void {
    if (quiet()) return
    s.dirtyA.add(a.id)
    if (urgent) {
      s.urgent = true
      s.urgentA.add(a.id)
    }
  }

  function touchW(s: S, w: W, urgent: boolean): void {
    if (quiet()) return
    s.dirtyW.add(w.id)
    if (urgent) s.urgent = true
  }

  function flush(s: S): void {
    const ids = [...s.dirtyA]
    const wids = new Set(s.dirtyW)
    const forced = new Set<string>()
    const urgentA = s.urgentA
    s.dirtyA = new Set()
    s.dirtyW = new Set()
    s.urgentA = new Set()
    s.urgent = false
    let any = false
    for (const id of ids) {
      const a = s.agents.get(id)
      if (!a) continue
      const v = viewA(a)
      const json = JSON.stringify(v)
      const last = s.sent.get('a:' + id)
      const statusChanged = !last || last.status !== a.status
      if ((statusChanged || urgentA.has(id)) && a.workflowId !== null && s.workflows.has(a.workflowId)) {
        forced.add(a.workflowId)
        wids.add(a.workflowId)
      }
      if (last && last.json === json && !urgentA.has(id)) continue
      // Its workflow's counts and totals come from its agents: sent too when that view changed.
      if (a.workflowId !== null && s.workflows.has(a.workflowId)) wids.add(a.workflowId)
      s.sent.set('a:' + id, { json, status: a.status })
      host.send({ topic: 'worker.changed', worker: v })
      any = true
    }
    for (const id of wids) {
      const w = s.workflows.get(id)
      if (!w) continue
      const v = viewW(s, w)
      const json = JSON.stringify(v)
      const last = s.sent.get('w:' + id)
      if (last && last.json === json && !forced.has(id)) continue
      s.sent.set('w:' + id, { json, status: w.status })
      host.send({ topic: 'pipeline.changed', pipeline: v })
      any = true
    }
    if (any) s.lastBatch = now()
  }

  /** Whether anything waiting to go out has a status phones haven't seen. */
  function statusNews(s: S): boolean {
    for (const id of s.dirtyA) {
      const a = s.agents.get(id)
      const last = s.sent.get('a:' + id)
      if (a && (!last || last.status !== a.status)) return true
    }
    for (const id of s.dirtyW) {
      const w = s.workflows.get(id)
      const last = s.sent.get('w:' + id)
      if (w && (!last || last.status !== w.status)) return true
    }
    return false
  }

  /** Drops what waits to go out but looks as phones last saw it. */
  function prune(s: S): void {
    for (const id of [...s.dirtyA]) {
      const a = s.agents.get(id)
      const last = s.sent.get('a:' + id)
      if (!a) s.dirtyA.delete(id)
      else if (last && !s.urgentA.has(id) && last.json === JSON.stringify(viewA(a))) s.dirtyA.delete(id)
    }
    for (const id of [...s.dirtyW]) {
      const w = s.workflows.get(id)
      const last = s.sent.get('w:' + id)
      if (!w) s.dirtyW.delete(id)
      else if (last && last.json === JSON.stringify(viewW(s, w))) s.dirtyW.delete(id)
    }
  }

  /** An urgent change goes out at the moment it's made, with everything of the session waiting then. */
  function sendUrgent(s: S): void {
    if (quiet()) return
    try {
      if (s.urgent || statusNews(s)) flush(s)
    } catch { /* nothing */ }
  }

  function out(s: S): void {
    if (quiet()) return
    if (!s.urgent) prune(s)
    if (s.dirtyA.size === 0 && s.dirtyW.size === 0) {
      s.urgent = false
      return
    }
    if (s.urgent || statusNews(s)) return flush(s)
    if (s.timerPending) return
    const wait = s.lastBatch + BATCH_MS - now()
    if (!(wait > 0)) return flush(s)
    s.timerPending = true
    host.timer(() => {
      s.timerPending = false
      if (quiet()) return
      try {
        flush(s)
      } catch { /* nothing */ }
    }, wait)
  }

  // ------------------------------------------------------------ the running count

  function publish(s: S): void {
    let n = 0
    for (const a of s.agents.values()) if (a.status === 'running') n++
    for (const w of s.workflows.values()) if (w.status === 'running') { n = Math.max(n, 1); break }
    if (n !== s.published) {
      let has = false
      try {
        has = host.getSession(s.id) !== undefined
      } catch { /* nothing */ }
      if (has) {
        s.published = n
        host.setAgentsRunning(s.id, n)
      }
    }
    host.shells.recount(s.id)
  }

  function finish(s: S): void {
    try {
      out(s)
    } catch { /* nothing */ }
    try {
      publish(s)
    } catch { /* nothing */ }
  }

  // ------------------------------------------------------------ calls

  function closeCall(s: S, toolUseId: string | null, status: Ended, at: number, durationMs: number | null): void {
    if (toolUseId === null) return
    let ev: unknown
    try {
      ev = host.getSession(s.id)?.parse?.byId?.get(toolUseId)
    } catch {
      return
    }
    const e = obj(ev)
    if (!e || e.kind !== 'tool') return
    const st = status === 'done' ? 'completed' : status === 'error' ? 'failed' : 'stopped'
    const changed = host.finishLauncher(e as never, { status: st, summary: null, durationMs }, at)
    if (changed === true && !quiet()) host.emitEvent(s.id, String(e.id))
  }

  // ------------------------------------------------------------ ends

  function endAgent(s: S, a: A, status: Ended, at: number, word: boolean): void {
    if (!word && a.status !== 'running') return
    const t = finite(at) ? at : now()
    const was = a.status
    a.endedAt = was === 'running' || a.endedAt === null ? Math.max(t, a.startedAt) : a.endedAt
    a.status = status
    a.word = word
    a.activity = null
    a.waitSaidAt = null
    if (status === 'done' && a.result === null && a.lastText !== null) a.result = a.lastText
    touchA(s, a, was !== status)
    closeCall(s, a.toolUseId, status, a.endedAt, a.endedAt - a.startedAt)
  }

  function guessStatus(a: A): Ended {
    return a.lastWord === 'report' || (a.lastWord === 'text' && !a.notReported) ? 'done' : 'stopped'
  }

  function awake(a: A): void {
    a.turnOver = false
    a.waitSaidAt = null
    a.notReported = false
  }

  function worksAgain(s: S, a: A, at: number, keepWord: boolean): void {
    a.status = 'running'
    a.endedAt = null
    a.word = false
    if (finite(at)) a.lastActivityAt = Math.max(a.lastActivityAt, at)
    if (!keepWord) a.lastWord = null
    if (!a.reportFromFile) a.result = null
    awake(a)
    a.waited = false
    a.lastCheckAt = null
    if (a.activity !== null && a.activity.startsWith('Waiting for ')) a.activity = null
    touchA(s, a, true)
  }

  function endWorkflow(s: S, w: W, status: Ended, at: number): void {
    const t = finite(at) ? at : now()
    const was = w.status
    w.status = status
    if (w.endedAt === null) w.endedAt = Math.max(t, w.startedAt)
    touchW(s, w, was !== status)
    closeCall(s, w.toolUseId, status, w.endedAt, w.endedAt - w.startedAt)
    for (const a of s.agents.values()) {
      if (a.workflowId === w.id && a.status === 'running') endAgent(s, a, status === 'done' ? 'done' : 'stopped', t, false)
    }
  }

  // ------------------------------------------------------------ waiting

  function outstanding(a: A): { commands: number; agents: number } {
    let commands = 0
    let agents = 0
    for (const w of a.work.values()) {
      if (w.kind === 'command') commands++
      else agents++
    }
    return { commands, agents }
  }

  function waitsBy(a: A, saidCounts: boolean): boolean {
    if (!a.background || !a.turnOver) return false
    if (a.lastWord === 'report' || a.lastWord === 'apiError') return false
    return a.work.size > 0 || (saidCounts && a.waitSaidAt !== null)
  }

  function waits(a: A): boolean {
    return a.status === 'running' && waitsBy(a, true)
  }

  function waitLine(a: A): string {
    const { commands, agents } = outstanding(a)
    if (commands === 0 && agents === 0) return 'Waiting for its background work'
    if (commands > 0 && agents > 0) return 'Waiting for its background work'
    if (commands === 1) return 'Waiting for its background command'
    if (commands > 1) return `Waiting for its ${commands} background commands`
    return 'Waiting for the agents it started'
  }

  function recheck(a: A): void {
    if (waits(a)) {
      a.activity = waitLine(a)
      a.waited = true
    } else if (a.activity !== null && a.activity.startsWith('Waiting for ')) {
      a.activity = null
    }
  }

  function listNames(tasks: unknown): Set<string> | null {
    if (!Array.isArray(tasks)) return null
    const names = new Set<string>()
    for (const e of tasks) {
      const o = obj(e)
      if (o && typeof o.id === 'string') names.add(o.id)
    }
    return names
  }

  /** A list of what's going ends the agent's commands it no longer names. */
  function listEnds(a: A, names: Set<string> | null, t: number): void {
    if (names === null) return
    let ended = false
    for (const [id, w] of a.work) {
      if (w.kind !== 'command' || names.has(id)) continue
      if (w.startedAt > t - LIST_GRACE_MS) continue
      a.work.delete(id)
      ended = true
    }
    // Only Claude Code's word that it waits is forgotten; "hasn't reported yet" is about its report.
    if (ended && a.work.size === 0) a.waitSaidAt = null
  }

  // ------------------------------------------------------------ an agent's file

  function findFile(s: S, wh: Where, a: A): void {
    if (a.file !== null || !isAgentId(a.id)) return
    a.file = agentFileIn(wh.sub, a.id, a.workflowId)
  }

  function fileTime(wh: Where | null, a: A): number | null {
    if (!wh || a.file === null) return a.fileMtime
    const st = fileStat(a.file, wh.sub)
    if (st) a.fileMtime = st.mtime
    return st ? st.mtime : a.fileMtime
  }

  function resetFollow(a: A): void {
    a.offset = 0
    a.whole = true
    a.lines = { skip: false }
    a.ctx = 0
    a.outs.clear()
    a.outSum = 0
    a.counted = false
    a.work.clear()
    a.calls.clear()
    a.stops.clear()
    a.turnOver = false
  }

  function follow(s: S, wh: Where, a: A): void {
    if (a.file === null) return
    const st = fileStat(a.file, wh.sub)
    if (!st) return
    a.fileMtime = st.mtime
    if (a.offset === null) {
      if (st.size > FIRST_TAIL) {
        a.offset = st.size - FIRST_TAIL
        a.whole = false
        a.lines = { skip: !startsLine(a.file, wh.sub, a.offset) }
      } else {
        a.offset = 0
        a.whole = true
        a.lines = { skip: false }
      }
    } else if (st.size < a.offset) {
      resetFollow(a)
    }
    if (st.size <= a.offset) return
    const len = Math.min(st.size - a.offset, FOLLOW_MAX)
    const buf = readRange(a.file, wh.sub, a.offset, len)
    if (!buf) return
    const { lines, used } = takeLines(buf, a.lines, FOLLOW_MAX)
    a.offset += used
    for (const line of lines) {
      const o = parseLine(line)
      if (o) lineOf(s, a, o, false)
    }
  }

  function readUpToNow(s: S, wh: Where | null, a: A): void {
    if (!wh) return
    findFile(s, wh, a)
    follow(s, wh, a)
  }

  /** Its file's last 64 KB, for its last word and report, without moving where following got to. */
  function readTail(s: S, wh: Where | null, a: A): boolean {
    if (!wh) return false
    findFile(s, wh, a)
    if (a.file === null) return false
    const st = fileStat(a.file, wh.sub)
    if (!st) return false
    a.fileMtime = st.mtime
    if (st.size === 0) return true
    const start = Math.max(0, st.size - REPORT_TAIL)
    const buf = readRange(a.file, wh.sub, start, st.size - start)
    if (!buf) return false
    const state = { skip: start > 0 && !startsLine(a.file, wh.sub, start) }
    const { lines } = takeLines(buf, state, Infinity)
    for (const line of lines) {
      const o = parseLine(line)
      if (o) lineOf(s, a, o, true)
    }
    return true
  }

  function reportOnce(s: S, wh: Where | null, a: A): void {
    if (a.tailRead || a.reportFromFile) return
    if (readTail(s, wh, a)) a.tailRead = true
  }

  function setReport(a: A, text: string | null): void {
    if (text === null) return
    a.result = text
    a.reportFromFile = true
  }

  function countTokens(a: A, msg: Record<string, unknown>): void {
    const u = obj(msg.usage)
    if (!u) return
    const input = pos(u.input_tokens) + pos(u.cache_creation_input_tokens) + pos(u.cache_read_input_tokens)
    const output = pos(u.output_tokens)
    if (input === 0 && output === 0) return
    if (input > 0) a.ctx = input
    const id = typeof msg.id === 'string' && msg.id !== '' ? msg.id : null
    if (id === null) {
      a.outSum += output
    } else {
      const before = a.outs.get(id)
      if (before === undefined) {
        a.outs.set(id, output)
        a.outSum += output
      } else if (output > before) {
        a.outs.set(id, output)
        a.outSum += output - before
      }
    }
    a.counted = true
    a.tokens = a.ctx + a.outSum
  }

  /** The `<task-notification>` blocks a line carries, when it is one; null when it isn't. */
  function notificationsIn(o: Record<string, unknown>): string[] | null {
    let text: string | null = null
    if (o.type === 'attachment') {
      const att = obj(o.attachment)
      if (!att || att.type !== 'queued_command' || att.commandMode !== 'task-notification') return null
      if (typeof att.prompt === 'string') text = att.prompt
      else if (Array.isArray(att.prompt)) {
        text = att.prompt.map(p => {
          const po = obj(p)
          return po && typeof po.text === 'string' ? po.text : ''
        }).join('\n')
      }
    } else if (o.type === 'user') {
      const msg = obj(o.message)
      let t: string | null = null
      if (msg && typeof msg.content === 'string') t = msg.content
      else if (msg && Array.isArray(msg.content)) {
        t = msg.content.map(b => {
          const bo = obj(b)
          return bo && bo.type === 'text' && typeof bo.text === 'string' ? bo.text : ''
        }).join('\n')
      }
      const origin = obj(o.origin)
      const isNote = (origin !== null && origin.kind === 'task-notification') ||
        (t !== null && t.trimStart().startsWith('<task-notification>'))
      if (!isNote) return null
      text = t
    } else {
      return null
    }
    if (text === null) return null
    const blocks: string[] = []
    const re = /<task-notification>[\s\S]*?<\/task-notification>/g
    let m: RegExpExecArray | null
    while ((m = re.exec(text)) !== null) blocks.push(m[0])
    return blocks
  }

  /** One line of an agent's own file. `tail`: read only for its last word and report. */
  function lineOf(s: S, a: A, o: Record<string, unknown>, tail: boolean): void {
    const ts = isoTime(o.timestamp)
    if (!tail && ts !== null) {
      a.lastActivityAt = Math.max(a.lastActivityAt, ts)
      if (a.whole && ts < a.startedAt) a.startedAt = ts
    }
    const afterWord = a.waitSaidAt !== null && (ts === null || ts > a.waitSaidAt)
    if (o.type === 'assistant') {
      if (!tail && afterWord) {
        a.waitSaidAt = null
        a.notReported = false
      }
      if (o.isApiErrorMessage === true) {
        a.lastWord = 'apiError'
        if (!tail) a.activity = null
        return
      }
      const msg = obj(o.message)
      if (!msg) return
      if (!tail) {
        a.turnOver = msg.stop_reason === 'end_turn'
        if (o.isUnmetered !== true) countTokens(a, msg)
        if (a.model === null && typeof msg.model === 'string' && msg.model !== '' && msg.model !== '<synthetic>') {
          a.model = keep(msg.model, LABEL_MAX)
        }
      }
      const content = Array.isArray(msg.content) ? msg.content : []
      for (const b of content) {
        const blk = obj(b)
        if (!blk) continue
        if (blk.type === 'tool_use' && typeof blk.id === 'string') {
          if (a.callIds.has(blk.id)) continue
          a.callIds.add(blk.id)
          const name = typeof blk.name === 'string' ? blk.name : ''
          const input = obj(blk.input) ?? {}
          let rep: string | null = null
          try {
            rep = host.reportFromCall(blk.name, blk.input)
          } catch { /* nothing */ }
          if (rep !== null && rep !== undefined) {
            setReport(a, keep(rep, REPORT_MAX))
            a.lastWord = 'report'
            a.activity = null
            continue
          }
          a.lastWord = 'tool'
          if (tail) continue
          if (!(ts !== null && a.lastHookAt !== null && ts < a.lastHookAt)) {
            let summary = ''
            try {
              summary = String(host.callSummary(name, input) ?? '')
            } catch { /* nothing */ }
            a.activity = keep(summary ? `${name}: ${summary}` : name, ACTIVITY_MAX)
          }
          if (name === 'TaskStop' || name === 'KillShell') {
            const task = typeof input.task_id === 'string' ? input.task_id : typeof input.shell_id === 'string' ? input.shell_id : null
            if (task !== null) a.stops.set(blk.id, task)
          } else if (name === 'Bash' || name === 'Monitor') {
            a.calls.set(blk.id, { name, input })
          }
        } else if (blk.type === 'text' && typeof blk.text === 'string' && blk.text.trim() !== '') {
          a.lastText = keep(blk.text, REPORT_MAX)
          if (a.lastWord !== 'report') a.lastWord = 'text'
        }
      }
      return
    }
    if (o.type === 'user') {
      const msg = obj(o.message)
      const content = msg && Array.isArray(msg.content) ? msg.content : null
      const results = content ? content.map(obj).filter(b => b !== null && b.type === 'tool_result') as Record<string, unknown>[] : []
      if (results.length > 0) {
        if (a.lastWord === 'tool') a.lastWord = 'working'
        if (tail) return
        a.turnOver = false
        const at = ts ?? now()
        const tur = obj(o.toolUseResult)
        if (tur) startedWork(a, tur, at)
        for (const r of results) {
          const id = r.tool_use_id
          if (typeof id !== 'string') continue
          const call = a.calls.get(id)
          if (call) {
            a.calls.delete(id)
            let start: ReturnType<BoardHost['backgroundStart']> = null
            try {
              start = host.backgroundStart(call.name, call.input, id, o.toolUseResult, r.content, at)
            } catch { /* nothing */ }
            if (start && isSafeId(start.taskId)) {
              if (!a.work.has(start.taskId)) {
                a.work.set(start.taskId, { kind: 'command', startedAt: at, until: finite(start.until) || start.until === Infinity ? start.until : 0 })
              }
              host.shells.started(s.id, start, at)
            }
          }
          const task = a.stops.get(id)
          if (task !== undefined) {
            a.stops.delete(id)
            a.work.delete(task)
            host.shells.stopped(s.id, task, at)
          }
        }
        return
      }
    }
    if (o.type === 'attachment') {
      const att = obj(o.attachment)
      if (att && att.type === 'structured_output') {
        setReport(a, keep(asText(att.data), REPORT_MAX))
        a.lastWord = 'report'
        if (!tail) a.activity = null
        return
      }
      if (att && att.hookEvent === 'SubagentStop') {
        if (!tail) a.turnOver = true
        return
      }
    }
    const blocks = notificationsIn(o)
    if (blocks === null) return
    const ends: TaskEnd[] = []
    for (const b of blocks) {
      try {
        const e = host.readTaskEnd(b)
        if (e && typeof e === 'object') ends.push(e)
      } catch { /* nothing */ }
    }
    if (ends.length === 0) return
    if (a.lastWord === 'text') a.lastWord = 'working'
    if (tail) return
    for (const e of ends) {
      if (e.waiting === true || typeof e.taskId !== 'string') continue
      a.work.delete(e.taskId)
      if (e.taskId.startsWith('b')) host.shells.notified(s.id, e, ts ?? now())
    }
    a.turnOver = false
    if (afterWord) {
      a.waitSaidAt = null
      a.notReported = false
    }
  }

  function startedWork(a: A, tur: Record<string, unknown>, at: number): void {
    if (isSafeId(tur.backgroundTaskId)) {
      a.work.set(tur.backgroundTaskId as string, { kind: 'command', startedAt: at, until: 0 })
      return
    }
    const launched = tur.status === 'async_launched' || tur.status === 'remote_launched'
    if (!launched && (finite(tur.timeoutMs) || typeof tur.persistent === 'boolean') && isSafeId(tur.taskId)) {
      const until = tur.persistent === true ? Infinity : finite(tur.timeoutMs) ? at + tur.timeoutMs : 0
      a.work.set(tur.taskId as string, { kind: 'command', startedAt: at, until })
      return
    }
    if (launched) {
      const id = isSafeId(tur.agentId) ? tur.agentId as string : isSafeId(tur.taskId) ? tur.taskId as string : null
      if (id !== null) a.work.set(id, { kind: 'agent' })
    }
  }

  // ------------------------------------------------------------ task notifications

  function notification(s: S, end: TaskEnd, at: number): void {
    const e = obj(end)
    if (!e || typeof e.taskId !== 'string') return
    const taskId = e.taskId
    const t = finite(at) ? at : now()
    const toolUseId = typeof e.toolUseId === 'string' && e.toolUseId !== '' ? e.toolUseId : null
    const durationMs = finite(e.durationMs) ? e.durationMs : null
    if (taskId.startsWith('w')) {
      const old = s.oldTasks.get(taskId)
      let w: W | undefined
      const runId = s.taskToRun.get(taskId)
      if (runId !== undefined) w = s.workflows.get(runId)
      if (!w && old) {
        // The late end of a call the run was started again from: only that call ends.
        const status = endOf(e.status)
        closeCall(s, toolUseId ?? old.toolUseId, status, t, durationMs)
        return
      }
      if (!w && toolUseId !== null) {
        for (const x of s.workflows.values()) if (x.toolUseId === toolUseId) { w = x; break }
      }
      if (!w) return
      if (toolUseId !== null && w.toolUseId !== null && toolUseId !== w.toolUseId) {
        closeCall(s, toolUseId, endOf(e.status), t, durationMs)
        return
      }
      rememberTask(s, w, taskId)
      if (finite(e.tokens)) w.rTokens = e.tokens
      if (finite(e.toolUses)) w.rToolUses = e.toolUses
      if (finite(e.agentCount)) w.rAgentCount = e.agentCount
      if (durationMs !== null) w.endedAt = w.startedAt + durationMs
      touchW(s, w, false)
      endWorkflow(s, w, endOf(e.status), t)
      return
    }
    if (taskId.startsWith('b')) {
      host.shells.notified(s.id, end, t)
      return
    }
    if (!isAgentId(taskId)) return
    const a = agent(s, taskId, durationMs !== null ? t - durationMs : t)
    if (a.toolUseId === null && toolUseId !== null) a.toolUseId = toolUseId
    const status = endOf(e.status)
    if (status === 'done' && onlyWaits(s, a, e, t)) return
    if (finite(e.tokens)) a.tokens = e.tokens
    if (finite(e.toolUses)) a.reportedToolUses = e.toolUses
    const wh = where(s)
    if (status === 'done' && !quiet()) reportOnce(s, wh, a)
    if (status === 'done' && !a.reportFromFile) {
      a.result = a.lastText ?? keep(e.result, REPORT_MAX) ?? keep(e.summary, REPORT_MAX) ?? a.result
    }
    if (status !== 'done') {
      const sm = keep(e.summary, REPORT_MAX)
      if (sm !== null) a.result = sm
    }
    touchA(s, a, false)
    endAgent(s, a, status, durationMs !== null ? a.startedAt + durationMs : t, true)
  }

  /** A `completed` notification that may only be a wait: true when it is only that (and applied). */
  function onlyWaits(s: S, a: A, e: Record<string, unknown>, t: number): boolean {
    if (e.waiting === false) {
      a.work.clear()
      awake(a)
      return false
    }
    const wh = where(s)
    if (!quiet()) readUpToNow(s, wh, a)
    if (a.lastWord === 'report') return false
    if (e.waiting !== true && (quiet() || !waitsBy(a, false))) return false
    if (a.status === 'stopped' || a.status === 'error') return true
    if (a.status === 'done') worksAgain(s, a, t, true)
    a.waitSaidAt = a.waitSaidAt !== null ? Math.max(a.waitSaidAt, t) : t
    a.notReported = typeof e.result === 'string' && e.result.includes('has not reported yet')
    a.turnOver = true
    recheck(a)
    a.waited = true
    touchA(s, a, false)
    return true
  }

  // ------------------------------------------------------------ links

  function applyLink(s: S, l: Record<string, unknown>): void {
    const ts = finite(l.ts) ? l.ts : now()
    switch (l.kind) {
      case 'agent': {
        if (!isAgentId(l.agentId)) return
        const known = s.agents.has(l.agentId as string)
        const a = agent(s, l.agentId as string, ts)
        const toolUseId = str(l.toolUseId)
        if (a.toolUseId === null && toolUseId !== null) a.toolUseId = toolUseId
        if (a.label === null) a.label = keep(l.label, LABEL_MAX)
        if (a.type === null) a.type = keep(l.type, LABEL_MAX)
        if (a.model === null) a.model = keep(l.model, LABEL_MAX)
        a.background = l.background === true
        const report = obj(l.report)
        if (a.background && !report && toolUseId !== null) s.bgCalls.add(toolUseId)
        if (ts < a.startedAt) a.startedAt = ts
        if (report) {
          if (finite(report.tokens)) a.tokens = report.tokens
          if (finite(report.toolUses)) a.reportedToolUses = report.toolUses
          const r = keep(report.result, REPORT_MAX)
          if (r !== null) a.result = r
          const end = finite(report.durationMs) ? a.startedAt + report.durationMs : ts
          touchA(s, a, false)
          endAgent(s, a, 'done', end, true)
        } else {
          touchA(s, a, !known)
        }
        return
      }
      case 'workflow': {
        if (!isRunId(l.runId)) return
        const runId = l.runId as string
        const w = workflow(s, runId, ts)
        const toolUseId = str(l.toolUseId)
        if (toolUseId !== null) s.bgCalls.add(toolUseId)
        if (ts < w.restartAt) return // an older call, replayed: the run was started again since
        if (w.toolUseId !== null && toolUseId !== null && w.toolUseId !== toolUseId) startAgain(s, w, toolUseId, ts)
        if (w.toolUseId === null) w.toolUseId = toolUseId
        if (isSafeId(l.taskId)) rememberTask(s, w, l.taskId)
        const name = keep(l.name, LONGEST_NAME)
        if (name !== null) w.name = name
        if (w.summary === null) w.summary = keep(l.summary, SUMMARY_MAX)
        if (w.phases.length === 0 && Array.isArray(l.phases) && l.phases.length > 0) w.phases = phasesOf(l.phases, false)
        if (ts < w.startedAt) w.startedAt = ts
        touchW(s, w, false)
        return
      }
      case 'resume': {
        if (typeof l.agentId !== 'string') return
        const a = s.agents.get(l.agentId)
        if (!a) return
        if (a.status !== 'running') worksAgain(s, a, ts, false)
        else {
          awake(a)
          recheck(a)
          touchA(s, a, false)
        }
        return
      }
      case 'stop': {
        if (typeof l.taskId !== 'string') return
        const runId = s.taskToRun.get(l.taskId)
        const w = runId !== undefined ? s.workflows.get(runId) : undefined
        if (w && w.status === 'running') endWorkflow(s, w, 'stopped', ts)
        const a = s.agents.get(l.taskId)
        if (a && a.status === 'running') endAgent(s, a, 'stopped', ts, true)
        host.shells.stopped(s.id, l.taskId, ts)
        return
      }
      case 'shell': {
        host.shells.started(s.id, {
          taskId: l.taskId as string,
          toolUseId: typeof l.toolUseId === 'string' ? l.toolUseId : null,
          monitor: l.monitor === true,
          command: typeof l.command === 'string' ? l.command : null,
          description: typeof l.description === 'string' ? l.description : null,
          until: typeof l.until === 'number' ? l.until : 0,
          output: typeof l.output === 'string' ? l.output : null,
        }, ts)
        return
      }
      case 'failed': {
        const toolUseId = str(l.toolUseId)
        if (toolUseId === null) return
        s.failedCalls.add(toolUseId)
        for (const a of s.agents.values()) {
          if (a.toolUseId === toolUseId && a.status === 'running') endAgent(s, a, 'stopped', ts, true)
        }
        return
      }
      case 'end': {
        notification(s, l as unknown as TaskEnd, ts)
        return
      }
    }
  }

  function phasesOf(list: unknown[], cutThem: boolean): PipelineStage[] {
    const out: PipelineStage[] = []
    for (const p of list) {
      const o = obj(p)
      if (!o || typeof o.title !== 'string' || o.title.trim() === '') continue
      const title = cutThem ? cut(o.title, PHASE_TITLE_MAX) : o.title
      if (title === null) continue
      const detail = typeof o.detail === 'string' && o.detail.trim() !== ''
        ? (cutThem ? cut(o.detail, PHASE_DETAIL_MAX) : o.detail)
        : null
      out.push({ title, detail })
    }
    return out
  }

  function startAgain(s: S, w: W, toolUseId: string, ts: number): void {
    const oldCall = w.toolUseId
    closeCall(s, oldCall, 'stopped', ts, null)
    if (w.taskId !== null) {
      s.taskToRun.delete(w.taskId)
      s.oldTasks.set(w.taskId, { runId: w.id, toolUseId: oldCall })
    }
    w.taskId = null
    w.toolUseId = toolUseId
    w.startedAt = ts
    w.status = 'running'
    w.endedAt = null
    w.rTokens = null
    w.rToolUses = null
    w.rAgentCount = null
    w.restartAt = Math.max(w.restartAt, ts)
    w.folderSeen = null
    touchW(s, w, true)
  }

  // ------------------------------------------------------------ the folders

  /** Reads a meta file once: 'retry' when it can't be read yet. */
  function readMeta(s: S, wh: Where, p: string, runId: string | null): 'ok' | 'retry' {
    if (s.readMetas.has(p)) return 'ok'
    const m = /^agent-(.+)\.meta\.json$/.exec(path.basename(p))
    if (!m || !isAgentId(m[1])) return 'ok'
    const id = m[1]!
    const st = fileStat(p, wh.sub)
    if (!st) return 'ok'
    const text = readSmall(p, wh.sub, SMALL_FILE_MAX)
    if (text === null) return 'retry'
    let j: unknown
    try {
      j = JSON.parse(text)
    } catch {
      return 'retry'
    }
    s.readMetas.add(p)
    const o = obj(j)
    if (!o) return 'ok'
    const known = s.agents.has(id)
    const a = agent(s, id, st.mtime)
    if (st.mtime < a.startedAt) a.startedAt = st.mtime
    const file = p.slice(0, -'.meta.json'.length) + '.jsonl'
    if (a.file !== file) {
      a.file = file
      a.offset = null
    }
    if (a.label === null) a.label = keep(o.description, LABEL_MAX)
    const type = keep(o.agentType, LABEL_MAX)
    if (type !== null) a.type = type
    if (a.toolUseId === null) a.toolUseId = str(o.toolUseId)
    if (a.parentAgentId === null && isSafeId(o.parentAgentId)) a.parentAgentId = o.parentAgentId as string
    if (a.phase === null) a.phase = keep(o.workflowPhase, LABEL_MAX)
    if (a.model === null && typeof o.model === 'string' && o.model !== 'inherit') a.model = keep(o.model, LABEL_MAX)
    if (runId !== null) {
      a.workflowId = runId
      workflow(s, runId, st.mtime)
    }
    if (a.toolUseId !== null && s.failedCalls.has(a.toolUseId) && a.status === 'running') {
      endAgent(s, a, 'stopped', fileTime(wh, a) ?? st.mtime, true)
    } else {
      touchA(s, a, !known)
    }
    return 'ok'
  }

  function readMetasIn(s: S, wh: Where, dir: string, runId: string | null): boolean {
    let ok = true
    for (const name of readFolder(dir) ?? []) {
      const m = /^agent-(.+)\.meta\.json$/.exec(name)
      if (!m || !isAgentId(m[1])) continue
      if (readMeta(s, wh, path.join(dir, name), runId) === 'retry') ok = false
    }
    return ok
  }

  function followJournal(s: S, wh: Where, w: W, dir: string): void {
    const jp = path.join(dir, 'journal.jsonl')
    const st = fileStat(jp, wh.sub)
    if (!st) return
    w.jTime = st.mtime
    if (st.size < w.jOffset) {
      w.jOffset = 0
      w.jLines = { skip: false }
    }
    if (st.size <= w.jOffset) return
    const buf = readRange(jp, wh.sub, w.jOffset, Math.min(st.size - w.jOffset, JOURNAL_MAX))
    if (!buf) return
    const { lines, used } = takeLines(buf, w.jLines, JOURNAL_MAX)
    w.jOffset += used
    for (const line of lines) {
      const o = parseLine(line)
      if (o) journalLine(s, wh, w, o, st.mtime)
    }
  }

  function journalLine(s: S, wh: Where, w: W, o: Record<string, unknown>, jt: number): void {
    if (!isAgentId(o.agentId)) return
    const id = o.agentId as string
    const known = s.agents.has(id)
    const a = agent(s, id, jt)
    if (a.workflowId !== w.id) {
      a.workflowId = w.id
      if (a.offset === null) a.file = null
    }
    if (a.phase === null) a.phase = keep(o.phase, LABEL_MAX)
    const label = keep(o.label, LABEL_MAX)
    if (label !== null) a.label = label
    if (a.type === null) a.type = 'workflow-subagent'
    if (o.type === 'started') {
      if (typeof o.key === 'string') {
        const tries = w.steps.get(o.key) ?? []
        if (!tries.includes(id)) {
          const prevId = tries.length > 0 ? tries[tries.length - 1]! : null
          tries.push(id)
          w.steps.set(o.key, tries)
          const prev = prevId !== null ? s.agents.get(prevId) : undefined
          if (prev && !prev.superseded) {
            prev.superseded = true
            if (!(prev.status !== 'running' && prev.word)) endAgent(s, prev, 'stopped', jt, true)
            touchA(s, prev, true)
          }
        }
      }
      touchA(s, a, !known)
      return
    }
    if (o.type === 'result' || o.type === 'failed') {
      const done = o.type === 'result'
      const text = keep(asText(done ? o.result : (o.error ?? o.reason)), REPORT_MAX)
      if (text !== null) a.result = text
      findFile(s, wh, a)
      const ft = a.file !== null ? fileStat(a.file, wh.sub)?.mtime ?? null : null
      touchA(s, a, false)
      endAgent(s, a, done ? 'done' : 'error', ft ?? jt, true)
      return
    }
    touchA(s, a, !known)
  }

  function readSummary(s: S, p: string, runId: string, mtime: number, root: string): 'ok' | 'retry' {
    const w0 = s.workflows.get(runId)
    if (w0 && mtime < w0.restartAt) return 'ok'
    const text = readSmall(p, root, SUMMARY_FILE_MAX)
    if (text === null) return 'retry'
    let j: unknown
    try {
      j = JSON.parse(text)
    } catch {
      return 'retry'
    }
    const o = obj(j)
    if (!o) return 'ok'
    const w = workflow(s, runId, finite(o.startTime) ? o.startTime : mtime)
    if (finite(o.startTime)) w.startedAt = o.startTime
    const name = keep(o.workflowName, LONGEST_NAME)
    if (name !== null) w.name = name
    const summary = keep(o.summary, SUMMARY_MAX)
    if (summary !== null) w.summary = summary
    if (isSafeId(o.taskId)) rememberTask(s, w, o.taskId)
    if (Array.isArray(o.phases) && o.phases.length > 0) w.phases = phasesOf(o.phases, true)
    if (finite(o.totalTokens)) w.rTokens = o.totalTokens
    if (finite(o.totalToolCalls)) w.rToolUses = o.totalToolCalls
    if (finite(o.agentCount)) w.rAgentCount = o.agentCount
    if (finite(o.durationMs)) w.endedAt = w.startedAt + o.durationMs
    touchW(s, w, false)
    if (Array.isArray(o.workflowProgress)) {
      for (const entry of o.workflowProgress) {
        const e = obj(entry)
        if (!e || e.type !== 'workflow_agent' || !isAgentId(e.agentId)) continue
        const id = e.agentId as string
        const known = s.agents.has(id)
        const a = agent(s, id, finite(e.startedAt) ? e.startedAt : w.startedAt)
        a.workflowId = runId
        if (a.phase === null) a.phase = keep(e.phaseTitle, LABEL_MAX)
        if (a.label === null) a.label = keep(e.label, LABEL_MAX)
        if (a.type === null) a.type = 'workflow-subagent'
        if (a.model === null) a.model = keep(e.model, LABEL_MAX)
        if (finite(e.startedAt)) a.startedAt = e.startedAt
        if (finite(e.tokens)) a.tokens = e.tokens
        if (finite(e.toolCalls)) a.reportedToolUses = e.toolCalls
        if (a.result === null) a.result = keep(e.resultPreview, REPORT_MAX)
        touchA(s, a, !known)
        const st = readWord(e.state)
        if (st && !st.going) {
          const at = finite(e.durationMs) ? a.startedAt + e.durationMs : (w.endedAt ?? now())
          endAgent(s, a, st.ended, at, true)
        }
      }
    }
    const word = readWord(o.status)
    if (word && word.going) {
      touchW(s, w, false)
    } else {
      endWorkflow(s, w, word ? word.ended : 'stopped', w.endedAt ?? now())
    }
    return 'ok'
  }

  /** A look at a session's folders. */
  function look(s: S, wh: Where, following: boolean): void {
    const sub = wh.sub
    // 1. Meta files.
    const subTime = dirTime(sub)
    if (subTime !== null && subTime !== s.subSeen) {
      s.subSeen = subTime
      if (!readMetasIn(s, wh, sub, null)) s.subSeen = NaN
    }
    sendUrgent(s)
    // 2. Runs.
    const runsDir = path.join(sub, 'workflows')
    const runsTime = dirTime(runsDir)
    if (runsTime !== null && runsTime !== s.runsSeen) {
      s.runsSeen = runsTime
      for (const name of readFolder(runsDir) ?? []) {
        if (!isRunId(name)) continue
        const t = dirTime(path.join(runsDir, name))
        if (t === null) continue
        if (!s.workflows.has(name)) newWorkflow(s, name, t)
      }
    }
    sendUrgent(s)
    // 3. Each workflow's folder.
    for (const w of [...s.workflows.values()]) {
      if (w.readOnce && w.status !== 'running') continue
      const dir = path.join(runsDir, w.id)
      const t = dirTime(dir)
      if (t === null) continue
      w.folderTime = t
      if (t !== w.folderSeen) {
        w.folderSeen = t
        w.readOnce = true
        if (!readMetasIn(s, wh, dir, w.id)) w.folderSeen = NaN
      }
      followJournal(s, wh, w, dir)
      sendUrgent(s)
    }
    // 4. Run summaries.
    const sumTime = dirTime(wh.sum)
    if (sumTime !== null && sumTime !== s.sumSeen) {
      s.sumSeen = sumTime
      let ok = true
      for (const name of readFolder(wh.sum) ?? []) {
        const m = /^(.+)\.json$/.exec(name)
        if (!m || !isRunId(m[1])) continue
        const p = path.join(wh.sum, name)
        const st = fileStat(p, wh.sum)
        if (!st) continue
        if (s.sumFiles.get(name) === st.mtime) continue
        if (readSummary(s, p, m[1]!, st.mtime, wh.sum) === 'retry') ok = false
        else s.sumFiles.set(name, st.mtime)
      }
      if (!ok) s.sumSeen = NaN
    }
    sendUrgent(s)
    // 5. Running agents.
    for (const a of [...s.agents.values()]) {
      if (a.status !== 'running') continue
      findFile(s, wh, a)
      if (wh.live && following) follow(s, wh, a)
      if (a.lastWord === 'report' && (a.waited || a.waitSaidAt !== null)) {
        endAgent(s, a, 'done', fileTime(wh, a) ?? a.lastActivityAt, false)
        continue
      }
      recheck(a)
      settleAgent(s, wh, a, false)
      if (a.status === 'running') touchA(s, a, false)
      sendUrgent(s)
    }
    // 6. Running workflows.
    for (const w of [...s.workflows.values()]) {
      if (w.status === 'running') settleWorkflow(s, wh, w)
      sendUrgent(s)
    }
    // 7. Commands.
    host.shells.settle(s.id, wh.live)
    // Change 3: each waiting agent whose work is still going (as the shells piece now has it) remembers this look.
    if (wh.live) {
      const t = now()
      let going: Set<string> | null = null
      for (const a of s.agents.values()) {
        if (!waits(a) || a.work.size === 0) continue
        going ??= commandsGoing(s)
        if (workGoing(s, a, going)) a.workSeenAt = t
      }
    }
  }

  // ------------------------------------------------------------ ends nobody announces

  function settleAgent(s: S, wh: Where, a: A, gone: boolean): void {
    if (a.status !== 'running') return
    const t = now()
    const ft = fileTime(wh, a)
    const lastWrite = Math.max(ft ?? a.lastActivityAt, a.lastHookAt ?? -Infinity)
    const still = t - lastWrite
    const apiError = a.lastWord === 'apiError'
    const threshold = wh.blocked ? QUIET_BLOCKED_MS : apiError ? QUIET_API_ERROR_MS : wh.live ? QUIET_LIVE_MS : QUIET_ENDED_MS
    if (!gone && still < threshold) return
    if (!gone && !wh.blocked && !apiError && a.lastCheckAt !== null && t - a.lastCheckAt < RETEST_MS) return
    a.lastCheckAt = t
    if (a.lastWord === null && a.file !== null) readTail(s, wh, a)
    const cutOff = wh.blocked || a.lastWord === 'apiError'
    if (!gone && !cutOff && wh.live && still < ON_TOOL_MAX_MS && (a.lastWord === 'tool' || a.lastWord === 'working')) return
    const waiting = waits(a)
    if (!gone && wh.live && waiting) {
      // Change 3: never capped while any of its work is still going; else the later deadline.
      if (workGoing(s, a, commandsGoing(s))) return
      const deadline = Math.max(lastWrite + capOf(a, lastWrite), a.workSeenAt !== null ? a.workSeenAt + WAIT_CAP_MS : -Infinity)
      if (t < deadline) return
    }
    const status = guessStatus(a)
    const why = gone ? 'its claude process is gone'
      : waiting && wh.live ? 'waited past its cap on background work'
      : waiting ? 'its session ended while it waited'
      : a.lastWord === 'apiError' ? 'an API error cut it off'
      : wh.blocked ? 'its session is blocked'
      : 'its file went quiet'
    endAgent(s, a, status, ft ?? a.lastActivityAt, false)
    logOnce(`quiet|${s.id}|${a.id}|${why}`, `agent ended ${status}: ${why}:`, a.id, 'in', s.id, `(last write ${Math.round(still / ONE_MINUTE)} min ago)`)
  }

  /** Change 3: the task ids of the session's commands the shells piece has `in_flight`. */
  function commandsGoing(s: S): Set<string> {
    const ids = new Set<string>()
    let list: ReturnType<BoardHost['shells']['list']> = []
    try {
      list = host.shells.list(s.id)
    } catch { /* none */ }
    for (const c of Array.isArray(list) ? list : []) {
      if (c && c.progress === 'in_flight' && typeof c.ref === 'string') ids.add(c.ref)
    }
    return ids
  }

  /** Change 3: any of its outstanding work still going: a command `in_flight` in the shells piece, or its own agent `running` here. */
  function workGoing(s: S, a: A, commands: Set<string>): boolean {
    for (const [id, w] of a.work) {
      if (w.kind === 'command' ? commands.has(id) : s.agents.get(id)?.status === 'running') return true
    }
    return false
  }

  function capOf(a: A, lastWrite: number): number {
    let cap = WAIT_CAP_MS
    for (const w of a.work.values()) {
      if (w.kind !== 'command' || !(w.until > 0) || w.until <= lastWrite) continue
      cap = Math.max(cap, w.until - lastWrite + WAIT_MONITOR_EXTRA_MS)
    }
    return Math.min(cap, WAIT_CAP_MAX_MS)
  }

  function settleWorkflow(s: S, wh: Where, w: W): void {
    let last = w.startedAt
    for (const a of s.agents.values()) {
      if (a.workflowId !== w.id) continue
      if (a.status === 'running') return
      last = Math.max(last, a.endedAt ?? a.lastActivityAt)
    }
    if (w.jTime !== null) last = Math.max(last, w.jTime)
    if (w.folderTime !== null) last = Math.max(last, w.folderTime)
    const still = wh.live ? WORKFLOW_STILL_LIVE_MS : WORKFLOW_STILL_ENDED_MS
    if (now() - last >= still) endWorkflow(s, w, 'stopped', last)
  }

  // ------------------------------------------------------------ the calls

  function validAgentId(id: string): boolean {
    return isAgentId(id)
  }

  function applyLinks(sessionId: string, links: WorkerLink[], quietly = false): void {
    if (typeof sessionId !== 'string' || !Array.isArray(links) || links.length === 0) return
    const s = session(sessionId)
    withQuiet(quietly === true, () => {
      for (const l of links) {
        const o = obj(l)
        if (!o) continue
        try {
          applyLink(s, o)
        } catch { /* what can't be read is not there */ }
        sendUrgent(s)
      }
      finish(s)
    })
  }

  function hookActivity(sessionId: string, agentId: string, agentType: unknown, tool: string, summary: string): void {
    if (typeof sessionId !== 'string' || !isSafeId(agentId)) return
    const s = session(sessionId)
    try {
      let a = s.agents.get(agentId)
      if (!a) {
        const wh = where(s)
        const meta = wh ? metaFileIn(wh.sub, agentId) : null
        if (wh && meta) readMeta(s, wh, meta.path, meta.runId)
        a = s.agents.get(agentId)
        if (!a && meta && wh) a = newAgent(s, agentId, now())
        if (!a) {
          logOnce(`hook|${sessionId}|${agentId}`, 'agent hook not counted: no meta file for', agentId, 'in', sessionId, '(a helper of Claude Code, or its file is still to come)')
          return
        }
      }
      const t = now()
      const type = keep(agentType, LABEL_MAX)
      if (a.type === null && type !== null) a.type = type
      if (a.status !== 'running') worksAgain(s, a, t, false)
      awake(a)
      recheck(a)
      const toolName = typeof tool === 'string' ? tool : ''
      const sum = typeof summary === 'string' ? summary.trim() : ''
      a.activity = keep(sum === '' || sum === toolName ? toolName : `${toolName}: ${sum}`, ACTIVITY_MAX)
      a.lastHookAt = t
      a.lastActivityAt = t
      a.hooks++
      a.lastWord = 'tool'
      touchA(s, a, false)
    } catch { /* nothing */ }
    finish(s)
  }

  function hookSubagentStop(sessionId: string, agentId: string, last: unknown, tasks?: unknown): void {
    if (typeof sessionId !== 'string' || !isSafeId(agentId)) return
    const s = session(sessionId)
    const t = now()
    try {
      host.shells.listed(sessionId, tasks, t)
      const a = s.agents.get(agentId)
      if (a && a.status === 'running') {
        readUpToNow(s, where(s), a)
        if (typeof last === 'string' && last.trim() !== '') a.lastText = keep(last, REPORT_MAX)
        if (a.lastWord !== 'report') a.lastWord = 'text'
        a.turnOver = true
        listEnds(a, listNames(tasks), t)
        recheck(a)
        if (waits(a)) touchA(s, a, false)
        else endAgent(s, a, 'done', t, true)
      }
    } catch { /* nothing */ }
    finish(s)
  }

  function hookToolDone(sessionId: string, agentId: string): void {
    const s = sessions.get(sessionId)
    const a = s && typeof agentId === 'string' ? s.agents.get(agentId) : undefined
    if (!a) return
    const t = now()
    a.lastActivityAt = t
    a.lastHookAt = t
    if (a.lastWord === 'tool') a.lastWord = 'working'
  }

  function hookLaunched(sessionId: string, toolUseId: string, response: any): void {
    if (typeof sessionId !== 'string' || typeof toolUseId !== 'string' || toolUseId === '') return
    const r = obj(response)
    if (r && (r.status === 'async_launched' || r.status === 'remote_launched')) session(sessionId).bgCalls.add(toolUseId)
  }

  function launchedInBackground(sessionId: string, toolUseId: string): boolean {
    const s = sessions.get(sessionId)
    return !!s && typeof toolUseId === 'string' && s.bgCalls.has(toolUseId)
  }

  function hookStop(sessionId: string, tasks: unknown): void {
    if (!Array.isArray(tasks) || typeof sessionId !== 'string') return
    const s = session(sessionId)
    const t = now()
    try {
      host.shells.listed(sessionId, tasks, t)
      const names = listNames(tasks) ?? new Set<string>()
      const wh = where(s)
      for (const a of [...s.agents.values()]) {
        sendUrgent(s) // what the agent before changed: urgent goes now
        if (a.status !== 'running') continue
        readUpToNow(s, wh, a)
        listEnds(a, names, t)
        const before = a.activity
        recheck(a)
        if (waits(a) || a.activity !== before) touchA(s, a, false)
        if (waits(a) || names.has(a.id) || !a.background || a.workflowId !== null || a.parentAgentId !== null) continue
        if (t - a.startedAt < STOP_GRACE_MS) continue
        const status = guessStatus(a)
        endAgent(s, a, status, (wh ? fileTime(wh, a) : a.fileMtime) ?? a.lastActivityAt, false)
        logOnce(`stop|${sessionId}|${a.id}`, "agent ended: the main turn's Stop no longer lists", a.id, 'in', sessionId)
      }
      for (const entry of tasks) {
        sendUrgent(s) // what the entry before changed: urgent goes now
        const e = obj(entry)
        if (!e || typeof e.id !== 'string') continue
        const word = readWord(e.status)
        if (!word) continue
        if ((e.type === 'subagent' || e.type === 'local_agent') && isAgentId(e.id)) {
          let a = s.agents.get(e.id)
          if (!a) {
            if (!word.going) continue
            a = newAgent(s, e.id, t)
          }
          if (a.label === null) a.label = keep(e.description, LABEL_MAX)
          if (a.type === null) a.type = keep(e.agent_type, LABEL_MAX)
          if (!word.going) {
            if (word.ended === 'done' && waits(a)) continue
            endAgent(s, a, word.ended, t, true)
          } else if (a.status !== 'running') {
            worksAgain(s, a, t, false)
          } else {
            touchA(s, a, false)
          }
        } else if (e.type === 'workflow' || e.type === 'local_workflow') {
          const runId = s.taskToRun.get(e.id)
          const w = runId !== undefined ? s.workflows.get(runId) : undefined
          if (w && w.status === 'running' && !word.going) endWorkflow(s, w, word.ended, t)
        }
      }
    } catch { /* nothing */ }
    finish(s)
  }

  function sdkTask(sessionId: string, message: any): void {
    const m = obj(message)
    if (typeof sessionId !== 'string' || !m || !isSafeId(m.task_id)) return
    const s = session(sessionId)
    const taskId = m.task_id as string
    const t = now()
    try {
      switch (m.subtype) {
        case 'task_started': {
          if (m.task_type !== undefined && m.task_type !== 'local_agent') break
          const known = s.agents.has(taskId)
          const a = agent(s, taskId, t)
          if (a.toolUseId === null) a.toolUseId = str(m.tool_use_id)
          if (a.label === null) a.label = keep(m.description, LABEL_MAX)
          if (a.type === null) a.type = keep(m.subagent_type, LABEL_MAX)
          a.background = m.is_backgrounded !== false
          if (a.parentAgentId === null && typeof m.parent_task_id === 'string' && s.agents.has(m.parent_task_id)) a.parentAgentId = m.parent_task_id
          if (a.status !== 'running') worksAgain(s, a, t, false)
          else touchA(s, a, !known)
          break
        }
        case 'task_progress': {
          const a = s.agents.get(taskId)
          if (!a) break
          const u = obj(m.usage)
          if (u && finite(u.total_tokens)) a.tokens = u.total_tokens
          if (u && finite(u.tool_uses)) a.reportedToolUses = u.tool_uses
          a.lastActivityAt = t
          if (a.lastHookAt === null || t - a.lastHookAt > SDK_HOOK_HOLD_MS) {
            const act = keep(m.summary, ACTIVITY_MAX) ?? (typeof m.last_tool_name === 'string' ? keep(m.last_tool_name, ACTIVITY_MAX) : null)
            if (act !== null) a.activity = act
          }
          touchA(s, a, false)
          break
        }
        case 'task_updated': {
          const patch = obj(m.patch)
          const word = readWord(patch?.status)
          if (!word || word.going) break
          const at = patch && finite(patch.end_time) ? patch.end_time : t
          const a = s.agents.get(taskId)
          if (a) {
            let hold = false
            if (word.ended === 'done') {
              readUpToNow(s, where(s), a)
              recheck(a)
              hold = waits(a)
              if (hold) touchA(s, a, false)
            }
            if (!hold) endAgent(s, a, word.ended, at, true)
          }
          const runId = s.taskToRun.get(taskId)
          const w = runId !== undefined ? s.workflows.get(runId) : undefined
          if (w) endWorkflow(s, w, word.ended, at)
          host.shells.ended(sessionId, taskId, word.ended, at)
          break
        }
        case 'task_notification': {
          const u = obj(m.usage)
          const summary = typeof m.summary === 'string' ? m.summary : null
          let waiting: boolean | null = null
          try {
            const w = host.readWaitingWords(summary, null)
            waiting = typeof w === 'boolean' ? w : null
          } catch { /* nothing */ }
          const end: TaskEnd = {
            taskId,
            toolUseId: typeof m.tool_use_id === 'string' ? m.tool_use_id : null,
            status: m.status as string,
            summary,
            result: null,
            tokens: u && finite(u.total_tokens) ? u.total_tokens : null,
            toolUses: u && finite(u.tool_uses) ? u.tool_uses : null,
            durationMs: u && finite(u.duration_ms) ? u.duration_ms : null,
            agentCount: null,
            agentsError: null,
            waiting,
          }
          notification(s, end, t)
          break
        }
      }
    } catch { /* nothing */ }
    finish(s)
  }

  function endSessionAgents(sessionId: string): void {
    const s = sessions.get(sessionId)
    if (!s) return
    let wh: Where | null = null
    try {
      wh = where(s)
    } catch { /* nothing */ }
    if (!wh) return
    try {
      look(s, wh, false)
      for (const a of [...s.agents.values()]) {
        if (a.status !== 'running') continue
        readUpToNow(s, wh, a)
        settleAgent(s, wh, a, true)
      }
      const t = now()
      for (const w of [...s.workflows.values()]) if (w.status === 'running') endWorkflow(s, w, 'stopped', t)
      host.shells.gone(sessionId)
    } catch (err) {
      logNow('agents end failed', sessionId, err)
    }
    finish(s)
  }

  function pollAgents(): void {
    let list: LiveSession[] = []
    try {
      list = host.listSessions()
    } catch {
      return
    }
    if (!Array.isArray(list)) return
    const t = now()
    for (const sess of list) {
      const id = sess?.id
      if (typeof id !== 'string') continue
      try {
        const going = sess.state === 'working' || sess.state === 'needs_you' || sess.state === 'starting'
        const recent = finite(sess.lastActivityAt) && t - sess.lastActivityAt < FRESH_SPAN_MS
        if (!going && !recent && !backgroundRunning(id) && !(host.shells.running(id) > 0)) continue
        const s = session(id)
        const wh = where(s)
        if (!wh) continue
        look(s, wh, true)
        finish(s)
      } catch (err) {
        logNow('agents scan failed', id, err)
      }
    }
  }

  function listAgents(sessionId: string): { workers: Worker[]; pipelines: Pipeline[]; processes: ReturnType<BoardHost['shells']['list']> } {
    let sess: LiveSession | undefined
    try {
      sess = host.getSession(sessionId)
    } catch { /* nothing */ }
    if (!sess) return { workers: [], pipelines: [], processes: [] }
    const live = sess.state !== 'ended'
    return withQuiet(!live, () => {
      const s = session(sessionId)
      try {
        host.ensureParsed(sess)
      } catch { /* nothing */ }
      const wh = where(s)
      try {
        if (!s.listed && wh) {
          s.listed = true
          look(s, wh, false)
        }
      } catch { /* nothing */ }
      const all = [...s.agents.values()].filter(a => !a.superseded)
        .sort((x, y) => y.startedAt - x.startedAt || y.seq - x.seq)
      const shown = [...all.slice(0, LIST_FIRST), ...all.slice(LIST_FIRST).filter(a => a.status === 'running')]
      for (const a of shown) {
        if (a.status === 'done' && a.workflowId === null && !a.reportFromFile) {
          try {
            const before = a.result
            reportOnce(s, wh, a)
            if (a.result !== before) touchA(s, a, false)
          } catch { /* nothing */ }
        }
      }
      finish(s)
      const workflows = [...s.workflows.values()].sort((x, y) => y.startedAt - x.startedAt || y.seq - x.seq)
      let shells: ReturnType<BoardHost['shells']['list']> = []
      try {
        shells = host.shells.list(sessionId)
      } catch { /* nothing */ }
      return { workers: shown.map(viewA), pipelines: workflows.map(w => viewW(s, w)), processes: shells }
    })
  }

  function agentsRunning(sessionId: string): number {
    return sessions.get(sessionId)?.published ?? 0
  }

  function backgroundRunning(sessionId: string): boolean {
    const s = sessions.get(sessionId)
    if (!s) return false
    if (s.published > 0) return true
    for (const w of s.workflows.values()) if (w.status === 'running') return true
    return false
  }

  function agentLabel(sessionId: string, agentId: string): string | null {
    if (typeof sessionId !== 'string' || !isSafeId(agentId)) return null
    const s = session(sessionId)
    let a = s.agents.get(agentId)
    if (!a || a.label === null) {
      try {
        const wh = where(s)
        const meta = wh ? metaFileIn(wh.sub, agentId) : null
        if (wh && meta) {
          readMeta(s, wh, meta.path, meta.runId)
          a = s.agents.get(agentId)
          finish(s)
        }
      } catch { /* nothing */ }
    }
    if (!a) return null
    return a.label ?? a.type ?? null
  }

  function agentOnBoard(sessionId: string, agentId: string): { workflowId: string | null; status: WorkerStatus; startedAt: number } | null {
    const a = sessions.get(sessionId)?.agents.get(agentId)
    return a ? { workflowId: a.workflowId, status: a.status, startedAt: a.startedAt } : null
  }

  return {
    validAgentId, applyLinks, hookActivity, hookSubagentStop, hookToolDone, hookLaunched,
    launchedInBackground, hookStop, sdkTask, endSessionAgents, pollAgents, listAgents,
    agentsRunning, backgroundRunning, agentLabel, agentOnBoard, quiet,
  }
}
