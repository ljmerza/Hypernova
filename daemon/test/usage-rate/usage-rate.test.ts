import { test, beforeEach, describe } from 'node:test'
import assert from 'node:assert/strict'
import { recordReading, paceOf, rateFor, resetRateHistory, type RateKey } from '../../src/usage-rate.ts'

const MIN = 60_000
const NOW = Date.UTC(2026, 10, 16, 14, 37, 0)
const R5 = NOW + 3 * 60 * MIN + 17 * MIN // 5-hour window resets in ~3h17m
const R7 = NOW + 4 * 24 * 60 * MIN // week resets in 4 days

/** Record readings at NOW + offsetMin minutes, following pctAt(offsetMin). */
function series(k: RateKey, resetsAt: number, offsetsMin: number[], pctAt: (m: number) => number): void {
  for (const m of offsetsMin) recordReading(k, pctAt(m), resetsAt, NOW + m * MIN)
}
/** Offsets from `from` to `to` (inclusive) every `step` minutes. */
function range(from: number, to: number, step: number): number[] {
  const out: number[] = []
  for (let i = 0; from + i * step <= to + 1e-9; i++) out.push(from + i * step)
  return out
}
function near(actual: number | null, expected: number, eps: number, msg?: string): void {
  assert.ok(actual !== null, msg ?? `expected about ${expected}, got null`)
  assert.ok(Math.abs(actual - expected) <= eps, msg ?? `expected ${expected} ± ${eps}, got ${actual}`)
}

beforeEach(() => resetRateHistory())

describe('steady climb and block shape', () => {
  test('fractional steady climb gives its pace, rounded to 0.01, in a block of exactly three ordered fields', () => {
    series('five', R5, range(-8, 0, 0.5), (m) => 31.2 + 0.137 * (m + 8))
    near(paceOf('five', NOW), 0.137, 1e-9)
    const block = rateFor(true, { pct: 31.2 + 0.137 * 8, resetsAt: R5 }, null, NOW)
    assert.deepEqual(block, { fiveHour: 0.14, sevenDay: null, working: true })
    assert.deepEqual(Object.keys(block!), ['fiveHour', 'sevenDay', 'working'])
  })

  test('a week-only climb leaves the 5-hour field null when not given', () => {
    series('seven', R7, range(-20, 0, 1), (m) => 52 + 0.0423 * (m + 20))
    assert.deepEqual(rateFor(true, null, { pct: 52.8, resetsAt: R7 }, NOW), {
      fiveHour: null,
      sevenDay: 0.04,
      working: true,
    })
  })

  test('rounding goes to the nearest 0.01 (0.2649 → 0.26, 0.2651 → 0.27)', () => {
    series('five', R5, range(-6, 0, 1), (m) => 10 + 0.2649 * (m + 6))
    assert.equal(rateFor(true, { pct: 12, resetsAt: R5 }, null, NOW)!.fiveHour, 0.26)
    resetRateHistory()
    series('five', R5, range(-6, 0, 1), (m) => 10 + 0.2651 * (m + 6))
    assert.equal(rateFor(true, { pct: 12, resetsAt: R5 }, null, NOW)!.fiveHour, 0.27)
  })

  test('now defaults to Date.now()', () => {
    const real = Date.now()
    for (const m of range(-6, 0, 1)) recordReading('five', 40 + 0.3 * (m + 6), real + 5 * 60 * MIN, real + m * MIN)
    const block = rateFor(true, { pct: 41.8, resetsAt: real + 5 * 60 * MIN }, null)
    assert.equal(block!.fiveHour, 0.3)
  })
})

describe('whole-percent steps', () => {
  test('one point every 2 minutes, read every 15 s, gives about 0.5 %/min', () => {
    series('five', R5, range(-10, 0, 0.25), (m) => Math.floor(17 + 0.5 * (m + 10)))
    near(paceOf('five', NOW), 0.5, 0.05)
    near(rateFor(true, { pct: 22, resetsAt: R5 }, null, NOW)!.fiveHour, 0.5, 0.05)
  })

  test('week: one point every 6 minutes, read every 30 s, gives about 1/6 %/min', () => {
    series('seven', R7, range(-30, 0, 0.5), (m) => Math.floor(63 + (m + 30) / 6))
    near(paceOf('seven', NOW), 1 / 6, 0.02)
  })
})

