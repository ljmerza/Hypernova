/**
 * One session's usage, worked out from Claude Code's own files. Starts nothing. Reads only, except
 * the host's `windowsFile` (learned windows), the one file it writes.
 */
import * as fs from 'node:fs'
import * as path from 'node:path'
import { contextWindow, modelInfo } from './prices.ts'
import { TranscriptFile, type TokenCounts } from './transcript.ts'
import { LearnedWindows, lessonOf, MAX_PASS_READS, MAX_STATUS_FILE, PASS_EVERY_MS } from './windows.ts'
import type { ContextFigure, ContextQuery, SessionRef, SessionTokens, SessionUsage, UsageHost } from './contract.ts'

export type * from './contract.ts'

/** A status line file older than this is ignored. */
export const STATUS_MAX_AGE_MS = 6 * 60 * 60 * 1000
/** The status line's cost is used when its file is at most this much older than the main transcript. */
export const STATUS_COST_SLACK_MS = 5000
/** A status line file larger than this is not read. */
const STATUS_MAX_BYTES = MAX_STATUS_FILE
/** Sessions remembered; the least recently asked about is forgotten first. */
const MAX_SESSIONS = 512

type StatusLine = { model: string | null; name: string | null; window: number | null; cost: number | null; mtimeMs: number }
type StatusCache = { dev: number; ino: number; size: number; mtimeMs: number; parsed: unknown }

type SessionState = {
  mainPath: string
  main: TranscriptFile
  agents: Map<string, TranscriptFile>
}

