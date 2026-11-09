import '../hooks-support/home.ts'
// Local time for this file: a zone with daylight saving, set before any Date is used.
process.env.TZ = 'America/New_York'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readClockText } from '../../src/blockers/times.ts'

const U = Date.UTC
const NOW = U(2026, 10, 9, 15, 0) // Nov 9 2026, 15:00 UTC = 10:00 in New York (EST)

test('time only, in a zone: today, or tomorrow when it was a minute ago or more', () => {
  assert.equal(readClockText('5:20pm (UTC)', NOW), U(2026, 10, 9, 17, 20))
  assert.equal(readClockText('2am (Europe/Moscow)', NOW), U(2026, 10, 9, 23, 0)) // 2am Nov 10 MSK
  assert.equal(readClockText('3pm (UTC)', NOW + 30_000), U(2026, 10, 9, 15, 0)) // 30 s ago: still today
  assert.equal(readClockText('3pm (UTC)', NOW + 60_000), U(2026, 10, 10, 15, 0)) // a minute ago: tomorrow
  assert.equal(readClockText('2:59pm (UTC)', NOW), U(2026, 10, 10, 14, 59))
})

test('time only, local time', () => {
  assert.equal(readClockText('11am', NOW), U(2026, 10, 9, 16, 0))
  assert.equal(readClockText('9am', NOW), U(2026, 10, 10, 14, 0))
  assert.equal(readClockText('  10:30 PM  ', NOW), U(2026, 10, 10, 3, 30))
  assert.equal(readClockText('2 a.m.', NOW), U(2026, 10, 10, 7, 0))
})

test('twelve-hour clock: 12am is 0, 12pm is 12, 0am is 0; out of range is null', () => {
  assert.equal(readClockText('12am (UTC)', NOW), U(2026, 10, 10, 0, 0))
  assert.equal(readClockText('0am (UTC)', NOW), U(2026, 10, 10, 0, 0))
  assert.equal(readClockText('12pm (UTC)', NOW), U(2026, 10, 10, 12, 0))
  assert.equal(readClockText('12:30pm (UTC)', NOW), U(2026, 10, 10, 12, 30))
  for (const s of ['13pm', '12:60am', '2', '14:00', 'am', '2xm', 'resets 2am', '2am today', '', 'Foo 3, 2am', 'Oc 3, 2am', '2am (UTC', '1:5pm']) {
    assert.equal(readClockText(s, NOW), null, s)
  }
})

test('with a date: this year, or next year when more than 2 days past; an explicit year is kept', () => {
  assert.equal(readClockText('Oct 17, 2027, 10:30am (UTC)', NOW), U(2027, 9, 17, 10, 30))
  assert.equal(readClockText('Nov 12, 10am (UTC)', NOW), U(2026, 10, 12, 10, 0))
  assert.equal(readClockText('November 12 10am (UTC)', NOW), U(2026, 10, 12, 10, 0))
  assert.equal(readClockText('Nov. 12, 10am (UTC)', NOW), U(2026, 10, 12, 10, 0))
  assert.equal(readClockText('nov 8, 10am (UTC)', NOW), U(2026, 10, 8, 10, 0)) // 1 day back: this year
  assert.equal(readClockText('Nov 6, 10am (UTC)', NOW), U(2027, 10, 6, 10, 0)) // more than 2 days back: next year
  assert.equal(readClockText('Jan 3, 10am (UTC)', U(2026, 11, 30, 12, 0)), U(2027, 0, 3, 10, 0))
  assert.equal(readClockText('Oct 17, 2020, 10am (UTC)', NOW), U(2020, 9, 17, 10, 0))
  assert.equal(readClockText('Oct 17, 10am', NOW), U(2027, 9, 17, 14, 0)) // local, EDT
})

test('a day past the end of a month rolls over', () => {
  assert.equal(readClockText('Feb 30, 2026, 9am (UTC)', NOW), U(2026, 2, 2, 9, 0))
  assert.equal(readClockText('1am (UTC)', U(2026, 0, 31, 23, 0)), U(2026, 1, 1, 1, 0))
  assert.equal(readClockText('1am (UTC)', U(2026, 11, 31, 23, 0)), U(2027, 0, 1, 1, 0))
})

test('daylight changes convert correctly, in a zone and locally', () => {
  assert.equal(readClockText('Mar 7, 2026, 10am (America/New_York)', NOW), U(2026, 2, 7, 15, 0)) // EST
  assert.equal(readClockText('Mar 9, 2026, 10am (America/New_York)', NOW), U(2026, 2, 9, 14, 0)) // EDT
  assert.equal(readClockText('Mar 8, 2026, 3am (America/New_York)', NOW), U(2026, 2, 8, 7, 0)) // just after the change
  assert.equal(readClockText('Mar 9, 2026, 10am', NOW), U(2026, 2, 9, 14, 0))
  assert.equal(readClockText('Oct 25, 2026, 3am (Europe/London)', NOW), U(2026, 9, 25, 3, 0)) // GMT again
  assert.equal(readClockText('Oct 24, 2026, 3am (Europe/London)', NOW), U(2026, 9, 24, 2, 0)) // BST
  // time only on the day the clocks go forward
  assert.equal(readClockText('9am (America/New_York)', U(2026, 2, 8, 5, 0)), U(2026, 2, 8, 13, 0))
  assert.equal(readClockText('9am (Australia/Lord_Howe)', U(2026, 0, 1, 0, 0)), U(2026, 0, 1, 22, 0))
})

test('an invalid zone is as if there were none', () => {
  assert.equal(readClockText('11am (Not/AZone)', NOW), readClockText('11am', NOW))
  assert.equal(readClockText('11am ()', NOW), readClockText('11am', NOW))
  assert.equal(readClockText('11am (' + 'x'.repeat(61) + ')', NOW), null)
})

test('long or odd input is null quickly', () => {
  const t0 = performance.now()
  assert.equal(readClockText('2am' + ' '.repeat(200_000) + 'x', NOW), null)
  assert.equal(readClockText(' '.repeat(200_000) + '2am (UTC)', NOW), Date.UTC(2026, 10, 10, 2, 0))
  assert.equal(readClockText('1'.repeat(200_000), NOW), null)
  assert.ok(performance.now() - t0 < 1000)
})
