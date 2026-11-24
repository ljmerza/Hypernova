process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { execFileSync } from 'node:child_process'
import { setTimeout as sleep } from 'node:timers/promises'
import {
  agentPath, assistant, clock, HOUR, L, ledger, MIN, prompt, sessionPath, tmp, turn, user, writeLines,
} from './helpers.ts'

const D8 = L(2026, 3, 8, 10)
const D9 = L(2026, 3, 9, 10)
const NOW = L(2026, 3, 10, 12)

function twoDays(home: string): void {
  writeLines(sessionPath(home, 'p', 'a'), [
    ...turn(D8, 30 * MIN, { cwd: '/w/proj', idPrefix: 'a', usage: { output: 10 } }),
    assistant(D8 + 31 * MIN, 'ae', { cwd: '/w/proj', tools: [{ name: 'Edit', input: { file_path: '/w/proj/x.ts' } }] }),
  ])
  writeLines(sessionPath(home, 'p', 'b'), [
    ...turn(D9, 60 * MIN, { cwd: '/w/proj', idPrefix: 'b', usage: { output: 1 } }),
    assistant(D9 + 61 * MIN, 'be', { cwd: '/w/proj', tools: [{ name: 'Edit', input: { file_path: '/w/proj/x.ts' } }] }),
  ])
  writeLines(agentPath(home, 'p', 'b', 'h'), [user(D9, 'task'), assistant(D9 + 5 * MIN, 'h1')])
}

test('a store file is created on open, holding localCountsSince', () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.ok(existsSync(t.store))
  assert.equal(JSON.parse(readFileSync(t.store, 'utf8')).localCountsSince, NOW)
  const l2 = ledger({ home: t.home, store: t.store, now: () => NOW + HOUR })
  void l; void l2
  assert.equal(JSON.parse(readFileSync(t.store, 'utf8')).localCountsSince, NOW)
})

test('finished days are kept and survive their transcripts vanishing', async () => {
  const t = tmp()
  twoDays(t.home)
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const before = await l.report('last7')
  assert.equal(before.timeUse.summedMs, 92 * MIN)
  assert.equal(before.distinctFilesChanged, 1)
  rmSync(join(t.home, 'projects', 'p'), { recursive: true })
  const after = await l.report('last7', { fresh: true })
  assert.equal(after.timeUse.summedMs, 92 * MIN)
  assert.equal(after.timeUse.helperMs, 5 * MIN)
  assert.equal(after.helpersStarted, 1)
  assert.equal(after.newChats, 2)
  assert.equal(after.unitTotals.outUnits, before.unitTotals.outUnits)
  assert.equal(after.toolRuns.overall, 2)
  assert.equal(after.distinctFilesChanged, 2, 'kept days count files per day')
  assert.deepEqual(after.workspaces, before.workspaces)
  assert.deepEqual(after.peakDay, before.peakDay)
  assert.equal(after.longestRun?.ref, 'b')
  assert.equal(after.runOfDays, 2)
  assert.deepEqual(after.trailing30, before.trailing30)
  // and after a restart
  const l2 = ledger({ home: t.home, store: t.store, now: c.now })
  const restarted = await l2.report('last7')
  assert.equal(restarted.timeUse.summedMs, 92 * MIN)
  assert.equal(restarted.longestRun?.ref, 'b')
  const life = await l2.report('lifetime')
  assert.equal(life.firstWorkDay, '2026-03-08')
})

test('a kept day is used when only part of its transcripts vanish; grows when transcripts add up to more', async () => {
  const t = tmp()
  twoDays(t.home)
  writeLines(sessionPath(t.home, 'p', 'c'), turn(D9 + 2 * HOUR, 10 * MIN, { idPrefix: 'c' }))
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal((await l.report('last7')).timeUse.summedMs, 102 * MIN)
  rmSync(sessionPath(t.home, 'p', 'c'))
  assert.equal((await l.report('last7', { fresh: true })).timeUse.summedMs, 102 * MIN)
})

test('a kept day grows when its transcripts add up to more later', async () => {
  const t = tmp()
  twoDays(t.home)
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.equal((await l.report('last7')).trailing30[28].timeSpent, 61 * MIN)
  // a turn crossing midnight commits more time onto the finished day 9 only when it ends
  writeLines(sessionPath(t.home, 'p', 'd'), turn(L(2026, 3, 9, 23, 50), 20 * MIN, { step: 5 * MIN, idPrefix: 'd' }))
  assert.equal((await l.report('last7', { fresh: true })).trailing30[28].timeSpent, 71 * MIN)
  assert.equal(JSON.parse(readFileSync(t.store, 'utf8')).days['2026-03-09'].ms, 71 * MIN)
  rmSync(sessionPath(t.home, 'p', 'd'))
  const r = await l.report('last7', { fresh: true })
  assert.equal(r.trailing30[28].timeSpent, 71 * MIN)
  assert.equal(r.trailing30[29].timeSpent, 0, 'the part after midnight was today, not kept')
})

