// A stand-in host: the given reader with simple ports, an in-memory record keeper, and a log of every call.
// Its records are sessions under the wire's names (Change 2); it marks a record sent with {topic: 'chat.changed'}.
// Events keep the reader's names; its postOut gives the post a phone gets, renaming a few fields (Change 3).
// Everything it touches is under its own mkdtemp folder in the temporary folder.

import { mkdirSync, mkdtempSync, rmSync, writeFileSync, appendFileSync, utimesSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openTranscriptReader } from '../../../src/normalize/reader.ts'
import type { ReaderPorts } from '../../../src/normalize/contract.ts'
import type { AgentLink, Ev, ChatRecord, ToolEv, TranscriptsHost } from '../../../src/hub/transcripts/contract.ts'
import { openTranscripts } from '../../../src/hub/transcripts/transcripts.ts'

export const keepEnd = (s: string, max = 65536): string => (s.length > max ? '…\n' + s.slice(s.length - max) : s)
export const shorten = (s: string | null | undefined, max: number): string | null =>
  s == null ? null : s.length > max ? s.slice(0, max - 1) + '…' : s

export const ports: ReaderPorts = {
  now: () => Date.now(),
  keepEnd,
  shorten,
  splitFiles: (text) => ({ text, files: [] }),
  continuationKind: () => null,
  classifyError: (e) => ({ kind: null, tone: 'error', text: String(e.text ?? 'error'), resetsAt: null }),
  classifyLimitLine: () => null,
  cleanWords: (t, max) => String(t ?? '').slice(0, max),
}

export const reader = openTranscriptReader(ports)

// The stand-in's wire shape of an event: its id, kind and time under other names, the rest as it is. The real
// host's postOut is the wire's Event; this only shows that the post sent is what postOut gave.
export const postOut = (ev: Ev): Record<string, unknown> => {
  const { id, kind, ts, ...rest } = ev
  return { ref: id, category: kind, stamp: ts, ...rest }
}

export type Recorded = { fn: string; args: unknown[] }

export type Managed = { id: string; cwd: string; createdAt: number; engine?: 'term' | 'sdk'; providerAt?: number; providerFrom?: string }

export type Stand = {
  host: TranscriptsHost
  t: ReturnType<typeof openTranscripts>
  root: string
  claudeDir: string
  tasksDir: string
  recs: Map<string, ChatRecord>
  calls: Recorded[]
  sent: any[]
  upserts: { id: string; patch: Partial<ChatRecord>; quiet: boolean }[]
  logs: unknown[][]
  links: { id: string; links: AgentLink[]; quiet: boolean }[]
  headless: { id: string; path: string }[]
  opts: Opts
  of(fn: string): unknown[][]
  rec(id: string, extra?: Partial<ChatRecord>): ChatRecord
  transcript(id: string, lines: unknown[], folder?: string): string
  append(path: string, lines: unknown[]): void
  close(): void
}

export type Opts = {
  busy: boolean
  sdk: Set<string>
  deleted: Set<string>
  replaced: Set<string>
  hidden: Set<string>
  offered: Set<string>
  managed: Managed[]
  model: (r: ChatRecord, m: string | null) => string | null
  launchedBg: Set<string>
  headless: (id: string, path: string) => boolean
}

