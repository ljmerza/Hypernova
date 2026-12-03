process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  agentPath, replyLine, clock, HOUR, L, ledger, MIN, prompt, sessionPath, tmp, toolOutput, turn, user, writeLines,
} from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)

test('a turn runs from the prompt to the last reply or tool result before the next start', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9, 0)
  writeLines(sessionPath(t.home, '-work-proj', 's1'), [
    prompt(s, 'build it'),
    replyLine(s + 2 * MIN, 'a1'),
    toolOutput(s + 5 * MIN),
    replyLine(s + 10 * MIN, 'a2'),
    // a trailing non-reply line does not extend the turn
    { type: 'system', timestamp: new Date(s + 12 * MIN).toISOString(), uuid: 'sys', sessionId: 's1' },
    prompt(s + 60 * MIN, 'next'),
    replyLine(s + 63 * MIN, 'a3'),
  ])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('today')
  assert.equal(r.timeUse.summedMs, 13 * MIN)
  assert.equal(r.timeUse.elapsedMs, 13 * MIN)
  assert.equal(r.newChats, 1)
  assert.equal(r.prompted.overall, 2)
})

test('gaps over 15 minutes inside a turn are not counted; 15 exactly is', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9, 0)
  writeLines(sessionPath(t.home, '-work-proj', 's1'), [
    prompt(s, 'go'),
    replyLine(s + 15 * MIN, 'a1'), // exactly 15: counts
    replyLine(s + 15 * MIN + 2 * HOUR, 'a2'), // waited out a limit: not counted
    toolOutput(s + 15 * MIN + 2 * HOUR + 10 * MIN), // counts
  ])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('today')
  assert.equal(r.timeUse.summedMs, 25 * MIN)
})

test('overlapping sessions count twice in summedMs and once in elapsedMs', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9, 0)
  writeLines(sessionPath(t.home, '-work-a', 's1'), turn(s, 60 * MIN, { cwd: '/work/a' }))
  writeLines(sessionPath(t.home, '-work-b', 's2'), turn(s + 30 * MIN, 60 * MIN, { cwd: '/work/b', idPrefix: 'b' }))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('today')
  assert.equal(r.timeUse.summedMs, 120 * MIN)
  assert.equal(r.timeUse.elapsedMs, 90 * MIN)
  assert.equal(r.newChats, 2)
  assert.deepEqual(r.workspaces.map((p) => [p.handle, p.location, p.timeSpent, p.chats]), [['a', '/work/a', 60 * MIN, 1], ['b', '/work/b', 60 * MIN, 1]])
})

test('a session busy time is the union of its turns and its sub-agents; helpers count on their own', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9, 0)
  // main turn 9:00-9:10, then waits on an agent until 9:40 with no main lines in between (gap > 15 min)
  writeLines(sessionPath(t.home, '-work-proj', 's1'), [
    prompt(s, 'go'),
    replyLine(s + 10 * MIN, 'a1'),
    toolOutput(s + 40 * MIN),
    replyLine(s + 41 * MIN, 'a2'),
  ])
  const agentLines = (from: number, to: number, p: string) => {
    const out = [user(from, 'agent task', { promptSource: 'sdk' })]
    for (let x = from + 5 * MIN; x <= to; x += 5 * MIN) out.push(replyLine(x, `${p}-${x}`))
    return out
  }
  writeLines(agentPath(t.home, '-work-proj', 's1', 'one'), agentLines(s + 5 * MIN, s + 40 * MIN, 'x'))
  writeLines(agentPath(t.home, '-work-proj', 's1', 'two', 'run1'), agentLines(s + 5 * MIN, s + 20 * MIN, 'y'))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('today')
  // union: 9:00-9:41 (main 0-10, agent 5-40, main 40-41)
  assert.equal(r.timeUse.summedMs, 41 * MIN)
  assert.equal(r.timeUse.elapsedMs, 41 * MIN)
  assert.equal(r.timeUse.helperMs, 35 * MIN + 15 * MIN)
  assert.equal(r.helpersStarted, 2)
  assert.equal(r.newChats, 1)
  assert.equal(r.prompted.overall, 1, "a sub-agent's task is not something the owner asked")
  assert.equal(r.longestRun?.timeSpent, 41 * MIN)
})

