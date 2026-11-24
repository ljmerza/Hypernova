process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { clock, HOUR, L, ledger, MIN, sessionPath, tmp, turn, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)

test('noteInbound: paired prompts per day, dictated among them; unpaired ignored', async () => {
  const t = tmp()
  const c = clock(L(2026, 3, 9, 10))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  l.noteInbound({ paired: true, dictated: false })
  c.set(NOW)
  l.noteInbound({ paired: true, dictated: true })
  l.noteInbound({ paired: true, dictated: false })
  l.noteInbound({ paired: false, dictated: true })
  const day = await l.report('today')
  assert.deepEqual(day.prompted, { overall: 0, viaApp: 2, spoken: 1 })
  const week = await l.report('last7')
  assert.deepEqual(week.prompted, { overall: 0, viaApp: 3, spoken: 1 })
})

test('noteDecision: paired on phone, otherwise on server', async () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteDecision({ paired: true })
  l.noteDecision({ paired: true })
  l.noteDecision({ paired: false })
  const r = await l.report('today')
  assert.deepEqual(r.decisions, { overall: 3, onPhone: 2, onServer: 1 })
})

test('noteLimit: merges within 30 minutes or with the same reset time, per kind', async () => {
  const t = tmp()
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const at = L(2026, 3, 10, 10)
  assert.equal(l.noteLimit('five_hour', at, at + 3 * HOUR), true)
  assert.equal(l.noteLimit('five_hour', at + 20 * MIN, null), false, 'within 30 minutes')
  assert.equal(l.noteLimit('five_hour', at + 2 * HOUR, at + 3 * HOUR), false, 'same reset time')
  assert.equal(l.noteLimit('five_hour', at + 5 * HOUR, at + 8 * HOUR), true, 'a new episode')
  assert.equal(l.noteLimit('seven_day', at + 5 * HOUR), true, 'another kind')
  assert.equal(l.noteLimit('model', at + 5 * HOUR), true)
  assert.equal(l.noteLimit('model', at + 5 * HOUR + 29 * MIN), false)
  assert.equal(l.noteLimit('nonsense', at), false)
  const r = await l.report('today')
  assert.deepEqual(r.limitsReached, { shortWindow: 2, weeklyWindow: 1, modelWindow: 1 })
})

test('noteLimit defaults `at` to now and survives a restart for merging', async () => {
  const t = tmp()
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal(l.noteLimit('seven_day', undefined, 12345), true)
  l.flush()
  const l2 = ledger({ home: t.home, store: t.store, now: c.now })
  c.add(3 * HOUR)
  assert.equal(l2.noteLimit('seven_day', undefined, 12345), false)
  assert.equal((await l2.report('today')).limitsReached.weeklyWindow, 1)
})

test('noteCodexTurn: time, sessions, asked, tools, files, projects, longest run', async () => {
  const t = tmp()
  writeLines(sessionPath(t.home, 'p', 'c1'), turn(L(2026, 3, 10, 9), 30 * MIN, { cwd: '/work/proj' }))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const base = { title: 'fix bug', cwd: '/work/other', ownerMessages: 1, tools: { shell: 3, mcp__x__y: 1 }, filesEdited: 2 }
  // runs alongside the Claude session
  l.noteCodexTurn({ ...base, thread: 'th1', at: L(2026, 3, 10, 9, 10), ms: 20 * MIN })
  l.noteCodexTurn({ ...base, thread: 'th1', at: L(2026, 3, 10, 11), ms: 25 * MIN })
  l.noteCodexTurn({ ...base, thread: 'th2', at: L(2026, 3, 10, 12), ms: null, title: 'nothing', tools: {}, filesEdited: 0 })
  l.noteCodexTurn({ ...base, thread: 'th3', at: L(2026, 3, 10, 13), ms: 9 * HOUR, title: 'capped', cwd: '/work/proj' })
  const r = await l.report('today')
  assert.equal(r.timeUse.summedMs, 30 * MIN + 45 * MIN + 6 * HOUR)
  assert.equal(r.timeUse.elapsedMs, 30 * MIN + 45 * MIN + 6 * HOUR, 'Codex time is added as it stands')
  assert.equal(r.newChats, 4)
  assert.equal(r.prompted.overall, 1 + 4)
  assert.equal(r.toolRuns.overall, 3 * 3 + 3 * 1)
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'shell', tally: 9 }, { function: 'MCP', tally: 3 }])
  assert.equal(r.distinctFilesChanged, 6)
  assert.deepEqual(r.perEngine.codex, { timeSpent: 45 * MIN + 6 * HOUR, units: 0, chats: 3, prompted: 4, toolRuns: 12 })
  assert.deepEqual(r.perEngine.claude, { timeSpent: 30 * MIN, units: 0, chats: 1, prompted: 1, toolRuns: 0 })
  assert.deepEqual(r.longestRun, { ref: 'th3', heading: 'capped', workspace: 'proj', timeSpent: 6 * HOUR, launchTime: L(2026, 3, 10, 13) })
  const proj = r.workspaces.find((p) => p.handle === 'proj')
  assert.deepEqual(proj, { handle: 'proj', location: '/work/proj', timeSpent: 30 * MIN + 6 * HOUR, units: 0, chats: 2 })
  assert.equal(r.trailing30[29].codexTimeSpent, 45 * MIN + 6 * HOUR)
  assert.equal(r.trailing30[29].timeSpent, 30 * MIN + 45 * MIN + 6 * HOUR)
})

