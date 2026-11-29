// Claude Code's "Ready for review" section of `claude agents`, for Home (docs/DECISIONS.md, "Claude Code 2.1.332:
// Ready for review on Home"). Claude Code 2.1.332 sorts its agents view into four sections: Ready for review, Needs
// input, Working and Completed. The rule below is the one its agents view applies, read from that version, and the
// pull requests' statuses are the ones Claude Code itself keeps in `<claude dir>/gh-pr-status-cache.json`.
//
// This module reads that one file and nothing else, starts no process and never reaches the network: Claude Code's own
// agents view fetches the statuses (through `gh`) and writes the file. What leaves here is a count, never a title or
// an address.

import { readFileSync, statSync } from 'node:fs'

/** The most bytes of the cache file read; a bigger one reads as no statuses. */
export const PR_CACHE_MAX_BYTES = 2 * 1024 * 1024

export type PrState = 'OPEN' | 'MERGED' | 'CLOSED' | 'DRAFT'
export type PrReview = 'APPROVED' | 'CHANGES_REQUESTED' | 'REVIEW_REQUIRED' | null
/** One pull request's status, as Claude Code caches it. */
export type PrStatus = {
  number: number
  title: string
  state: PrState
  checks: { passed: number; failed: number; pending: number }
  review: PrReview
  additions: number
  deletions: number
}
export type PrStatuses = ReadonlyMap<string, PrStatus>

/** Claude Code's sections of its agents view, in its order. */
export type AgentsSection = 'review' | 'blocked' | 'working' | 'done'

const STATES = new Set(['OPEN', 'MERGED', 'CLOSED', 'DRAFT'])
const REVIEWS = new Set(['APPROVED', 'CHANGES_REQUESTED', 'REVIEW_REQUIRED'])
/** A link with a control character in it is no link (Claude Code passes such children over). */
const CONTROL = /[\x00-\x1F\x7F-\x9F]/
/** The template a job runs when no agent is named. */
const DEFAULT_TEMPLATE = 'claude'

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)
const num = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v)

/** One cache entry as a status; null when it isn't one (Claude Code drops those too). */
export function prStatusOf(v: unknown): PrStatus | null {
  if (!isObject(v)) return null
  const c = v.checks
  if (!num(v.number) || typeof v.title !== 'string' || typeof v.state !== 'string' || !STATES.has(v.state)) return null
  if (!isObject(c) || !num(c.passed) || !num(c.failed) || !num(c.pending)) return null
  if (!(v.review === null || (typeof v.review === 'string' && REVIEWS.has(v.review)))) return null
  if (!num(v.additions) || !num(v.deletions)) return null
  return {
    number: v.number,
    title: v.title,
    state: v.state as PrState,
    checks: { passed: c.passed, failed: c.failed, pending: c.pending },
    review: v.review as PrReview,
    additions: v.additions,
    deletions: v.deletions,
  }
}

/** The cache file's text as statuses by pull request address; empty when it isn't an object of them. */
export function parsePrCache(text: string): Map<string, PrStatus> {
  const out = new Map<string, PrStatus>()
  let o: unknown
  try {
    o = JSON.parse(text)
  } catch {
    return out
  }
  if (!isObject(o)) return out
  for (const [href, v] of Object.entries(o)) {
    const s = prStatusOf(v)
    if (s) out.set(href, s)
  }
  return out
}

/**
 * A reader of the cache file at [path]: each call looks at the file (a stat) and reads it again only when it changed.
 * Missing, unreadable, broken or bigger than [maxBytes]: no statuses, never a throw.
 */
export function prCacheReader(path: string, maxBytes: number = PR_CACHE_MAX_BYTES): () => PrStatuses {
  let seen = ''
  let held: PrStatuses = new Map()
  return () => {
    let stamp: string
    let size: number
    try {
      const st = statSync(path)
      if (!st.isFile()) throw new Error('not a file')
      size = st.size
      stamp = `${st.ino}:${st.size}:${st.mtimeMs}`
    } catch {
      seen = ''
      held = new Map()
      return held
    }
    if (stamp === seen) return held
    seen = stamp
    if (size > maxBytes) {
      held = new Map()
      return held
    }
    try {
      held = parsePrCache(readFileSync(path, 'utf8'))
    } catch {
      held = new Map()
    }
    return held
  }
}

