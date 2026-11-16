import { test } from 'node:test'
import assert from 'node:assert/strict'
import { callCost, contextWindow, modelInfo } from '../../../src/usage/session/prices.ts'

const r4 = (x: number | null) => (x === null ? null : Math.round(x * 10_000) / 10_000)
const close = (a: number | null, b: number) => {
  assert.notEqual(a, null)
  assert.ok(Math.abs(a! - b) < 1e-9, `${a} ≈ ${b}`)
}

test('modelInfo: the ids of the spec', () => {
  const cases: Array<[string | null | undefined, string | null]> = [
    ['claude-opus-5-5', 'Opus 5.5'],
    ['claude-opus-4-5-20251101', 'Opus 4.5'],
    ['claude-opus-4-20250514', 'Opus 4'],
    ['claude-opus-4-1-20250805', 'Opus 4.1'],
    ['claude-sonnet-4-5-20250929', 'Sonnet 4.5'],
    ['claude-haiku-4-5-20251001', 'Haiku 4.5'],
    ['claude-3-7-sonnet-20250219', 'Sonnet 3.7'],
    ['claude-fable-5-1', 'Fable 5.1'],
    ['opus[1m]', null],
    ['openai/gpt-5', null],
    ['some-other-model', null],
    ['', null],
    [null, null],
    [undefined, null],
  ]
  for (const [id, name] of cases) assert.equal(modelInfo(id)?.name ?? null, name, String(id))
})

test('modelInfo: every row of the table, by its family-version part', () => {
  const rows: Array<[string, string, number, number]> = [
    ['claude-opus-5-5', 'Opus 5.5', 4, 1_000_000],
    ['claude-opus-5', 'Opus 5', 5, 1_000_000],
    ['claude-opus-4-8', 'Opus 4.8', 5, 1_000_000],
    ['claude-opus-4-7', 'Opus 4.7', 5, 1_000_000],
    ['claude-opus-4-6', 'Opus 4.6', 5, 200_000],
    ['claude-opus-4-5', 'Opus 4.5', 5, 200_000],
    ['claude-opus-4-1', 'Opus 4.1', 15, 200_000],
    ['claude-opus-4', 'Opus 4', 15, 200_000],
    ['claude-sonnet-5-5', 'Sonnet 5.5', 2, 1_000_000],
    ['claude-sonnet-5', 'Sonnet 5', 2, 1_000_000],
    ['claude-sonnet-4-6', 'Sonnet 4.6', 3, 200_000],
    ['claude-sonnet-4-5', 'Sonnet 4.5', 3, 200_000],
    ['claude-sonnet-4-20250514', 'Sonnet 4', 3, 200_000],
    ['claude-3-7-sonnet-latest', 'Sonnet 3.7', 3, 200_000],
    ['claude-3-5-sonnet-20241022', 'Sonnet 3.5', 3, 200_000],
    ['claude-haiku-5-5', 'Haiku 5.5', 0.1, 1_000_000],
    ['claude-haiku-4-5', 'Haiku 4.5', 1, 200_000],
    ['claude-3-5-haiku-20241022', 'Haiku 3.5', 0.8, 200_000],
    ['claude-fable-5-1', 'Fable 5.1', 10, 1_000_000],
    ['claude-fable-5', 'Fable 5', 10, 1_000_000],
    ['claude-mythos-5-1', 'Mythos 5.1', 10, 1_000_000],
    ['claude-mythos-5', 'Mythos 5', 10, 1_000_000],
  ]
  for (const [id, name, input, window] of rows) {
    const info = modelInfo(id)
    assert.equal(info?.name, name, id)
    assert.equal(info?.price?.input, input, id)
    assert.equal(info?.price?.search, 0.01, id)
    assert.equal(info?.window, window, id)
  }
  assert.equal(modelInfo('CLAUDE-OPUS-5-5')?.name, 'Opus 5.5', 'compared in lower case')
  assert.equal(modelInfo('opus-4-5')?.name, 'Opus 4.5', 'starts with a family name')
  assert.equal(modelInfo('sonnet')?.name ?? null, null, 'an alias, not an id')
  assert.equal(modelInfo('claude-opus-4-9')?.name ?? null, null, 'a minor version not in the table')
  assert.equal(modelInfo('claude-sonnet-5-20260101')?.name, 'Sonnet 5', 'a bare major followed by a date')
  assert.equal(modelInfo('claude-opus-5-5[1m]')?.name, 'Opus 5.5')
  assert.equal(modelInfo('gpt-opus-4-5'), null, 'neither claude nor a family at the start')
})