test('the periodic look keeps days even when nobody asks for a report', async () => {
  const t = tmp()
  twoDays(t.home)
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  l.start(5, 50)
  await sleep(150)
  l.stop()
  const kept = JSON.parse(readFileSync(t.store, 'utf8'))
  assert.ok(kept.days['2026-03-08'])
  assert.equal(kept.days['2026-03-09'].ms, 60 * MIN + 1 * MIN)
  assert.equal(kept.days['2026-03-10'], undefined, 'today is not finished')
  rmSync(join(t.home, 'projects', 'p'), { recursive: true })
  const l2 = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal((await l2.report('last7')).timeUse.summedMs, 92 * MIN)
})

test('timers do not hold the process open', () => {
  const t = tmp()
  const ledgerUrl = new URL('../../src/activity/ledger.ts', import.meta.url).href
  const code = `const { openLedger } = await import(${JSON.stringify(ledgerUrl)});
    const l = openLedger({ claudeHome: ${JSON.stringify(t.home)}, storeFile: ${JSON.stringify(t.store)}, warn: () => {} });
    l.start(); l.noteDecision({ paired: true }); console.log('started')`
  const started = Date.now()
  const out = execFileSync(process.execPath, ['--input-type=module', '-e', code], { timeout: 10_000, encoding: 'utf8' })
  assert.equal(out.trim(), 'started')
  assert.ok(Date.now() - started < 10_000)
})

test('a corrupt store: warn, keep it aside, start empty', async () => {
  const t = tmp()
  writeFileSync(t.store, '{"v":1, "days": {trunc')
  const warnings: string[] = []
  const l = ledger({ home: t.home, store: t.store, now: () => NOW }, warnings)
  assert.ok(warnings.some((w) => w.includes('unreadable')))
  const aside = readdirSync(t.dir).filter((f) => f.startsWith('ledger.json.corrupt-'))
  assert.equal(aside.length, 1)
  assert.equal(readFileSync(join(t.dir, aside[0]), 'utf8'), '{"v":1, "days": {trunc')
  const r = await l.report('last7')
  assert.equal(r.timeUse.summedMs, 0)
  assert.equal(JSON.parse(readFileSync(t.store, 'utf8')).v, 1)
})

test('writes are atomic: a leftover temp file never replaces the store', async () => {
  const t = tmp()
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.noteDecision({ paired: true })
  l.flush()
  writeFileSync(`${t.store}.tmp-99999`, '{"half": ')
  const l2 = ledger({ home: t.home, store: t.store, now: () => NOW })
  assert.equal((await l2.report('today')).decisions.onPhone, 1)
  assert.ok(statSync(t.store).size > 0)
  assert.ok(!readdirSync(t.dir).some((f) => f.startsWith(`ledger.json.tmp-${process.pid}`)))
})

const priorStore = {
  v: 3,
  countingSince: L(2026, 1, 15),
  counts: {
    '2026-03-01': { phone: 4, voice: 1, apPhone: 2, apMac: 3 },
  },
  days: {
    '2026-03-01': {
      claudeMs: 2 * HOUR, wallMs: 90 * MIN, agentMs: 10 * MIN, agents: 2, sessions: 3, prompts: 7, toolCalls: 20, filesEdited: 4,
      tokens: { input: 1, output: 2, cacheRead: 3, cacheWrite: 4 },
      tools: { Bash: 15, Edit: 5 },
      projects: { '': { ms: HOUR, tokens: 5, sessions: 1 }, '.claude': { ms: HOUR, tokens: 5, sessions: 2, path: '/h/.claude' } },
      limits: { fiveHour: 1, sevenDay: 0 },
      longest: { id: 'old', title: 'old run', project: 'x', claudeMs: 70 * MIN, startedAt: L(2026, 3, 1, 9) },
    },
  },
  longest: { id: 'ever', title: 'the longest', project: 'y', claudeMs: 5 * HOUR, startedAt: L(2026, 2, 1) },
  limits: [{ kind: 'five_hour', at: L(2026, 3, 1, 10), resetsAt: 777 }, 'junk'],
  backfillDays: { '2026-01-10': { sessions: 2, toolCalls: 9 } },
  somethingUnknown: true,
}
const priorCodex = {
  days: {
    '2026-03-02': {
      ms: HOUR, sessions: 1, prompts: 2, toolCalls: 3, filesEdited: 1,
      tokens: { input: 10, output: 20, cacheRead: 30, cacheWrite: 0 },
      tools: { shell: 3 },
      projects: { cx: { ms: HOUR, tokens: 60, sessions: 1, path: '/w/cx' } },
      longest: { id: 'th', title: 'codex run', project: 'cx', ms: HOUR, startedAt: L(2026, 3, 2, 8) },
    },
  },
  counted: { th: { input: 10, output: 20, cacheRead: 30, cacheWrite: 0 } },
  threadMs: { th: HOUR },
}

