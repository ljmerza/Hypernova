// Pure readers of provider answers. Only numbers and model ids come out; nothing else of a body is read.
import type { ProviderBalance } from './contract.ts'

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function finite(v: unknown): v is number {
  return typeof v === 'number' && Number.isFinite(v)
}

function round4(n: number): number {
  const r = Math.round(n * 1e4) / 1e4
  return Object.is(r, -0) ? 0 : r
}

function money(v: unknown): number | null {
  return finite(v) ? round4(v) : null
}

function count(v: unknown): number | null {
  return finite(v) && v >= 0 ? Math.floor(v) : null
}

/** OpenRouter's `GET /v1/key` answer, as numbers only. */
export function parseKey(body: unknown, now: number = Date.now()): ProviderBalance | null {
  if (!isObject(body)) return null
  const data = body.data
  if (!isObject(data)) return null
  const budget = data.effective_budget
  const fromBudget = isObject(budget) ? money(budget.remaining_usd) : null
  const leftOver = fromBudget ?? money(data.limit_remaining)
  const free = data.free_model_daily_requests
  return {
    leftOver,
    spentToday: money(data.usage_daily),
    freeRemaining: isObject(free) ? count(free.remaining) : null,
    freeCap: isObject(free) ? count(free.limit) : null,
    verifiedTime: now,
    trouble: null,
  }
}

export const MAX_MODEL_IDS = 50
export const MAX_ID_LENGTH = 120

/** The model ids an Anthropic- or OpenAI-shaped `/v1/models` answer lists. */
export function modelIds(body: unknown): string[] {
  if (!isObject(body) || !Array.isArray(body.data)) return []
  const out: string[] = []
  const seen = new Set<string>()
  for (const entry of body.data) {
    if (out.length >= MAX_MODEL_IDS) break
    if (!isObject(entry)) continue
    const id = entry.id
    if (typeof id !== 'string' || id.trim() === '' || id.length > MAX_ID_LENGTH || /\s/.test(id)) continue
    if (seen.has(id)) continue
    seen.add(id)
    out.push(id)
  }
  return out
}