describe('standing still and falling', () => {
  test('flat readings give 0', () => {
    series('five', R5, range(-9, 0, 1), () => 44)
    assert.equal(paceOf('five', NOW), 0)
    assert.equal(rateFor(true, { pct: 44, resetsAt: R5 }, null, NOW)!.fiveHour, 0)
  })

  test('a falling series gives 0, never negative', () => {
    series('five', R5, range(-9, 0, 1), (m) => 60 - 0.8 * (m + 9))
    assert.equal(paceOf('five', NOW), 0)
    assert.equal(rateFor(true, { pct: 52.8, resetsAt: R5 }, null, NOW)!.fiveHour, 0)
  })

  test('a pace under 0.005 gives 0 in the block', () => {
    series('five', R5, range(-8, 0, 1), (m) => 70 + 0.0049 * (m + 8))
    near(paceOf('five', NOW), 0.0049, 1e-9)
    assert.equal(rateFor(true, { pct: 70, resetsAt: R5 }, null, NOW)!.fiveHour, 0)
  })

  test('a pace of 0.006 is not standing still and rounds to 0.01', () => {
    series('five', R5, range(-8, 0, 1), (m) => 70 + 0.006 * (m + 8))
    assert.equal(rateFor(true, { pct: 70, resetsAt: R5 }, null, NOW)!.fiveHour, 0.01)
  })
})

describe('not working', () => {
  test('not working gives null even with a good pace', () => {
    series('five', R5, range(-8, 0, 1), (m) => 5 + m + 8)
    series('seven', R7, range(-20, 0, 1), (m) => 5 + m + 20)
    assert.equal(rateFor(false, { pct: 13, resetsAt: R5 }, { pct: 25, resetsAt: R7 }, NOW), null)
  })
})

describe('enough readings and enough span', () => {
  test('two readings give null', () => {
    series('five', R5, [-8, 0], (m) => 20 + m)
    assert.equal(paceOf('five', NOW), null)
    assert.equal(rateFor(true, { pct: 28, resetsAt: R5 }, null, NOW)!.fiveHour, null)
  })

  test('many readings spanning just under 4 minutes give null', () => {
    for (let i = 0; i <= 10; i++) recordReading('five', 20 + i, R5, NOW - 4 * MIN + 1 + i * 23_999.9)
    assert.equal(paceOf('five', NOW), null)
  })

  test('exactly the shortest span gives a pace', () => {
    for (let i = 0; i <= 8; i++) recordReading('five', 20 + 0.25 * i, R5, NOW - 4 * MIN + i * 30_000)
    near(paceOf('five', NOW), 0.5, 1e-9)
  })

  test('three readings spanning exactly 4 minutes give a pace', () => {
    series('five', R5, [-4, -2, 0], (m) => 33 + 0.75 * (m + 4))
    near(paceOf('five', NOW), 0.75, 1e-9)
    assert.equal(rateFor(true, { pct: 36, resetsAt: R5 }, null, NOW)!.fiveHour, 0.75)
  })

  test('week: exactly 12 minutes is enough, 12 minutes less 1 ms is not', () => {
    series('seven', R7, [-12, -6, 0], (m) => 40 + 0.1 * (m + 12))
    near(paceOf('seven', NOW), 0.1, 1e-9)
    resetRateHistory()
    recordReading('seven', 40, R7, NOW - 12 * MIN + 1)
    recordReading('seven', 40.6, R7, NOW - 6 * MIN)
    recordReading('seven', 41.2, R7, NOW)
    assert.equal(paceOf('seven', NOW), null)
  })
})

describe('only the stretch counts', () => {
  test('older readings are left out, so a change of pace shows', () => {
    // 0.1 %/min from -19 to -10, then 1.2 %/min from -10 to 0
    series('five', R5, range(-19, 0, 1), (m) => (m <= -10 ? 30 + 0.1 * (m + 19) : 30.9 + 1.2 * (m + 10)))
    near(paceOf('five', NOW), 1.2, 1e-9)
    assert.equal(rateFor(true, { pct: 42.9, resetsAt: R5 }, null, NOW)!.fiveHour, 1.2)
  })

  test('a reading exactly one stretch old counts, one a millisecond older does not', () => {
    recordReading('five', 10, R5, NOW - 10 * MIN)
    recordReading('five', 11, R5, NOW - 8 * MIN)
    recordReading('five', 12, R5, NOW - 6 * MIN)
    near(paceOf('five', NOW), 0.5, 1e-9)
    assert.equal(paceOf('five', NOW + 1), null) // first is now out: 2 readings left
  })

  test('readings up to 5 s after now count', () => {
    recordReading('five', 10, R5, NOW - 6 * MIN)
    recordReading('five', 11, R5, NOW - 3 * MIN)
    recordReading('five', 12, R5, NOW + 5_000)
    assert.notEqual(paceOf('five', NOW), null)
    near(paceOf('five', NOW), paceOf('five', NOW + 5_000)!, 1e-12)
  })

  test('readings more than 5 s after now do not count', () => {
    recordReading('five', 10, R5, NOW - 6 * MIN)
    recordReading('five', 11, R5, NOW - 3 * MIN)
    recordReading('five', 12, R5, NOW + 5_001)
    assert.equal(paceOf('five', NOW), null)
    assert.notEqual(paceOf('five', NOW + 1), null)
  })

  test('readings older than twice the stretch before the newest are forgotten', () => {
    // one a minute from -30 to 0; the newest is at 0, so everything before -20 is dropped
    series('five', R5, range(-30, 0, 1), (m) => 10 + 0.5 * (m + 30))
    assert.equal(paceOf('five', NOW - 21 * MIN), null) // its stretch [-31, -21] is all forgotten
    assert.equal(paceOf('five', NOW - 19 * MIN), null) // only -20 and -19: 2 readings
    near(paceOf('five', NOW - 16 * MIN), 0.5, 1e-9) // -20..-16 kept (the one at exactly -20 too)
  })
})

