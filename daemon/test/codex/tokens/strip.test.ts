import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openTokenBook } from '../../../src/codex/tokens.ts'
import { fakeHost, usage } from './host.ts'

// Change 1: the strip's keys, in this order, at every level.
const KEY_ORDER = [
  'llm', 'modelCaption', 'windowTokens', 'units', 'workerUnits', 'dollars', 'preciseCost',
  'shortWindow', 'weeklyWindow', 'allowanceFrom', 'revisedTime',
]
const WINDOW_TOKENS_KEYS = ['consumed', 'bucket', 'percentUsed', 'precise']
const UNITS_KEYS = ['promptUnits', 'replyUnits', 'reusedUnits', 'storedUnits']
const WINDOW_KEYS = ['percentUsed', 'refillTime']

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
    llm: 'gpt-5-codex',
    modelCaption: 'GPT-5 Codex',
    windowTokens: { consumed: 4100, bucket: 200000, percentUsed: 2, precise: true },
    units: { promptUnits: 2400, replyUnits: 610, reusedUnits: 3000, storedUnits: 0 },
    workerUnits: 0,
    dollars: null,
    preciseCost: false,
    shortWindow: { percentUsed: 12, refillTime: 1_731_810_000_000 },
    weeklyWindow: { percentUsed: 40, refillTime: 1_732_300_000_000 },
    allowanceFrom: 'from_anthropic',
    revisedTime: 1_731_800_000_000,
  }
  assert.deepEqual(s, expected)
  assert.deepEqual(Object.keys(s), KEY_ORDER)
  assert.equal(
    JSON.stringify(s),
    '{"llm":"gpt-5-codex","modelCaption":"GPT-5 Codex",' +
      '"windowTokens":{"consumed":4100,"bucket":200000,"percentUsed":2,"precise":true},' +
      '"units":{"promptUnits":2400,"replyUnits":610,"reusedUnits":3000,"storedUnits":0},' +
      '"workerUnits":0,"dollars":null,"preciseCost":false,' +
      '"shortWindow":{"percentUsed":12,"refillTime":1731810000000},' +
      '"weeklyWindow":{"percentUsed":40,"refillTime":1732300000000},' +
      '"allowanceFrom":"from_anthropic","revisedTime":1731800000000}',
  )
})

test('strip with nothing kept, a model and no limits', () => {
  const h = fakeHost()
  h.names.set('m', 'Model M')
  const book = openTokenBook(h)
  const s = book.strip({ id: 'never', model: 'm' })
  assert.deepEqual(s, {
    llm: 'm',
    modelCaption: 'Model M',
    windowTokens: null,
    units: { promptUnits: 0, replyUnits: 0, reusedUnits: 0, storedUnits: 0 },
    workerUnits: 0,
    dollars: null,
    preciseCost: false,
    shortWindow: null,
    weeklyWindow: null,
    allowanceFrom: 'nothing',
    revisedTime: 0,
  })
  assert.equal(
    JSON.stringify(s),
    '{"llm":"m","modelCaption":"Model M","windowTokens":null,' +
      '"units":{"promptUnits":0,"replyUnits":0,"reusedUnits":0,"storedUnits":0},' +
      '"workerUnits":0,"dollars":null,"preciseCost":false,"shortWindow":null,"weeklyWindow":null,' +
      '"allowanceFrom":"nothing","revisedTime":0}',
  )
})

test('the host\'s model name is asked with the strip\'s model, null included', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  assert.equal(book.strip({ id: 't', model: 'unknown-model' }).modelCaption, null)
  const s = book.strip({ id: 't', model: null })
  assert.equal(s.llm, null)
  assert.equal(s.modelCaption, null)
  assert.deepEqual(h.of('modelName'), [['unknown-model'], [null]])
})

