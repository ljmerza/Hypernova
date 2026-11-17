import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openTokenBook } from '../../../src/codex/tokens.ts'
import { fakeHost, usage } from './host.ts'

const KEY_ORDER = [
  'model', 'modelName', 'context', 'tokens', 'agentTokens', 'costUsd', 'costExact',
  'fiveHour', 'sevenDay', 'usageSource', 'updatedAt',
]

const SAMPLE = {
  threadId: 'thr-41',
  tokenUsage: {
    total: { inputTokens: 5400, cachedInputTokens: 3000, outputTokens: 610, reasoningOutputTokens: 90 },
    last: { inputTokens: 4100, outputTokens: 140 },
    modelContextWindow: 200000,
  },
}

test('strip of a kept update: exact object and exact JSON key order', () => {
  const h = fakeHost(1_731_800_000_000)
  h.names.set('gpt-5-codex', 'GPT-5 Codex')
  h.windows = {
    fiveHour: { pct: 12, resetsAt: 1_731_810_000_000 },
    sevenDay: { pct: 40, resetsAt: 1_732_300_000_000 },
  }
  const book = openTokenBook(h)
  book.update('thr-41', SAMPLE)
  h.clock += 5_000 // the strip carries the update's moment, not the asking moment
  const s = book.strip({ id: 'thr-41', model: 'gpt-5-codex' })
  const expected = {
    model: 'gpt-5-codex',
    modelName: 'GPT-5 Codex',
    context: { used: 4100, window: 200000, pct: 2, exact: true },
    tokens: { input: 2400, output: 610, cacheRead: 3000, cacheWrite: 0 },
    agentTokens: 0,
    costUsd: null,
    costExact: false,
    fiveHour: { pct: 12, resetsAt: 1_731_810_000_000 },
    sevenDay: { pct: 40, resetsAt: 1_732_300_000_000 },
    usageSource: 'official',
    updatedAt: 1_731_800_000_000,
  }
  assert.deepEqual(s, expected)
  assert.deepEqual(Object.keys(s), KEY_ORDER)
  assert.equal(
    JSON.stringify(s),
    '{"model":"gpt-5-codex","modelName":"GPT-5 Codex",' +
      '"context":{"used":4100,"window":200000,"pct":2,"exact":true},' +
      '"tokens":{"input":2400,"output":610,"cacheRead":3000,"cacheWrite":0},' +
      '"agentTokens":0,"costUsd":null,"costExact":false,' +
      '"fiveHour":{"pct":12,"resetsAt":1731810000000},"sevenDay":{"pct":40,"resetsAt":1732300000000},' +
      '"usageSource":"official","updatedAt":1731800000000}',
  )
})

test('strip with nothing kept, a model and no limits', () => {
  const h = fakeHost()
  h.names.set('m', 'Model M')
  const book = openTokenBook(h)
  const s = book.strip({ id: 'never', model: 'm' })
  assert.deepEqual(s, {
    model: 'm',
    modelName: 'Model M',
    context: null,
    tokens: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 },
    agentTokens: 0,
    costUsd: null,
    costExact: false,
    fiveHour: null,
    sevenDay: null,
    usageSource: 'none',
    updatedAt: 0,
  })
  assert.equal(
    JSON.stringify(s),
    '{"model":"m","modelName":"Model M","context":null,' +
      '"tokens":{"input":0,"output":0,"cacheRead":0,"cacheWrite":0},' +
      '"agentTokens":0,"costUsd":null,"costExact":false,"fiveHour":null,"sevenDay":null,' +
      '"usageSource":"none","updatedAt":0}',
  )
})

test('the host\'s model name is asked with the strip\'s model, null included', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  assert.equal(book.strip({ id: 't', model: 'unknown-model' }).modelName, null)
  const s = book.strip({ id: 't', model: null })
  assert.equal(s.model, null)
  assert.equal(s.modelName, null)
  assert.deepEqual(h.of('modelName'), [['unknown-model'], [null]])
})

