import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openTokenBook, toCount, contextPct } from '../../../src/codex/tokens.ts'
import { fakeHost, effects, usage } from './host.ts'

const SAMPLE = {
  threadId: 'thr-41',
  tokenUsage: {
    total: { inputTokens: 5400, cachedInputTokens: 3000, outputTokens: 610, reasoningOutputTokens: 90 },
    last: { inputTokens: 4100, outputTokens: 140 },
    modelContextWindow: 200000,
  },
}

// 1. An update during a turn.
test('update during a turn: usage with turn start, context pct, live count, in that order', () => {
  const h = fakeHost(50_000)
  h.turn = { inTurn: true, turnStart: 42_000, lastEnd: 10_000 }
  h.cwds.set('t1', '/src/app')
  const book = openTokenBook(h)
  book.update('t1', SAMPLE)
  assert.deepEqual(effects(h), [
    {
      fn: 'noteUsage',
      args: [{ thread: 't1', cwd: '/src/app', at: 42_000, threadTotal: { input: 5400, cached: 3000, output: 610 } }],
    },
    { fn: 'setContextPct', args: ['t1', 2] }, // 4100 / 200000 = 2.05%
    { fn: 'noteOutputTokens', args: ['t1', 610, 140] },
  ])
  assert.deepEqual(h.of('cwdOf'), [['t1']])
  assert.deepEqual(h.of('turnClock'), [['t1']])
})

test('the thread id passed to update is used, not params.threadId', () => {
  const h = fakeHost()
  h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
  const book = openTokenBook(h)
  book.update('mine', SAMPLE)
  for (const c of effects(h)) {
    const a = c.args[0]
    const thread = typeof a === 'string' ? a : (a as { thread: string }).thread
    assert.equal(thread, 'mine')
  }
  assert.equal(book.strip({ id: 'thr-41', model: null }).revisedTime, 0)
  assert.notEqual(book.strip({ id: 'mine', model: null }).revisedTime, 0)
})

test('an unknown session folder is passed on as undefined', () => {
  const h = fakeHost()
  h.turn = { inTurn: true, turnStart: 7, lastEnd: 0 }
  openTokenBook(h).update('t1', SAMPLE)
  assert.deepEqual(h.of('noteUsage'), [
    [{ thread: 't1', cwd: undefined, at: 7, threadTotal: { input: 5400, cached: 3000, output: 610 } }],
  ])
})

// 2. The 10 second grace after a turn ends.
test('9.9 s after a turn ended is usage at now', () => {
  const h = fakeHost(100_000)
  h.turn = { inTurn: false, turnStart: 80_000, lastEnd: 100_000 - 9_900 }
  openTokenBook(h).update('t1', SAMPLE)
  assert.deepEqual(h.of('noteUsage'), [
    [{ thread: 't1', cwd: undefined, at: 100_000, threadTotal: { input: 5400, cached: 3000, output: 610 } }],
  ])
  assert.deepEqual(h.of('noteBaseline'), [])
})

test('9.999 s after is still in the turn; exactly 10 s and later is baseline', () => {
  const h = fakeHost(100_000)
  const book = openTokenBook(h)
  h.turn = { inTurn: false, turnStart: 0, lastEnd: 100_000 - 9_999 }
  book.update('t1', SAMPLE)
  assert.equal(h.of('noteUsage').length, 1)
  for (const ago of [10_000, 10_001, 60_000]) {
    h.calls = []
    h.turn = { inTurn: false, turnStart: 0, lastEnd: 100_000 - ago }
    book.update('t1', SAMPLE)
    assert.deepEqual(h.of('noteUsage'), [], `at ${ago} ms`)
    assert.deepEqual(h.of('noteBaseline'), [
      [{ thread: 't1', threadTotal: { input: 5400, cached: 3000, output: 610 } }],
    ])
    assert.deepEqual(h.of('cwdOf'), [])
  }
})