/** The verdict Claude Code gives a pull request: merged, inactive (closed or a draft), error, success or warning. */
export function prVerdict(p: PrStatus): 'merged' | 'inactive' | 'error' | 'success' | 'warning' {
  if (p.state === 'MERGED') return 'merged'
  if (p.state === 'CLOSED' || p.state === 'DRAFT') return 'inactive'
  if (p.checks.failed > 0 || p.review === 'CHANGES_REQUESTED') return 'error'
  if (p.checks.pending === 0 && p.review !== 'REVIEW_REQUIRED') return 'success'
  return 'warning'
}

/** An open pull request that wants the owner: failing, changes asked for, or still pending and not yet approved. */
export function prWantsReview(p: PrStatus | undefined): boolean {
  if (!p || p.state !== 'OPEN') return false
  const v = prVerdict(p)
  return v === 'error' || (v === 'warning' && p.review !== 'APPROVED')
}

type Child = { kind: unknown; href: unknown }

/** The job's children that are links (any whose address has no control character); none when it has none. */
function links(state: Record<string, unknown>): Child[] {
  const c = state.children
  if (!Array.isArray(c)) return []
  return c.filter((x): x is Child => isObject(x) && !CONTROL.test(String(x.href)))
}

const hrefOf = (c: Child): string => String(c.href)

/** A job that wakes itself: a routine, a self-wake, a scheduled wake in flight, or a `/loop` prompt. */
export function selfDriving(state: Record<string, unknown>): boolean {
  if (state.routine !== undefined) return true
  if (state.selfWake === true) return true
  const f = state.inFlight
  if (isObject(f) && Array.isArray(f.kinds) && f.kinds.includes('session_cron')) return true
  const loop = (v: unknown) => typeof v === 'string' && v.trim().toLowerCase().startsWith('/loop')
  return loop(state.intent) || loop(state.initialPrompt)
}

/** How a job ended, as Claude Code's agents view sees it: success, failure, stopped, or null while it goes on. */
export function jobOutcome(state: Record<string, unknown>, prs: PrStatuses | null): 'success' | 'failure' | 'stopped' | null {
  const ended = state.state === 'done' ? 'success' : state.state === 'failed' ? 'failure' : state.state === 'stopped' ? 'stopped' : null
  if (ended && state.tempo !== 'active' && !(ended === 'success' && selfDriving(state))) return ended
  const prLinks = links(state).filter((c) => c.kind !== 'frame')
  if (prs && state.tempo !== 'active' && state.template === DEFAULT_TEMPLATE && prLinks.length > 0 &&
    prLinks.every((c) => prs.get(hrefOf(c))?.state === 'MERGED')) return 'success'
  return null
}

/**
 * The live status Claude Code's agents view gives a job: an `exec` job with no respawn flags and a remote job by their
 * own tempo, any other by its process's [status] in Claude Code's process registry (`busy`, `waiting`, …; null: no
 * live process).
 */
export function liveStatus(state: Record<string, unknown>, status: string | null): string | null {
  const flags = state.respawnFlags
  if (state.template === 'exec' && Array.isArray(flags) && flags.length === 0) return state.tempo === 'active' ? 'busy' : null
  if (state.backend === 'remote') return state.tempo === 'active' ? 'busy' : state.tempo === 'blocked' ? 'waiting' : null
  return status
}

/** The section of `claude agents` a job (its `state.json`, [state]) sits in, with [status] its process's registry status. */
export function agentsSection(state: Record<string, unknown>, prs: PrStatuses, status: string | null): AgentsSection {
  const w = liveStatus(state, status)
  if (w === 'busy') return 'working'
  const outcome = jobOutcome(state, prs)
  if (outcome === 'failure' || outcome === 'stopped') return 'done'
  if (w === 'waiting') return 'blocked'
  if (!selfDriving(state) && links(state).some((c) => prWantsReview(prs.get(hrefOf(c))))) return 'review'
  if (outcome === 'success') return 'done'
  if (state.tempo === 'blocked') return 'blocked'
  return 'working'
}

/** How many of the job's pull requests put it in Ready for review; 0 when it isn't there. */
export function reviewCount(state: Record<string, unknown>, prs: PrStatuses, status: string | null): number {
  if (agentsSection(state, prs, status) !== 'review') return 0
  const hrefs = new Set(links(state).map(hrefOf).filter((h) => prWantsReview(prs.get(h))))
  return hrefs.size
}
