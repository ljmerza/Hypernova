// Activity ledger: how much work did the agents do here, in a chosen period?

import { existsSync, readFileSync, renameSync } from 'node:fs'
import { readdir, readFile, stat } from 'node:fs/promises'
import { join } from 'node:path'
import { shiftDate, dateKey, SIXTY_MINUTES, isDayKey, keyStart, midnightOf, MINUTE } from './calendar.ts'
import { computeLive, projectKey, workspaceOf, type LiveData, type LiveDay } from './live.ts'
import {
  emptyCodexDay, emptyHostDay, emptyStore, importPrior, parseStore, writeAtomic,
  type ClaudeDay, type CodexDaily, type HostDay, type LimitEpisode, type ProjectTotals, type Stint, type StoreData,
} from './store.ts'
import { Ownership } from './copies.ts'
import { addTally, groupTool, readAppended, tallySum, TranscriptFile, zeroTally, type TokenCounts as TokenTally } from './transcript.ts'

// The words clients use (Change 3). The old words (day, week, month, year) are no longer accepted.
export type Period = 'today' | 'last7' | 'last30' | 'sinceJanuary' | 'lifetime'
const PERIODS: readonly Period[] = ['today', 'last7', 'last30', 'sinceJanuary', 'lifetime']

export function periodFrom(text: string | null): Period | null {
  if (text === null) return 'last7'
  const t = text.trim().toLowerCase()
  return PERIODS.find((p) => p.toLowerCase() === t) ?? null
}

export type LedgerOptions = {
  claudeHome: string
  storeFile: string
  priorStoreFile?: string
  priorCodexFile?: string
  now?: () => number
  warn?: (message: string) => void
}

export type CodexRound = {
  thread: string; title: string; cwd: string; at: number; ms: number | null
  ownerMessages: number; tools: Record<string, number>; filesEdited: number
}
export type CodexAllowance = {
  thread: string; cwd: string; at: number
  threadTotal: { input: number; cached: number; output: number }
}

// The report's wire names (Change 3). Internally, and in every file, the old names stay (see TokenTally).
export type TokenSums = { newUnits: number; outUnits: number; reusedUnits: number; cacheStored: number }   // tokens
type AgentTotals = { ms: number; tokens: number; sessions: number; asked: number; toolRuns: number }
type EngineTotals = { timeSpent: number; units: number; chats: number; prompted: number; toolRuns: number }
export type ActivityReport = {
  span: Period
  periodStart: number; periodEnd: number; computedTime: number
  firstWorkDay: string | null
  localCountsSince: number
  timeUse: { summedMs: number; elapsedMs: number; helperMs: number }
  unitTotals: TokenSums
  newChats: number; helpersStarted: number
  prompted: { overall: number; viaApp: number; spoken: number }
  toolRuns: { overall: number; leaders: { function: string; tally: number }[] }
  distinctFilesChanged: number
  decisions: { overall: number; onPhone: number; onServer: number }
  limitsReached: { shortWindow: number; weeklyWindow: number; modelWindow: number }
  peakDay: { date: string; timeSpent: number; units: number } | null
  longestRun: { ref: string; heading: string; workspace: string; timeSpent: number; launchTime: number } | null
  runOfDays: number
  workspaces: { handle: string; location: string; timeSpent: number; units: number; chats: number }[]
  trailing30: { date: string; timeSpent: number; codexTimeSpent: number; elapsedMs: number; units: number; chats: number; prompted: number }[]
  perEngine: { claude: EngineTotals; codex?: EngineTotals }
  earlierVersions?: { startDay: string; firstCountedDay: string; chats: number; toolRuns: number }
}

const toWireTally = (t: TokenTally): TokenSums =>
  ({ newUnits: t.fresh, outUnits: t.written, reusedUnits: t.cacheRead, cacheStored: t.cacheStored })
const toEngine = (a: AgentTotals): EngineTotals =>
  ({ timeSpent: a.ms, units: a.tokens, chats: a.sessions, prompted: a.asked, toolRuns: a.toolRuns })