test('with the clock moved by hand, the same turn end goes from usage to baseline', () => {
  const h = fakeHost(200_000)
  h.turn = { inTurn: false, turnStart: 150_000, lastEnd: 200_000 }
  const book = openTokenBook(h)
  h.clock += 9_900
  book.update('t1', SAMPLE)
  h.clock += 100
  book.update('t1', SAMPLE)
  assert.deepEqual(
    effects(h).filter((c) => c.fn === 'noteUsage' || c.fn === 'noteBaseline').map((c) => c.fn),
    ['noteUsage', 'noteBaseline'],
  )
  assert.equal((h.of('noteUsage')[0]![0] as { at: number }).at, 209_900)
})

test('with no turn ever ended and none under way, it is baseline', () => {
  const h = fakeHost(5_000) // now is close to 0: lastEnd 0 must not read as "just ended"
  h.turn = { inTurn: false, turnStart: 0, lastEnd: 0 }
  openTokenBook(h).update('t1', SAMPLE)
  assert.deepEqual(effects(h), [
    { fn: 'noteBaseline', args: [{ thread: 't1', threadTotal: { input: 5400, cached: 3000, output: 610 } }] },
    { fn: 'setContextPct', args: ['t1', 2] },
    { fn: 'noteOutputTokens', args: ['t1', 610, 140] },
  ])
})

test('a turn under way uses its start even if the last turn ended long ago', () => {
  const h = fakeHost(1_000_000)
  h.turn = { inTurn: true, turnStart: 999_000, lastEnd: 1 }
  openTokenBook(h).update('t1', SAMPLE)
  assert.equal((h.of('noteUsage')[0]![0] as { at: number }).at, 999_000)
})

// 3. Missing parts.
test('no total: no ledger call, live count with NaN total', () => {
  const h = fakeHost()
  h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
  openTokenBook(h).update('t1', usage(undefined, { inputTokens: 50, outputTokens: 7 }, 100))
  assert.deepEqual(effects(h), [
    { fn: 'setContextPct', args: ['t1', 50] },
    { fn: 'noteOutputTokens', args: ['t1', NaN, 7] },
  ])
  assert.deepEqual(h.of('turnClock'), [])
})

test('a total that is not an object (null, number, string, array) is no total', () => {
  for (const total of [null, 5, 'x', [1, 2]]) {
    const h = fakeHost()
    h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
    const book = openTokenBook(h)
    book.update('t1', { tokenUsage: { total, last: { outputTokens: 3 } } })
    assert.deepEqual(effects(h), [{ fn: 'noteOutputTokens', args: ['t1', NaN, 3] }], JSON.stringify(total))
    assert.deepEqual(book.strip({ id: 't1', model: null }).units, { promptUnits: 0, replyUnits: 0, reusedUnits: 0, storedUnits: 0 })
  }
})

test('no tokenUsage, and tokenUsage {}, still replace what was kept and reach the live count with NaNs', () => {
  for (const params of [{}, { tokenUsage: {} }, { tokenUsage: null }]) {
    const h = fakeHost(10)
    h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
    const book = openTokenBook(h)
    book.update('t1', SAMPLE)
    h.calls = []
    h.clock = 20
    book.update('t1', params)
    assert.deepEqual(effects(h), [{ fn: 'noteOutputTokens', args: ['t1', NaN, NaN] }])
    const s = book.strip({ id: 't1', model: null })
    assert.equal(s.windowTokens, null)
    assert.deepEqual(s.units, { promptUnits: 0, replyUnits: 0, reusedUnits: 0, storedUnits: 0 })
    assert.equal(s.revisedTime, 20)
  }
})

test('total with no counts still reaches the ledger with zeros', () => {
  const h = fakeHost()
  h.turn = { inTurn: true, turnStart: 3, lastEnd: 0 }
  openTokenBook(h).update('t1', usage({ inputTokens: 'abc', cachedInputTokens: null, outputTokens: {} }, undefined))
  assert.deepEqual(effects(h), [
    { fn: 'noteUsage', args: [{ thread: 't1', cwd: undefined, at: 3, threadTotal: { input: 0, cached: 0, output: 0 } }] },
    { fn: 'noteOutputTokens', args: ['t1', NaN, NaN] },
  ])
})

