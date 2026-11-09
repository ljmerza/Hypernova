// Pure translation of Codex's rate-limit data into usage windows.
import type { Usage, Window } from './contract.ts'

export function windowsOf(snapshot: any, now: number = Date.now()): Usage {
  const out: Usage = { fiveHour: null, sevenDay: null, limited: !!snapshot?.rateLimitReachedType, observedAt: now }
  for (const key of ['primary', 'secondary'] as const) {
    const w = snapshot?.[key]
    if (!w || typeof w !== 'object' || typeof w.usedPercent !== 'number') continue
    const win: Window = {
      pct: Math.min(100, Math.max(0, w.usedPercent)),
      resetsAt: typeof w.resetsAt === 'number' ? w.resetsAt * 1000 : 0,
    }
    const mins = typeof w.windowDurationMins === 'number' ? w.windowDurationMins : 0
    if (mins === 300) out.fiveHour = win
    else if (mins === 10080) out.sevenDay = win
    else if (mins < 1440) { if (!out.fiveHour) out.fiveHour = win }
    else if (!out.sevenDay) out.sevenDay = win
  }
  return out
}

/** A window whose reset is past has started again: 0% used, the reset moved on by whole periods. */
export function rolled(w: Window | null, period: number, now: number): Window | null {
  if (!w) return null
  if (w.resetsAt > 0 && w.resetsAt < now) {
    return { pct: 0, resetsAt: w.resetsAt + Math.ceil((now - w.resetsAt) / period) * period }
  }
  return w
}
