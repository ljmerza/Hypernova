/** Pure: the model table, context windows and list-price cost of one API call. */
import type { ModelInfo, Cost } from './contract.ts'

export type { ModelInfo, Cost }

const SEARCH = 0.01

function price(input: number, output: number, write5m: number, write1h: number, read: number): Cost {
  return { input, output, write5m, write1h, read, search: SEARCH }
}

type PriceRule = { key: string; info: ModelInfo; re: RegExp }

/** A null price: the model's name and window are known, its prices aren't. */
const RAW: Array<[string, string, Cost | null, number]> = [
  ['opus-5-6', 'Opus 5.6', price(4, 20, 5, 8, 0.2), 1_000_000],
  ['opus-5-5', 'Opus 5.5', price(4, 20, 5, 8, 0.2), 1_000_000],
  ['opus-5', 'Opus 5', price(5, 25, 6.25, 10, 0.5), 1_000_000],
  ['opus-4-8', 'Opus 4.8', price(5, 25, 6.25, 10, 0.5), 1_000_000],
  ['opus-4-7', 'Opus 4.7', price(5, 25, 6.25, 10, 0.5), 1_000_000],
  ['opus-4-6', 'Opus 4.6', price(5, 25, 6.25, 10, 0.5), 200_000],
  ['opus-4-5', 'Opus 4.5', price(5, 25, 6.25, 10, 0.5), 200_000],
  ['opus-4-1', 'Opus 4.1', price(15, 75, 18.75, 30, 1.5), 200_000],
  ['opus-4', 'Opus 4', price(15, 75, 18.75, 30, 1.5), 200_000],
  ['sonnet-5-6', 'Sonnet 5.6', price(2, 10, 2.5, 4, 0.1), 1_000_000],
  ['sonnet-5-5', 'Sonnet 5.5', price(2, 10, 2.5, 4, 0.1), 1_000_000],
  ['sonnet-5', 'Sonnet 5', price(2, 10, 2.5, 4, 0.2), 1_000_000],
  ['sonnet-4-6', 'Sonnet 4.6', price(3, 15, 3.75, 6, 0.3), 200_000],
  ['sonnet-4-5', 'Sonnet 4.5', price(3, 15, 3.75, 6, 0.3), 200_000],
  ['sonnet-4', 'Sonnet 4', price(3, 15, 3.75, 6, 0.3), 200_000],
  ['3-7-sonnet', 'Sonnet 3.7', price(3, 15, 3.75, 6, 0.3), 200_000],
  ['3-5-sonnet', 'Sonnet 3.5', price(3, 15, 3.75, 6, 0.3), 200_000],
  ['haiku-5-5', 'Haiku 5.5', {
    ...price(0.1, 0.5, 0.125, 0.2, 0.01),
    long: { above: 100_000, input: 0.5, output: 2.5, write5m: 0.625, write1h: 1, read: 0.05 },
  }, 1_000_000],
  ['haiku-4-5', 'Haiku 4.5', price(1, 5, 1.25, 2, 0.1), 200_000],
  ['3-5-haiku', 'Haiku 3.5', price(0.8, 4, 1, 1.6, 0.08), 200_000],
  ['fable-5-2', 'Fable 5.2', price(8, 40, 10, 16, 0.2), 1_000_000],
  ['fable-5-1', 'Fable 5.1', price(10, 50, 12.5, 20, 0.25), 1_000_000],
  ['fable-5', 'Fable 5', price(10, 50, 12.5, 20, 1), 1_000_000],
  ['mythos-5-2', 'Mythos 5.2', price(8, 40, 10, 16, 0.2), 1_000_000],
  ['mythos-5-1', 'Mythos 5.1', price(10, 50, 12.5, 20, 0.25), 1_000_000],
  ['mythos-5', 'Mythos 5', price(10, 50, 12.5, 20, 1), 1_000_000],
]

/**
 * Each key must start the id or follow a non-alphanumeric character, and must not run on into
 * another digit. A bare major version (`opus-4`) additionally must not be followed by `-` and a
 * single digit (a minor version), so `claude-opus-4-20250514` is Opus 4 but `claude-opus-4-9` is not.
 */
const ROWS: PriceRule[] = RAW.map(([key, name, p, window]) => {
  const bareMajor = /^[a-z]+-\d+$/.test(key)
  const tail = bareMajor ? '(?!\\d)(?!-\\d(?!\\d))' : '(?!\\d)'
  return { key, info: { name, price: p, window }, re: new RegExp(`(?:^|[^a-z0-9])${key}${tail}`) }
})

export function llmInfo(model: string | null | undefined): ModelInfo | null {
  if (typeof model !== 'string' || model === '') return null
  const id = model.toLowerCase()
  if (!id.includes('claude') && !/^(?:opus|sonnet|haiku|fable|mythos)/.test(id)) return null
  let best: PriceRule | null = null
  for (const row of ROWS) {
    if (best && row.key.length <= best.key.length) continue
    if (row.re.test(id)) best = row
  }
  return best ? best.info : null
}

const DEFAULT_WINDOW = 200_000
const BIG_WINDOW = 1_000_000
/** Every model from 5 on so far has the big window: a newer one than the table knows is taken to have it too. */
const FROM_FIVE = /(?:^|[^a-z0-9])(?:opus|sonnet|haiku|fable|mythos)-(?:[5-9]|[1-9]\d)(?!\d)/

export function contextSize(model: string | null, used: number, asked: string | null): number {
  const usual = llmInfo(model)?.window ?? (FROM_FIVE.test((model ?? '').toLowerCase()) ? BIG_WINDOW : DEFAULT_WINDOW)
  const big = [asked, model].some(name => /\[1m\]/i.test(name ?? ''))
  if (big || used > usual) return Math.max(BIG_WINDOW, usual)
  return usual
}

/** A count from a usage object: anything missing, not a finite number or not above 0 is 0. */
export function count(v: unknown): number {
  return typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : 0
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

export function turnCost(model: string | null, usage: Record<string, any>): number | null {
  const p = llmInfo(model)?.price
  if (!p) return null
  const u: Record<string, unknown> = isObject(usage) ? usage : {}
  const input = count(u.input_tokens)
  const output = count(u.output_tokens)
  const read = count(u.cache_read_input_tokens)
  const write = count(u.cache_creation_input_tokens)
  let write1h = 0
  if (isObject(u.cache_creation)) write1h = Math.min(count(u.cache_creation.ephemeral_1h_input_tokens), write)
  const searches = isObject(u.server_tool_use) ? count(u.server_tool_use.web_search_requests) : 0

  const rates = p.long && input + read + write > p.long.above ? p.long : p
  const tokensCost = input * rates.input + output * rates.output + (write - write1h) * rates.write5m +
    write1h * rates.write1h + read * rates.read
  return tokensCost / 1_000_000 + searches * p.search
}