describe('ignored readings', () => {
  test('a forced reading is ignored, even below 100 and with another reset time', () => {
    series('five', R5, [-8, -4], (m) => 20 + m)
    recordReading('five', 100, R5, NOW - 2 * MIN, true)
    recordReading('five', 50, R5 + 60 * MIN, NOW - MIN, true)
    assert.equal(paceOf('five', NOW), null) // still only two readings, none forgotten
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9) // (−8,12) (−4,16) (0,20)
  })

  test('a reading of 100 or more is ignored', () => {
    series('five', R5, [-8, -4], (m) => 20 + m)
    recordReading('five', 100, R5, NOW - 2 * MIN)
    recordReading('five', 130, R5 + 60 * MIN, NOW - MIN)
    assert.equal(paceOf('five', NOW), null)
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9) // (−8,12) (−4,16) (0,20)
  })

  test('a non-finite reading is ignored', () => {
    series('five', R5, [-8, -4], (m) => 20 + m)
    recordReading('five', Number.NaN, R5, NOW - 3 * MIN)
    recordReading('five', Number.POSITIVE_INFINITY, R5, NOW - 2 * MIN)
    recordReading('five', Number.NEGATIVE_INFINITY, R5 + 60 * MIN, NOW - MIN)
    assert.equal(paceOf('five', NOW), null)
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9) // (−8,12) (−4,16) (0,20)
  })

  test('just under 100 is a reading', () => {
    series('five', R5, [-8, -4, 0], (m) => 99.1 + 0.1 * (m + 8))
    near(paceOf('five', NOW), 0.1, 1e-9)
  })
})

describe('reset time', () => {
  test('a reset time over 2 minutes away forgets the old window', () => {
    series('five', R5, [-9, -6, -3], (m) => 70 + m)
    assert.notEqual(paceOf('five', NOW), null)
    const next = R5 + 120_001
    recordReading('five', 2, next, NOW - 2 * MIN)
    recordReading('five', 3, next, NOW)
    assert.equal(paceOf('five', NOW), null) // two readings of the new window
    assert.equal(rateFor(true, { pct: 70, resetsAt: R5 }, null, NOW)!.fiveHour, null)
  })

  test('a reset time earlier by over 2 minutes is also a new window', () => {
    series('five', R5, [-9, -6, -3], (m) => 70 + m)
    recordReading('five', 2, R5 - 120_001, NOW)
    assert.equal(paceOf('five', NOW), null)
  })

  test('a reset within 2 minutes is the same window and keeps the first reset time', () => {
    recordReading('five', 10, R5, NOW - 8 * MIN)
    recordReading('five', 12, R5 + 120_000, NOW - 4 * MIN) // same window, kept reset stays R5
    recordReading('five', 14, R5 - 120_000, NOW) // within 2 min of R5 (4 min from R5+120000)
    near(paceOf('five', NOW), 0.5, 1e-9)
    // The block compares with the kept R5: R5+120000 still matches, R5+120001 does not.
    assert.equal(rateFor(true, { pct: 14, resetsAt: R5 + 120_000 }, null, NOW)!.fiveHour, 0.5)
    assert.equal(rateFor(true, { pct: 14, resetsAt: R5 + 120_001 }, null, NOW)!.fiveHour, null)
  })

  test('drifting reset times are measured against the first one, not the latest', () => {
    recordReading('five', 10, R5, NOW - 8 * MIN)
    recordReading('five', 12, R5 + 100_000, NOW - 4 * MIN) // same window as R5
    recordReading('five', 14, R5 + 200_000, NOW) // 200 s from R5: a new window
    assert.equal(paceOf('five', NOW), null)
    assert.equal(rateFor(true, { pct: 14, resetsAt: R5 + 200_000 }, null, NOW)!.fiveHour, null)
  })
})

