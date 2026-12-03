// A stand-in for the server: sessions the test makes, every call recorded, a clock the
// test moves and timers it fires by hand. Folders live under a mkdtemp folder.

import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { openBoard } from '../../../src/agents/board/board.ts'
import type { Roster, BoardHost, BoardMessage, Post, LiveSession, Worker, Pipeline, WorkerLink } from '../../../src/agents/board/board.ts'
import { openShells } from '../../../src/agents/shells/shells.ts'
import type { DetachedRun, ShellStart, ShellsHost, TaskFinish } from '../../../src/agents/shells/contract.ts'

export const T0 = Date.parse('2026-11-03T21:00:00.000Z')
export const SEC = 1000
export const MIN = 60 * SEC
export const HOUR = 60 * MIN

export const A1 = 'a0123456789abcdef'
export const A2 = 'a1111111111111111'
export const A3 = 'a2222222222222222'
export const A4 = 'a3333333333333333'
export const A5 = 'a4444444444444444'
export const RUN = 'wf_0a1b2c3d-4e5'
export const SECRET = 'sk-ant-api03-SECRETSECRET'

export function mask(text: string): string {
  return text.replace(/sk-ant-\S*/g, '•••')
}

export function shorten(text: string, max: number): string | null {
  if (typeof text !== 'string') return null
  return text.length <= max ? text : text.slice(0, max - 1) + '…'
}

export function structuredAsText(v: unknown): string | null {
  if (v === null || v === undefined) return null
  if (typeof v === 'string') return v
  if (typeof v === 'object' && !Array.isArray(v) && typeof (v as { summary?: unknown }).summary === 'string') {
    return (v as { summary: string }).summary
  }
  try {
    return JSON.stringify(v)
  } catch {
    return null
  }
}

export function readWaitingWords(summary: string | null, _note: string | null): boolean | null {
  if (typeof summary !== 'string') return null
  if (/is waiting on its own background work/.test(summary)) return true
  if (/\bfinished\b/.test(summary)) return false
  return null
}

function tag(text: string, name: string): string | null {
  const m = new RegExp(`<${name}>([\\s\\S]*?)</${name}>`).exec(text)
  return m ? m[1]!.trim() : null
}

function num(v: string | null): number | null {
  if (v === null) return null
  const n = Number(v)
  return Number.isFinite(n) ? n : null
}

export function readTaskEnd(text: string): TaskFinish | null {
  if (typeof text !== 'string' || !text.includes('<task-notification>')) return null
  const taskId = tag(text, 'task-id')
  if (!taskId) return null
  const status = tag(text, 'status')
  if (status === null) return null // a Monitor's event: no status, no end
  const summary = tag(text, 'summary')
  return {
    taskId,
    toolUseId: tag(text, 'tool-use-id'),
    status,
    summary,
    result: tag(text, 'result'),
    tokens: num(tag(text, 'subagent_tokens') ?? tag(text, 'total_tokens')),
    toolUses: num(tag(text, 'tool_uses')),
    durationMs: num(tag(text, 'duration_ms')),
    agentCount: num(tag(text, 'agent_count')),
    agentsError: null,
    waiting: readWaitingWords(summary, null),
  }
}

/** The text of a `<task-notification>` block. */
export function noteText(o: { taskId: string; toolUseId?: string; status?: string; summary?: string; result?: string; tokens?: number; toolUses?: number; durationMs?: number }): string {
  let t = `<task-notification>\n<task-id>${o.taskId}</task-id>\n`
  if (o.toolUseId) t += `<tool-use-id>${o.toolUseId}</tool-use-id>\n`
  if (o.status) t += `<status>${o.status}</status>\n`
  if (o.summary) t += `<summary>${o.summary}</summary>\n`
  if (o.result) t += `<result>${o.result}</result>\n`
  if (o.tokens !== undefined || o.toolUses !== undefined || o.durationMs !== undefined) {
    t += '<usage>'
    if (o.tokens !== undefined) t += `<subagent_tokens>${o.tokens}</subagent_tokens>\n`
    if (o.toolUses !== undefined) t += `<tool_uses>${o.toolUses}</tool_uses>\n`
    if (o.durationMs !== undefined) t += `<duration_ms>${o.durationMs}</duration_ms>`
    t += '</usage>\n'
  }
  return t + '</task-notification>'
}

