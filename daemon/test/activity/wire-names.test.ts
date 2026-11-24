// Change 3: the names clients see. The report's keys, at every level and in order, are those of
// wire-fixtures/rest-activity.json (and rest-activity-older.json for `earlierVersions`). The skeleton below is a
// copy of that fixture's keys with example values, kept here so the tests read nothing outside work/.
process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { periodFrom, type Period } from '../../src/activity/ledger.ts'
import { agentPath, apiError, assistant, clock, HOUR, L, ledger, MIN, prompt, sessionPath, tmp, toolResult, turn, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 20)

const DAY = { date: '2026-03-10', timeSpent: 0, codexTimeSpent: 0, elapsedMs: 0, units: 0, chats: 0, prompted: 0 }
const ENGINE = { timeSpent: 0, units: 0, chats: 0, prompted: 0, toolRuns: 0 }
/** The keys of wire-fixtures/rest-activity.json, in order; one element per array. */
const SKELETON = {
  span: 'last7',
  periodStart: 0,
  periodEnd: 0,
  computedTime: 0,
  firstWorkDay: '2027-01-15',
  localCountsSince: 0,
  timeUse: { summedMs: 0, elapsedMs: 0, helperMs: 0 },
  unitTotals: { newUnits: 0, outUnits: 0, reusedUnits: 0, cacheStored: 0 },
  newChats: 0,
  helpersStarted: 0,
  prompted: { overall: 0, viaApp: 0, spoken: 0 },
  toolRuns: { overall: 0, leaders: [{ function: 'Bash', tally: 0 }] },
  distinctFilesChanged: 0,
  decisions: { overall: 0, onPhone: 0, onServer: 0 },
  limitsReached: { shortWindow: 0, weeklyWindow: 0, modelWindow: 0 },
  peakDay: { date: '2027-01-15', timeSpent: 0, units: 0 },
  longestRun: { ref: '', heading: '', workspace: '', timeSpent: 0, launchTime: 0 },
  runOfDays: 0,
  workspaces: [{ handle: '', location: '', timeSpent: 0, units: 0, chats: 0 }],
  trailing30: [DAY],
  perEngine: { claude: ENGINE },
}
/** rest-activity-older.json: the same, then `earlierVersions` last. */
const OLDER_SKELETON = { ...SKELETON, earlierVersions: { startDay: '', firstCountedDay: '', chats: 0, toolRuns: 0 } }
/** `codex` inside `perEngine` (absent from the fixtures) has the same keys as `claude`. */
const CODEX_SKELETON = { ...SKELETON, perEngine: { claude: ENGINE, codex: ENGINE } }

/**
 * Each key path with its keys in order, and the JSON type at each leaf. Every element of an array must have the
 * shape of the skeleton's single element, so the list has one entry per array whatever its length.
 */
function shape(v: unknown, path = '$', out: string[] = []): string[] {
  if (Array.isArray(v)) {
    out.push(`${path}: array`)
    const each = new Set(v.map((x) => shape(x, `${path}[]`).join('\n')))
    if (each.size > 1) out.push(`${path}: elements differ in shape`)
    for (const s of each) out.push(s)
  } else if (v !== null && typeof v === 'object') {
    out.push(`${path}: {${Object.keys(v).join(',')}}`)
    for (const [k, x] of Object.entries(v)) shape(x, `${path}.${k}`, out)
  } else {
    out.push(`${path}: ${v === null ? 'null' : typeof v}`)
  }
  return out
}

/** A day with something in every part of the report: sessions, a helper, tools, an edit, tokens, a limit, notes. */
function busyHome(home: string): void {
  const s = sessionPath(home, '-r-app', 'c0ffee')
  writeLines(s, [
    prompt(L(2026, 3, 10, 9), 'Fix the parser', { sid: 'c0ffee', cwd: '/r/app' }),
    assistant(L(2026, 3, 10, 9, 2), 'm1', {
      sid: 'c0ffee', cwd: '/r/app', usage: { input: 12, output: 88, cacheRead: 20000 },
      tools: [{ name: 'Bash' }, { name: 'Edit', input: { file_path: '/r/app/a.ts' } }, { name: 'mcp__x__y' }],
    }),
    toolResult(L(2026, 3, 10, 9, 3), { sid: 'c0ffee', cwd: '/r/app' }),
    assistant(L(2026, 3, 10, 9, 10), 'm2', { sid: 'c0ffee', cwd: '/r/app', text: 'done' }),
    apiError(L(2026, 3, 10, 9, 11), "You've hit your 5-hour limit · resets 4pm (UTC)", { sid: 'c0ffee', cwd: '/r/app' }),
  ])
  writeLines(agentPath(home, '-r-app', 'c0ffee', 'a1'), [
    assistant(L(2026, 3, 10, 9, 4), 'h1', { sid: 'c0ffee', cwd: '/r/app', extra: { agentId: 'a1' }, tools: [{ name: 'Read' }] }),
    assistant(L(2026, 3, 10, 9, 6), 'h2', { sid: 'c0ffee', cwd: '/r/app', extra: { agentId: 'a1' } }),
  ])
  writeLines(sessionPath(home, '-r-lib', 'other'), turn(L(2026, 3, 9, 14), 5 * MIN, { sid: 'other', cwd: '/r/lib' }))
}