test('contextWindow: the rows of the spec', () => {
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 50_000, null), 200_000)
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 50_000, 'sonnet[1m]'), 1_000_000)
  assert.equal(contextWindow('claude-sonnet-4-5-20250929', 250_000, null), 1_000_000)
  assert.equal(contextWindow('claude-opus-5-5', 10, null), 1_000_000)
  assert.equal(contextWindow(null, 0, null), 200_000)
  assert.equal(contextWindow('claude-sonnet-4-5[1M]', 10, null), 1_000_000, '[1m] in the id, any case')
  assert.equal(contextWindow('claude-sonnet-4-5', 10, 'SONNET[1M]'), 1_000_000)
  assert.equal(contextWindow('mystery', 300_000, null), 1_000_000, 'an unknown model past 200k')
})

test('callCost: the example of the spec', () => {
  const c = callCost('claude-opus-5-5', {
    input_tokens: 1_000_000, output_tokens: 100_000, cache_read_input_tokens: 1_000_000,
    cache_creation_input_tokens: 300_000,
    cache_creation: { ephemeral_5m_input_tokens: 200_000, ephemeral_1h_input_tokens: 100_000 },
  })
  assert.equal(r4(c), 8.0)
  assert.equal(callCost('some-other-model', { input_tokens: 5 }), null)
  assert.equal(callCost(null, { input_tokens: 5 }), null)
})

test('callCost: cache writes split 5m / 1h by cache_creation', () => {
  // Sonnet 4.5: 5m 3.75, 1h 6.
  close(callCost('claude-sonnet-4-5', {
    cache_creation_input_tokens: 1_000_000,
    cache_creation: { ephemeral_5m_input_tokens: 400_000, ephemeral_1h_input_tokens: 600_000 },
  }), 0.4 * 3.75 + 0.6 * 6)
  // The 1h part is never more than the whole.
  close(callCost('claude-sonnet-4-5', {
    cache_creation_input_tokens: 1_000_000, cache_creation: { ephemeral_1h_input_tokens: 5_000_000 },
  }), 6)
  // cache_creation without a 1h figure: all 5-minute.
  close(callCost('claude-sonnet-4-5', { cache_creation_input_tokens: 1_000_000, cache_creation: {} }), 3.75)
})

test('callCost: no cache_creation (older lines) means all 5-minute', () => {
  close(callCost('claude-opus-4-1', { cache_creation_input_tokens: 1_000_000 }), 18.75)
})

test('callCost: web searches at $0.01 each', () => {
  close(callCost('claude-haiku-4-5', { server_tool_use: { web_search_requests: 3, web_fetch_requests: 7 } }), 0.03)
  close(callCost('claude-haiku-4-5', { input_tokens: 1_000_000, server_tool_use: { web_search_requests: 2 } }), 1.02)
})

test('callCost: bad counts are 0', () => {
  close(callCost('claude-opus-5-5', {
    input_tokens: -5, output_tokens: 'many', cache_read_input_tokens: Infinity,
    cache_creation_input_tokens: NaN, server_tool_use: { web_search_requests: -1 },
  }), 0)
})

test('callCost: Haiku 5.5 long-context price above 100,000 prompt tokens only', () => {
  // Prompt exactly 100,000 (input 50k + read 30k + write 20k): normal price.
  const at = { input_tokens: 50_000, output_tokens: 1_000_000, cache_read_input_tokens: 30_000, cache_creation_input_tokens: 20_000 }
  close(callCost('claude-haiku-5-5', at), (50_000 * 0.1 + 1_000_000 * 0.5 + 30_000 * 0.01 + 20_000 * 0.125) / 1e6)
  // Just below.
  close(callCost('claude-haiku-5-5', { input_tokens: 99_999 }), 99_999 * 0.1 / 1e6)
  // Just above: every rate is the long one.
  const above = {
    input_tokens: 50_001, output_tokens: 1_000_000, cache_read_input_tokens: 30_000, cache_creation_input_tokens: 20_000,
    cache_creation: { ephemeral_5m_input_tokens: 10_000, ephemeral_1h_input_tokens: 10_000 },
    server_tool_use: { web_search_requests: 1 },
  }
  close(callCost('claude-haiku-5-5', above),
    (50_001 * 0.5 + 1_000_000 * 2.5 + 30_000 * 0.05 + 10_000 * 0.625 + 10_000 * 1) / 1e6 + 0.01)
  // Other models have no long price.
  close(callCost('claude-sonnet-5-5', { input_tokens: 500_000 }), 1)
})