describe('readings within a second', () => {
  test('a reading 1 s after the newest is merged, keeping the higher percentage', () => {
    recordReading('five', 10, R5, NOW - 10 * MIN)
    recordReading('five', 14, R5, NOW - 4 * MIN)
    recordReading('five', 16, R5, NOW - 4 * MIN + 1_000) // merged: 14 → 16
    assert.equal(paceOf('five', NOW), null) // still two readings
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9) // (−10,10) (−4,16) (0,20)
  })

  test('a lower percentage within a second does not lower the kept one', () => {
    recordReading('five', 10, R5, NOW - 10 * MIN)
    recordReading('five', 16, R5, NOW - 4 * MIN)
    recordReading('five', 11, R5, NOW - 4 * MIN + 500)
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9)
  })

  test('a reading 1001 ms after the newest is a new reading', () => {
    // Three readings over exactly 4 minutes give a pace only if the second is its own point.
    recordReading('five', 10, R5, NOW - 4 * MIN)
    recordReading('five', 11, R5, NOW - 4 * MIN + 1_001)
    recordReading('five', 12, R5, NOW)
    assert.notEqual(paceOf('five', NOW), null)
    resetRateHistory()
    recordReading('five', 10, R5, NOW - 4 * MIN)
    recordReading('five', 11, R5, NOW - 4 * MIN + 1_000) // exactly 1 s: merged
    recordReading('five', 12, R5, NOW)
    assert.equal(paceOf('five', NOW), null)
  })

  test('an earlier reading never adds a point; it can only raise the newest', () => {
    recordReading('five', 10, R5, NOW - 10 * MIN)
    recordReading('five', 16, R5, NOW - 4 * MIN)
    recordReading('five', 11, R5, NOW - 8 * MIN) // earlier: no point, 11 < 16 so nothing changes
    assert.equal(paceOf('five', NOW), null)
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9)
  })

  test('an earlier, higher reading raises the newest kept reading', () => {
    recordReading('five', 10, R5, NOW - 10 * MIN)
    recordReading('five', 12, R5, NOW - 4 * MIN)
    recordReading('five', 16, R5, NOW - 9 * MIN) // earlier, higher: newest (−4) becomes 16
    recordReading('five', 20, R5, NOW)
    near(paceOf('five', NOW), 1, 1e-9)
  })
})

describe("the block's window value", () => {
  function climb(): void {
    series('five', R5, range(-8, 0, 1), (m) => 50 + 0.4 * (m + 8))
  }

  test('null when its pct is 100 or more', () => {
    climb()
    assert.equal(rateFor(true, { pct: 99.9, resetsAt: R5 }, null, NOW)!.fiveHour, 0.4)
    assert.equal(rateFor(true, { pct: 100, resetsAt: R5 }, null, NOW)!.fiveHour, null)
    assert.equal(rateFor(true, { pct: 104, resetsAt: R5 }, null, NOW)!.fiveHour, null)
  })

  test('null when now has reached its reset', () => {
    // a window about to reset: its readings carry a reset time 30 s after NOW
    series('five', NOW + 30_000, range(-8, 0, 1), (m) => 50 + 0.4 * (m + 8))
    assert.equal(rateFor(true, { pct: 53, resetsAt: NOW + 1 }, null, NOW)!.fiveHour, 0.4)
    assert.equal(rateFor(true, { pct: 53, resetsAt: NOW }, null, NOW)!.fiveHour, null)
    assert.equal(rateFor(true, { pct: 53, resetsAt: NOW - MIN }, null, NOW)!.fiveHour, null)
  })

  test("null when its reset belongs to another window than the readings'", () => {
    climb()
    assert.equal(rateFor(true, { pct: 53, resetsAt: R5 - 120_000 }, null, NOW)!.fiveHour, 0.4)
    assert.equal(rateFor(true, { pct: 53, resetsAt: R5 - 120_001 }, null, NOW)!.fiveHour, null)
    assert.equal(rateFor(true, { pct: 53, resetsAt: R5 + 5 * 60 * MIN }, null, NOW)!.fiveHour, null)
  })

  test('null when no readings were ever recorded for it', () => {
    assert.deepEqual(rateFor(true, { pct: 53, resetsAt: R5 }, { pct: 20, resetsAt: R7 }, NOW), {
      fiveHour: null,
      sevenDay: null,
      working: true,
    })
  })
})