test('wire: a report has exactly the keys of rest-activity.json, at every level, in order', async () => {
  const t = tmp()
  busyHome(t.home)
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteInbound({ paired: true, dictated: false })
  l.noteDecision({ paired: true })
  const r = await l.report('last7')
  assert.ok(r.longestRun && r.peakDay && r.workspaces.length > 0 && r.toolRuns.leaders.length > 0, 'every part is filled')
  assert.equal(r.earlierVersions, undefined)
  assert.equal(r.perEngine.codex, undefined)
  assert.deepEqual(shape(JSON.parse(JSON.stringify(r))), shape(SKELETON))
  assert.equal(r.trailing30.length, 30)
  // values went to the right new names
  assert.deepEqual(r.unitTotals, { newUnits: 12, outUnits: 88, reusedUnits: 20000, cacheStored: 0 })
  assert.deepEqual(r.toolRuns.leaders[0], { function: 'Bash', tally: 1 })
  assert.equal(r.longestRun?.ref, 'c0ffee')
  assert.equal(r.longestRun?.heading, 'Fix the parser')
  assert.equal(r.longestRun?.workspace, 'app')
  assert.equal(r.longestRun?.launchTime, L(2026, 3, 10, 9))
  assert.deepEqual(r.workspaces.map((w) => [w.handle, w.location, w.chats]), [['app', '/r/app', 1], ['lib', '/r/lib', 1]])
  assert.equal(r.newChats, 2)
  assert.deepEqual(r.prompted, { overall: 2, viaApp: 1, spoken: 0 })
  assert.deepEqual(r.decisions, { overall: 1, onPhone: 1, onServer: 0 })
  assert.equal(r.limitsReached.shortWindow, 1)
  assert.equal(r.computedTime, NOW)
})

test('wire: a report has exactly the keys of rest-activity-older.json when there is older history', async () => {
  const t = tmp()
  busyHome(t.home)
  writeFileSync(join(t.home, 'stats-cache.json'), JSON.stringify({
    dailyActivity: [{ date: '2026-01-05', sessionCount: 3, toolCallCount: 5, messageCount: 9 }],
  }))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('lifetime')
  assert.equal(r.span, 'lifetime')
  assert.deepEqual(shape(JSON.parse(JSON.stringify(r))), shape(OLDER_SKELETON))
  assert.deepEqual(r.earlierVersions, { startDay: '2026-01-05', firstCountedDay: '2026-03-09', chats: 3, toolRuns: 5 })
})

test('wire: perEngine.codex has the same keys as claude', async () => {
  const t = tmp()
  busyHome(t.home)
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteCodexTurn({ thread: 'th', title: 'x', cwd: '/r/app', at: L(2026, 3, 10, 11), ms: 10 * MIN, ownerMessages: 1, tools: { shell: 2 }, filesEdited: 1 })
  l.noteCodexUsage({ thread: 'th', cwd: '/r/app', at: L(2026, 3, 10, 11), threadTotal: { input: 100, cached: 40, output: 7 } })
  const r = await l.report('last7')
  assert.deepEqual(shape(JSON.parse(JSON.stringify(r))), shape(CODEX_SKELETON))
  assert.deepEqual(r.perEngine.codex, { timeSpent: 10 * MIN, units: 107, chats: 1, prompted: 1, toolRuns: 2 })
})

test('wire: each period word is read and comes back as the report span; old words are refused', async () => {
  const t = tmp()
  busyHome(t.home)
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const words: Period[] = ['today', 'last7', 'last30', 'sinceJanuary', 'lifetime']
  for (const w of words) {
    const p = periodFrom(w)
    assert.equal(p, w)
    const r = await l.report(p!)
    assert.equal(r.span, w)
  }
  assert.equal(periodFrom(null), 'last7', 'none given means the last 7 days')
  assert.equal((await l.report(periodFrom(null)!)).span, 'last7')
  for (const old of ['day', 'week', 'month', 'year']) {
    assert.equal(periodFrom(old), null, `${old} is refused`)
  }
  assert.equal(periodFrom('week'), periodFrom('fortnight'), 'refused like any unknown word')
  // starts are unchanged by the renaming
  assert.equal((await l.report('today')).periodStart, L(2026, 3, 10))
  assert.equal((await l.report('last7')).periodStart, L(2026, 3, 4))
  assert.equal((await l.report('last30')).periodStart, L(2026, 2, 9))
  assert.equal((await l.report('sinceJanuary')).periodStart, L(2026, 1, 1))
  assert.equal((await l.report('lifetime')).periodStart, L(2026, 3, 9))
})