test('a Codex thread counts as one session on the day of its first turn; its time sums for the longest run', async () => {
  const t = tmp()
  const c = clock(L(2026, 3, 9, 22))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const turnOf = (at: number, ms: number) => ({ thread: 'T', title: 'long one', cwd: '/w/x', at, ms, ownerMessages: 1, tools: {}, filesEdited: 0 })
  l.noteCodexTurn(turnOf(L(2026, 3, 9, 22), 60 * MIN))
  c.set(NOW)
  l.noteCodexTurn(turnOf(L(2026, 3, 10, 9), 30 * MIN))
  l.noteCodexTurn(turnOf(L(2026, 3, 10, 10), 30 * MIN))
  const day = await l.report('today')
  assert.equal(day.newChats, 0)
  assert.equal(day.longestRun?.timeSpent, 60 * MIN)
  const week = await l.report('last7')
  assert.equal(week.newChats, 1)
  assert.equal(week.longestRun?.timeSpent, 120 * MIN)
  assert.equal(week.longestRun?.launchTime, L(2026, 3, 9, 22))
})

test('noteCodexUsage: only the increase of whole-thread totals, never negative', async () => {
  const t = tmp()
  const c = clock(L(2026, 3, 9, 12))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const u = (at: number, input: number, cached: number, output: number, thread = 'T') =>
    l.noteCodexUsage({ thread, cwd: '/w/x', at, threadTotal: { input, cached, output } })
  u(L(2026, 3, 9, 12), 1000, 600, 100)
  c.set(NOW)
  u(L(2026, 3, 10, 9), 1500, 900, 150)
  u(L(2026, 3, 10, 9, 5), 1200, 700, 120) // lower: adds nothing
  u(L(2026, 3, 10, 9, 10), 1600, 1000, 150)
  u(L(2026, 3, 10, 9, 20), 10, 0, 5, 'other')
  const day = await l.report('today')
  assert.deepEqual(day.unitTotals, { newUnits: 200 + 10, outUnits: 50 + 5, reusedUnits: 400, cacheStored: 0 })
  const week = await l.report('last7')
  assert.deepEqual(week.unitTotals, { newUnits: 600 + 10, outUnits: 155, reusedUnits: 1000, cacheStored: 0 })
  assert.equal(week.perEngine.codex?.units, 610 + 155 + 1000)
  assert.equal(week.workspaces[0].units, 610 + 155 + 1000)
})

