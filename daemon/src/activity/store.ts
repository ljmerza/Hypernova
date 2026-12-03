// The ledger's own file: kept days, host-reported counters, Codex state, older days.
// Written atomically (temp file, fsync, rename) so a crash mid-write never loses data.

import { closeSync, existsSync, fsyncSync, openSync, readFileSync, renameSync, writeSync } from 'node:fs'
import { isDayKey } from './calendar.ts'
import { zeroTally, type TokenCounts } from './transcript.ts'
import type { GhostEntry } from './copies.ts'

export type Stint = { id: string; title: string; project: string; ms: number; startedAt: number }
export type ProjectTotals = { name: string; path: string; ms: number; tokens: number; sessions: number }
export type Limits = { short: number; weekly: number; model: number }
export const zeroLimits = (): Limits => ({ short: 0, weekly: 0, model: 0 })

/** One finished day of Claude Code work, as read from transcripts. */
export type ClaudeDay = {
  ms: number; elapsedMs: number; helperMs: number
  tokens: TokenCounts
  sessions: number; helpers: number; asked: number
  toolRuns: number; tools: Record<string, number>
  files: number
  projects: Record<string, ProjectTotals>
  limits: Limits
  longest: Stint | null
}

export type CodexThreadDay = { ms: number; title: string; project: string; startedAt: number }
export type CodexDaily = {
  ms: number; sessions: number; asked: number
  toolRuns: number; tools: Record<string, number>
  files: number
  tokens: TokenCounts
  projects: Record<string, ProjectTotals>
  threads: Record<string, CodexThreadDay>
  longest: Stint | null // imported days only
}

export type HostDay = { viaApp: number; dictated: number; onPhone: number; onServer: number; limits: Limits }
export type LimitEpisode = { kind: 'five_hour' | 'seven_day' | 'model'; at: number; lastAt: number; resetsAt: number | null }
/** Highest whole-thread totals accounted for. `baselineOnly`: set only by noteCodexBaseline, never by a usage report. */
export type CodexThreadUsage = { fresh: number; cached: number; output: number; baselineOnly?: true }

export type StoreData = {
  v: 1
  localCountsSince: number
  days: Record<string, ClaudeDay>
  host: Record<string, HostDay>
  codex: Record<string, CodexDaily>
  codexUsage: Record<string, CodexThreadUsage>
  codexThreads: Record<string, number>
  limitEpisodes: LimitEpisode[]
  longest: Stint | null
  older: Record<string, { sessions: number; toolRuns: number }>
  /** Per transcript path: hashed ids of the lines it holds that an older file holds too (see copies.ts). */
  copiedIds: Record<string, GhostEntry[]>
}

export function emptyStore(now: number): StoreData {
  return {
    v: 1, localCountsSince: now, days: {}, host: {}, codex: {}, codexUsage: {}, codexThreads: {},
    limitEpisodes: [], longest: null, older: {}, copiedIds: {},
  }
}

export const emptyClaudeDay = (): ClaudeDay => ({
  ms: 0, elapsedMs: 0, helperMs: 0, tokens: zeroTally(), sessions: 0, helpers: 0, asked: 0,
  toolRuns: 0, tools: {}, files: 0, projects: {}, limits: zeroLimits(), longest: null,
})
export const emptyCodexDay = (): CodexDaily => ({
  ms: 0, sessions: 0, asked: 0, toolRuns: 0, tools: {}, files: 0, tokens: zeroTally(), projects: {}, threads: {},
  longest: null,
})
export const emptyHostDay = (): HostDay => ({ viaApp: 0, dictated: 0, onPhone: 0, onServer: 0, limits: zeroLimits() })

// ---------- lenient readers ----------

const isObj = (v: unknown): v is Record<string, any> => !!v && typeof v === 'object' && !Array.isArray(v)
const n = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : 0)
const s = (v: unknown): string => (typeof v === 'string' ? v : '')

function readTally(v: any, map: 'own' | 'prior'): TokenCounts {
  if (!isObj(v)) return zeroTally()
  if (map === 'own') return { fresh: n(v.fresh), written: n(v.written), cacheRead: n(v.cacheRead), cacheStored: n(v.cacheStored) }
  return { fresh: n(v.input), written: n(v.output), cacheRead: n(v.cacheRead), cacheStored: n(v.cacheWrite) }
}

function readCounts(v: unknown): Record<string, number> {
  const out: Record<string, number> = {}
  if (isObj(v)) for (const [k, x] of Object.entries(v)) if (n(x) > 0) out[k] = n(x)
  return out
}

/** Thread ids with their busy ms; a thread with 0 ms is still a counted thread. */
function readThreadMs(v: unknown): Record<string, number> {
  const out: Record<string, number> = {}
  if (isObj(v)) for (const [k, x] of Object.entries(v)) out[k] = n(x)
  return out
}