const NEW_ONLY = new Set([
  'span', 'computedTime', 'timeUse', 'unitTotals', 'newUnits', 'outUnits', 'reusedUnits', 'newChats', 'prompted', 'overall',
  'spoken', 'leaders', 'function', 'tally', 'timeSpent', 'codexTimeSpent', 'units', 'chats', 'workspaces', 'handle',
  'location', 'ref', 'heading', 'workspace', 'launchTime', 'perEngine', 'earlierVersions', 'startDay',
])
function allKeys(v: unknown, into = new Set<string>()): Set<string> {
  if (Array.isArray(v)) for (const x of v) allKeys(x, into)
  else if (v && typeof v === 'object') for (const [k, x] of Object.entries(v)) { into.add(k); allKeys(x, into) }
  return into
}

test('wire: the store file written after counting still holds today\'s keys', async () => {
  const t = tmp()
  busyHome(t.home)
  writeFileSync(join(t.home, 'stats-cache.json'), JSON.stringify({
    dailyActivity: [{ date: '2026-01-05', sessionCount: 3, toolCallCount: 5, messageCount: 9 }],
  }))
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  l.noteInbound({ paired: true, dictated: true })
  l.noteDecision({ paired: false })
  l.noteLimit('seven_day', NOW - HOUR, null)
  l.noteCodexTurn({ thread: 'th', title: 'x', cwd: '/r/app', at: NOW - HOUR, ms: 10 * MIN, ownerMessages: 1, tools: { shell: 2 }, filesEdited: 1 })
  l.noteCodexUsage({ thread: 'th', cwd: '/r/app', at: NOW - HOUR, threadTotal: { input: 100, cached: 40, output: 7 } })
  await l.report('lifetime')
  c.add(24 * HOUR) // 2026-03-10 is finished now, so it is kept too
  await l.report('lifetime', { fresh: true })
  l.flush()

  const s = JSON.parse(readFileSync(t.store, 'utf8'))
  const keys = allKeys(s)
  for (const k of NEW_ONLY) assert.ok(!keys.has(k), `the store has no new name ${k}`)
  assert.deepEqual(Object.keys(s), ['v', 'localCountsSince', 'days', 'host', 'codex', 'codexUsage', 'codexThreads', 'limitEpisodes', 'longest', 'older', 'copiedIds'])
  const day = s.days['2026-03-10']
  assert.deepEqual(Object.keys(day), ['ms', 'elapsedMs', 'helperMs', 'tokens', 'sessions', 'helpers', 'asked', 'toolRuns', 'tools', 'files', 'projects', 'limits', 'longest'])
  assert.deepEqual(day.tokens, { fresh: 12, written: 88, cacheRead: 20000, cacheStored: 0 })
  assert.deepEqual(Object.keys(Object.values(day.projects)[0] as object), ['name', 'path', 'ms', 'tokens', 'sessions'])
  assert.deepEqual(Object.keys(day.longest), ['id', 'title', 'project', 'ms', 'startedAt'])
  assert.deepEqual(Object.keys(s.days['2026-03-09']), Object.keys(day))
  assert.deepEqual(s.host['2026-03-10'], { viaApp: 1, dictated: 1, onPhone: 0, onServer: 1, limits: { short: 0, weekly: 1, model: 0 } })
  const cx = s.codex['2026-03-10']
  assert.deepEqual(Object.keys(cx), ['ms', 'sessions', 'asked', 'toolRuns', 'tools', 'files', 'tokens', 'projects', 'threads', 'longest'])
  assert.deepEqual(cx.tokens, { fresh: 60, written: 7, cacheRead: 40, cacheStored: 0 })
  assert.deepEqual(s.codexUsage.th, { fresh: 60, cached: 40, output: 7 })
  assert.deepEqual(Object.keys(s.longest), ['id', 'title', 'project', 'ms', 'startedAt'])
  assert.deepEqual(s.older, { '2026-01-05': { sessions: 3, toolRuns: 5 } })

  // a ledger reopened on that store reads it back to the same report
  const again = ledger({ home: t.home, store: t.store, now: c.now })
  const a = await again.report('lifetime')
  const b = await l.report('lifetime')
  assert.deepEqual(a, b)
})
