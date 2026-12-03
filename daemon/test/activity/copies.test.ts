// Change 2: lines copied between files without a `forkedFrom` marker.
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, rmSync, utimesSync } from 'node:fs'
import { replyLine, HOUR, L, ledger, MIN, prompt, sessionPath, tmp, toolOutput, writeLines } from './helpers.ts'
import type { ActivityReport } from '../../src/activity/ledger.ts'

const NOW = L(2026, 3, 10, 20, 0)
const S = L(2026, 3, 10, 9, 0)

// Files are named so the original ("a") sorts first: a copy that starts at the original's first line has the
// same first-line timestamp, and then the file name decides which is older (see the tie test below).

/** Copies of lines into another session's file: same uuid and message id, no marker. */
const copy = (lines: object[], sid: string): object[] => lines.map((l) => ({ ...l, sessionId: sid }))

function original(): object[] {
  return [
    prompt(S, 'original', { sid: 'a' }),
    replyLine(S + MIN, 'm1', { sid: 'a', usage: { output: 100 }, tools: [{ name: 'Edit', id: 'e1', input: { file_path: '/a.ts' } }] }),
    toolOutput(S + 2 * MIN, { sid: 'a' }),
    replyLine(S + 3 * MIN, 'm2', { sid: 'a', usage: { output: 10 } }),
  ]
}

const comparable = (r: ActivityReport) => ({ ...r, lookedAt: 0, periodEnd: 0, localCountsSince: 0 })

function checkCounts(r: ActivityReport): void {
  assert.equal(r.newChats, 2)
  assert.equal(r.prompted.overall, 2)
  assert.equal(r.unitTotals.outUnits, 115)
  assert.equal(r.toolRuns.overall, 1)
  assert.equal(r.distinctFilesChanged, 1)
  assert.equal(r.timeUse.summedMs, 4 * MIN, 'the copied turn counts only in the older file')
  assert.equal(r.timeUse.elapsedMs, 4 * MIN)
}

test('unmarked copies count once, in the older file, whichever file is read first', async () => {
  const results: ActivityReport[] = []
  for (const newerFirst of [false, true]) {
    const t = tmp()
    const o = original()
    const oPath = sessionPath(t.home, 'p', 'a')
    const nPath = sessionPath(t.home, 'p', 'b')
    writeLines(oPath, o)
    writeLines(nPath, [...copy(o, 'b'), prompt(S + 2 * HOUR, 'more', { sid: 'b' }), replyLine(S + 2 * HOUR + MIN, 'm3', { sid: 'b', usage: { output: 5 } })])
    // the scan reads older-modified files first; make either file the first one read
    const early = new Date(NOW - 5 * HOUR), late = new Date(NOW - HOUR)
    utimesSync(oPath, newerFirst ? late : early, newerFirst ? late : early)
    utimesSync(nPath, newerFirst ? early : late, newerFirst ? early : late)
    const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
    checkCounts(r)
    results.push(r)
  }
  assert.deepEqual(comparable(results[0]), comparable(results[1]))
})