export function makeHost(): Stand {
  const root = mkdtempSync(join(tmpdir(), 'transcripts-test-'))
  const claudeDir = join(root, 'claude')
  const tasksDir = join(root, 'tasks')
  mkdirSync(join(claudeDir, 'projects'), { recursive: true })
  mkdirSync(tasksDir, { recursive: true })
  const recs = new Map<string, ChatRecord>()
  const calls: Recorded[] = []
  const sent: any[] = []
  const upserts: Stand['upserts'] = []
  const logs: unknown[][] = []
  const links: Stand['links'] = []
  const headless: Stand['headless'] = []
  let quiet = 0
  const opts: Opts = {
    busy: false, sdk: new Set(), deleted: new Set(), replaced: new Set(), hidden: new Set(), offered: new Set(),
    managed: [], model: (_r, m) => m, launchedBg: new Set(),
    headless: () => false,
  }
  const note = (fn: string, ...args: unknown[]): void => {
    calls.push({ fn, args })
  }
  const fresh = (id: string, cwd?: string): ChatRecord => {
    const c = cwd ?? root
    return {
      ref: id, heading: 'New session', workFolder: c, startedIn: 'tty', condition: 'resting', backendRef: 'sub', llm: null, latestWords: null,
      recentTime: Date.now(), madeTime: Date.now(), upcoming: [], waitingCount: 0, tty: null,
      transcriptPath: join(claudeDir, 'projects', c.replace(/[^A-Za-z0-9]/g, '-'), `${id}.jsonl`), parse: null, pid: null,
    }
  }
  const host: TranscriptsHost = {
    getSession: (id) => recs.get(id),
    listSessionRecs: () => [...recs.values()],
    upsertSession: (id, patch) => {
      let r = recs.get(id)
      if (!r) {
        r = fresh(id, patch.workFolder)
        recs.set(id, r)
      }
      upserts.push({ id, patch, quiet: quiet > 0 })
      Object.assign(r, patch)
      if (!quiet) sent.push({ topic: 'chat.changed', chat: { ref: id } })
      return r
    },
    quietly: <T>(f: () => T): T => {
      quiet++
      try {
        return f()
      } finally {
        quiet--
      }
    },
    resyncClients: () => note('resyncClients'),
    broadcast: (msg) => {
      sent.push(structuredClone(msg)) // what a phone receives: the event as it was when sent
    },
    refreshTurn: (r) => note('refreshTurn', r.ref),
    refreshTodo: (r) => note('refreshTodo', r.ref),
    noteToolStart: (id, toolUseId, at) => note('noteToolStart', id, toolUseId, at),
    modelFromTranscript: (r, m) => opts.model(r, m),
    applyAccount: (r) => note('applyAccount', r.ref),
    newParseState: () => reader.openState(),
    feedLine: (st, line) => reader.readLine(st, line),
    flushAbsorbed: (st, before) => reader.releaseHeld(st, before),
    queueNow: (st) => reader.visibleQueue(st),
    queueView: (e) => reader.queueForClients(e),
    squash: (t) => reader.compareKey(t),
    fallbackTitle: (st) => reader.derivedTitle(st),
    newToolEvent: (id, name, input, ts) => reader.makeToolEvent(id, name, input, ts),
    isLauncher: (n) => reader.startsAgents(n),
    registryBusy: (pid) => {
      note('registryBusy', pid)
      return opts.busy
    },
    sawToolResult: (id, ev: ToolEv) => note('sawToolResult', id, ev.id),
    toolResultSeen: (id) => note('toolResultSeen', id),
    applyLinks: (id, l, q) => {
      links.push({ id, links: l, quiet: q })
    },
    launchedInBackground: (_id, toolUseId) => opts.launchedBg.has(toolUseId),
    mainActive: (id, at) => note('mainActive', id, at),
    isSdk: (id) => opts.sdk.has(id),
    isSubscription: (p) => p === 'sub',
    managed: (id) => opts.managed.find((m) => m.id === id),
    managedSessions: () => opts.managed,
    isReplaced: (id) => opts.replaced.has(id),
    isDeleted: (id) => opts.deleted.has(id),
    isHiddenCwd: (cwd) => cwd !== null && opts.hidden.has(cwd),
    offeredByResume: (p) => opts.offered.has(p),
    startAfterBoot: (lastActivity, termSessions) => note('startAfterBoot', lastActivity, termSessions),
    namingTitle: (t) => (t && t.trim() ? t.trim() : null),
    trimText: (s, max) => shorten(s, max),
    keepEnd: (s) => keepEnd(s),
    isTodoTool: (n) => n === 'TodoWrite',
    claudeDir: () => claudeDir,
    tasksDir: () => tasksDir,
    log: (...parts) => {
      logs.push(parts)
    },
    postOut: (ev) => {
      note('postOut', ev.id)
      return postOut(ev)
    },
    // Kept apart from `calls`, so the exact call-list tests don't change (Change 5).
    headlessTranscript: (id, path) => {
      headless.push({ id, path })
      return opts.headless(id, path)
    },
  }
  const t = openTranscripts(host)
  const stand: Stand = {
    host, t, root, claudeDir, tasksDir, recs, calls, sent, upserts, logs, links, headless, opts,
    of: (fn) => calls.filter((c) => c.fn === fn).map((c) => c.args),
    rec(id, extra = {}) {
      const r = host.upsertSession(id, extra)
      upserts.length = 0
      sent.length = 0
      return r
    },
    transcript(id, lines, folder = '-work-project') {
      const dir = join(claudeDir, 'projects', folder)
      mkdirSync(dir, { recursive: true })
      const path = join(dir, `${id}.jsonl`)
      writeFileSync(path, lines.map((l) => (typeof l === 'string' ? l : JSON.stringify(l)) + '\n').join(''))
      return path
    },
    append(path, lines) {
      appendFileSync(path, lines.map((l) => (typeof l === 'string' ? l : JSON.stringify(l)) + '\n').join(''))
    },
    close() {
      rmSync(root, { recursive: true, force: true })
    },
  }
  return stand
}