test('a window of 0 (or negative, or no count) gives no percentage and no context', () => {
  for (const window of [0, -5, '0', 'big', null, undefined]) {
    const h = fakeHost()
    const book = openTokenBook(h)
    book.update('t1', usage({ outputTokens: 1 }, { inputTokens: 10, outputTokens: 1 }, window))
    assert.deepEqual(h.of('setContextPct'), [], String(window))
    assert.equal(book.strip({ id: 't1', model: null }).windowTokens, null)
  }
})

test('a negative or missing used count gives no percentage', () => {
  for (const last of [{ inputTokens: -1 }, {}, { inputTokens: '-1' }, { inputTokens: null }, undefined]) {
    const h = fakeHost()
    const book = openTokenBook(h)
    book.update('t1', usage({ outputTokens: 1 }, last, 1000))
    assert.deepEqual(h.of('setContextPct'), [], JSON.stringify(last))
    assert.equal(book.strip({ id: 't1', model: null }).windowTokens, null)
  }
})

test('a used count of 0 is kept and gives 0 %', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t1', usage(undefined, { inputTokens: 0 }, 1000))
  assert.deepEqual(h.of('setContextPct'), [['t1', 0]])
  assert.deepEqual(book.strip({ id: 't1', model: null }).windowTokens, { consumed: 0, bucket: 1000, percentUsed: 0, precise: true })
})

test('counts given as digit strings are read as numbers everywhere', () => {
  const h = fakeHost(77)
  h.turn = { inTurn: true, turnStart: 70, lastEnd: 0 }
  const book = openTokenBook(h)
  book.update(
    't1',
    usage(
      { inputTokens: '5400', cachedInputTokens: '3000', outputTokens: '610', cacheWriteInputTokens: '12' },
      { inputTokens: '4100', outputTokens: '140' },
      '200000',
    ),
  )
  assert.deepEqual(effects(h), [
    { fn: 'noteUsage', args: [{ thread: 't1', cwd: undefined, at: 70, threadTotal: { input: 5400, cached: 3000, output: 610 } }] },
    { fn: 'setContextPct', args: ['t1', 2] },
    { fn: 'noteOutputTokens', args: ['t1', 610, 140] },
  ])
  const s = book.strip({ id: 't1', model: null })
  assert.deepEqual(s.windowTokens, { consumed: 4100, bucket: 200000, percentUsed: 2, precise: true })
  assert.deepEqual(s.units, { promptUnits: 2400, replyUnits: 610, reusedUnits: 3000, storedUnits: 12 })
})

test('what a count is', () => {
  assert.equal(toCount(0), 0)
  assert.equal(toCount(12.5), 12.5)
  assert.equal(toCount(-3), -3)
  assert.equal(toCount('0'), 0)
  assert.equal(toCount('007'), 7)
  for (const v of ['', ' 1', '1 ', '1.5', '-1', '1e3', '0x10', 'abc', NaN, Infinity, -Infinity, null, undefined, {}, [], [1], true, 10n]) {
    assert.equal(toCount(v), undefined, String(v))
  }
})

test('non-count output values reach the live count as NaN', () => {
  const h = fakeHost()
  openTokenBook(h).update('t1', usage({ outputTokens: 'many' }, { outputTokens: [5] }))
  assert.deepEqual(h.of('noteOutputTokens'), [['t1', NaN, NaN]])
})

test('nonsense params never throw', () => {
  const hostile = new Proxy(
    {},
    {
      get() {
        throw new Error('boom')
      },
    },
  )
  const getterThrows = {
    tokenUsage: {
      get total() {
        throw new Error('boom')
      },
      last: hostile,
    },
  }
  const nonsense: unknown[] = [
    null, undefined, 'a string', 42, true, [], [1, 2], ['tokenUsage'], () => 1, Symbol('s'),
    { tokenUsage: 'x' }, { tokenUsage: [] }, { tokenUsage: { total: 'x', last: 7, modelContextWindow: {} } },
    { tokenUsage: { total: [], last: [] } }, hostile, getterThrows, { tokenUsage: hostile },
    Object.create(null),
  ]
  for (const params of nonsense) {
    const h = fakeHost()
    h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
    const book = openTokenBook(h)
    assert.doesNotThrow(() => book.update('t1', params), String(typeof params))
    assert.deepEqual(effects(h), [{ fn: 'noteOutputTokens', args: ['t1', NaN, NaN] }])
    assert.doesNotThrow(() => book.strip({ id: 't1', model: null }))
  }
})