test('cached input is taken out of input and never goes below 0', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t', usage({ inputTokens: 100, cachedInputTokens: 30 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).units, { promptUnits: 70, replyUnits: 0, reusedUnits: 30, storedUnits: 0 })
  book.update('t', usage({ inputTokens: 100, cachedInputTokens: 250 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).units, { promptUnits: 0, replyUnits: 0, reusedUnits: 250, storedUnits: 0 })
  book.update('t', usage({ cachedInputTokens: 40 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).units, { promptUnits: 0, replyUnits: 0, reusedUnits: 40, storedUnits: 0 })
  book.update('t', usage({ inputTokens: 40 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).units, { promptUnits: 40, replyUnits: 0, reusedUnits: 0, storedUnits: 0 })
})

test('storedUnits comes from cacheWriteInputTokens when given', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t', usage({ inputTokens: 500, cachedInputTokens: 100, outputTokens: 9, cacheWriteInputTokens: 77 }, undefined))
  assert.deepEqual(book.strip({ id: 't', model: null }).units, { promptUnits: 400, replyUnits: 9, reusedUnits: 100, storedUnits: 77 })
  book.update('t', usage({ inputTokens: 500, cacheWriteInputTokens: 'lots' }, undefined))
  assert.equal(book.strip({ id: 't', model: null }).units.storedUnits, 0)
})

test('limits present: windows as given, source from_anthropic; limits asked at the moment of asking', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  h.windows = { fiveHour: { pct: 5, resetsAt: 111 }, sevenDay: null }
  let s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.shortWindow, s.weeklyWindow, s.allowanceFrom], [{ percentUsed: 5, refillTime: 111 }, null, 'from_anthropic'])
  h.windows = { fiveHour: null, sevenDay: { pct: 70, resetsAt: 222 } }
  s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.shortWindow, s.weeklyWindow, s.allowanceFrom], [null, { percentUsed: 70, refillTime: 222 }, 'from_anthropic'])
  h.windows = { fiveHour: null, sevenDay: null }
  s = book.strip({ id: 't', model: null })
  assert.deepEqual([s.shortWindow, s.weeklyWindow, s.allowanceFrom], [null, null, 'from_anthropic'])
  assert.equal(h.of('limits').length, 3)
})

test('limits absent: no windows, source nothing', () => {
  const h = fakeHost()
  h.windows = null
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  const s = book.strip({ id: 't', model: 'x' })
  assert.deepEqual([s.shortWindow, s.weeklyWindow, s.allowanceFrom], [null, null, 'nothing'])
  assert.deepEqual(Object.keys(s), KEY_ORDER)
})

test('a window from the host is written with its keys in order', () => {
  const h = fakeHost()
  // A host window built with its keys the other way round still reads percentUsed first.
  h.windows = { fiveHour: { resetsAt: 9, pct: 1 } as { pct: number; resetsAt: number }, sevenDay: null }
  const s = openTokenBook(h).strip({ id: 't', model: null })
  assert.equal(JSON.stringify(s.shortWindow), '{"percentUsed":1,"refillTime":9}')
})