export function setMtime(path: string, ms: number): void {
  utimesSync(path, ms / 1000, ms / 1000)
}

// ── Lines as Claude Code writes them (the given SPEC's Part B) ─────────────────

export const CWD = '/work/project'
let n = 0
const iso = (ms: number): string => new Date(ms).toISOString()
export const T0 = Date.parse('2026-11-01T10:00:00.000Z')

export function userLine(uuid: string, parentUuid: string | null, text: string, at = T0, extra: object = {}): object {
  return {
    type: 'user', uuid, parentUuid, isSidechain: false, cwd: CWD, sessionId: 's', timestamp: iso(at),
    message: { role: 'user', content: text }, ...extra,
  }
}

export function replyLine(uuid: string, parentUuid: string | null, msgId: string, text: string, at = T0, model = 'claude-opus-5-5'): object {
  return {
    type: 'assistant', uuid, parentUuid, isSidechain: false, cwd: CWD, timestamp: iso(at),
    message: { id: msgId, model, role: 'assistant', content: [{ type: 'text', text }], usage: { output_tokens: 5 } },
  }
}

export function toolUseLine(uuid: string, parentUuid: string, msgId: string, toolId: string, name: string, input: object, at = T0): object {
  return {
    type: 'assistant', uuid, parentUuid, isSidechain: false, cwd: CWD, timestamp: iso(at),
    message: { id: msgId, model: 'claude-opus-5-5', role: 'assistant', content: [{ type: 'tool_use', id: toolId, name, input }], usage: { output_tokens: 3 } },
  }
}

export function toolResultLine(uuid: string, parentUuid: string, toolId: string, output: string, at = T0, structured: unknown = undefined): object {
  return {
    type: 'user', uuid, parentUuid, isSidechain: false, cwd: CWD, timestamp: iso(at),
    message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: toolId, content: output, is_error: false }] },
    ...(structured !== undefined ? { toolUseResult: structured } : {}),
  }
}

export function systemLine(uuid: string, at = T0): object {
  return { type: 'system', subtype: 'informational', level: 'info', content: 'started', uuid, parentUuid: null, isSidechain: false, cwd: CWD, timestamp: iso(at) }
}

export function queueLine(operation: string, content: string | undefined, at = T0, extra: object = {}): object {
  return { type: 'queue-operation', operation, ...(content !== undefined ? { content } : {}), timestamp: iso(at), sessionId: 's', ...extra }
}

export function uid(): string {
  return `u-${++n}`
}