test('unmarked copies across increments: the newer file seen first, the older one appearing and growing later', async () => {
  const t = tmp()
  const o = original()
  const oPath = sessionPath(t.home, 'p', 'a')
  const nPath = sessionPath(t.home, 'p', 'b')
  let now = NOW
  const l = ledger({ home: t.home, store: t.store, now: () => now })

  // the newer file alone, first in part
  writeLines(nPath, copy(o.slice(0, 2), 'b'))
  let r = await l.report('today', { fresh: true })
  assert.equal(r.newChats, 1, 'with nothing older seen, the copies are its own')
  assert.equal(r.unitTotals.outUnits, 100)

  // the older file appears (its first part), and the newer one grows
  writeLines(oPath, o.slice(0, 2))
  writeLines(nPath, [...copy(o.slice(2), 'b')], true)
  now += 1000
  r = await l.report('today', { fresh: true })
  // its first two lines are copies now; the other two are its own until the older file has them too
  assert.equal(r.newChats, 2)
  assert.equal(r.prompted.overall, 1)
  assert.equal(r.unitTotals.outUnits, 110)

  // the older file catches up, and the newer one adds work of its own
  writeLines(oPath, o.slice(2), true)
  writeLines(nPath, [prompt(S + 2 * HOUR, 'more', { sid: 'b' }), replyLine(S + 2 * HOUR + MIN, 'm3', { sid: 'b', usage: { output: 5 } })], true)
  now += 1000
  r = await l.report('today', { fresh: true })
  checkCounts(r)

  // the same files read in one go by a fresh ledger give the same report
  const t2 = tmp()
  writeLines(sessionPath(t2.home, 'p', 'a'), readFileSync(oPath, 'utf8').trim().split('\n').map((x) => JSON.parse(x)))
  writeLines(sessionPath(t2.home, 'p', 'b'), readFileSync(nPath, 'utf8').trim().split('\n').map((x) => JSON.parse(x)))
  const r2 = await ledger({ home: t2.home, store: t2.store, now: () => now }).report('today')
  assert.deepEqual(comparable(r2), comparable(r))
})

test('a newer file of only copies adds nothing and is not a session', async () => {
  const t = tmp()
  const o = original()
  writeLines(sessionPath(t.home, 'p', 'a'), o)
  writeLines(sessionPath(t.home, 'p', 'b'), copy(o, 'b'))
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.newChats, 1)
  assert.equal(r.prompted.overall, 1)
  assert.equal(r.unitTotals.outUnits, 110)
  assert.equal(r.toolRuns.overall, 1)
  assert.equal(r.timeUse.summedMs, 3 * MIN)
  assert.equal(r.workspaces[0].chats, 1)
  assert.equal(r.longestRun?.ref, 'a')
})

test('a turn with copied and new lines: only the new part counts in the newer file', async () => {
  const t = tmp()
  const o = [prompt(S, 'go', { sid: 'a' }), replyLine(S + 5 * MIN, 'a1', { sid: 'a', usage: { output: 7 } })]
  writeLines(sessionPath(t.home, 'p', 'a'), o)
  writeLines(sessionPath(t.home, 'p', 'b'), [
    ...copy(o, 'b'),
    replyLine(S + 8 * MIN, 'a2', { sid: 'b', usage: { output: 3 } }), // the same turn, carried on
    toolOutput(S + 10 * MIN, { sid: 'b' }),
  ])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.timeUse.summedMs, 10 * MIN, '5 min in the older file, then 5 min of new lines in the newer one')
  assert.equal(r.timeUse.elapsedMs, 10 * MIN)
  assert.equal(r.unitTotals.outUnits, 10)
  assert.equal(r.prompted.overall, 1)
  assert.equal(r.newChats, 2, 'the newer file has lines of its own')
})

test('a session counts on the day of its first line that is not a copy', async () => {
  const t = tmp()
  const y = S - 24 * HOUR
  const o = [prompt(y, 'yesterday', { sid: 'a' }), replyLine(y + MIN, 'y1', { sid: 'a', usage: { output: 1 } })]
  writeLines(sessionPath(t.home, 'p', 'a'), o)
  writeLines(sessionPath(t.home, 'p', 'b'), [...copy(o, 'b'), prompt(S, 'today', { sid: 'b' }), replyLine(S + MIN, 't1', { sid: 'b' })])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('last7')
  assert.equal(r.trailing30[28].chats, 1)
  assert.equal(r.trailing30[29].chats, 1)
  assert.equal(r.trailing30[28].prompted, 1)
  assert.equal(r.trailing30[29].prompted, 1)
})