// 4. Rounding.
test('the percentage rounds to the nearest whole number and stops at 100', () => {
  const cases: Array<[number, number, number]> = [
    [4100, 200000, 2], // 2.05
    [1490, 100000, 1], // 1.49
    [1500, 100000, 2], // 1.5 rounds up
    [2, 3, 67], // 66.67
    [1, 3, 33], // 33.33
    [995, 1000, 100], // 99.5
    [994, 1000, 99], // 99.4
    [1000, 1000, 100],
    [250000, 200000, 100], // over the window
    [0, 1, 0],
    [4, 1000, 0], // 0.4
  ]
  for (const [used, window, pct] of cases) {
    assert.equal(contextPct(used, window), pct, `${used}/${window}`)
    const h = fakeHost()
    const book = openTokenBook(h)
    book.update('t1', usage(undefined, { inputTokens: used }, window))
    assert.deepEqual(h.of('setContextPct'), [['t1', pct]], `${used}/${window}`)
    assert.equal(book.strip({ id: 't1', model: null }).windowTokens?.percentUsed, pct)
  }
})

// 6. Replacement.
test('a second update replaces the first entirely', () => {
  const h = fakeHost(1_000)
  h.turn = { inTurn: true, turnStart: 1, lastEnd: 0 }
  const book = openTokenBook(h)
  book.update(
    't1',
    usage(
      { inputTokens: 900, cachedInputTokens: 300, outputTokens: 50, cacheWriteInputTokens: 40 },
      { inputTokens: 500, outputTokens: 10 },
      1000,
    ),
  )
  h.clock = 2_000
  book.update('t1', usage({ inputTokens: 1000, outputTokens: 70 }, { outputTokens: 20 }))
  const s = book.strip({ id: 't1', model: null })
  assert.equal(s.windowTokens, null) // the second had no used count and no window
  assert.deepEqual(s.units, { promptUnits: 1000, replyUnits: 70, reusedUnits: 0, storedUnits: 0 })
  assert.equal(s.revisedTime, 2_000)
  assert.deepEqual(h.of('setContextPct'), [['t1', 50]]) // only the first update set it
  assert.deepEqual(h.of('noteOutputTokens'), [['t1', 50, 10], ['t1', 70, 20]])
})

test('a kept window is not combined with a later update\'s used count', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('t1', usage(undefined, { inputTokens: 10 }, 1000))
  book.update('t1', usage(undefined, { inputTokens: 20 }))
  assert.deepEqual(h.of('setContextPct'), [['t1', 1]])
  assert.equal(book.strip({ id: 't1', model: null }).windowTokens, null)
})

test('the kept total is read when it came: later changes to the caller\'s object do not leak in', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  const total = { inputTokens: 10, outputTokens: 2 }
  book.update('t1', usage(total, undefined))
  total.inputTokens = 999
  assert.equal(book.strip({ id: 't1', model: null }).units.promptUnits, 10)
})

test('threads are kept apart', () => {
  const h = fakeHost()
  const book = openTokenBook(h)
  book.update('a', usage({ inputTokens: 10 }, undefined))
  book.update('b', usage({ inputTokens: 20 }, undefined))
  assert.equal(book.strip({ id: 'a', model: null }).units.promptUnits, 10)
  assert.equal(book.strip({ id: 'b', model: null }).units.promptUnits, 20)
  book.forget('a')
  assert.equal(book.strip({ id: 'a', model: null }).units.promptUnits, 0)
  assert.equal(book.strip({ id: 'b', model: null }).units.promptUnits, 20)
})

test('update reads the clock once', () => {
  const h = fakeHost()
  h.turn = { inTurn: false, turnStart: 0, lastEnd: h.clock - 1 }
  openTokenBook(h).update('t1', SAMPLE)
  assert.equal(h.of('now').length, 1)
})