export function readRun(v: any, msField: 'ms' | 'claudeMs' = 'ms'): Stint | null {
  if (!isObj(v)) return null
  const ms = n(v[msField] ?? v.ms)
  if (ms <= 0) return null
  return { id: s(v.id), title: s(v.title), project: s(v.project), ms, startedAt: n(v.startedAt) }
}

function readProjects(v: unknown): Record<string, ProjectTotals> {
  const out: Record<string, ProjectTotals> = {}
  if (!isObj(v)) return out
  for (const [key, p] of Object.entries(v)) {
    if (!isObj(p)) continue
    const path = s(p.path)
    const name = typeof p.name === 'string' ? p.name : key
    out[path ? path : `name:${name}`] = { name, path, ms: n(p.ms), tokens: n(p.tokens), sessions: n(p.sessions) }
  }
  return out
}

function readLimits(v: any): Limits {
  if (!isObj(v)) return zeroLimits()
  return { short: n(v.short), weekly: n(v.weekly), model: n(v.model) }
}

function readClaudeDay(v: any): ClaudeDay {
  return {
    ms: n(v.ms), elapsedMs: n(v.elapsedMs), helperMs: n(v.helperMs), tokens: readTally(v.tokens, 'own'),
    sessions: n(v.sessions), helpers: n(v.helpers), asked: n(v.asked), toolRuns: n(v.toolRuns), tools: readCounts(v.tools),
    files: n(v.files), projects: readProjects(v.projects), limits: readLimits(v.limits), longest: readRun(v.longest),
  }
}

function readCodexDay(v: any): CodexDaily {
  const threads: Record<string, CodexThreadDay> = {}
  if (isObj(v.threads)) {
    for (const [id, t] of Object.entries(v.threads)) {
      if (isObj(t)) threads[id] = { ms: n(t.ms), title: s(t.title), project: s(t.project), startedAt: n(t.startedAt) }
    }
  }
  return {
    ms: n(v.ms), sessions: n(v.sessions), asked: n(v.asked), toolRuns: n(v.toolRuns), tools: readCounts(v.tools),
    files: n(v.files), tokens: readTally(v.tokens, 'own'), projects: readProjects(v.projects), threads,
    longest: readRun(v.longest),
  }
}

function readHostDay(v: any): HostDay {
  return { viaApp: n(v.viaApp), dictated: n(v.dictated), onPhone: n(v.onPhone), onServer: n(v.onServer), limits: readLimits(v.limits) }
}

function readEpisodes(v: unknown): LimitEpisode[] {
  if (!Array.isArray(v)) return []
  const out: LimitEpisode[] = []
  for (const e of v) {
    if (!isObj(e)) continue
    const raw = s(e.kind ?? e.type ?? e.window)
    const kind = raw === 'five_hour' || raw === 'fiveHour' ? 'five_hour'
      : raw === 'seven_day' || raw === 'sevenDay' ? 'seven_day'
      : raw === 'model' ? 'model' : null
    const at = n(e.at ?? e.startedAt ?? e.start ?? e.seenAt ?? e.firstSeen)
    if (!kind || at <= 0) continue
    const resets = e.resetsAt ?? e.resets ?? null
    out.push({ kind, at, lastAt: n(e.lastAt ?? e.lastSeen) || at, resetsAt: typeof resets === 'number' ? resets : null })
  }
  return out
}

function dayMap<T>(v: unknown, read: (x: any) => T): Record<string, T> {
  const out: Record<string, T> = {}
  if (isObj(v)) for (const [k, x] of Object.entries(v)) if (isDayKey(k) && isObj(x)) out[k] = read(x)
  return out
}

function readGhosts(v: unknown): Record<string, GhostEntry[]> {
  const out: Record<string, GhostEntry[]> = {}
  if (!isObj(v)) return out
  for (const [path, list] of Object.entries(v)) {
    if (!Array.isArray(list)) continue
    const entries: GhostEntry[] = []
    for (const e of list) {
      if (isObj(e) && typeof e.at === 'number' && Number.isFinite(e.at) && typeof e.ids === 'string') {
        entries.push({ at: e.at, name: s(e.name), marked: e.marked === true, ids: e.ids })
      }
    }
    if (entries.length > 0) out[path] = entries
  }
  return out
}

