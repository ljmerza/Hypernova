// Token counts of Codex threads: keeps the newest `thread/tokenUsage/updated`
// facts per thread, forwards them to the ledger, the session card and the live
// output count, and builds the usage strip a phone asks for.
//
// Reads no files, no environment and no clock: time comes from the host.

export type Window = { pct: number; resetsAt: number }

export type ThreadTotal = { input: number; cached: number; output: number }

export type TokenHost = {
  now(): number // epoch ms
  /** The thread's turn clock: whether a turn is under way, when it began, when the last one ended (0: none yet). */
  turnClock(thread: string): { inTurn: boolean; turnStart: number; lastEnd: number }
  /** The session's folder, if the daemon knows the session. */
  cwdOf(thread: string): string | undefined
  /** Tokens spent in a turn, for the activity ledger. */
  noteUsage(u: { thread: string; cwd: string | undefined; at: number; threadTotal: ThreadTotal }): void
  /** Tokens that were already spent before the daemon was watching, so the ledger doesn't count them as new. */
  noteBaseline(b: { thread: string; threadTotal: ThreadTotal }): void
  /** How full the context window is, in whole percent, for the session's card. */
  setContextPct(thread: string, pct: number): void
  /** The output tokens so far, for the live count while a turn runs. */
  noteOutputTokens(thread: string, total: number, last: number): void
  /** The account's usage windows as they stand, or null when there are none to show. */
  limits(): { fiveHour: Window | null; sevenDay: Window | null } | null
  /** The display name of a model, or null when unknown. */
  modelName(model: string | null): string | null
}

export type UsageStrip = {
  model: string | null
  modelName: string | null
  context: { used: number; window: number; pct: number; exact: true } | null
  tokens: { input: number; output: number; cacheRead: number; cacheWrite: number }
  agentTokens: 0
  costUsd: null
  costExact: false
  fiveHour: Window | null
  sevenDay: Window | null
  usageSource: 'official' | 'none'
  updatedAt: number
}

export type TokenBook = {
  /** One `thread/tokenUsage/updated` notification's params for this thread. */
  update(thread: string, params: unknown): void
  /** The usage strip of a session. */
  strip(session: { id: string; model: string | null }): UsageStrip
  /** The thread is gone: drop what is kept of it. */
  forget(thread: string): void
}

/** A turn's final count often lands just after the turn ends. */
export const TURN_GRACE_MS = 10_000

/** The counts of a `total` object, read once when it arrived (undefined: no count). */
type KeptTotal = {
  inputTokens: number | undefined
  cachedInputTokens: number | undefined
  outputTokens: number | undefined
  cacheWriteInputTokens: number | undefined
}

type Kept = {
  total: KeptTotal | undefined
  used: number | undefined
  window: number | undefined
  at: number
}

type Obj = Record<string, unknown>

/** A plain object (not null, not an array). */
function asObject(v: unknown): Obj | undefined {
  return typeof v === 'object' && v !== null && !Array.isArray(v) ? (v as Obj) : undefined
}

/** Reads a property without ever throwing (hostile getters and proxies included). */
function field(o: Obj | undefined, key: string): unknown {
  if (o === undefined) return undefined
  try {
    return o[key]
  } catch {
    return undefined
  }
}

/** A count: a finite number, or a string of digits read as its number. */
export function toCount(v: unknown): number | undefined {
  if (typeof v === 'number') return Number.isFinite(v) ? v : undefined
  if (typeof v === 'string' && /^[0-9]+$/.test(v)) {
    const n = Number(v)
    return Number.isFinite(n) ? n : undefined
  }
  return undefined
}

/** used ÷ window × 100, rounded to the nearest whole number, at most 100. */
export function contextPct(used: number, window: number): number {
  return Math.min(100, Math.round((used / window) * 100))
}

function readTotal(v: unknown): KeptTotal | undefined {
  const o = asObject(v)
  if (o === undefined) return undefined
  return {
    inputTokens: toCount(field(o, 'inputTokens')),
    cachedInputTokens: toCount(field(o, 'cachedInputTokens')),
    outputTokens: toCount(field(o, 'outputTokens')),
    cacheWriteInputTokens: toCount(field(o, 'cacheWriteInputTokens')),
  }
}

function copyWindow(w: Window | null | undefined): Window | null {
  if (w === null || w === undefined) return null
  return { pct: w.pct, resetsAt: w.resetsAt }
}

export function openTokenBook(host: TokenHost): TokenBook {
  const kept = new Map<string, Kept>()

  function update(thread: string, params: unknown): void {
    const usage = asObject(field(asObject(params), 'tokenUsage'))
    const totalRaw = field(usage, 'total')
    const total = readTotal(totalRaw)
    const lastObj = asObject(field(usage, 'last'))

    const usedCount = toCount(field(lastObj, 'inputTokens'))
    const used = usedCount !== undefined && usedCount >= 0 ? usedCount : undefined
    const windowCount = toCount(field(usage, 'modelContextWindow'))
    const window = windowCount !== undefined && windowCount > 0 ? windowCount : undefined

    const now = host.now()
    kept.set(thread, { total, used, window, at: now })

    // 1. The ledger.
    if (total !== undefined) {
      const threadTotal: ThreadTotal = {
        input: total.inputTokens ?? 0,
        cached: total.cachedInputTokens ?? 0,
        output: total.outputTokens ?? 0,
      }
      const clock = host.turnClock(thread)
      const justEnded = clock.lastEnd > 0 && now - clock.lastEnd < TURN_GRACE_MS
      if (clock.inTurn || justEnded) {
        host.noteUsage({
          thread,
          cwd: host.cwdOf(thread),
          at: clock.inTurn ? clock.turnStart : now,
          threadTotal,
        })
      } else {
        host.noteBaseline({ thread, threadTotal })
      }
    }

    // 2. The card.
    if (used !== undefined && window !== undefined) {
      host.setContextPct(thread, contextPct(used, window))
    }

    // 3. The live count.
    host.noteOutputTokens(
      thread,
      total?.outputTokens ?? NaN,
      toCount(field(lastObj, 'outputTokens')) ?? NaN,
    )
  }

  function strip(session: { id: string; model: string | null }): UsageStrip {
    const k = kept.get(session.id)
    const t = k?.total
    const input = t?.inputTokens ?? 0
    const cached = t?.cachedInputTokens ?? 0
    const limits = host.limits() ?? null
    return {
      model: session.model,
      modelName: host.modelName(session.model),
      context:
        k !== undefined && k.used !== undefined && k.window !== undefined
          ? { used: k.used, window: k.window, pct: contextPct(k.used, k.window), exact: true }
          : null,
      tokens: {
        input: Math.max(0, input - cached),
        output: t?.outputTokens ?? 0,
        cacheRead: cached,
        cacheWrite: t?.cacheWriteInputTokens ?? 0,
      },
      agentTokens: 0,
      costUsd: null,
      costExact: false,
      fiveHour: limits === null ? null : copyWindow(limits.fiveHour),
      sevenDay: limits === null ? null : copyWindow(limits.sevenDay),
      usageSource: limits === null ? 'none' : 'official',
      updatedAt: k?.at ?? 0,
    }
  }

  function forget(thread: string): void {
    kept.delete(thread)
  }

  return { update, strip, forget }
}