export type SessionUsageApi = {
  sessionUsage(rec: SessionRef): SessionUsage
  contextOf(q: ContextQuery): ContextFigure
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function str(v: unknown): string | null {
  return typeof v === 'string' ? v : null
}

function num(v: unknown): number | null {
  return typeof v === 'number' && Number.isFinite(v) ? v : null
}

function round4(x: number): number {
  return Math.round(x * 10_000) / 10_000
}

/** A session id that can safely name a file or folder. */
function safeId(id: string): boolean {
  return id !== '' && id !== '.' && id !== '..' && !id.includes('/') && !id.includes('\\') && !id.includes('\0')
}

/** The agents' transcripts of a session: `subagents/agent-*.jsonl` and `subagents/workflows/<run>/agent-*.jsonl`. */
function agentPaths(folder: string): string[] {
  const out: string[] = []
  const isAgent = (e: fs.Dirent) => e.isFile() && e.name.startsWith('agent-') && e.name.endsWith('.jsonl')
  let entries: fs.Dirent[]
  try { entries = fs.readdirSync(folder, { withFileTypes: true }) } catch { return out }
  for (const e of entries) if (isAgent(e)) out.push(path.join(folder, e.name))
  const wf = path.join(folder, 'workflows')
  let runs: fs.Dirent[]
  try { runs = fs.readdirSync(wf, { withFileTypes: true }) } catch { return out }
  for (const run of runs) {
    if (!run.isDirectory()) continue
    let inner: fs.Dirent[]
    try { inner = fs.readdirSync(path.join(wf, run.name), { withFileTypes: true }) } catch { continue }
    for (const e of inner) if (isAgent(e)) out.push(path.join(wf, run.name, e.name))
  }
  return out
}

export function openSessionUsage(host: UsageHost): SessionUsageApi {
  const sessions = new Map<string, SessionState>()
  /** Parsed status line files of asked sessions, by session id (least recently asked dropped first). */
  const statusCache = new Map<string, StatusCache>()
  const learned = new LearnedWindows(host.windowsFile)
  /** When the last folder pass was; null before the first. */
  let lastPass: number | null = null
  /** What the folder pass last read of each status line file (by name), so unchanged files aren't read again. */
  const passSeen = new Map<string, { size: number; mtimeMs: number }>()

  function stateFor(rec: SessionRef): SessionState {
    let s = sessions.get(rec.id)
    if (s && s.mainPath === rec.transcriptPath) {
      sessions.delete(rec.id) // re-inserted: most recently asked last
    } else {
      s = { mainPath: rec.transcriptPath, main: new TranscriptFile(rec.transcriptPath, true), agents: new Map() }
    }
    sessions.set(rec.id, s)
    if (sessions.size > MAX_SESSIONS) sessions.delete(sessions.keys().next().value!)
    return s
  }

  /** The session's own status line file, parsed (cached while unchanged), whatever its age. */
  function statusFile(id: string): StatusCache | null {
    if (!safeId(id)) return null
    const file = path.join(host.statusLineFolder, id + '.json')
    let st: fs.Stats
    try { st = fs.statSync(file) } catch { statusCache.delete(id); return null }
    if (!st.isFile() || st.size > STATUS_MAX_BYTES) { statusCache.delete(id); return null }
    let c = statusCache.get(id)
    statusCache.delete(id) // re-inserted: most recently asked last
    if (!c || c.dev !== st.dev || c.ino !== st.ino || c.size !== st.size || c.mtimeMs !== st.mtimeMs) {
      let parsed: unknown = null
      try { parsed = JSON.parse(fs.readFileSync(file, 'utf8')) } catch { parsed = null }
      c = { dev: st.dev, ino: st.ino, size: st.size, mtimeMs: st.mtimeMs, parsed }
    }
    statusCache.set(id, c)
    if (statusCache.size > MAX_SESSIONS) statusCache.delete(statusCache.keys().next().value!)
    return c
  }

  /** A pass over the whole status line folder: reads only files changed since it last read them. */
  function folderPass(): boolean {
    let entries: fs.Dirent[]
    try { entries = fs.readdirSync(host.statusLineFolder, { withFileTypes: true }) } catch { passSeen.clear(); return false }
    const present = new Set<string>()
    const changed: Array<{ name: string; size: number; mtimeMs: number }> = []
    for (const e of entries) {
      if (!e.isFile() || !e.name.endsWith('.json')) continue
      let st: fs.Stats
      try { st = fs.statSync(path.join(host.statusLineFolder, e.name)) } catch { continue }
      if (!st.isFile() || st.size > STATUS_MAX_BYTES) continue
      present.add(e.name)
      const seen = passSeen.get(e.name)
      if (seen && seen.size === st.size && seen.mtimeMs === st.mtimeMs) continue
      changed.push({ name: e.name, size: st.size, mtimeMs: st.mtimeMs })
    }
    for (const name of passSeen.keys()) if (!present.has(name)) passSeen.delete(name)
    // The most recently modified first: if there are more than a pass reads, the newest are learned.
    changed.sort((a, b) => b.mtimeMs - a.mtimeMs)
    let any = false
    for (const c of changed.slice(0, MAX_PASS_READS)) {
      passSeen.set(c.name, { size: c.size, mtimeMs: c.mtimeMs })
      let parsed: unknown = null
      try { parsed = JSON.parse(fs.readFileSync(path.join(host.statusLineFolder, c.name), 'utf8')) } catch { continue }
      const lesson = lessonOf(parsed)
      if (lesson && learned.learn(lesson.model, lesson.window, c.mtimeMs)) any = true
    }
    return any
  }

  /**
   * Learn what can be learned on this call: from the asked session's own status line file (any
   * age), and from the whole folder when a pass is due. Writes the file only when something changed.
   * Returns the asked session's status line file, for the answer.
   */
  function learn(id: string): StatusCache | null {
    learned.load()
    let changed = false
    const own = statusFile(id)
    if (own) {
      const lesson = lessonOf(own.parsed)
      if (lesson && learned.learn(lesson.model, lesson.window, own.mtimeMs)) changed = true
    }
    const now = Date.now()
    if (lastPass === null || now - lastPass >= PASS_EVERY_MS) {
      lastPass = now
      if (folderPass()) changed = true
    }
    if (changed) learned.save()
    return own
  }

  /** The status line of session `id`, from its file: fresh (within 6 hours) and naming that session. */
  function statusLine(id: string, c: StatusCache | null): StatusLine | null {
    if (!c || Date.now() - c.mtimeMs > STATUS_MAX_AGE_MS) return null
    const o = c.parsed
    if (!isObject(o) || o.session_id !== id) return null
    const model = isObject(o.model) ? o.model : {}
    const cost = isObject(o.cost) ? o.cost : {}
    const cw = isObject(o.context_window) ? o.context_window : {}
    const window = num(cw.context_window_size)
    return {
      model: str(model.id),
      name: str(model.display_name),
      window: window !== null && window > 0 ? window : null,
      cost: num(cost.total_cost_usd),
      mtimeMs: c.mtimeMs,
    }
  }

  /** Whether the status line is of the same model as the transcript's. */
  function sameModel(status: StatusLine | null, model: string | null): boolean {
    return status !== null && status.model !== null && model !== null && status.model.replace(/\[1m\]$/i, '') === model
  }

  /** The learned window for `model`; for a session that asked for the big window, `<model>[1m]`'s first. */
  function learnedWindow(model: string | null, asked: string | null): number | null {
    if (model === null) return null
    const m = model.toLowerCase()
    if (/\[1m\]/i.test(asked ?? '')) return learned.get(m + '[1m]') ?? learned.get(m)
    return learned.get(m)
  }

  /** The window rule: the session's own status line, else a learned window at least `used`, else the table. */
  function figure(status: StatusLine | null, model: string | null, used: number, asked: string | null): ContextFigure {
    let window: number
    let exact = false
    if (sameModel(status, model) && status!.window !== null) {
      window = status!.window
      exact = true
    } else {
      const l = learnedWindow(model, asked)
      window = l !== null && l >= used ? l : contextWindow(model, used, asked)
    }
    return { window, pct: Math.min(100, Math.round((used / window) * 100)), exact }
  }

  function contextOf(q: ContextQuery): ContextFigure {
    const used = typeof q.used === 'number' && Number.isFinite(q.used) && q.used >= 0 ? q.used : 0
    const own = learn(q.id)
    return figure(statusLine(q.id, own), q.model, used, q.asked)
  }

  function sessionUsage(rec: SessionRef): SessionUsage {
    const s = stateFor(rec)
    const mainExists = s.main.update()

    const found = safeId(rec.id) ? agentPaths(path.join(path.dirname(rec.transcriptPath), rec.id, 'subagents')) : []
    const wanted = new Set(found)
    for (const p of s.agents.keys()) if (!wanted.has(p)) s.agents.delete(p)
    for (const p of found) {
      let f = s.agents.get(p)
      if (!f) { f = new TranscriptFile(p, false); s.agents.set(p, f) }
      if (!f.update()) s.agents.delete(p)
    }

    const counts: TokenCounts = { ...s.main.tokens }
    let agentTokens = 0
    let worked = s.main.cost
    let unpriced = s.main.unpriced
    let updatedAt = mainExists ? s.main.mtimeMs : 0
    for (const f of s.agents.values()) {
      const t = f.tokens
      counts.input += t.input
      counts.output += t.output
      counts.cacheRead += t.cacheRead
      counts.cacheWrite += t.cacheWrite
      agentTokens += t.input + t.output + t.cacheRead + t.cacheWrite
      worked += f.cost
      unpriced += f.unpriced
      updatedAt = Math.max(updatedAt, f.mtimeMs)
    }
    const units: SessionTokens = {
      promptUnits: counts.input,
      replyUnits: counts.output,
      reusedUnits: counts.cacheRead,
      storedUnits: counts.cacheWrite,
    }

    const model = s.main.model
    const status = statusLine(rec.id, learn(rec.id))
    const same = sameModel(status, model)

    const used = s.main.used
    let windowTokens: SessionUsage['windowTokens'] = null
    if (used !== null) {
      const f = figure(status, model, used, rec.model)
      windowTokens = { consumed: used, bucket: f.window, percentUsed: f.pct, precise: f.exact }
    }

    const modelName = (same && status!.name !== null ? status!.name : null) ?? modelInfo(model)?.name ?? null

    const subscription = host.isSubscription(rec.providerId)
    let costUsd: number | null = null
    let costExact = false
    if (subscription) {
      const mainTime = mainExists ? s.main.mtimeMs : 0
      if (status !== null && status.cost !== null && status.mtimeMs >= mainTime - STATUS_COST_SLACK_MS) {
        costUsd = round4(status.cost)
        costExact = true
      } else if (unpriced > 0 && worked === 0) {
        costUsd = null
      } else {
        costUsd = round4(worked)
      }
    }

    // The host's windows go on into the strip as they come.
    const windows = subscription ? host.usage() : { shortWindow: null, weeklyWindow: null, comesFrom: 'nothing' as const }

    return {
      llm: model,
      modelCaption: modelName,
      windowTokens,
      units,
      workerUnits: agentTokens,
      dollars: costUsd,
      preciseCost: costExact,
      shortWindow: windows.shortWindow,
      weeklyWindow: windows.weeklyWindow,
      allowanceFrom: windows.comesFrom,
      revisedTime: updatedAt,
    }
  }

  return { sessionUsage, contextOf }
}