test('a turn crossing midnight is split into the two days', async () => {
  const t = tmp()
  const s = L(2026, 3, 9, 23, 30)
  writeLines(sessionPath(t.home, '-work-proj', 's1'), turn(s, 60 * MIN, { step: 10 * MIN }))
  const c = clock(L(2026, 3, 10, 12, 0))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const day = await l.report('today')
  assert.equal(day.timeUse.summedMs, 30 * MIN)
  assert.equal(day.newChats, 0, 'the session started yesterday')
  const week = await l.report('last7')
  assert.equal(week.timeUse.summedMs, 60 * MIN)
  const last2 = week.trailing30.slice(-2)
  assert.deepEqual(last2.map((d) => [d.date, d.timeSpent, d.chats]), [['2026-03-09', 30 * MIN, 1], ['2026-03-10', 30 * MIN, 0]])
  assert.equal(day.longestRun?.timeSpent, 30 * MIN, 'longest run counts only the part inside the period')
  assert.equal(week.longestRun?.timeSpent, 60 * MIN)
})

test('peak day, longest run, run of days', async () => {
  const t = tmp()
  // 3 consecutive days ending yesterday, today nothing yet
  writeLines(sessionPath(t.home, '-work-proj', 'a'), turn(L(2026, 3, 7, 10), 30 * MIN, { idPrefix: 'a' }))
  writeLines(sessionPath(t.home, '-work-proj', 'b'), turn(L(2026, 3, 8, 10), 90 * MIN, { idPrefix: 'b', text: 'big job' }))
  writeLines(sessionPath(t.home, '-work-proj', 'c'), turn(L(2026, 3, 9, 10), 2 * MIN, { idPrefix: 'c' }))
  // a day with under a minute breaks nothing because it's before the gap
  writeLines(sessionPath(t.home, '-work-proj', 'd'), turn(L(2026, 3, 5, 10), 30 * MIN, { idPrefix: 'd' }))
  const c = clock(L(2026, 3, 10, 8, 0))
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  const r = await l.report('last7')
  assert.equal(r.runOfDays, 3)
  assert.deepEqual(r.peakDay, { date: '2026-03-08', timeSpent: 90 * MIN, units: 0 })
  assert.equal(r.longestRun?.ref, 'b')
  assert.equal(r.longestRun?.heading, 'big job')
  assert.equal(r.longestRun?.workspace, 'proj')
  assert.equal(r.longestRun?.launchTime, L(2026, 3, 8, 10))
  // today gets work: run now ends today
  writeLines(sessionPath(t.home, '-work-proj', 'e'), turn(L(2026, 3, 10, 7, 0), 5 * MIN, { idPrefix: 'e' }))
  const r2 = await l.report('last7', { fresh: true })
  assert.equal(r2.runOfDays, 4)
  assert.equal(r2.firstWorkDay, '2026-03-05')
})

test('titles: custom title beats ai title beats first prompt', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9)
  const f = sessionPath(t.home, '-work-proj', 's1')
  writeLines(f, [...turn(s, 20 * MIN, { text: 'first prompt text' })])
  const c = clock(NOW)
  const l = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal((await l.report('today')).longestRun?.heading, 'first prompt text')
  writeLines(f, [{ type: 'ai-title', aiTitle: 'AI title', sessionId: 's1' }], true)
  assert.equal((await l.report('today', { fresh: true })).longestRun?.heading, 'AI title')
  writeLines(f, [{ type: 'custom-title', customTitle: 'Mine', sessionId: 's1' }, { type: 'ai-title', aiTitle: 'AI 2', sessionId: 's1' }], true)
  assert.equal((await l.report('today', { fresh: true })).longestRun?.heading, 'Mine')
})

test('projects: worktrees belong to their repo, at most 8, by busy time', async () => {
  const t = tmp()
  const s = L(2026, 3, 10, 9)
  writeLines(sessionPath(t.home, 'x', 'w1'), turn(s, 10 * MIN, { cwd: '/r/repo/.claude/worktrees/feat-x', idPrefix: 'w1' }))
  writeLines(sessionPath(t.home, 'x', 'w2'), turn(s, 5 * MIN, { cwd: '/r/repo', idPrefix: 'w2' }))
  for (let i = 0; i < 9; i++) {
    writeLines(sessionPath(t.home, 'y', `p${i}`), turn(s, (i + 1) * MIN, { cwd: `/p/n${i}`, idPrefix: `p${i}` }))
  }
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const r = await l.report('today')
  assert.equal(r.workspaces.length, 8)
  assert.deepEqual(r.workspaces[0], { handle: 'repo', location: '/r/repo', timeSpent: 15 * MIN, units: 0, chats: 2 })
  assert.equal(r.workspaces[1].handle, 'n8')
})