test('cached input is taken out of input and never goes below 0', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t', usage({ inputTokens: 100, cachedInputTokens: 30 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).tokens, { input: 70, output: 0, cacheRead: 30, cacheWrite: 0 })
  book.update('t', usage({ inputTokens: 100, cachedInputTokens: 250 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).tokens, { input: 0, output: 0, cacheRead: 250, cacheWrite: 0 })
  book.update('t', usage({ cachedInputTokens: 40 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).tokens, { input: 0, output: 0, cacheRead: 40, cacheWrite: 0 })
  book.update('t', usage({ inputTokens: 40 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).tokens, { input: 40, output: 0, cacheRead: 0, cacheWrite: 0 })
})

test('cacheWrite comes from cacheWriteInputTokens when given', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t', usage({ inputTokens: 500, cachedInputTokens: 100, outputTokens: 9, cacheWriteInputTokens: 77 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).tokens, { input: 400, output: 9, cacheRead: 100, cacheWrite: 77 })
  book.update('t', usage({ inputTokens: 500, cacheWriteInputTokens: 'lots' }, undefined))
  assert.equal(book.strip({ id: 't', model: null }).tokens.cacheWrite, 0)
})

test('limits present: windows as given, source official; limits asked at the moment of asking', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  h.windows = { fiveHour: { pct: 5, resetsAt: 111 }, sevenDay: null }
  let s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.fiveHour, s.sevenDay, s.usageSource], [{ pct: 5, resetsAt: 111 }, null, 'official'])
  h.windows = { fiveHour: null, sevenDay: { pct: 70, resetsAt: 222 } }
  s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.fiveHour, s.sevenDay, s.usageSource], [null, { pct: 70, resetsAt: 222 }, 'official'])
  h.windows = { fiveHour: null, sevenDay: null }
  s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.fiveHour, s.sevenDay, s.usageSource], [null, null, 'official'])
  assert.equal(h.of('limits').length, 3)
})

test('limits absent: no windows, source none', () => {
  const h = fakeHost()
  h.windows = null
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  const s = book.strip({ id: 't', model: 'x' })
  assert.deepEqual([s.fiveHour, s.sevenDay, s.usageSource], [null, null, 'none'])
  assert.deepEqual(Object.keys(s), KEY_ORDER)
})

test('a window from the host is written with its keys in order', () => {
  const h = fakeHost()
  // A host window built with its keys the other way round still reads pct first.
  h.windows = { fiveHour: { resetsAt: 9, pct: 1 } as { pct: number; resetsAt: number }, sevenDay: null }
  const s = openTokenBook(h).strip({ id: 't', model: null })
  assert.equal(JSON.stringify(s.fiveHour), '{"pct":1,"resetsAt":9}')
})

test('after forget the strip reads as nothing kept, and a later update starts again', () => {
  const h = fakeHost(500)
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  book.forget('t')
  const s = book.strip({ id: 't', model: null })
  assert.equal(s.context, null)
  assert.deepEqual(s.tokens, { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 })
  assert.equal(s.updatedAt, 0)
  assert.deepEqual(Object.keys(s), KEY_ORDER)
  book.forget('t') // forgetting twice, or a thread never seen, is harmless
  book.forget('never-seen')
  h.clock = 900
  book.update('t', usage({ inputTokens: 10, outputTokens: 1 }, { inputTokens: 10 }, 100))
  assert.deepEqual(book.strip({ id: 't', model: null }), {
    model: null,
    modelName: null,
    context: { used: 10, window: 100, pct: 10, exact: true },
    tokens: { input: 10, output: 1, cacheRead: 0, cacheWrite: 0 },
    agentTokens: 0,
    costUsd: null,
    costExact: false,
    fiveHour: null,
    sevenDay: null,
    usageSource: 'none',
    updatedAt: 900,
  })
})

test('strip has no side effects on the host', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  h.calls = []
  book.strip({ id: 't', model: 'm' })
  assert.deepEqual(h.calls.map((c) => c.fn).sort(), ['limits', 'modelName'])
})
