// Turns the per-file numbers of every transcript into per-day Claude Code records.

import { dayKey, HOUR, splitByDay, unionIntervals, type Interval } from './calendar.ts'
import { emptyClaudeDay, type ClaudeDay, type ProjectTotals, type Run } from './store.ts'
import { addTally, tallySum, type Contribution, type LimitEvent, type LimitWindow, type TranscriptFile } from './transcript.ts'

export type LiveDay = ClaudeDay & { fileSet: Set<string> }
export type LiveSession = {
  id: string; title: string; project: string; startedAt: number
  perDay: Map<string, number>
  total: number
}
export type LiveData = { days: Map<string, LiveDay>; sessions: LiveSession[] }

const LIMIT_SPAN: Record<LimitWindow, number> = { short: 5 * HOUR, weekly: 7 * 24 * HOUR, model: 7 * 24 * HOUR }

/** The project a folder belongs to: worktrees under <repo>/.claude/worktrees/ belong to <repo>. */
export function projectOf(cwd: string | null | undefined): { name: string; path: string } {
  let p = (cwd ?? '').replace(/[\\/]+$/, '')
  const m = /[\\/]\.claude[\\/]worktrees[\\/][^\\/]/.exec(p)
  if (m) p = p.slice(0, m.index)
  const parts = p.split(/[\\/]/)
  return { name: parts[parts.length - 1] ?? '', path: p }
}

export const projectKey = (p: { name: string; path: string }): string => (p.path ? p.path : `name:${p.name}`)

export function computeLive(files: Iterable<TranscriptFile>): LiveData {
  const days = new Map<string, LiveDay>()
  const day = (key: string): LiveDay => {
    let d = days.get(key)
    if (!d) days.set(key, (d = { ...emptyClaudeDay(), fileSet: new Set() }))
    return d
  }
  const project = (d: LiveDay, p: { name: string; path: string }): ProjectTotals => {
    const k = projectKey(p)
    return (d.projects[k] ??= { name: p.name, path: p.path, ms: 0, tokens: 0, sessions: 0 })
  }

  // group by session
  const groups = new Map<string, { main: TranscriptFile | null; subs: TranscriptFile[] }>()
  const all: TranscriptFile[] = []
  for (const f of files) {
    all.push(f)
    let g = groups.get(f.sessionId)
    if (!g) groups.set(f.sessionId, (g = { main: null, subs: [] }))
    if (f.kind === 'main') g.main = f
    else g.subs.push(f)
  }

  // forked copies: each copied message counts once, in the oldest file holding it
  const holders = new Map<string, TranscriptFile[]>()
  for (const f of all) for (const id of f.copies.keys()) {
    const h = holders.get(id)
    if (h) h.push(f)
    else holders.set(id, [f])
  }
  const countedCopy = new Map<TranscriptFile, Set<string>>()
  for (const [id, h] of holders) {
    if (all.some((f) => f.ids.has(id))) continue
    let owner = h[0]
    for (const f of h) {
      const a = f.firstTs ?? Infinity
      const b = owner.firstTs ?? Infinity
      if (a < b || (a === b && f.path < owner.path)) owner = f
    }
    let set = countedCopy.get(owner)
    if (!set) countedCopy.set(owner, (set = new Set()))
    set.add(id)
  }

  const sessions: LiveSession[] = []
  const everyBusy: Interval[] = []
  const limitEvents: LimitEvent[] = []

  const contribute = (key: string, c: Contribution, proj: { name: string; path: string }): void => {
    const d = day(key)
    addTally(d.tokens, c.tally)
    project(d, proj).tokens += tallySum(c.tally)
    d.asked += c.asked
    for (const [name, k] of c.tools) {
      d.tools[name] = (d.tools[name] ?? 0) + k
      d.toolRuns += k
    }
    for (const p of c.files) d.fileSet.add(p)
  }

  for (const [sid, g] of groups) {
    const members = g.main ? [g.main, ...g.subs] : g.subs
    const cwdSource = g.main?.firstCwd ?? g.subs.find((s) => s.firstCwd)?.firstCwd ?? null
    const proj = projectOf(cwdSource)

    const busy = unionIntervals(members.flatMap((f) => f.intervals))
    everyBusy.push(...busy)
    const perDay = new Map<string, number>()
    let total = 0
    for (const [s, e] of busy) {
      splitByDay(s, e, (key, ms) => {
        const d = day(key)
        d.ms += ms
        project(d, proj).ms += ms
        perDay.set(key, (perDay.get(key) ?? 0) + ms)
        total += ms
      })
    }
    for (const sub of g.subs) {
      for (const [s, e] of unionIntervals(sub.intervals)) splitByDay(s, e, (key, ms) => { day(key).helperMs += ms })
      if (sub.firstTs !== null) day(dayKey(sub.firstTs)).helpers++
    }
    if (g.main && g.main.firstTs !== null) {
      const d = day(dayKey(g.main.firstTs))
      d.sessions++
      project(d, proj).sessions++
    }
    for (const f of members) {
      for (const [key, c] of f.days) contribute(key, c, proj)
      const counted = countedCopy.get(f)
      if (counted) for (const id of counted) {
        const c = f.copies.get(id)
        if (c) contribute(c.day, c, proj)
      }
      limitEvents.push(...f.limits)
    }
    if (g.main && g.main.firstTs !== null) {
      sessions.push({ id: sid, title: g.main.title(), project: proj.name, startedAt: g.main.firstTs, perDay, total })
    } else if (total > 0) {
      const first = Math.min(...g.subs.map((s) => s.firstTs ?? Infinity))
      sessions.push({ id: sid, title: g.subs[0]?.title() ?? '', project: proj.name, startedAt: first, perDay, total })
    }
  }

  for (const [s, e] of unionIntervals(everyBusy)) splitByDay(s, e, (key, ms) => { day(key).elapsedMs += ms })

  // limits: same kind and same reset words within the kind's span are one limit, on the day it began
  limitEvents.sort((a, b) => a.at - b.at)
  const open: { kind: LimitWindow; words: string; at: number }[] = []
  for (const ev of limitEvents) {
    const hit = open.find((o) => o.kind === ev.kind && o.words === ev.words && ev.at - o.at <= LIMIT_SPAN[ev.kind])
    if (hit) continue
    open.push(ev)
    day(dayKey(ev.at)).limits[ev.kind]++
  }

  // each day's longest session
  for (const s of sessions) {
    for (const [key, ms] of s.perDay) {
      const d = day(key)
      if (!d.longest || ms > d.longest.ms) {
        d.longest = { id: s.id, title: s.title, project: s.project, ms, startedAt: s.startedAt } satisfies Run
      }
    }
  }
  for (const d of days.values()) d.files = d.fileSet.size

  return { days, sessions }
}