describe('the week uses its own stretch and shortest span', () => {
  test('a 25-minute history counts whole for the week, only its last 10 minutes for the 5-hour window', () => {
    // 0.3 %/min from -25 to -10, flat from -10 to 0
    const pct = (m: number) => (m <= -10 ? 20 + 0.3 * (m + 25) : 24.5)
    series('seven', R7, range(-25, 0, 1), pct)
    series('five', R5, range(-25, 0, 1), pct)
    assert.equal(paceOf('five', NOW), 0)
    const week = paceOf('seven', NOW)!
    assert.ok(week > 0.15, `week pace ${week}`)
    assert.deepEqual(rateFor(true, { pct: 24.5, resetsAt: R5 }, { pct: 24.5, resetsAt: R7 }, NOW), {
      fiveHour: 0,
      sevenDay: Math.round(week * 100) / 100,
      working: true,
    })
  })

  test('8 minutes of readings: enough for the 5-hour window, too short for the week', () => {
    series('five', R5, range(-8, 0, 1), (m) => 30 + 0.2 * (m + 8))
    series('seven', R7, range(-8, 0, 1), (m) => 30 + 0.2 * (m + 8))
    near(paceOf('five', NOW), 0.2, 1e-9)
    assert.equal(paceOf('seven', NOW), null)
  })

  test('the week keeps readings for 60 minutes, the 5-hour window for 20', () => {
    series('seven', R7, range(-50, 0, 1), (m) => 10 + 0.1 * (m + 50))
    near(paceOf('seven', NOW - 25 * MIN), 0.1, 1e-9) // stretch [-55, -25], readings -50..-25
    series('five', R5, range(-50, 0, 1), (m) => 10 + 0.1 * (m + 50))
    assert.equal(paceOf('five', NOW - 25 * MIN), null) // all before -20 forgotten
  })
})

describe('independence and forgetting', () => {
  test('readings of one window give no pace to the other', () => {
    series('five', R5, range(-8, 0, 1), (m) => 30 + 0.2 * (m + 8))
    assert.equal(paceOf('seven', NOW), null)
    assert.equal(rateFor(true, { pct: 31.6, resetsAt: R5 }, { pct: 31.6, resetsAt: R5 }, NOW)!.sevenDay, null)
  })

  test("a new reset time for one window doesn't forget the other's readings", () => {
    series('five', R5, range(-20, 0, 1), (m) => 30 + 0.2 * (m + 20))
    series('seven', R7, range(-20, 0, 1), (m) => 60 + 0.05 * (m + 20))
    recordReading('five', 1, R5 + 5 * 60 * MIN, NOW + 1000 + 1)
    assert.equal(paceOf('five', NOW), null)
    near(paceOf('seven', NOW), 0.05, 1e-9)
    recordReading('seven', 0.5, R7 + 7 * 24 * 60 * MIN, NOW + 2000)
    assert.equal(paceOf('seven', NOW), null)
  })

  test('both windows give their own values in one block', () => {
    series('five', R5, range(-9, 0, 1), (m) => 30 + 0.62 * (m + 9))
    series('seven', R7, range(-29, 0, 1), (m) => 60 + 0.033 * (m + 29))
    assert.deepEqual(rateFor(true, { pct: 35.58, resetsAt: R5 }, { pct: 60.96, resetsAt: R7 }, NOW), {
      fiveHour: 0.62,
      sevenDay: 0.03,
      working: true,
    })
  })

  test('resetRateHistory forgets both windows, including their reset times', () => {
    series('five', R5, range(-8, 0, 1), (m) => 30 + 0.2 * (m + 8))
    series('seven', R7, range(-20, 0, 1), (m) => 60 + 0.05 * (m + 20))
    resetRateHistory()
    assert.equal(paceOf('five', NOW), null)
    assert.equal(paceOf('seven', NOW), null)
    assert.deepEqual(rateFor(true, { pct: 31.6, resetsAt: R5 }, { pct: 61, resetsAt: R7 }, NOW), {
      fiveHour: null,
      sevenDay: null,
      working: true,
    })
    // With no kept reset time, a fresh series in any window starts cleanly.
    series('five', R5 + 60 * MIN, [-4, -2, 0], (m) => 1 + 0.5 * (m + 4))
    near(paceOf('five', NOW), 0.5, 1e-9)
  })
})