test('assistant messages de-duplicate by message id across files, even under new uuids', async () => {
  const t = tmp()
  writeLines(sessionPath(t.home, 'p', 'a'), [prompt(S, 'a', { sid: 'a' }), replyLine(S + MIN, 'same', { sid: 'a', usage: { output: 50 }, tools: [{ name: 'Bash', id: 'b1' }] })])
  writeLines(sessionPath(t.home, 'p', 'b'), [prompt(S + HOUR, 'b', { sid: 'b' }), replyLine(S + HOUR + MIN, 'same', { sid: 'b', usage: { output: 50 }, tools: [{ name: 'Bash', id: 'b1' }] })])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.unitTotals.outUnits, 50)
  assert.equal(r.toolRuns.overall, 1)
  assert.equal(r.prompted.overall, 2)
})

test('marked forks still work when the fork is read first', async () => {
  const t = tmp()
  const o = original()
  const oPath = sessionPath(t.home, 'p', 'orig')
  const fPath = sessionPath(t.home, 'p', 'fork') // sorts before "orig": the marker, not the name, makes it newer
  writeLines(oPath, o)
  writeLines(fPath, [...o.map((l) => ({ ...l, sessionId: 'fork', forkedFrom: { sessionId: 'o' } })), prompt(S + 2 * HOUR, 'more', { sid: 'fork' }), replyLine(S + 2 * HOUR + MIN, 'm3', { sid: 'fork', usage: { output: 5 } })])
  utimesSync(fPath, new Date(NOW - 5 * HOUR), new Date(NOW - 5 * HOUR))
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  checkCounts(r)
})

test('kept days stay put when the older file vanishes, also after a restart', async () => {
  const t = tmp()
  const d3 = S - 3 * 24 * HOUR, d2 = S - 2 * 24 * HOUR, d1 = S - 24 * HOUR
  const early = [prompt(d3, 'start', { sid: 'a' }), replyLine(d3 + 2 * MIN, 'e1', { sid: 'a', usage: { output: 1 } })]
  const later = [prompt(d2, 'carry on', { sid: 'a' }), replyLine(d2 + 3 * MIN, 'e2', { sid: 'a', usage: { output: 2 } })]
  writeLines(sessionPath(t.home, 'p', 'a'), [...early, ...later])
  // the newer file copied only the later part
  writeLines(sessionPath(t.home, 'p', 'b'), [...copy(later, 'b'), prompt(d1, 'new', { sid: 'b' }), replyLine(d1 + 4 * MIN, 'e3', { sid: 'b', usage: { output: 4 } })])
  const before = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('last7')
  const days = (r: ActivityReport) => r.trailing30.slice(25, 29).map((d) => [d.date, d.chats, d.prompted, d.timeSpent, d.units])
  assert.deepEqual(days(before).map((d) => d[1]), [0, 1, 0, 1])
  assert.equal(before.newChats, 2)

  rmSync(sessionPath(t.home, 'p', 'a'))
  const same = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.deepEqual(days(await same.report('last7')), days(before), 'a new ledger instance')

  const stored = readFileSync(t.store, 'utf8')
  assert.ok(!stored.includes('carry on') && !/u-\d+/.test(stored), 'only hashes are kept, never text or ids')
  const restarted = ledger({ home: t.home, store: t.store, now: () => NOW + 1000 })
  const after = await restarted.report('last7')
  assert.deepEqual(days(after), days(before))
  assert.equal(after.newChats, 2)
})

test('equal first-line timestamps: the file name decides which file is older', async () => {
  const t = tmp()
  const o = original()
  writeLines(sessionPath(t.home, 'p', 'z-original'), o.map((l) => ({ ...l, sessionId: 'z-original' })))
  writeLines(sessionPath(t.home, 'p', 'b'), [...copy(o, 'b'), prompt(S + 2 * HOUR, 'more', { sid: 'b' }), replyLine(S + 2 * HOUR + MIN, 'm3', { sid: 'b', usage: { output: 5 } })])
  const r = await ledger({ home: t.home, store: t.store, now: () => NOW }).report('today')
  assert.equal(r.newChats, 1, '"b" is older by name, so "z-original" holds only copies')
  assert.equal(r.prompted.overall, 2)
  assert.equal(r.unitTotals.outUnits, 115)
  assert.equal(r.timeUse.summedMs, 4 * MIN)
  assert.equal(r.longestRun?.ref, 'b')
})
