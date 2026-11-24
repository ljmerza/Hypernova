process.env.TZ = 'Pacific/Auckland'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { clock, L, ledger, MIN, sessionPath, tmp, turn, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 12)

function stats(home: string, days: object[]): void {
  writeFileSync(join(home, 'stats-cache.json'), JSON.stringify({ version: 2, lastComputedDate: '2026-03-09', dailyActivity: days, modelUsage: {} }))
}

test('older days: active days are kept, message-only days as zeroes, empty days not at all', async () => {
  const t = tmp()
  stats(t.home, [
    { date: '2026-02-01', sessionCount: 2, toolCallCount: 10, messageCount: 50 },
    { date: '2026-02-02', sessionCount: 0, toolCallCount: 0, messageCount: 3 },
    { date: '2026-02-03', sessionCount: 0, toolCallCount: 0, messageCount: 0 },
    { date: '2026-03-08', sessionCount: 1, toolCallCount: 4, messageCount: 9 },
  ])
  writeLines(sessionPath(t.home, 'p', 's'), turn(L(2026, 3, 8, 10), 30 * MIN))
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const life = await l.report('lifetime')
  const kept = JSON.parse(readFileSync(t.store, 'utf8')).older
  assert.deepEqual(kept, {
    '2026-02-01': { sessions: 2, toolRuns: 10 },
    '2026-02-02': { sessions: 0, toolRuns: 0 },
    '2026-03-08': { sessions: 1, toolRuns: 4 },
  })
  // 2026-03-08 is the ledger's own first day: it is not added twice
  assert.deepEqual(life.earlierVersions, { startDay: '2026-02-01', firstCountedDay: '2026-03-08', chats: 2, toolRuns: 10 })
  assert.equal(life.newChats, 1, 'older days are kept apart from every other total')
  assert.equal(life.toolRuns.overall, 0)
  assert.equal(life.firstWorkDay, '2026-03-08')
  assert.equal(life.timeUse.summedMs, 30 * MIN)
  assert.equal(life.runOfDays, 0)
  const week = await l.report('last7')
  assert.equal(week.earlierVersions, undefined, 'omitted when it would add nothing')
  const month = await l.report('last30') // from 2026-02-09
  assert.equal(month.earlierVersions, undefined)
  const year = await l.report('sinceJanuary')
  assert.deepEqual(year.earlierVersions, { startDay: '2026-02-01', firstCountedDay: '2026-03-08', chats: 2, toolRuns: 10 })
})

test('older days: firstCountedDay is today when the ledger counted nothing; year cuts at January 1', async () => {
  const t = tmp()
  stats(t.home, [
    { date: '2025-12-31', sessionCount: 5, toolCallCount: 50, messageCount: 1 },
    { date: '2026-01-01', sessionCount: 1, toolCallCount: 2, messageCount: 1 },
    { date: '2026-03-04', sessionCount: 1, toolCallCount: 3, messageCount: 1 },
  ])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  const year = await l.report('sinceJanuary')
  assert.deepEqual(year.earlierVersions, { startDay: '2026-01-01', firstCountedDay: '2026-03-10', chats: 2, toolRuns: 5 })
  const life = await l.report('lifetime')
  assert.deepEqual(life.earlierVersions, { startDay: '2025-12-31', firstCountedDay: '2026-03-10', chats: 7, toolRuns: 55 })
  const week = await l.report('last7') // from 2026-03-04
  assert.deepEqual(week.earlierVersions, { startDay: '2026-03-04', firstCountedDay: '2026-03-10', chats: 1, toolRuns: 3 })
  assert.equal(life.firstWorkDay, null)
})

test('older days: a kept day never changes and is never lost', async () => {
  const t = tmp()
  const c = clock(NOW)
  stats(t.home, [{ date: '2026-02-01', sessionCount: 2, toolCallCount: 10, messageCount: 50 }])
  const warnings: string[] = []
  const l = ledger({ home: t.home, store: t.store, now: c.now }, warnings)
  assert.equal((await l.report('lifetime')).earlierVersions?.chats, 2)
  // the file changes the day and drops it, then goes bad, then goes away
  stats(t.home, [{ date: '2026-02-01', sessionCount: 9, toolCallCount: 99, messageCount: 50 }, { date: '2026-02-05', sessionCount: 1, toolCallCount: 1, messageCount: 1 }])
  assert.deepEqual((await l.report('lifetime', { fresh: true })).earlierVersions, { startDay: '2026-02-01', firstCountedDay: '2026-03-10', chats: 3, toolRuns: 11 })
  stats(t.home, [])
  assert.equal((await l.report('lifetime', { fresh: true })).earlierVersions?.chats, 3)
  writeFileSync(join(t.home, 'stats-cache.json'), '{bad')
  assert.equal((await l.report('lifetime', { fresh: true })).earlierVersions?.chats, 3)
  writeFileSync(join(t.home, 'stats-cache.json'), JSON.stringify({ dailyActivity: { not: 'a list' } }))
  assert.equal((await l.report('lifetime', { fresh: true })).earlierVersions?.chats, 3)
  rmSync(join(t.home, 'stats-cache.json'))
  assert.equal((await l.report('lifetime', { fresh: true })).earlierVersions?.chats, 3)
  assert.equal(warnings.filter((w) => w.includes('stats-cache')).length, 1, 'warned once')
  const l2 = ledger({ home: t.home, store: t.store, now: c.now })
  assert.equal((await l2.report('lifetime')).earlierVersions?.toolRuns, 11)
})

test('older days: missing, malformed or differently shaped file means no older days, with one warning', async () => {
  for (const content of [null, 'nope', JSON.stringify({ dailyActivity: [{ day: '2026-01-01', sessionCount: 1 }] }), JSON.stringify([1, 2])]) {
    const t = tmp()
    if (content !== null) writeFileSync(join(t.home, 'stats-cache.json'), content)
    const warnings: string[] = []
    const l = ledger({ home: t.home, store: t.store, now: () => NOW }, warnings)
    const r = await l.report('lifetime')
    await l.report('lifetime', { fresh: true })
    assert.equal(r.earlierVersions, undefined)
    assert.equal(warnings.filter((w) => w.includes('stats-cache')).length, 1)
  }
})

test('older days: the periodic look copies them too', async () => {
  const t = tmp()
  stats(t.home, [{ date: '2026-02-01', sessionCount: 2, toolCallCount: 10, messageCount: 50 }])
  const l = ledger({ home: t.home, store: t.store, now: () => NOW })
  l.start(1, 1000)
  await sleep(100)
  l.stop()
  assert.deepEqual(JSON.parse(readFileSync(t.store, 'utf8')).older, { '2026-02-01': { sessions: 2, toolRuns: 10 } })
})
