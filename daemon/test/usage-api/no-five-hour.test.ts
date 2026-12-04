// A plan with no five-hour window: how the meter learns there is none, and what brings the window back.
// Imports only the hub and the screen reader. One meter: the tests run in order, B1 to B5 on one story
// told minute by minute from an hour or so ago; B6 reads a screen of its own.

import { after, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { DAY, HOUR, MINUTE, makeScratch, removeScratch, screenDate } from './helpers/scratch.ts'

// The environment first, then the product.
const scratch = makeScratch('no-five')

const hub = await import('../../src/hub.ts')
const screen = await import('../../src/usage-screen.ts')

after(() => {
  removeScratch(scratch)
})

// The story's clock: minute 1 is about an hour ago.
const T0 = Math.floor((Date.now() - 65 * MINUTE) / MINUTE) * MINUTE
const at = (minute: number) => T0 + minute * MINUTE
const FIVE_RESET = T0 + 3 * HOUR + 30 * MINUTE
const WEEK_RESET = T0 + 4 * DAY + 2 * HOUR

const shortWindow = () => hub.getAllowance().shortWindow

describe('no five-hour window', () => {
  test('B1: only a reading that says outright there is no five-hour window takes the window away', () => {
    hub.offerScreenAllowance({ pct: 24, resetsAt: FIVE_RESET }, { pct: 38, resetsAt: WEEK_RESET }, at(1))
    assert.equal(shortWindow()?.percentUsed, 24, 'the screen gave the five-hour window')
    assert.equal(hub.getAllowance().weeklyWindow?.percentUsed, 38)

    hub.offerScreenAllowance(null, { pct: 39, resetsAt: WEEK_RESET }, at(2))
    assert.notEqual(shortWindow(), null, 'the week alone, without noFive, says nothing about the window')
    assert.equal(shortWindow()?.percentUsed, 24)
    assert.equal(hub.getAllowance().weeklyWindow?.percentUsed, 39)

    hub.offerScreenAllowance(null, { pct: 40, resetsAt: WEEK_RESET }, at(3), true)
    const m = hub.getAllowance()
    assert.equal(m.shortWindow, null, 'the week and no session row: there is no five-hour window')
    assert.equal(m.weeklyWindow?.percentUsed, 40)
    assert.equal(m.comesFrom, 'from_anthropic')
  })

  test('B2: a five-hour reading older than, or at the same moment as, "no window" does not bring it back', () => {
    hub.offerAllowance({ percentUsed: 27, refillTime: FIVE_RESET }, null, at(2) + 30_000)
    assert.equal(shortWindow(), null, 'an older status line')

    hub.offerAllowance({ percentUsed: 28, refillTime: FIVE_RESET }, null, at(3))
    assert.equal(shortWindow(), null, 'a status line at the same moment')
  })

  test('B3: with no five-hour window there is no pace', () => {
    const m = hub.getAllowance()
    assert.equal(m.shortWindow, null)
    assert.ok(m.pace === null || m.pace === undefined, `pace should be null or absent, got ${JSON.stringify(m.pace)}`)
  })

  test('B4: a newer five-hour reading brings the window back; a forced week leaves it; a status line saying none takes it away', () => {
    hub.offerAllowance({ percentUsed: 31, refillTime: FIVE_RESET }, null, at(4))
    assert.equal(shortWindow()?.percentUsed, 31, 'a newer status line brings the window back')

    hub.forceAllowance('seven_day', WEEK_RESET, at(5))
    assert.notEqual(shortWindow(), null, 'a limit hit on the week says nothing about the five-hour window')

    hub.offerAllowance(null, { percentUsed: 44, refillTime: WEEK_RESET }, at(6), false, true)
    assert.equal(shortWindow(), null, 'the status line said outright there is no five-hour window')
  })

  test('B5: a later screen reading with both windows null and no noFive leaves the five-hour window as it was', () => {
    hub.offerAllowance({ percentUsed: 34, refillTime: FIVE_RESET }, null, at(7))
    assert.equal(shortWindow()?.percentUsed, 34)

    hub.offerScreenAllowance(null, null, at(8))
    assert.equal(shortWindow()?.percentUsed, 34)
  })
})

describe('the /usage screen with no session row', () => {
  test('B6: the screen reads, and its plan windows are no five-hour window and the week', () => {
    const now = Date.now()
    const day = screenDate(now + 3 * DAY, 'UTC')
    const bar = (n: number) => '█'.repeat(n).padEnd(50, ' ')
    const text = [
      '  Claude Code v4.0.12',
      '  ~/projects/meter',
      '',
      '> /usage',
      '',
      '─'.repeat(80),
      '  Settings:  Status   Config   Usage   Stats',
      '',
      '  Current week (all models)',
      `  ${bar(16)}   33% used`,
      `  Resets ${day} 9am (UTC)`,
      '',
      '  Current week (Sonnet only)',
      `  ${bar(4)}   8% used`,
      `  Resets ${day} 9am (UTC)`,
      '',
      '  Esc to cancel',
    ].join('\n')

    const read = screen.readUsageScreen(text, now)
    assert.equal(read.ok, true, `the screen should read: ${JSON.stringify(read)}`)
    const windows = screen.planWindows(read.rows)
    assert.equal(windows.fiveHour, null)
    assert.ok(windows.sevenDay, 'the week is there')
    assert.equal(windows.sevenDay.pct, 33)
  })
})
