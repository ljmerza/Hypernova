// Following transcripts: reading each session's transcript into its record's parse, the server's own
// events, the queue, pastes, command output while it runs, and History's discovery.
// This module starts no process and writes no file. Nothing it reads is ever run.

import { randomUUID } from 'node:crypto'
import { closeSync, existsSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import type { Ev, ChatRecord, ToolEv, Transcripts, TranscriptsHost, TranscriptState } from './contract.ts'
import { indexTranscripts, readHeadAndEnd, type Discovered } from './discovery.ts'
import { MB, openRegular, parseLine, bytesAt, splitLines } from './files.ts'
import { openPastes } from './pastes.ts'
import { watchOutput, type Taken } from './watch.ts'

export type * from './contract.ts'

export const STEP_MAX = 8 * MB
export const FIRST_READ_STEPS = 64
export const QUIET_QUEUE_MS = 3000
export const EVENTS_LIMIT = 400
export const RECENT_DAYS = 30
export const LATEST_CAP = 300
export const OLDER_YIELD_EVERY = 20
const HOURS_24_MS = 24 * 60 * 60 * 1000

// Where a reading has got to in its file: bytes consumed, and a line cut at the end of the last read.
type Position = { offset: number; rest: Buffer }

export function openTranscripts(host: TranscriptsHost): Transcripts {
  const positions = new WeakMap<TranscriptState, Position>()
  const pastes = openPastes((t) => host.squash(t))
  const taken: Taken = new Set()
  const watching = new Set<string>()

  const isCodex = (r: ChatRecord): boolean => r.engine === 'codex'
  const held = (r: ChatRecord): boolean => host.getSession(r.ref) === r

  // A record held by the keeper is changed through it; one never held only changes in place (reaching nobody).
  function patch(r: ChatRecord, p: Partial<ChatRecord>): void {
    if (held(r)) host.upsertSession(r.ref, p)
    else Object.assign(r, p)
  }

  function positionOf(st: TranscriptState): Position {
    let p = positions.get(st)
    if (!p) {
      p = { offset: 0, rest: Buffer.alloc(0) }
      positions.set(st, p)
    }
    return p
  }

  function newReading(r: ChatRecord): TranscriptState {
    const st = host.newParseState()
    st.claim = (content, ts) => pastes.claimPaste(r.tty?.ref, content, ts)
    st.claimRewritten = (ts) => pastes.claimRewritten(r.tty?.ref, ts)
    positions.set(st, { offset: 0, rest: Buffer.alloc(0) })
    return st
  }

  // ── Reading what was appended: one step ──────────────────────────────────────

  type Step = { ids: string[]; bytes: number }

  function readAppended(r: ChatRecord, quiet: boolean): Step {
    const none: Step = { ids: [], bytes: 0 }
    let st = r.parse
    if (!st) return none
    const path = r.transcriptPath
    const m = host.managed(r.ref)
    const tell = (s: TranscriptState): void => {
      s.builtIn = host.isSubscription(r.backendRef)
      s.movedAt = m?.providerAt ?? 0
      s.builtInBefore = m?.providerFrom !== undefined ? host.isSubscription(m.providerFrom) : s.builtIn
    }
    tell(st)
    let file: ReturnType<typeof openRegular> = null
    const changed = new Set<string>()
    let bytes = 0
    let rewound = false
    let rewritten = false
    try {
      try {
        file = openRegular(path)
      } catch (e: any) {
        if (e?.code === 'ENOENT' || e?.code === 'ENOTDIR') return none
        throw e
      }
      if (!file) return none
      let pos = positionOf(st)
      if (file.size < pos.offset) {
        // rewritten in place: read again from the start, into a new reading
        st = newReading(r)
        r.parse = st
        tell(st)
        pos = positionOf(st)
        rewritten = true
      }
      // Nothing appended: no changed ids and none of the after-step work (Change 1).
      if (file.size === pos.offset) return rewritten ? finish(r, none, quiet, false) : none
      const chunk = bytesAt(file.fd, pos.offset, Math.min(STEP_MAX, file.size - pos.offset))
      bytes = chunk.length
      pos.offset += chunk.length
      const { lines, rest } = splitLines(pos.rest.length ? Buffer.concat([pos.rest, chunk]) : chunk)
      pos.rest = rest
      for (const raw of lines) {
        const line: any = parseLine(raw)
        if (line === undefined) continue
        const before = st.events.length
        const droppedBefore = st.dropped.length
        try {
          host.feedLine(st, line)
        } catch {
          // a line the reader can't take is skipped
        }
        // A rewind typed in the terminal: its events come back from every phone.
        const dropped = st.dropped.splice(0)
        const droppedNow = Math.max(0, dropped.length - droppedBefore)
        for (const id of dropped) {
          rewound = true
          changed.delete(id)
          if (!quiet) host.broadcast({ topic: 'post.gone', chatRef: r.ref, ref: id })
        }
        for (const ev of st.events.slice(Math.max(0, before - droppedNow))) changed.add(ev.id)
        const content = line?.message?.content
        if (Array.isArray(content)) {
          for (const b of content) {
            if (b?.type === 'tool_result' && typeof b.tool_use_id === 'string') {
              changed.add(b.tool_use_id)
              host.toolResultSeen(b.tool_use_id)
            } else if (b?.type === 'tool_use' && typeof b.id === 'string' && b.id) {
              changed.add(b.id)
            } else if (b?.type === 'text' && typeof line.message.id === 'string' && line.message.id) {
              changed.add(`t:${line.message.id}`)
            }
          }
        }
        for (const id of st.changed) changed.add(id)
        st.changed.clear()
      }
    } catch (e) {
      host.log('transcript read failed', path, e)
    } finally {
      if (file) {
        try {
          closeSync(file.fd)
        } catch {
          // already closed
        }
      }
    }
    // No new bytes were read (a read that failed before taking any): nothing appended either.
    if (!bytes && !rewritten) return none
    return finish(r, { ids: [...changed], bytes }, quiet, rewound)
  }

  // After a step: tool results, links, the turn, and the record's title, last words and model.
  function finish(r: ChatRecord, step: Step, quiet: boolean, rewound: boolean): Step {
    const st = r.parse
    if (!st) return step
    for (const id of step.ids) {
      const ev = st.byId.get(id)
      if (ev?.kind === 'tool') host.sawToolResult(r.ref, ev)
    }
    if (st.links.length) host.applyLinks(r.ref, st.links.splice(0), quiet)
    if (st.turnAt) host.mainActive(r.ref, st.turnAt)
    const p: Partial<ChatRecord> = {}
    const title = st.title || host.namingTitle(host.fallbackTitle(st))
    if (title) {
      const t = host.trimText(title, 80)
      if (t && r.heading !== t) p.heading = t
    }
    if (st.lastText) {
      const t = host.trimText(st.lastText, 200)
      if (r.latestWords !== t) p.latestWords = t
    } else if (rewound && r.latestWords) {
      p.latestWords = null
    }
    const model = host.modelFromTranscript(r, st.model)
    if (model && r.llm !== model) p.llm = model
    if (Object.keys(p).length) patch(r, p)
    host.applyAccount(r)
    host.refreshTurn(r)
    return step
  }

  // ── The queue ────────────────────────────────────────────────────────────────

  // Returns whether the record's queue was published.
  function publishQueue(r: ChatRecord): boolean {
    const st = r.parse
    if (!st || !st.queueChanged) return false
    st.queueChanged = false
    if (host.isSdk(r.ref) || isCodex(r)) return false
    const queue = host.queueView(host.queueNow(st))
    patch(r, { upcoming: queue, waitingCount: queue.length })
    return true
  }

  function emptyQueue(r: ChatRecord): void {
    const st = r.parse
    if (st) {
      st.queue = []
      for (const a of st.absorbed.values()) a.entry = null
    }
    patch(r, { upcoming: [], waitingCount: 0 })
  }

  // ── Reading ──────────────────────────────────────────────────────────────────

  function ensureParsed(r: ChatRecord): TranscriptState {
    if (r.parse) return r.parse
    r.parse = newReading(r)
    for (let i = 0; i < FIRST_READ_STEPS; i++) {
      if (!readAppended(r, true).bytes) break
    }
    const st = r.parse
    host.flushAbsorbed(st, Infinity)
    // Claude Code holds no queue while idle: what's left was read from before anyone watched.
    if (st.queue.length && !host.registryBusy(r.pid)) st.queue = []
    st.queueChanged = true
    publishQueue(r)
    host.refreshTodo(r)
    host.refreshTurn(r)
    return st
  }

  function emitAll(id: string, ids: Iterable<string>): void {
    for (const e of new Set(ids)) emitEvent(id, e)
  }

  function readQueueNow(id: string): void {
    const r = host.getSession(id)
    if (!r?.parse) return
    emitAll(id, readAppended(r, false).ids)
    publishQueue(r)
  }

  function finalRead(id: string): void {
    const r = host.getSession(id)
    if (!r?.parse) return
    const ids = readAppended(r, false).ids
    if (r.parse) ids.push(...host.flushAbsorbed(r.parse, Infinity))
    emitAll(id, ids)
    publishQueue(r)
  }

  function pollTranscripts(): void {
    for (const r of host.listSessionRecs()) {
      try {
        if (!r.parse || host.isSdk(r.ref) || isCodex(r)) continue
        if (r.condition !== 'over') {
          const ids = readAppended(r, false).ids
          if (r.parse) ids.push(...host.flushAbsorbed(r.parse, Date.now() - QUIET_QUEUE_MS))
          emitAll(r.ref, ids)
          const queueMoved = publishQueue(r)
          if (ids.length || queueMoved) patch(r, { recentTime: Date.now() })
        }
        const st = r.parse
        const waiting = (r.upcoming?.length ?? 0) > 0 || (st?.queue.length ?? 0) > 0
        if (!waiting) continue
        const quietIdle = r.condition === 'resting' && Date.now() - r.recentTime > QUIET_QUEUE_MS && !host.registryBusy(r.pid)
        if (r.condition === 'over' || quietIdle) emptyQueue(r)
      } catch (e) {
        host.log('transcript poll failed', r.ref, e)
      }
    }
  }

  // ── Events ───────────────────────────────────────────────────────────────────

  function rebuildIndex(st: TranscriptState): void {
    st.byId.clear()
    for (const e of st.events) st.byId.set(e.id, e)
  }

  function eventsFor(id: string, limit = EVENTS_LIMIT): Ev[] {
    const r = host.getSession(id)
    if (!r) return []
    const events = ensureParsed(r).events
    if (!(limit > 0)) return []
    return events.slice(Math.max(0, events.length - limit))
  }

  function putEvent(id: string, ev: Ev): void {
    const r = host.getSession(id)
    if (!r) return
    const st = ensureParsed(r)
    const at = st.byId.has(ev.id) ? st.events.findIndex((e) => e.id === ev.id) : -1
    if (at >= 0) st.events[at] = ev
    else st.events.push(ev)
    st.byId.set(ev.id, ev)
    host.broadcast({ topic: 'post.added', chatRef: id, post: host.postOut(ev) })
    if (ev.kind === 'tool') {
      if (host.isTodoTool(ev.name)) host.refreshTodo(r)
      host.refreshTurn(r)
    }
  }

  function emitEvent(id: string, eventId: string): void {
    const r = host.getSession(id)
    const ev = r?.parse?.byId.get(eventId)
    if (!r || !ev) return
    host.broadcast({ topic: 'post.added', chatRef: id, post: host.postOut(ev) })
    if (ev.kind === 'tool') {
      if (!isCodex(r)) host.sawToolResult(id, ev)
      if (host.isTodoTool(ev.name)) host.refreshTodo(r)
      host.refreshTurn(r)
    }
  }

  function notice(id: string, text: string, tone: 'info' | 'warn' | 'error' = 'info'): void {
    putEvent(id, { id: `n:${randomUUID()}`, kind: 'notice', ts: Date.now(), text, tone })
  }

  function dropEvent(id: string, eventId: string): void {
    const st = host.getSession(id)?.parse
    if (!st) return
    const had = st.byId.has(eventId) || st.events.some((e) => e.id === eventId)
    if (!had) return
    for (let i = st.events.length - 1; i >= 0; i--) if (st.events[i].id === eventId) st.events.splice(i, 1)
    st.byId.delete(eventId)
    host.broadcast({ topic: 'post.gone', chatRef: id, ref: eventId })
  }

  function seedFrom(id: string, parentId: string): void {
    const r = host.getSession(id)
    const p = host.getSession(parentId)
    if (!r || !p) return
    const st = ensureParsed(r)
    const pst = ensureParsed(p)
    const own = new Set(st.events.map((e) => e.id))
    const copies = pst.events.filter((e) => !own.has(e.id)).map((e) => ({ ...e }) as Ev)
    st.events.splice(0, 0, ...copies)
    rebuildIndex(st)
  }

  function loadHistory(id: string, events: Ev[]): void {
    const r = host.getSession(id)
    if (!r) return
    const st = ensureParsed(r)
    const ids = new Set(events.map((e) => e.id))
    const kept = st.events.filter((e) => !ids.has(e.id))
    st.events.splice(0, st.events.length, ...events, ...kept)
    rebuildIndex(st)
  }

  // ── Tool calls the hooks report ──────────────────────────────────────────────

  function toolRunning(id: string): boolean {
    const r = host.getSession(id)
    // Answers from what has been read so far: never reads, never sends (Change 1).
    const st = r?.parse
    if (!st) return false
    const events = st.events
    const stop = Math.max(0, events.length - EVENTS_LIMIT)
    for (let i = events.length - 1; i >= stop; i--) {
      const e = events[i]
      if (e.kind === 'tool' && e.status === 'running') {
        if (host.isLauncher(e.name) && host.launchedInBackground(id, e.toolUseId)) continue
        return true
      }
      if (e.kind === 'user' || e.kind === 'result') return false
    }
    return false
  }

  function startTool(id: string, toolUseId: string, name: string, input: Record<string, unknown>): ToolEv {
    const r = host.getSession(id)
    // Not held: there's nowhere to keep it; the caller gets the event it would have been.
    if (!r) return host.newToolEvent(toolUseId, name, input, Date.now())
    const st = ensureParsed(r)
    const now = Date.now()
    host.noteToolStart(id, toolUseId, now)
    if (!st.byId.has(toolUseId)) putEvent(id, host.newToolEvent(toolUseId, name, input, now))
    else host.refreshTurn(r)
    const ev = (r.parse ?? st).byId.get(toolUseId) as ToolEv
    if (name === 'Bash') watchCommand(id, toolUseId)
    return ev
  }

  function currentTool(id: string, toolUseId: string): ToolEv | null {
    const ev = host.getSession(id)?.parse?.byId.get(toolUseId)
    return ev?.kind === 'tool' ? ev : null
  }

  function watchCommand(id: string, toolUseId: string): void {
    const key = `${id}\u0000${toolUseId}`
    if (watching.has(key) || currentTool(id, toolUseId)?.status !== 'running') return
    watching.add(key)
    watchOutput(id, {
      tasksDir: () => host.tasksDir(),
      running: () => currentTool(id, toolUseId)?.status === 'running',
      setOutput: (text) => {
        const ev = currentTool(id, toolUseId)
        if (!ev || ev.status !== 'running') return
        ev.output = text
        emitEvent(id, toolUseId)
      },
      keepEnd: (s) => host.keepEnd(s),
    }, taken, () => watching.delete(key))
  }

  // ── Discovery ────────────────────────────────────────────────────────────────

  function addFromTranscript(id: string, path: string, mtime: number): boolean {
    if (host.headlessTranscript(id, path)) return false
    const h = readHeadAndEnd(host, path)
    if (!h.cwd || host.isHiddenCwd(h.cwd)) return false
    const r = host.upsertSession(id, { workFolder: h.cwd, transcriptPath: path })
    if (!(host.isSdk(id) && !host.isDeleted(id))) r.condition = 'over'
    r.recentTime = mtime
    if (r.madeTime > mtime) r.madeTime = h.time ?? mtime
    if (r.heading === 'New session' && h.title) r.heading = host.trimText(h.title, 80) ?? r.heading
    if (!r.latestWords && h.lastText) r.latestWords = host.trimText(h.lastText, 200)
    return true
  }

  function discover(): void {
    const all = indexTranscripts(host.claudeDir())
    for (const m of host.managedSessions()) {
      if (host.isReplaced(m.id)) continue
      const t = all.get(m.id)
      // A saved session (sessions.json, its old names) mapped to the session's wire names (Change 2).
      const p: Partial<ChatRecord> = {
        workFolder: m.cwd,
        startedIn: 'this_app',
        condition: m.engine === 'term' || host.isDeleted(m.id) ? 'over' : 'resting',
        madeTime: m.createdAt,
        recentTime: t ? Math.max(m.createdAt, t.mtime) : m.createdAt,
      }
      if (t) p.transcriptPath = t.path
      host.upsertSession(m.id, p)
    }
    const since = Date.now() - RECENT_DAYS * HOURS_24_MS
    const recent = [...all.values()].filter((f) => f.mtime >= since).sort((a, b) => b.mtime - a.mtime).slice(0, LATEST_CAP)
    for (const f of recent) {
      if (host.isReplaced(f.id)) continue
      try {
        addFromTranscript(f.id, f.path, f.mtime)
      } catch (e) {
        host.log('transcript discovery failed', f.path, e)
      }
    }
    host.startAfterBoot(
      (id) => {
        const r = host.getSession(id)
        return r && r.condition === 'over' && !host.isSdk(id) && !host.isDeleted(id) ? r.recentTime : undefined
      },
      () => host.managedSessions().filter((m) => m.engine === 'term' && !host.isDeleted(m.id)).map((m) => m.id),
    )
  }

  async function discoverOlder(): Promise<number> {
    const all: Discovered[] = [...indexTranscripts(host.claudeDir()).values()]
      .filter((f) => !host.getSession(f.id))
      .sort((a, b) => b.mtime - a.mtime)
    let added = 0
    for (let i = 0; i < all.length; i++) {
      if (i > 0 && i % OLDER_YIELD_EVERY === 0) await new Promise<void>((done) => setImmediate(done))
      const f = all[i]
      try {
        if (host.getSession(f.id) || host.isReplaced(f.id)) continue
        if (!host.isDeleted(f.id) && !host.offeredByResume(f.path)) continue
        if (host.quietly(() => addFromTranscript(f.id, f.path, f.mtime))) added++
      } catch (e) {
        host.log('transcript discovery failed', f.path, e)
      }
    }
    if (added) host.resyncClients()
    return added
  }

  function hasTranscript(r: ChatRecord): boolean {
    if (r.transcriptPath && existsSync(r.transcriptPath)) return true
    const projects = join(host.claudeDir(), 'projects')
    let folders: string[]
    try {
      folders = readdirSync(projects)
    } catch {
      return false
    }
    return folders.some((f) => existsSync(join(projects, f, `${r.ref}.jsonl`)))
  }

  function carryClearedTitle(from: string, to: string): void {
    const a = host.getSession(from)
    const b = host.getSession(to)
    if (!a || !b || !a.heading || b.heading === a.heading) return
    const st = b.parse
    if (st && (st.title || host.namingTitle(host.fallbackTitle(st)))) return
    host.upsertSession(to, { heading: a.heading })
  }

  return {
    ensureParsed, eventsFor, putEvent, emitEvent, notice, dropEvent, readQueueNow, finalRead, seedFrom, loadHistory,
    pollTranscripts, toolRunning, startTool,
    notePaste: pastes.notePaste, forgetPaste: pastes.forgetPaste, keepTyped: pastes.keepTyped,
    claimPaste: pastes.claimPaste, claimRewritten: pastes.claimRewritten,
    discover, discoverOlder, hasTranscript, carryClearedTitle,
  }
}