export function end(o: Partial<TaskFinish> & { taskId: string }, ts: number): WorkerLink {
  return {
    kind: 'end', ts,
    taskId: o.taskId,
    toolUseId: o.toolUseId ?? null,
    status: o.status ?? 'completed',
    summary: o.summary ?? null,
    result: o.result ?? null,
    tokens: o.tokens ?? null,
    toolUses: o.toolUses ?? null,
    durationMs: o.durationMs ?? null,
    agentCount: o.agentCount ?? null,
    agentsError: o.agentsError ?? null,
    waiting: o.waiting !== undefined ? o.waiting : readWaitingWords(o.summary ?? null, null),
  }
}

export function agentLink(o: { agentId: string; toolUseId: string; ts: number; label?: string | null; type?: string | null; model?: string | null; background?: boolean; report?: { result: string | null; tokens: number | null; toolUses: number | null; durationMs: number | null } | null }): WorkerLink {
  return {
    kind: 'agent', ts: o.ts, toolUseId: o.toolUseId, agentId: o.agentId,
    label: o.label ?? null, type: o.type ?? null, model: o.model ?? null,
    background: o.background ?? true, report: o.report ?? null,
  }
}

export function workflowLink(o: { runId: string | null; toolUseId: string; ts: number; taskId?: string | null; name?: string | null; summary?: string | null; phases?: { title: string; detail: string | null }[] }): WorkerLink {
  return {
    kind: 'workflow', ts: o.ts, toolUseId: o.toolUseId, runId: o.runId, taskId: o.taskId ?? null,
    name: o.name ?? null, summary: o.summary ?? null, phases: o.phases ?? [],
  }
}

export type Logged = {
  sent: BoardMessage[]
  running: { sessionId: string; n: number }[]
  emitted: { sessionId: string; eventId: string }[]
  logs: unknown[][]
  finished: { ev: Post; end: unknown; at: number }[]
  recounts: string[]
  shellSent: DetachedRun[]
  counts: { sessionId: string; counts: unknown }[]
  parsed: string[]
}

export type Scene = {
  dir: string
  host: BoardHost
  board: Roster
  rec: Logged
  sessions: Map<string, LiveSession>
  clock: { now: number }
  timers: { fn: () => void; ms: number; at: number }[]
  /** Makes a session: its transcript in `<dir>/proj/<id>.jsonl`. */
  session(id: string, state?: string): LiveSession
  sub(id: string): string
  sums(id: string): string
  /** A tool event in the session's main transcript. */
  toolEvent(sessionId: string, id: string): Post
  fire(): void
  advance(ms: number): void
  agents(sessionId?: string): Worker[]
  workflows(sessionId?: string): Pipeline[]
  lastAgent(id: string): Worker | undefined
  lastWorkflow(id: string): Pipeline | undefined
  clear(): void
  done(): void
}

