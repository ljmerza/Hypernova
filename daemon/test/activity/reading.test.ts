process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, openSync, readFileSync, rmSync, writeFileSync, writeSync, closeSync } from 'node:fs'
import { assistant, clock, iso, L, ledger, MIN, prompt, sessionPath, tmp, toolResult, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)
const S = L(2026, 3, 10, 9, 0)

test('a file is read once, then only what was appended', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'a1', { usage: { output: 10 } })])
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal((await l.report('today')).unitTotals.outUnits, 10)
  // scribble over what was already read (same length): if it were read again, the 10 would vanish
  const size = readFileSync(f).length
  const fd = openSync(f, 'r+')
  writeSync(fd, Buffer.alloc(size - 1, 0x20), 0, size - 1, 0)
  closeSync(fd)
  writeLines(f, [assistant(S + 2 * MIN, 'a2', { usage: { output: 5 } })], true)
  const r = await l.report('today', { fresh: true })
  assert.equal(r.unitTotals.outUnits, 15)
  assert.equal(r.timeUse.summedMs, 2 * MIN)
})

test('a partial last line waits for its newline', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  writeLines(f, [prompt(S, 'go')])
  const whole = JSON.stringify(assistant(S + MIN, 'a1', { usage: { output: 10 } }))
  appendFileSync(f, whole.slice(0, 40))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.equal((await l.report('today')).unitTotals.outUnits, 0)
  appendFileSync(f, whole.slice(40))
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 0, 'complete JSON but no newline yet')
  appendFileSync(f, '\n')
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 10)
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 10)
})

test('a file that shrank or was replaced is read again', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'a1', { usage: { output: 10 } }), assistant(S + 2 * MIN, 'a2', { usage: { output: 10 } })])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.equal((await l.report('today')).unitTotals.outUnits, 20)
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'b1', { usage: { output: 3 } })])
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 3)
  // replaced by a new, larger file
  rmSync(f)
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'c1', { usage: { output: 4 } }), assistant(S + 2 * MIN, 'c2', { usage: { output: 4 } }), assistant(S + 3 * MIN, 'c3', { usage: { output: 4 } })])
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 12)
  // deleted: its numbers go (nothing was kept for today)
  rmSync(f)
  assert.equal((await l.report('today', { fresh: true })).unitTotals.outUnits, 0)
})

test('a huge tool-result line is not parsed, but its time counts', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  const huge = toolResult(S + 10 * MIN) as any
  huge.toolUseResult = { stdout: 'x'.repeat(200_000) }
  huge.message.content[0].content = 'y'.repeat(200_000)
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'a1'), huge, prompt(S + 60 * MIN, 'next')])
  // a huge line that is not a tool result is parsed normally
  const bigReply = assistant(S + 61 * MIN, 'a2', { usage: { output: 9 }, text: 'z'.repeat(100_000) })
  writeLines(f, [bigReply], true)
  // a damaged huge line is skipped
  appendFileSync(f, '{"type":"user","toolUseResult":' + '"'.padEnd(100_000, 'q') + '\n')
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.timeUse.summedMs, 11 * MIN)
  assert.equal(r.unitTotals.outUnits, 9)
})

test('a large file is read in pieces and counted fully', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  const lines: object[] = [prompt(S, 'go')]
  for (let i = 0; i < 6000; i++) lines.push(assistant(S + Math.floor(i / 10) * 1000, `m${i}`, { usage: { output: 1 }, text: 'w'.repeat(400) }))
  writeLines(f, lines)
  assert.ok(readFileSync(f).length > 2 * 1024 * 1024)
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.unitTotals.outUnits, 6000)
})

test('a report is reused for 15 seconds unless fresh, or a new limit was noted', async () => {
  const t = tmp()
  const f = sessionPath(t.home, 'p', 's')
  writeLines(f, [prompt(S, 'go'), assistant(S + MIN, 'a1', { usage: { output: 1 } })])
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const first = await l.report('today')
  writeLines(f, [assistant(S + 2 * MIN, 'a2', { usage: { output: 1 } })], true)
  c.add(14_000)
  const again = await l.report('today')
  assert.equal(again, first)
  assert.equal(again.unitTotals.outUnits, 1)
  const week = await l.report('last7')
  assert.equal(week.unitTotals.outUnits, 2, 'each period has its own reuse')
  c.add(2_000)
  const later = await l.report('today')
  assert.notEqual(later, first)
  assert.equal(later.unitTotals.outUnits, 2)
  assert.equal(later.computedTime, c.now())
  const fresh = await l.report('today', { fresh: true })
  assert.notEqual(fresh, later)
  assert.equal(l.noteLimit('five_hour', c.now()), true)
  const afterLimit = await l.report('today')
  assert.notEqual(afterLimit, fresh)
  assert.equal(afterLimit.limitsReached.shortWindow, 1)
  assert.equal(l.noteLimit('five_hour', c.now()), false)
  assert.equal(await l.report('today'), afterLimit, 'a merged limit does not invalidate')
})

test('missing projects folder gives an empty report', async () => {
  const t = tmp()
  rmSync(`${t.home}/projects`, { recursive: true })
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('last7')
  assert.equal(r.timeUse.summedMs, 0)
  assert.equal(r.firstWorkDay, null)
  assert.equal(r.peakDay, null)
  assert.equal(r.longestRun, null)
  assert.equal(r.runOfDays, 0)
  assert.equal(r.trailing30.length, 30)
  void writeFileSync
  void iso
})
