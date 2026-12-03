// A stand-in host: records every call it is told, starts nothing, and has a
// clock moved by hand.
import type { TokenHost, Bucket } from '../../../src/codex/tokens.ts'

export type Recorded = { fn: string; args: unknown[] }

export type FakeHost = TokenHost & {
  calls: Recorded[]
  clock: number
  turn: { inTurn: boolean; turnStart: number; lastEnd: number }
  cwds: Map<string, string>
  windows: { fiveHour: Bucket | null; sevenDay: Bucket | null } | null
  names: Map<string, string>
  /** Calls to the given host function, in order. */
  of(fn: string): unknown[][]
}

export function fakeHost(start = 1_000_000): FakeHost {
  const h: FakeHost = {
    calls: [],
    clock: start,
    turn: { inTurn: false, turnStart: 0, lastEnd: 0 },
    cwds: new Map(),
    windows: null,
    names: new Map(),
    of(fn) {
      return h.calls.filter((c) => c.fn === fn).map((c) => c.args)
    },
    now() {
      h.calls.push({ fn: 'now', args: [] })
      return h.clock
    },
    turnClock(thread) {
      h.calls.push({ fn: 'turnClock', args: [thread] })
      return { ...h.turn }
    },
    cwdOf(thread) {
      h.calls.push({ fn: 'cwdOf', args: [thread] })
      return h.cwds.get(thread)
    },
    noteUsage(u) {
      h.calls.push({ fn: 'noteUsage', args: [u] })
    },
    noteBaseline(b) {
      h.calls.push({ fn: 'noteBaseline', args: [b] })
    },
    setContextPct(thread, pct) {
      h.calls.push({ fn: 'setContextPct', args: [thread, pct] })
    },
    noteOutputTokens(thread, total, last) {
      h.calls.push({ fn: 'noteOutputTokens', args: [thread, total, last] })
    },
    limits() {
      h.calls.push({ fn: 'limits', args: [] })
      return h.windows
    },
    modelName(model) {
      h.calls.push({ fn: 'modelName', args: [model] })
      return model === null ? null : (h.names.get(model) ?? null)
    },
  }
  return h
}

/** The host calls an update makes, without the plain reads. */
export function effects(h: FakeHost): Recorded[] {
  const reads = new Set(['now', 'turnClock', 'cwdOf', 'limits', 'modelName'])
  return h.calls.filter((c) => !reads.has(c.fn))
}

export function usage(
  total: Record<string, unknown> | undefined,
  last: Record<string, unknown> | undefined,
  window?: unknown,
): unknown {
  const tokenUsage: Record<string, unknown> = {}
  if (total !== undefined) tokenUsage.total = total
  if (last !== undefined) tokenUsage.last = last
  if (window !== undefined) tokenUsage.modelContextWindow = window
  return { threadId: 'ignored-id', tokenUsage }
}