export function world(): Scene {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'board-test-'))
  const sessions = new Map<string, LiveSession>()
  const clock = { now: T0 }
  const timers: { fn: () => void; ms: number; at: number }[] = []
  const rec: Logged = { sent: [], running: [], emitted: [], logs: [], finished: [], recounts: [], shellSent: [], counts: [], parsed: [] }
  let board: Roster | null = null

  const shellsHost: ShellsHost = {
    sessionState: id => sessions.get(id)?.state ?? null,
    setCounts: (sessionId, counts) => { rec.counts.push({ sessionId, counts }) },
    send: m => { rec.shellSent.push(m.process) },
    quiet: () => (board ? board.quiet() : false),
    mask, shorten,
    now: () => clock.now,
    timer: (fn, ms) => { timers.push({ fn, ms, at: clock.now + ms }) },
  }
  const shells = openShells(shellsHost)
  const realRecount = shells.recount
  shells.recount = (id: string) => { rec.recounts.push(id); realRecount(id) }

  const host: BoardHost = {
    getSession: id => sessions.get(id),
    listSessions: () => [...sessions.values()],
    ensureParsed: s => { rec.parsed.push(s.id) },
    setAgentsRunning: (sessionId, n) => { rec.running.push({ sessionId, n }) },
    send: m => { rec.sent.push(JSON.parse(JSON.stringify(m))) },
    emitEvent: (sessionId, eventId) => { rec.emitted.push({ sessionId, eventId }) },
    finishLauncher: (ev, endInfo, at) => {
      if (ev.status !== 'running') return false
      ev.status = endInfo.status
      rec.finished.push({ ev, end: endInfo, at })
      return true
    },
    reportFromCall: (name, input) => {
      const i = input && typeof input === 'object' ? input as Record<string, unknown> : {}
      if (name === 'SubagentHandback') return typeof i.message === 'string' ? i.message : null
      if (name === 'StructuredOutput') return structuredAsText(input)
      return null
    },
    structuredAsText,
    readTaskEnd,
    readWaitingWords,
    backgroundStart: (name, input, toolUseId, structured, _content, at): ShellStart | null => {
      const st = structured && typeof structured === 'object' ? structured as Record<string, unknown> : {}
      if (name === 'Bash' && typeof st.backgroundTaskId === 'string') {
        return {
          taskId: st.backgroundTaskId, toolUseId, monitor: false,
          command: typeof input.command === 'string' ? input.command : null,
          description: typeof input.description === 'string' ? input.description : null,
          until: 0, output: null,
        }
      }
      if (name === 'Monitor' && typeof st.taskId === 'string') {
        const until = st.persistent === true ? Infinity : typeof st.timeoutMs === 'number' ? at + st.timeoutMs : 0
        return {
          taskId: st.taskId, toolUseId, monitor: true,
          command: typeof input.command === 'string' ? input.command : null,
          description: typeof input.description === 'string' ? input.description : null,
          until, output: null,
        }
      }
      return null
    },
    callSummary: (_name, input) => {
      if (typeof input.command === 'string') return input.command
      if (typeof input.file_path === 'string') return input.file_path
      return ''
    },
    mask, shorten,
    log: (...parts) => { rec.logs.push(parts) },
    now: () => clock.now,
    timer: (fn, ms) => { timers.push({ fn, ms, at: clock.now + ms }) },
    shells,
  }
  board = openBoard(host)
  const b = board

  const w: Scene = {
    dir, host, board: b, rec, sessions, clock, timers,
    session(id, state = 'working') {
      fs.mkdirSync(path.join(dir, 'proj'), { recursive: true })
      const s: LiveSession = {
        id, transcriptPath: path.join(dir, 'proj', `${id}.jsonl`), state,
        lastActivityAt: clock.now, blocked: null, parse: { byId: new Map() },
      }
      sessions.set(id, s)
      return s
    },
    sub: id => path.join(dir, 'proj', id, 'subagents'),
    sums: id => path.join(dir, 'proj', id, 'workflows'),
    toolEvent(sessionId, id) {
      const ev: Post = { id, kind: 'tool', ts: clock.now, status: 'running' }
      sessions.get(sessionId)!.parse!.byId.set(id, ev)
      return ev
    },
    fire() {
      while (timers.length > 0) {
        const t = timers.shift()!
        t.fn()
      }
    },
    advance(ms) {
      clock.now += ms
      const due = timers.filter(t => t.at <= clock.now)
      for (const t of due) timers.splice(timers.indexOf(t), 1)
      for (const t of due) t.fn()
    },
    agents(sessionId) {
      return rec.sent.filter(m => m.topic === 'worker.changed' && (!sessionId || m.worker.chatRef === sessionId)).map(m => (m as { worker: Worker }).worker)
    },
    workflows(sessionId) {
      return rec.sent.filter(m => m.topic === 'pipeline.changed' && (!sessionId || m.pipeline.chatRef === sessionId)).map(m => (m as { pipeline: Pipeline }).pipeline)
    },
    lastAgent(id) {
      const all = w.agents().filter(a => a.ref === id)
      return all[all.length - 1]
    },
    lastWorkflow(id) {
      const all = w.workflows().filter(x => x.ref === id)
      return all[all.length - 1]
    },
    clear() {
      rec.sent.length = 0
      rec.running.length = 0
      rec.emitted.length = 0
      rec.logs.length = 0
      rec.finished.length = 0
      rec.recounts.length = 0
      rec.shellSent.length = 0
      rec.counts.length = 0
    },
    done() {
      fs.rmSync(dir, { recursive: true, force: true })
    },
  }
  return w
}