export type Ledger = {
  start(firstLookMs?: number, everyMs?: number): void
  stop(): void
  report(period: Period, options?: { fresh?: boolean }): Promise<ActivityReport>
  noteInbound(input: { paired: boolean; dictated: boolean }): void
  noteDecision(input: { paired: boolean }): void
  noteLimit(kind: string, at?: number, resetsAt?: number | null): boolean
  noteCodexTurn(turn: CodexRound): void
  noteCodexUsage(usage: CodexAllowance): void
  noteCodexBaseline(input: { thread: string; threadTotal: { input: number; cached: number; output: number } }): void
  flush(): void
}

const REUSE_MS = 15_000
const CODEX_TURN_CAP = 6 * SIXTY_MINUTES
const LIMIT_MERGE_MS = 30 * MINUTE
const SAVE_DELAY_MS = 2_000
const MAX_DIR_DEPTH = 8

const fin = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : 0)

/** Does the live (transcript) day add up to at least the kept one? */
function covers(live: ClaudeDay, kept: ClaudeDay): boolean {
  return live.ms >= kept.ms && tallySum(live.tokens) >= tallySum(kept.tokens) && live.sessions >= kept.sessions &&
    live.toolRuns >= kept.toolRuns && live.asked >= kept.asked && live.helpers >= kept.helpers
}

function toKept(d: LiveDay): ClaudeDay {
  const { fileSet: _unused, ...rest } = d
  return JSON.parse(JSON.stringify(rest))
}

function hasClaudeWork(d: ClaudeDay | undefined): boolean {
  return !!d && (d.ms > 0 || tallySum(d.tokens) > 0 || d.sessions > 0 || d.toolRuns > 0 || d.asked > 0 || d.helpers > 0)
}
function hasCodexWork(d: CodexDaily | undefined): boolean {
  return !!d && (d.ms > 0 || tallySum(d.tokens) > 0 || d.sessions > 0 || d.toolRuns > 0 || d.asked > 0)
}
function hasHostCounts(d: HostDay | undefined): boolean {
  return !!d && (d.viaApp > 0 || d.dictated > 0 || d.onPhone > 0 || d.onServer > 0 ||
    d.limits.short > 0 || d.limits.weekly > 0 || d.limits.model > 0)
}

const better = (a: Stint | null, b: Stint | null): Stint | null => (!b || b.ms <= 0 ? a : !a || b.ms > a.ms ? b : a)