test('after forget the strip reads as nothing kept, and a later update starts again', () => {
  const h = fakeHost(500)
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  book.forget('t')
  const s = book.strip({ id: 't', model: null })
  assert.equal(s.windowTokens, null)
  assert.deepEqual(s.units, { promptUnits: 0, replyUnits: 0, reusedUnits: 0, storedUnits: 0 })
  assert.equal(s.revisedTime, 0)
  assert.deepEqual(Object.keys(s), KEY_ORDER)
  book.forget('t') // forgetting twice, or a thread never seen, is harmless
  book.forget('never-seen')
  h.clock = 900
  book.update('t', usage({ inputTokens: 10, outputTokens: 1 }, { inputTokens: 10 }, 100))
  assert.deepEqual(book.strip({ id: 't', model: null }), {
    llm: null,
    modelCaption: null,
    windowTokens: { consumed: 10, bucket: 100, percentUsed: 10, precise: true },
    units: { promptUnits: 10, replyUnits: 1, reusedUnits: 0, storedUnits: 0 },
    workerUnits: 0,
    dollars: null,
    preciseCost: false,
    shortWindow: null,
    weeklyWindow: null,
    allowanceFrom: 'nothing',
    revisedTime: 900,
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

/** Every level of a strip has exactly its keys, in order. */
function assertShape(s: object): void {
  assert.deepEqual(Object.keys(s), KEY_ORDER)
  const o = s as Record<string, unknown>
  assert.deepEqual(Object.keys(o.units as object), UNITS_KEYS)
  if (o.windowTokens !== null) assert.deepEqual(Object.keys(o.windowTokens as object), WINDOW_TOKENS_KEYS)
  for (const w of [o.shortWindow, o.weeklyWindow]) {
    if (w !== null) assert.deepEqual(Object.keys(w as object), WINDOW_KEYS)
  }
}

test('Change 1: exact keys in order at every level, with a context window known', () => {
  const h = fakeHost(1_000)
  h.windows = { fiveHour: { pct: 3, resetsAt: 7 }, sevenDay: { pct: 4, resetsAt: 8 } }
  const book = openTokenBook(h)
  book.update('t', SAMPLE)
  const s = book.strip({ id: 't', model: 'm' })
  assert.notEqual(s.windowTokens, null)
  assert.notEqual(s.shortWindow, null)
  assert.notEqual(s.weeklyWindow, null)
  assertShape(s)
  // Nothing of the old names is left anywhere in what a client sees.
  const json = JSON.stringify(s)
  for (const old of ['"model"', '"modelName"', '"context"', '"tokens"', '"agentTokens"', '"costUsd"',
    '"costExact"', '"fiveHour"', '"sevenDay"', '"usageSource"', '"updatedAt"', '"used"', '"window"',
    '"pct"', '"exact"', '"input"', '"output"', '"cacheRead"', '"cacheWrite"', '"resetsAt"',
    '"official"', '"none"']) {
    assert.ok(!json.includes(old), `${old} left in ${json}`)
  }
})

test('Change 1: exact keys in order at every level, with no context window', () => {
  const h = fakeHost()
  h.windows = null
  const book = openTokenBook(h)
  const never = book.strip({ id: 'never', model: null })
  assert.equal(never.windowTokens, null)
  assertShape(never)
  book.update('t', usage({ inputTokens: 5, outputTokens: 2 }, undefined)) // a total but no window
  const s = book.strip({ id: 't', model: null })
  assert.equal(s.windowTokens, null)
  assertShape(s)
  h.windows = { fiveHour: { pct: 1, resetsAt: 2 }, sevenDay: null }
  assertShape(book.strip({ id: 't', model: null }))
})

test('Change 1: the strip\'s windows have the new names while limits() keeps today\'s', () => {
  const h = fakeHost()
  h.windows = {
    fiveHour: { pct: 100, resetsAt: 1_800_000_000_000 },
    sevenDay: { pct: 62, resetsAt: 1_800_000_000_000 },
  }
  const s = openTokenBook(h).strip({ id: 't', model: null })
  assert.deepEqual(s.shortWindow, { percentUsed: 100, refillTime: 1_800_000_000_000 })
  assert.deepEqual(s.weeklyWindow, { percentUsed: 62, refillTime: 1_800_000_000_000 })
  assert.equal(s.allowanceFrom, 'from_anthropic')
  const l = h.limits()
  assert.ok(l !== null)
  assert.deepEqual(Object.keys(l), ['fiveHour', 'sevenDay'])
  assert.deepEqual(l.fiveHour, { pct: 100, resetsAt: 1_800_000_000_000 })
  assert.deepEqual(Object.keys(l.fiveHour!), ['pct', 'resetsAt'])
  assert.deepEqual(l.sevenDay, { pct: 62, resetsAt: 1_800_000_000_000 })
})
