import type { ApiErrorFacts } from '../../../src/blockers/types.ts'

// Tue Nov 17 2026 12:00:00 UTC
export const AT = Date.UTC(2026, 10, 17, 12, 0, 0)
export const MIN = 60_000
export const HOUR = 3_600_000
export const DAY = 86_400_000
export const WEEK = 7 * DAY

export function built(f: Partial<ApiErrorFacts>): ApiErrorFacts {
  return { builtIn: true, at: AT, ...f }
}

export function other(f: Partial<ApiErrorFacts>): ApiErrorFacts {
  return { builtIn: false, at: AT, ...f }
}

export function provider(condition: string, tone: string, text: string, resetsAt: number | null) {
  return { kind: 'provider', tone, text, account: null, provider: condition, resetsAt, check: false }
}

export function notice(tone: string, text: string) {
  return { kind: null, tone, text, account: null, provider: null, resetsAt: null, check: false }
}