test('host counts survive a restart; flush writes synchronously', async () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteInbound({ paired: true, dictated: true })
  l.noteDecision({ paired: false })
  l.noteCodexTurn({ thread: 'T', title: 'x', cwd: '/w/x', at: NOW - HOUR, ms: MIN, ownerMessages: 2, tools: {}, filesEdited: 0 })
  l.noteCodexUsage({ thread: 'T', cwd: '/w/x', at: NOW - HOUR, threadTotal: { input: 10, cached: 0, output: 1 } })
  l.flush()
  const l2 = ledger({ home: t.home, store: t.store, now: () => NOW })
  l2.noteCodexUsage({ thread: 'T', cwd: '/w/x', at: NOW, threadTotal: { input: 10, cached: 0, output: 1 } })
  l2.noteCodexTurn({ thread: 'T', title: 'x', cwd: '/w/x', at: NOW, ms: MIN, ownerMessages: 0, tools: {}, filesEdited: 0 })
  const r = await l2.report('today')
  assert.deepEqual(r.prompted, { overall: 2, viaApp: 1, spoken: 1 })
  assert.equal(r.decisions.onServer, 1)
  assert.equal(r.unitTotals.newUnits, 10)
  assert.equal(r.newChats, 1)
  assert.equal(r.timeUse.summedMs, 2 * MIN)
})

const ZERO = { newUnits: 0, outUnits: 0, reusedUnits: 0, cacheStored: 0 }

test('noteCodexBaseline: a resumed thread adds only what comes after its starting point', async () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteCodexBaseline({ thread: 'old', threadTotal: { input: 50_000, cached: 30_000, output: 4_000 } })
  const before = await l.report('lifetime', { fresh: true })
  assert.deepEqual(before.unitTotals, ZERO)
  assert.equal(before.perEngine.codex, undefined, 'a baseline alone is not Codex work')
  assert.equal(before.firstWorkDay, null)
  l.noteCodexUsage({ thread: 'old', cwd: '/w/x', at: NOW - HOUR, threadTotal: { input: 50_300, cached: 30_100, output: 4_050 } })
  const r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 200, outUnits: 50, reusedUnits: 100, cacheStored: 0 })
  assert.equal(r.perEngine.codex?.units, 350)
})

test('noteCodexBaseline: never lowers a recorded figure, and raising one adds nothing', async () => {
  const t = tmp()
  const c = clock(L(2026, 3, 10, 9))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const usage = (input: number, cached: number, output: number) =>
    l.noteCodexUsage({ thread: 'T', cwd: '/w/x', at: c.now(), threadTotal: { input, cached, output } })
  const base = (input: number, cached: number, output: number) =>
    l.noteCodexBaseline({ thread: 'T', threadTotal: { input, cached, output } })
  usage(1000, 600, 100) // counted: fresh 400, cached 600, output 100
  base(500, 200, 50) // lower: changes nothing
  usage(1100, 650, 110) // +50 fresh, +50 cached, +10 output
  let r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 450, outUnits: 110, reusedUnits: 650, cacheStored: 0 })
  base(2000, 1000, 300) // higher: moves the starting point up, adds nothing
  r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 450, outUnits: 110, reusedUnits: 650, cacheStored: 0 })
  usage(2100, 1000, 310) // only the increase over the raised point
  r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 550, outUnits: 120, reusedUnits: 650, cacheStored: 0 })
  usage(1500, 900, 200) // lower than the starting point: nothing
  r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 550, outUnits: 120, reusedUnits: 650, cacheStored: 0 })
  // a baseline also never lowers a figure set by an earlier baseline
  l.noteCodexBaseline({ thread: 'U', threadTotal: { input: 100, cached: 0, output: 10 } })
  l.noteCodexBaseline({ thread: 'U', threadTotal: { input: 10, cached: 0, output: 1 } })
  l.noteCodexUsage({ thread: 'U', cwd: '/w/x', at: c.now(), threadTotal: { input: 120, cached: 0, output: 10 } })
  r = await l.report('today', { fresh: true })
  assert.deepEqual(r.unitTotals, { newUnits: 570, outUnits: 120, reusedUnits: 650, cacheStored: 0 })
})

test('noteCodexBaseline: persisted across a restart', async () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteCodexBaseline({ thread: 'T', threadTotal: { input: 900, cached: 400, output: 90 } })
  l.flush()
  const l2 = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r0 = await l2.report('today')
  assert.equal(r0.perEngine.codex, undefined)
  l2.noteCodexUsage({ thread: 'T', cwd: '/w/x', at: NOW - HOUR, threadTotal: { input: 1000, cached: 450, output: 100 } })
  l2.flush()
  const l3 = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l3.report('today')
  assert.deepEqual(r.unitTotals, { newUnits: 50, outUnits: 10, reusedUnits: 50, cacheStored: 0 })
  assert.equal(r.perEngine.codex?.units, 110)
})