test('import from both prior files, once, without changing them', async () => {
  const t = tmp()
  const ps = join(t.dir, 'prior.json')
  const pc = join(t.dir, 'codex.json')
  writeFileSync(ps, JSON.stringify(priorStore))
  writeFileSync(pc, JSON.stringify(priorCodex))
  const psBefore = readFileSync(ps, 'utf8')
  const pcBefore = readFileSync(pc, 'utf8')
  const c = clock(L(2026, 3, 3, 12))
  const l = ledger({ home: t.home, store: t.store, now: c.now, priorStoreFile: ps, priorCodexFile: pc })
  assert.equal(readFileSync(ps, 'utf8'), psBefore)
  assert.equal(readFileSync(pc, 'utf8'), pcBefore)
  const r = await l.report('last7')
  assert.equal(r.localCountsSince, L(2026, 1, 15))
  assert.equal(r.timeUse.summedMs, 3 * HOUR)
  assert.equal(r.timeUse.elapsedMs, 90 * MIN + HOUR)
  assert.equal(r.timeUse.helperMs, 10 * MIN)
  assert.equal(r.helpersStarted, 2)
  assert.equal(r.newChats, 4)
  assert.deepEqual(r.prompted, { overall: 9, viaApp: 4, spoken: 1 })
  assert.deepEqual(r.decisions, { overall: 5, onPhone: 2, onServer: 3 })
  assert.deepEqual(r.unitTotals, { newUnits: 11, outUnits: 22, reusedUnits: 33, cacheStored: 4 })
  assert.equal(r.toolRuns.overall, 23)
  assert.deepEqual(r.toolRuns.leaders, [{ function: 'Bash', tally: 15 }, { function: 'Edit', tally: 5 }, { function: 'shell', tally: 3 }])
  assert.equal(r.distinctFilesChanged, 5)
  assert.deepEqual(r.limitsReached, { shortWindow: 1, weeklyWindow: 0, modelWindow: 0 })
  assert.deepEqual(r.workspaces.map((p) => [p.handle, p.location, p.timeSpent, p.chats]), [
    ['cx', '/w/cx', HOUR, 1], ['.claude', '/h/.claude', HOUR, 2], ['', '', HOUR, 1],
  ])
  assert.deepEqual(r.longestRun, { ref: 'old', heading: 'old run', workspace: 'x', timeSpent: 70 * MIN, launchTime: L(2026, 3, 1, 9) })
  assert.equal(r.perEngine.codex?.timeSpent, HOUR)
  const life = await l.report('lifetime')
  assert.equal(life.longestRun?.ref, 'ever')
  assert.equal(life.firstWorkDay, '2026-03-01')
  assert.deepEqual(life.earlierVersions, { startDay: '2026-01-10', firstCountedDay: '2026-03-01', chats: 2, toolRuns: 9 })
  // merging with imported limit episodes, and Codex thread state
  assert.equal(l.noteLimit('five_hour', L(2026, 3, 3, 9), 777), false)
  l.noteCodexUsage({ thread: 'th', cwd: '/w/cx', at: c.now(), threadTotal: { input: 45, cached: 30, output: 25 } })
  l.noteCodexTurn({ thread: 'th', title: 'again', cwd: '/w/cx', at: c.now(), ms: MIN, ownerMessages: 1, tools: {}, filesEdited: 0 })
  const r2 = await l.report('today', { fresh: true })
  assert.deepEqual(r2.unitTotals, { newUnits: 5, outUnits: 5, reusedUnits: 0, cacheStored: 0 })
  assert.equal(r2.newChats, 0, 'the thread was already counted')
  // a second open does not import again
  l.flush()
  writeFileSync(ps, JSON.stringify({ ...priorStore, countingSince: 1 }))
  const l2 = ledger({ home: t.home, store: t.store, now: c.now, priorStoreFile: ps, priorCodexFile: pc })
  assert.equal((await l2.report('last7')).localCountsSince, L(2026, 1, 15))
})

test('import: a missing or unreadable prior file is skipped with a warning', async () => {
  const t = tmp()
  const bad = join(t.dir, 'bad.json')
  writeFileSync(bad, 'not json')
  const warnings: string[] = []
  const l = ledger({ home: t.home, store: t.store, now: () => NOW, priorStoreFile: join(t.dir, 'nope.json'), priorCodexFile: bad }, warnings)
  assert.ok(warnings.some((w) => w.includes('nope.json')))
  assert.ok(warnings.some((w) => w.includes('bad.json')))
  const r = await l.report('last7')
  assert.equal(r.localCountsSince, NOW)
  assert.equal(r.perEngine.codex, undefined)
})

test('prompt day', async () => {
  // a session that started on a kept day keeps counting the session on that day only
  const t = tmp()
  writeLines(sessionPath(t.home, 'p', 's'), [prompt(D9, 'hello'), assistant(D9 + MIN, 'x'), prompt(NOW - HOUR, 'again'), assistant(NOW - HOUR + MIN, 'y')])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('last7')
  assert.equal(r.newChats, 1)
  assert.deepEqual(r.trailing30.slice(-2).map((d) => [d.chats, d.prompted]), [[1, 1], [0, 1]])
})
