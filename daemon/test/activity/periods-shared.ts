// Period-boundary checks, run in several time zones by the *.test.ts files that import this.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { shiftDate, dateKey, keyStart, splitByDay } from '../../src/activity/calendar.ts'
import { periodFrom } from '../../src/activity/ledger.ts'
import { clock, HOUR, L, ledger, MIN, sessionPath, tmp, turn, writeLines } from './helpers.ts'

/** `dstDay` is a local date (y, m, d) whose length is not 24 hours in this zone. */
export function periodSuite(zone: string, dstDay: [number, number, number], dstHours: number): void {
  test(`${zone}: periodFrom`, () => {
    assert.equal(periodFrom(null), 'last7')
    assert.equal(periodFrom('today'), 'today')
    assert.equal(periodFrom('last7'), 'last7')
    assert.equal(periodFrom('last30'), 'last30')
    assert.equal(periodFrom('sinceJanuary'), 'sinceJanuary')
    assert.equal(periodFrom('lifetime'), 'lifetime')
    for (const old of ['day', 'week', 'month', 'year']) assert.equal(periodFrom(old), null, `old word ${old} is refused`)
    assert.equal(periodFrom('fortnight'), null)
    assert.equal(periodFrom(''), null)
  })

  test(`${zone}: the daylight-saving day has ${dstHours} hours and is split at local midnights`, () => {
    const [y, m, d] = dstDay
    const start = L(y, m, d)
    const end = L(y, m, d + 1)
    assert.equal(end - start, dstHours * HOUR)
    const key = dateKey(start)
    assert.equal(shiftDate(key, 1), dateKey(end))
    assert.equal(keyStart(shiftDate(key, 1)), end)
    const parts: [string, number][] = []
    splitByDay(start - HOUR, end + HOUR, (k, ms) => parts.push([k, ms]))
    assert.deepEqual(parts, [[shiftDate(key, -1), HOUR], [key, dstHours * HOUR], [shiftDate(key, 1), HOUR]])
  })

  test(`${zone}: period starts around the daylight-saving day`, async () => {
    const [y, m, d] = dstDay
    const t = tmp()
    // work at 23:30-00:30 spanning into the DST day, and on each of the next days
    writeLines(sessionPath(t.home, 'p', 'a'), turn(L(y, m, d - 1, 23, 30), 60 * MIN, { step: 10 * MIN, idPrefix: 'a' }))
    writeLines(sessionPath(t.home, 'p', 'b'), turn(L(y, m, d + 2, 12), 10 * MIN, { idPrefix: 'b' }))
    const c = clock(L(y, m, d + 6, 12))
    const l = ledger({ home: t.home, store: t.store, now: c.now })
    const week = await l.report('last7')
    assert.equal(week.periodStart, L(y, m, d))
    assert.equal(dateKey(week.periodStart), dateKey(L(y, m, d)))
    assert.equal(week.periodEnd, c.now())
    assert.equal(week.timeUse.summedMs, 30 * MIN + 10 * MIN, 'only the part of the session inside the week')
    const day = await l.report('today')
    assert.equal(day.periodStart, L(y, m, d + 6))
    const month = await l.report('last30')
    assert.equal(month.periodStart, L(y, m, d + 6 - 29))
    assert.equal(month.timeUse.summedMs, 70 * MIN)
    assert.equal(month.trailing30.length, 30)
    assert.equal(month.trailing30[29].date, dateKey(c.now()))
    assert.equal(month.trailing30[0].date, dateKey(L(y, m, d + 6 - 29)))
    const keys = month.trailing30.map((x) => x.date)
    assert.equal(new Set(keys).size, 30)
    const iDst = keys.indexOf(dateKey(L(y, m, d)))
    assert.equal(month.trailing30[iDst].timeSpent, 30 * MIN)
    assert.equal(month.trailing30[iDst - 1].timeSpent, 30 * MIN)
    const life = await l.report('lifetime')
    assert.equal(life.firstWorkDay, dateKey(L(y, m, d - 1)))
    assert.equal(life.periodStart, L(y, m, d - 1))
    assert.equal(life.timeUse.summedMs, 70 * MIN)
  })

  test(`${zone}: year starts on January 1; a session across New Year counts only its part`, async () => {
    const t = tmp()
    writeLines(sessionPath(t.home, 'p', 'ny'), turn(L(2025, 12, 31, 23, 40), 40 * MIN, { step: 10 * MIN }))
    const c = clock(L(2026, 1, 1, 10))
    const l = ledger({ home: t.home, store: t.store, now: c.now })
    const year = await l.report('sinceJanuary')
    assert.equal(year.periodStart, L(2026, 1, 1))
    assert.equal(year.timeUse.summedMs, 20 * MIN)
    assert.equal(year.newChats, 0)
    const week = await l.report('last7')
    assert.equal(week.timeUse.summedMs, 40 * MIN)
    assert.equal(week.periodStart, L(2025, 12, 26))
  })
}
