/** One session's usage, worked out from Claude Code's own files. Reads only; starts nothing. */
import * as fs from 'node:fs'
import * as path from 'node:path'
import { contextWindow, modelInfo } from './prices.ts'
import { TranscriptFile } from './transcript.ts'
import type { SessionRef, SessionTokens, SessionUsage, UsageHost } from './contract.ts'

export type * from './contract.ts'

/** A status line file older than this is ignored. */
export const STATUS_MAX_AGE_MS = 6 * 60 * 60 * 1000
/** The status line's cost is used when its file is at most this much older than the main transcript. */
export const STATUS_COST_SLACK_MS = 5000
/** A status line file larger than this is not read. */
const STATUS_MAX_BYTES = 1024 * 1024
/** Sessions remembered; the least recently asked about is forgotten first. */
const MAX_SESSIONS = 512

type StatusLine = { model: string | null; name: string | null; window: number | null; cost: number | null; mtimeMs: number }
type StatusCache = { dev: number; ino: number; size: number; mtimeMs: number; parsed: unknown }

type SessionState = {
  mainPath: string
  main: TranscriptFile
  agents: Map<string, TranscriptFile>
  status: StatusCache | null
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

export function openSessionUsage(host: UsageHost): { sessionUsage(rec: SessionRef): SessionUsage } {
  const sessions = new Map<string, SessionState>()

  function stateFor(rec: SessionRef): SessionState {
    let s = sessions.get(rec.id)
    if (s && s.mainPath === rec.transcriptPath) {
      sessions.delete(rec.id) // re-inserted: most recently asked last
    } else {
      s = { mainPath: rec.transcriptPath, main: new TranscriptFile(rec.transcriptPath, true), agents: new Map(), status: null }
    }
    sessions.set(rec.id, s)
    if (sessions.size > MAX_SESSIONS) sessions.delete(sessions.keys().next().value!)
    return s
  }

  function readStatus(s: SessionState, rec: SessionRef): StatusLine | null {
    if (!safeId(rec.id)) return null
    const file = path.join(host.statusLineFolder, rec.id + '.json')
    let st: fs.Stats
    try { st = fs.statSync(file) } catch { s.status = null; return null }
    if (!st.isFile() || st.size > STATUS_MAX_BYTES) { s.status = null; return null }
    if (Date.now() - st.mtimeMs > STATUS_MAX_AGE_MS) return null
    const c = s.status
    if (!c || c.dev !== st.dev || c.ino !== st.ino || c.size !== st.size || c.mtimeMs !== st.mtimeMs) {
      let parsed: unknown = null
      try { parsed = JSON.parse(fs.readFileSync(file, 'utf8')) } catch { parsed = null }
      s.status = { dev: st.dev, ino: st.ino, size: st.size, mtimeMs: st.mtimeMs, parsed }
    }
    const o = s.status!.parsed
    if (!isObject(o) || o.session_id !== rec.id) return null
    const model = isObject(o.model) ? o.model : {}
    const cost = isObject(o.cost) ? o.cost : {}
    const cw = isObject(o.context_window) ? o.context_window : {}
    const window = num(cw.context_window_size)
    return {
      model: str(model.id),
      name: str(model.display_name),
      window: window !== null && window > 0 ? window : null,
      cost: num(cost.total_cost_usd),
      mtimeMs: st.mtimeMs,
    }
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

    const tokens: SessionTokens = { ...s.main.tokens }
    let agentTokens = 0
    let worked = s.main.cost
    let unpriced = s.main.unpriced
    let updatedAt = mainExists ? s.main.mtimeMs : 0
    for (const f of s.agents.values()) {
      const t = f.tokens
      tokens.input += t.input
      tokens.output += t.output
      tokens.cacheRead += t.cacheRead
      tokens.cacheWrite += t.cacheWrite
      agentTokens += t.input + t.output + t.cacheRead + t.cacheWrite
      worked += f.cost
      unpriced += f.unpriced
      updatedAt = Math.max(updatedAt, f.mtimeMs)
    }

    const model = s.main.model
    const status = readStatus(s, rec)
    const sameModel = status !== null && status.model !== null && model !== null &&
      status.model.replace(/\[1m\]$/i, '') === model

    const used = s.main.used
    let context: SessionUsage['context'] = null
    if (used !== null) {
      const exact = sameModel && status!.window !== null
      const window = exact ? status!.window! : contextWindow(model, used, rec.model)
      context = { used, window, pct: Math.min(100, Math.round((used / window) * 100)), exact }
    }

    const modelName = (sameModel && status!.name !== null ? status!.name : null) ?? modelInfo(model)?.name ?? null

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

    const windows = subscription ? host.usage() : { fiveHour: null, sevenDay: null, source: 'none' as const }

    return {
      model,
      modelName,
      context,
      tokens,
      agentTokens,
      costUsd,
      costExact,
      fiveHour: windows.fiveHour,
      sevenDay: windows.sevenDay,
      usageSource: windows.source,
      updatedAt,
    }
  }

  return { sessionUsage }
}