// ---------------------------------------------------------------- files

export function iso(t: number): string {
  return new Date(t).toISOString()
}

export function setTime(p: string, t: number): void {
  fs.utimesSync(p, new Date(t), new Date(t))
}

export function storeJson(p: string, v: unknown, t?: number): void {
  fs.mkdirSync(path.dirname(p), { recursive: true })
  fs.writeFileSync(p, typeof v === 'string' ? v : JSON.stringify(v))
  if (t !== undefined) setTime(p, t)
}

export function writeLines(p: string, lines: unknown[], t?: number): void {
  fs.mkdirSync(path.dirname(p), { recursive: true })
  fs.writeFileSync(p, lines.map(l => (typeof l === 'string' ? l : JSON.stringify(l)) + '\n').join(''))
  if (t !== undefined) setTime(p, t)
}

export function appendLines(p: string, lines: unknown[], t?: number): void {
  fs.appendFileSync(p, lines.map(l => (typeof l === 'string' ? l : JSON.stringify(l)) + '\n').join(''))
  if (t !== undefined) setTime(p, t)
}

/** An assistant line. */
export function said(o: { ts?: number; id?: string; text?: string; tools?: { id: string; name: string; input: Record<string, unknown> }[]; stop?: string | null; usage?: Record<string, number>; model?: string; unmetered?: boolean; apiError?: boolean }): Record<string, unknown> {
  const content: unknown[] = []
  if (o.text !== undefined) content.push({ type: 'text', text: o.text })
  for (const t of o.tools ?? []) content.push({ type: 'tool_use', id: t.id, name: t.name, input: t.input })
  const line: Record<string, unknown> = {
    type: 'assistant',
    message: { id: o.id, model: o.model, content, stop_reason: o.stop === undefined ? (o.tools ? 'tool_use' : 'end_turn') : o.stop, usage: o.usage },
  }
  if (o.ts !== undefined) line.timestamp = iso(o.ts)
  if (o.unmetered) line.isUnmetered = true
  if (o.apiError) line.isApiErrorMessage = true
  return line
}

/** A user line answering a tool call. */
export function answered(o: { ts?: number; toolUseId: string; content?: string; result?: unknown }): Record<string, unknown> {
  const line: Record<string, unknown> = {
    type: 'user',
    message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: o.toolUseId, content: o.content ?? 'ok' }] },
  }
  if (o.result !== undefined) line.toolUseResult = o.result
  if (o.ts !== undefined) line.timestamp = iso(o.ts)
  return line
}

export function noteLine(ts: number, text: string): Record<string, unknown> {
  return { type: 'user', timestamp: iso(ts), origin: { kind: 'task-notification' }, message: { role: 'user', content: text } }
}

export function subagentStopLine(ts: number): Record<string, unknown> {
  return { type: 'attachment', timestamp: iso(ts), attachment: { type: 'hook_success', hookEvent: 'SubagentStop' } }
}

export function workerTranscript(w: Scene, sessionId: string, id: string, run?: string): string {
  return run ? path.join(w.sub(sessionId), 'workflows', run, `agent-${id}.jsonl`) : path.join(w.sub(sessionId), `agent-${id}.jsonl`)
}

export function metaFile(w: Scene, sessionId: string, id: string, run?: string): string {
  return run ? path.join(w.sub(sessionId), 'workflows', run, `agent-${id}.meta.json`) : path.join(w.sub(sessionId), `agent-${id}.meta.json`)
}

/** A background agent started by a link, its call a running tool event; the board knows it. */
export function launch(w: Scene, sessionId: string, id: string, toolUseId: string, extra: { label?: string; type?: string } = {}): Post {
  const ev = w.toolEvent(sessionId, toolUseId)
  w.board.applyLinks(sessionId, [agentLink({ agentId: id, toolUseId, ts: w.clock.now, label: extra.label ?? 'Review the parser', type: extra.type ?? 'Explore' })])
  return ev
}