export function openLedger(options: LedgerOptions): Ledger {
  const now = options.now ?? Date.now
  const warn = options.warn ?? ((m: string) => console.warn(`[activity ledger] ${m}`))
  const { claudeHome, storeFile } = options

  const files = new Map<string, TranscriptFile>()
  const cache = new Map<Period, ActivityReport>()
  let dirty = false
  let saveTimer: ReturnType<typeof setTimeout> | null = null
  let firstTimer: ReturnType<typeof setTimeout> | null = null
  let everyTimer: ReturnType<typeof setInterval> | null = null
  let inflight: Promise<LiveData> | null = null
  let olderWarned = false

  const store: StoreData = loadStore()
  const owners = new Ownership()
  for (const [path, list] of Object.entries(store.copiedIds)) owners.loadGhosts(path, list)

  function loadStore(): StoreData {
    if (existsSync(storeFile)) {
      try {
        return parseStore(readFileSync(storeFile, 'utf8'))
      } catch (e) {
        const aside = `${storeFile}.corrupt-${now()}`
        warn(`store ${storeFile} is unreadable (${(e as Error).message}); kept aside as ${aside}, starting empty`)
        try { renameSync(storeFile, aside) } catch (err) { warn(`could not move corrupt store aside: ${(err as Error).message}`) }
        const fresh = emptyStore(now())
        save(fresh)
        return fresh
      }
    }
    const fresh = emptyStore(now())
    if (options.priorStoreFile || options.priorCodexFile) {
      importPrior(fresh, options.priorStoreFile, options.priorCodexFile, warn)
    }
    save(fresh)
    return fresh
  }

  function save(data: StoreData): void {
    try {
      writeAtomic(storeFile, JSON.stringify(data))
    } catch (e) {
      warn(`could not write ${storeFile}: ${(e as Error).message}`)
      throw e
    }
  }

  function flush(): void {
    if (saveTimer) { clearTimeout(saveTimer); saveTimer = null }
    if (!dirty) return
    try {
      save(store)
      dirty = false
    } catch { /* warned; stays dirty for the next try */ }
  }

  function markDirty(): void {
    dirty = true
    if (!saveTimer) {
      saveTimer = setTimeout(() => { saveTimer = null; flush() }, SAVE_DELAY_MS)
      saveTimer.unref?.()
    }
  }

  // ---------- reading transcripts ----------

  async function listTranscripts(): Promise<Map<string, { kind: 'main' | 'sub'; sessionId: string }>> {
    const found = new Map<string, { kind: 'main' | 'sub'; sessionId: string }>()
    const root = join(claudeHome, 'projects')
    let folders
    try { folders = await readdir(root, { withFileTypes: true }) } catch { return found }
    for (const folder of folders) {
      if (!folder.isDirectory()) continue
      const dir = join(root, folder.name)
      let entries
      try { entries = await readdir(dir, { withFileTypes: true }) } catch { continue }
      for (const e of entries) {
        if (e.isFile() && e.name.endsWith('.jsonl')) {
          found.set(join(dir, e.name), { kind: 'main', sessionId: e.name.slice(0, -'.jsonl'.length) })
        } else if (e.isDirectory()) {
          await walkHelpers(join(dir, e.name), e.name, found, 0)
        }
      }
    }
    return found
  }

  async function walkHelpers(dir: string, sessionId: string, found: Map<string, { kind: 'main' | 'sub'; sessionId: string }>, depth: number): Promise<void> {
    if (depth > MAX_DIR_DEPTH) return
    let entries
    try { entries = await readdir(dir, { withFileTypes: true }) } catch { return }
    for (const e of entries) {
      const p = join(dir, e.name)
      if (e.isFile() && e.name.startsWith('agent-') && e.name.endsWith('.jsonl')) found.set(p, { kind: 'sub', sessionId })
      else if (e.isDirectory()) await walkHelpers(p, sessionId, found, depth + 1)
    }
  }

  async function readFrom(f: TranscriptFile, st: { ino: number; birthtimeMs: number; size: number; mtimeMs: number }): Promise<void> {
    f.ino = st.ino
    f.birthtimeMs = st.birthtimeMs
    f.size = st.size
    f.mtimeMs = st.mtimeMs
    if (st.size > f.offset) await readAppended(f, st.size)
  }

  async function scan(): Promise<void> {
    const found = await listTranscripts()
    for (const path of files.keys()) if (!found.has(path)) files.delete(path)
    // Oldest-written first, so a file is usually read after the files it copied from, and seldom read twice.
    const listed: { path: string; info: { kind: 'main' | 'sub'; sessionId: string }; mtimeMs: number }[] = []
    for (const [path, info] of found) {
      try {
        listed.push({ path, info, mtimeMs: (await stat(path)).mtimeMs })
      } catch {
        files.delete(path)
      }
    }
    listed.sort((a, b) => a.mtimeMs - b.mtimeMs || (a.path < b.path ? -1 : 1))
    for (const { path, info } of listed) {
      try {
        const st = await stat(path)
        let f = files.get(path)
        // A file's identity is its inode number and its birth time: ext4 hands a removed file's inode number to the
        // next file made, so the inode alone can't tell a replacement that grew (Change 6). Where the system gives no
        // birth time, Node reports 0 (or one value for every file) and the comparison changes nothing.
        if (f && (st.ino !== f.ino || st.birthtimeMs !== f.birthtimeMs || st.size < f.offset ||
          (st.size === f.size && st.mtimeMs !== f.mtimeMs))) {
          f = undefined // shrank or replaced: read again from the start
        }
        if (f && st.size === f.size && st.mtimeMs === f.mtimeMs) continue
        if (!f) {
          f = new TranscriptFile(path, info.kind, info.sessionId, owners)
          files.set(path, f)
        }
        await readFrom(f, st)
      } catch (e) {
        if ((e as NodeJS.ErrnoException).code !== 'ENOENT') warn(`could not read ${path}: ${(e as Error).message}`)
        files.delete(path)
      }
    }
    // A file that counted lines as its own which an older file turned out to hold is read again from the start.
    // Ownership only ever moves to older files, so this settles.
    for (let round = 0; round <= files.size + 1 && (owners.allStale || owners.stale.size > 0); round++) {
      const paths = owners.allStale ? [...files.keys()] : [...owners.stale].filter((p) => files.has(p))
      owners.allStale = false
      owners.stale.clear()
      for (const path of paths) {
        const old = files.get(path)!
        const f = new TranscriptFile(path, old.kind, old.sessionId, owners)
        files.set(path, f)
        try {
          await readFrom(f, { ino: old.ino, birthtimeMs: old.birthtimeMs, size: old.size, mtimeMs: old.mtimeMs })
        } catch (e) {
          if ((e as NodeJS.ErrnoException).code !== 'ENOENT') warn(`could not read ${path}: ${(e as Error).message}`)
          files.delete(path)
        }
      }
    }
    owners.stale.clear()
    owners.allStale = false
    keepGhosts()
  }

  /** Persists, per file, the ids it judged copied, so they stay copies after a restart even if the older file is gone. */
  function keepGhosts(): void {
    const next: StoreData['copiedIds'] = {}
    for (const f of [...files.values()].sort((a, b) => (a.path < b.path ? -1 : 1))) {
      if (f.foreign.size === 0) continue
      next[f.path] = owners.ghostEntries(f.foreign)
    }
    for (const path of Object.keys(store.copiedIds)) if (!files.has(path)) owners.forget(path)
    if (JSON.stringify(next) !== JSON.stringify(store.copiedIds)) {
      store.copiedIds = next
      markDirty()
    }
  }

  // ---------- older days from Claude Code's own summary ----------

  async function readOlder(): Promise<void> {
    const file = join(claudeHome, 'stats-cache.json')
    let list: { date: string; sessions: number; toolRuns: number; messages: number }[]
    try {
      const v = JSON.parse(await readFile(file, 'utf8'))
      if (!v || typeof v !== 'object' || !Array.isArray(v.dailyActivity)) throw new Error('no dailyActivity list')
      list = v.dailyActivity.map((e: any) => {
        if (!e || typeof e !== 'object' || !isDayKey(e.date)) throw new Error('an entry has no valid date')
        const count = (x: unknown): number => {
          if (x === undefined || x === null) return 0
          if (typeof x !== 'number' || !Number.isFinite(x) || x < 0) throw new Error('an entry has a bad count')
          return x
        }
        return { date: e.date, sessions: count(e.sessionCount), toolRuns: count(e.toolCallCount), messages: count(e.messageCount) }
      })
    } catch (e) {
      if (!olderWarned) {
        olderWarned = true
        const why = (e as NodeJS.ErrnoException).code === 'ENOENT' ? 'missing' : (e as Error).message
        warn(`${file}: ${why}; no older days`)
      }
      return
    }
    for (const d of list) {
      if (store.older[d.date]) continue
      if (d.sessions <= 0 && d.toolRuns <= 0 && d.messages <= 0) continue
      store.older[d.date] = { sessions: d.sessions, toolRuns: d.toolRuns }
      markDirty()
    }
  }

  // ---------- the look: read, keep finished days ----------

  function keepFinished(live: LiveData): void {
    const today = dateKey(now())
    for (const [key, d] of live.days) {
      if (key >= today) continue
      const kept = store.days[key]
      if (kept && !covers(d, kept)) continue
      const next = toKept(d)
      if (kept && JSON.stringify(kept) === JSON.stringify(next)) continue
      store.days[key] = next
      markDirty()
    }
    for (const s of live.sessions) {
      if (s.total > 0 && (!store.longest || s.total > store.longest.ms)) {
        store.longest = { id: s.id, title: s.title, project: s.project, ms: s.total, startedAt: s.startedAt }
        markDirty()
      }
    }
  }

  async function lookOnce(): Promise<LiveData> {
    await scan()
    await readOlder()
    const live = computeLive(files.values())
    keepFinished(live)
    flush()
    return live
  }

  function look(): Promise<LiveData> {
    if (!inflight) {
      inflight = lookOnce().finally(() => { inflight = null })
    }
    return inflight
  }

  // ---------- building a report ----------

  function claudeDayFor(key: string, live: LiveData): { d: ClaudeDay; fileSet: Set<string> | null } | null {
    const l = live.days.get(key)
    const kept = store.days[key]
    if (l && (!kept || covers(l, kept))) return { d: l, fileSet: l.fileSet }
    if (kept) return { d: kept, fileSet: null }
    return null
  }

  function buildReport(period: Period, live: LiveData): ActivityReport {
    const nowMs = now()
    const today = dateKey(nowMs)
    const keys = new Set<string>([...live.days.keys(), ...Object.keys(store.days), ...Object.keys(store.codex), ...Object.keys(store.host)])
    const sortedKeys = [...keys].filter((k) => k <= today).sort()

    let firstWorkDay: string | null = null
    let firstCountedDay: string | null = null
    for (const k of sortedKeys) {
      const c = claudeDayFor(k, live)?.d
      const work = hasClaudeWork(c) || hasCodexWork(store.codex[k])
      if (work && !firstWorkDay) firstWorkDay = k
      if (!firstCountedDay && (work || hasHostCounts(store.host[k]))) firstCountedDay = k
      if (firstWorkDay && firstCountedDay) break
    }

    const d0 = new Date(nowMs)
    let periodStart: number
    switch (period) {
      case 'today': periodStart = midnightOf(nowMs); break
      case 'last7': periodStart = new Date(d0.getFullYear(), d0.getMonth(), d0.getDate() - 6).getTime(); break
      case 'last30': periodStart = new Date(d0.getFullYear(), d0.getMonth(), d0.getDate() - 29).getTime(); break
      case 'sinceJanuary': periodStart = new Date(d0.getFullYear(), 0, 1).getTime(); break
      default: periodStart = firstWorkDay ? keyStart(firstWorkDay) : midnightOf(nowMs)
    }
    const startKey = period === 'lifetime' ? '' : dateKey(periodStart)
    const inPeriod = (k: string): boolean => k >= startKey && k <= today

    const usage = zeroTally()
    const claude: AgentTotals = { ms: 0, tokens: 0, sessions: 0, asked: 0, toolRuns: 0 }
    const codex: AgentTotals = { ms: 0, tokens: 0, sessions: 0, asked: 0, toolRuns: 0 }
    let elapsedMs = 0, helperMs = 0, helpers = 0, viaApp = 0, dictated = 0, onPhone = 0, onServer = 0
    let filesCounted = 0
    const fileSet = new Set<string>()
    const tools = new Map<string, number>()
    const limits = { shortWindow: 0, weeklyWindow: 0, modelWindow: 0 }
    const projects = new Map<string, ProjectTotals>()
    let peak: { date: string; ms: number; tokens: number } | null = null
    let longest: Stint | null = null
    const codexThreads = new Map<string, Stint>()

    const addProjects = (from: Record<string, ProjectTotals>): void => {
      for (const [k, p] of Object.entries(from)) {
        const t = projects.get(k)
        if (t) { t.ms += p.ms; t.tokens += p.tokens; t.sessions += p.sessions }
        else projects.set(k, { ...p })
      }
    }
    const addTools = (from: Record<string, number>): number => {
      let sum = 0
      for (const [name, k] of Object.entries(from)) { tools.set(name, (tools.get(name) ?? 0) + k); sum += k }
      return sum
    }

    for (const k of sortedKeys) {
      if (!inPeriod(k)) continue
      let dayMs = 0, dayTokens = 0
      const c = claudeDayFor(k, live)
      if (c) {
        const d = c.d
        addTally(usage, d.tokens)
        claude.ms += d.ms; claude.tokens += tallySum(d.tokens); claude.sessions += d.sessions
        claude.asked += d.asked; claude.toolRuns += d.toolRuns
        elapsedMs += d.elapsedMs; helperMs += d.helperMs; helpers += d.helpers
        const named = addTools(d.tools)
        if (d.toolRuns > named) tools.set('Other', (tools.get('Other') ?? 0) + d.toolRuns - named)
        if (c.fileSet) for (const p of c.fileSet) fileSet.add(p)
        else filesCounted += d.files
        limits.shortWindow += d.limits.short; limits.weeklyWindow += d.limits.weekly; limits.modelWindow += d.limits.model
        addProjects(d.projects)
        longest = better(longest, d.longest)
        dayMs += d.ms; dayTokens += tallySum(d.tokens)
      }
      const x = store.codex[k]
      if (x) {
        addTally(usage, x.tokens)
        codex.ms += x.ms; codex.tokens += tallySum(x.tokens); codex.sessions += x.sessions
        codex.asked += x.asked; codex.toolRuns += x.toolRuns
        elapsedMs += x.ms
        const named = addTools(x.tools)
        if (x.toolRuns > named) tools.set('Other', (tools.get('Other') ?? 0) + x.toolRuns - named)
        filesCounted += x.files
        addProjects(x.projects)
        longest = better(longest, x.longest)
        for (const [id, t] of Object.entries(x.threads)) {
          const r = codexThreads.get(id)
          if (r) {
            r.ms += t.ms
            if (t.startedAt && t.startedAt < r.startedAt) r.startedAt = t.startedAt
            if (t.title) r.title = t.title
          } else {
            codexThreads.set(id, { id, title: t.title, project: t.project, ms: t.ms, startedAt: t.startedAt })
          }
        }
        dayMs += x.ms; dayTokens += tallySum(x.tokens)
      }
      const h = store.host[k]
      if (h) {
        viaApp += h.viaApp; dictated += h.dictated; onPhone += h.onPhone; onServer += h.onServer
        limits.shortWindow += h.limits.short; limits.weeklyWindow += h.limits.weekly; limits.modelWindow += h.limits.model
      }
      if (dayMs > 0 && (!peak || dayMs > peak.ms)) peak = { date: k, ms: dayMs, tokens: dayTokens }
    }

    // longest run: live sessions clipped to the period, finished days' longest, Codex threads
    for (const s of live.sessions) {
      let ms = 0
      for (const [k, v] of s.perDay) if (inPeriod(k)) ms += v
      if (ms > 0) longest = better(longest, { id: s.id, title: s.title, project: s.project, ms, startedAt: s.startedAt })
    }
    for (const r of codexThreads.values()) longest = better(longest, r)
    if (period === 'lifetime') longest = better(longest, store.longest)

    // tools: top 8, then Other
    const other = tools.get('Other') ?? 0
    tools.delete('Other')
    const ranked = [...tools].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))
    const leaders = ranked.slice(0, 8).map(([name, runs]) => ({ function: name, tally: runs }))
    const rest = ranked.slice(8).reduce((s, [, k]) => s + k, 0) + other
    if (rest > 0) leaders.push({ function: 'Other', tally: rest })

    // projects: name-only entries (imported) join a path entry with the same name
    for (const [k, p] of [...projects]) {
      if (!k.startsWith('name:')) continue
      const match = [...projects].filter(([k2, q]) => !k2.startsWith('name:') && q.name === p.name)
      if (match.length === 1) {
        const q = match[0][1]
        q.ms += p.ms; q.tokens += p.tokens; q.sessions += p.sessions
        projects.delete(k)
      }
    }
    const projectList = [...projects.values()]
      .filter((p) => p.ms > 0 || p.tokens > 0 || p.sessions > 0)
      .sort((a, b) => b.ms - a.ms || b.tokens - a.tokens || b.sessions - a.sessions)
      .slice(0, 8)
      .map((p) => ({ handle: p.name, location: p.path, timeSpent: p.ms, units: p.tokens, chats: p.sessions }))

    // per-day numbers for trailing30 and the run of days
    const dayTotals = (k: string) => {
      const c = claudeDayFor(k, live)?.d
      const x = store.codex[k]
      return {
        date: k,
        timeSpent: (c?.ms ?? 0) + (x?.ms ?? 0),
        codexTimeSpent: x?.ms ?? 0,
        elapsedMs: (c?.elapsedMs ?? 0) + (x?.ms ?? 0),
        units: (c ? tallySum(c.tokens) : 0) + (x ? tallySum(x.tokens) : 0),
        chats: (c?.sessions ?? 0) + (x?.sessions ?? 0),
        prompted: (c?.asked ?? 0) + (x?.asked ?? 0),
      }
    }
    const trailing30 = []
    for (let i = 29; i >= 0; i--) trailing30.push(dayTotals(shiftDate(today, -i)))

    let runOfDays = 0
    let k = today
    if (dayTotals(k).timeSpent < MINUTE) k = shiftDate(k, -1)
    const earliest = sortedKeys[0] ?? today
    while (k >= earliest && dayTotals(k).timeSpent >= MINUTE) {
      runOfDays++
      k = shiftDate(k, -1)
    }

    // older days: kept from Claude Code's summary, before the first day the ledger counted
    const counted = firstCountedDay ?? today
    let older: ActivityReport['earlierVersions']
    const olderKeys = Object.keys(store.older).filter((d) => d < counted && d <= today && (period === 'lifetime' || d >= startKey)).sort()
    if (olderKeys.length > 0) {
      older = { startDay: olderKeys[0], firstCountedDay: counted, chats: 0, toolRuns: 0 }
      for (const d of olderKeys) { older.chats += store.older[d].sessions; older.toolRuns += store.older[d].toolRuns }
    }

    const codexEver = Object.keys(store.codex).length > 0 || Object.keys(store.codexThreads).length > 0 ||
      Object.values(store.codexUsage).some((u) => !u.baselineOnly)

    // Keys in exactly the order of wire-fixtures/rest-activity.json.
    const report: ActivityReport = {
      span: period,
      periodStart,
      periodEnd: nowMs,
      computedTime: nowMs,
      firstWorkDay,
      localCountsSince: store.localCountsSince,
      timeUse: { summedMs: claude.ms + codex.ms, elapsedMs, helperMs },
      unitTotals: toWireTally(usage),
      newChats: claude.sessions + codex.sessions,
      helpersStarted: helpers,
      prompted: { overall: claude.asked + codex.asked, viaApp, spoken: dictated },
      toolRuns: { overall: claude.toolRuns + codex.toolRuns, leaders },
      distinctFilesChanged: fileSet.size + filesCounted,
      decisions: { overall: onPhone + onServer, onPhone, onServer },
      limitsReached: limits,
      peakDay: peak ? { date: peak.date, timeSpent: peak.ms, units: peak.tokens } : null,
      longestRun: longest
        ? { ref: longest.id, heading: longest.title, workspace: longest.project, timeSpent: longest.ms, launchTime: longest.startedAt }
        : null,
      runOfDays,
      workspaces: projectList,
      trailing30,
      perEngine: codexEver ? { claude: toEngine(claude), codex: toEngine(codex) } : { claude: toEngine(claude) },
    }
    if (older) report.earlierVersions = older
    return report
  }

  // ---------- host-reported counters ----------

  function hostDay(at: number): HostDay {
    return (store.host[dateKey(at)] ??= emptyHostDay())
  }
  function codexTotals(total: { input: number; cached: number; output: number }): { fresh: number; cached: number; output: number } {
    return {
      fresh: Math.max(0, fin(total.input) - fin(total.cached)),
      cached: fin(total.cached),
      output: fin(total.output),
    }
  }
  function codexDay(at: number): CodexDaily {
    return (store.codex[dateKey(at)] ??= emptyCodexDay())
  }
  function codexProject(d: CodexDaily, cwd: string): ProjectTotals {
    const p = workspaceOf(cwd)
    return (d.projects[projectKey(p)] ??= { name: p.name, path: p.path, ms: 0, tokens: 0, sessions: 0 })
  }
  const validAt = (at: unknown): number => (typeof at === 'number' && Number.isFinite(at) ? at : now())

  function stop(): void {
    if (firstTimer) { clearTimeout(firstTimer); firstTimer = null }
    if (everyTimer) { clearInterval(everyTimer); everyTimer = null }
    flush()
  }

  function start(firstLookMs = 90_000, everyMs = 6 * SIXTY_MINUTES): void {
    stop()
    const tick = (): void => {
      look().catch((e) => warn(`periodic look failed: ${(e as Error).message}`))
    }
    firstTimer = setTimeout(() => {
      firstTimer = null
      tick()
      everyTimer = setInterval(tick, everyMs)
      everyTimer.unref?.()
    }, firstLookMs)
    firstTimer.unref?.()
  }

  return {
    start,
    stop,

    async report(period, opts) {
      const cached = cache.get(period)
      if (cached && !opts?.fresh && now() - cached.computedTime < REUSE_MS && now() >= cached.computedTime) return cached
      const live = await look()
      const r = buildReport(period, live)
      cache.set(period, r)
      return r
    },

    noteInbound(input) {
      if (!input || !input.paired) return
      const h = hostDay(now())
      h.viaApp++
      if (input.dictated) h.dictated++
      markDirty()
    },

    noteDecision(input) {
      const h = hostDay(now())
      if (input?.paired) h.onPhone++
      else h.onServer++
      markDirty()
    },

    noteLimit(kind, at, resetsAt = null) {
      const window = kind === 'five_hour' ? 'short' : kind === 'seven_day' ? 'weekly' : kind === 'model' ? 'model' : null
      if (!window) {
        warn(`unknown limit kind ${JSON.stringify(kind)}`)
        return false
      }
      const when = validAt(at)
      const resets = typeof resetsAt === 'number' && Number.isFinite(resetsAt) ? resetsAt : null
      const k = kind as LimitEpisode['kind']
      for (const ep of store.limitEpisodes) {
        if (ep.kind !== k) continue
        const near = Math.abs(when - ep.lastAt) <= LIMIT_MERGE_MS || Math.abs(when - ep.at) <= LIMIT_MERGE_MS
        if (near || (resets !== null && ep.resetsAt === resets)) {
          if (when > ep.lastAt) ep.lastAt = when
          if (ep.resetsAt === null && resets !== null) ep.resetsAt = resets
          markDirty()
          return false
        }
      }
      store.limitEpisodes.push({ kind: k, at: when, lastAt: when, resetsAt: resets })
      const cutoff = now() - 30 * 24 * SIXTY_MINUTES
      store.limitEpisodes = store.limitEpisodes.filter((e) => e.lastAt >= cutoff || e.at >= cutoff)
      hostDay(when).limits[window]++
      cache.clear()
      markDirty()
      return true
    },

    noteCodexTurn(turn) {
      if (!turn || typeof turn.thread !== 'string') return
      const at = validAt(turn.at)
      const ms = Math.min(fin(turn.ms), CODEX_TURN_CAP)
      const d = codexDay(at)
      const p = codexProject(d, turn.cwd)
      d.ms += ms
      p.ms += ms
      if (!(turn.thread in store.codexThreads)) {
        store.codexThreads[turn.thread] = 0
        d.sessions++
        p.sessions++
      }
      store.codexThreads[turn.thread] += ms
      d.asked += fin(turn.ownerMessages)
      for (const [name, k] of Object.entries(turn.tools ?? {})) {
        const runs = fin(k)
        if (runs <= 0) continue
        const g = groupTool(name)
        d.tools[g] = (d.tools[g] ?? 0) + runs
        d.toolRuns += runs
      }
      d.files += fin(turn.filesEdited)
      const t = (d.threads[turn.thread] ??= { ms: 0, title: '', project: p.name, startedAt: at })
      t.ms += ms
      if (turn.title) t.title = turn.title
      markDirty()
    },

    noteCodexUsage(u) {
      if (!u || typeof u.thread !== 'string' || !u.threadTotal) return
      const next = codexTotals(u.threadTotal)
      const last = store.codexUsage[u.thread] ?? { fresh: 0, cached: 0, output: 0 }
      const delta = {
        fresh: Math.max(0, next.fresh - last.fresh),
        cached: Math.max(0, next.cached - last.cached),
        output: Math.max(0, next.output - last.output),
      }
      store.codexUsage[u.thread] = {
        fresh: Math.max(last.fresh, next.fresh), cached: Math.max(last.cached, next.cached), output: Math.max(last.output, next.output),
      }
      const sum = delta.fresh + delta.cached + delta.output
      if (sum > 0) {
        const d = codexDay(validAt(u.at))
        d.tokens.fresh += delta.fresh
        d.tokens.cacheRead += delta.cached
        d.tokens.written += delta.output
        codexProject(d, u.cwd).tokens += sum
      }
      markDirty()
    },

    noteCodexBaseline(b) {
      if (!b || typeof b.thread !== 'string' || !b.threadTotal) return
      const next = codexTotals(b.threadTotal)
      const last = store.codexUsage[b.thread]
      if (!last) {
        store.codexUsage[b.thread] = { ...next, baselineOnly: true }
        markDirty()
        return
      }
      // only ever raises the starting point, per kind; adds nothing to any day
      if (next.fresh <= last.fresh && next.cached <= last.cached && next.output <= last.output) return
      last.fresh = Math.max(last.fresh, next.fresh)
      last.cached = Math.max(last.cached, next.cached)
      last.output = Math.max(last.output, next.output)
      markDirty()
    },

    flush,
  }
}