/** Parses this module's own file. Throws if it is not recognizably ours. */
export function parseStore(text: string): StoreData {
  const v = JSON.parse(text)
  if (!isObj(v) || v.v !== 1 || typeof v.localCountsSince !== 'number') throw new Error('not a ledger store')
  const usage: Record<string, CodexThreadUsage> = {}
  if (isObj(v.codexUsage)) {
    for (const [k, u] of Object.entries(v.codexUsage)) {
      if (isObj(u)) usage[k] = { fresh: n(u.fresh), cached: n(u.cached), output: n(u.output), ...(u.baselineOnly === true ? { baselineOnly: true as const } : {}) }
    }
  }
  const older: StoreData['older'] = {}
  if (isObj(v.older)) {
    for (const [k, d] of Object.entries(v.older)) {
      if (isDayKey(k) && isObj(d)) older[k] = { sessions: n(d.sessions), toolRuns: n(d.toolRuns) }
    }
  }
  return {
    v: 1,
    localCountsSince: v.localCountsSince,
    days: dayMap(v.days, readClaudeDay),
    host: dayMap(v.host, readHostDay),
    codex: dayMap(v.codex, readCodexDay),
    codexUsage: usage,
    codexThreads: readThreadMs(v.codexThreads),
    limitEpisodes: readEpisodes(v.limitEpisodes),
    longest: readRun(v.longest),
    older,
    copiedIds: readGhosts(v.copiedIds),
  }
}

export function writeAtomic(file: string, text: string): void {
  const tmp = `${file}.tmp-${process.pid}`
  const fd = openSync(tmp, 'w')
  try {
    writeSync(fd, text)
    fsyncSync(fd)
  } finally {
    closeSync(fd)
  }
  renameSync(tmp, file)
  try {
    // make the rename itself durable where the platform allows it
    const dir = openSync(file.replace(/[\\/][^\\/]*$/, '') || '.', 'r')
    try { fsyncSync(dir) } finally { closeSync(dir) }
  } catch { /* not supported everywhere */ }
}

// ---------- importing earlier history ----------

function loadJson(file: string | undefined, label: string, warn: (m: string) => void): any {
  if (!file) return null
  if (!existsSync(file)) {
    warn(`${label} ${file} not found; skipped`)
    return null
  }
  try {
    const v = JSON.parse(readFileSync(file, 'utf8'))
    if (!isObj(v)) throw new Error('not an object')
    return v
  } catch (e) {
    warn(`${label} ${file} unreadable (${(e as Error).message}); skipped`)
    return null
  }
}

export function importPrior(
  store: StoreData,
  priorStoreFile: string | undefined,
  priorCodexFile: string | undefined,
  warn: (m: string) => void,
): void {
  const prior = loadJson(priorStoreFile, 'prior store', warn)
  if (prior) {
    if (typeof prior.countingSince === 'number' && prior.countingSince > 0) store.localCountsSince = prior.countingSince
    for (const [day, c] of Object.entries(dayMap(prior.counts, (x) => x))) {
      store.host[day] = {
        viaApp: n(c.phone), dictated: n(c.voice), onPhone: n(c.apPhone), onServer: n(c.apMac), limits: zeroLimits(),
      }
    }
    for (const [day, d] of Object.entries(dayMap(prior.days, (x) => x))) {
      const lim = isObj(d.limits) ? d.limits : {}
      store.days[day] = {
        ms: n(d.claudeMs), elapsedMs: n(d.wallMs), helperMs: n(d.agentMs), tokens: readTally(d.tokens, 'prior'),
        sessions: n(d.sessions), helpers: n(d.agents), asked: n(d.prompts), toolRuns: n(d.toolCalls),
        tools: readCounts(d.tools), files: n(d.filesEdited), projects: readProjects(d.projects),
        limits: { short: n(lim.fiveHour), weekly: n(lim.sevenDay), model: n(lim.model) },
        longest: readRun(d.longest, 'claudeMs'),
      }
    }
    store.longest = readRun(prior.longest, 'claudeMs')
    store.limitEpisodes = readEpisodes(prior.limits)
    for (const [day, b] of Object.entries(dayMap(prior.backfillDays, (x) => x))) {
      store.older[day] = { sessions: n(b.sessions), toolRuns: n(b.toolCalls) }
    }
  }
  const codex = loadJson(priorCodexFile, 'prior Codex file', warn)
  if (codex) {
    for (const [day, d] of Object.entries(dayMap(codex.days, (x) => x))) {
      store.codex[day] = {
        ms: n(d.ms), sessions: n(d.sessions), asked: n(d.prompts), toolRuns: n(d.toolCalls), tools: readCounts(d.tools),
        files: n(d.filesEdited), tokens: readTally(d.tokens, 'prior'), projects: readProjects(d.projects), threads: {},
        longest: readRun(d.longest),
      }
    }
    if (isObj(codex.counted)) {
      for (const [thread, t] of Object.entries(codex.counted)) {
        if (isObj(t)) store.codexUsage[thread] = { fresh: n(t.input), cached: n(t.cacheRead), output: n(t.output) }
      }
    }
    Object.assign(store.codexThreads, readThreadMs(codex.threadMs))
  }
}
