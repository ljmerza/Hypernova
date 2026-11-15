import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { readUsageScreen, modelWeeks, planWindows, parseReset } from '../../../src/usage/probe/screen.ts'

const FIX = join(import.meta.dirname, 'fixtures')
const screen = (name: string): string => readFileSync(join(FIX, name), 'utf8')

const NOW = Date.UTC(2026, 9, 17, 12, 0)
/** That wall time in Moscow (UTC+3, no daylight saving). */
const msk = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h - 3, mi)
const utc = (y: number, mo: number, d: number, h = 0, mi = 0): number => Date.UTC(y, mo, d, h, mi)
const brief = (text: string, now = NOW) => readUsageScreen(text, now).rows.map(r => [r.title, r.pct, r.reset])

describe('readUsageScreen: the eleven screens', () => {
  test('max-fable.txt', () => {
    const s = readUsageScreen(screen('max-fable.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.loading, false)
    assert.equal(s.error, null)
    assert.equal(s.partial, null)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct, r.reset]), [
      ['Current session', 23, '7pm (Europe/Moscow)'],
      ['Current week (all models)', 62, 'Oct 21, 10am (Europe/Moscow)'],
      ['Current week (Sonnet only)', 3, 'Oct 21, 10am (Europe/Moscow)'],
      ['Current week (Fable)', 41, 'Oct 20, 8pm (Europe/Moscow)'],
    ])
    assert.equal(s.rows[0].resetsAt, msk(9, 17, 19))
    assert.deepEqual(Object.keys(s).sort(), ['error', 'loading', 'ok', 'partial', 'rows'])
  })

  test('no-models.txt', () => {
    const s = readUsageScreen(screen('no-models.txt'), NOW)
    assert.equal(s.ok, true)
    assert.deepEqual(s.rows.map(r => r.title), ['Current session', 'Current week (all models)'])
  })

  test('narrow.txt', () => {
    const s = readUsageScreen(screen('narrow.txt'), NOW)
    assert.equal(s.ok, true)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct]), [
      ['Current session', 23],
      ['Current week (all models)', 62],
      ['Current week (Sonnet only)', 0],
      ['Current week (Fable)', 41],
    ])
    const wide = readUsageScreen(screen('max-fable.txt'), NOW)
    assert.deepEqual(s.rows.map(r => [r.reset, r.resetsAt]), wide.rows.map(r => [r.reset, r.resetsAt]))
  })

  test('fable-near-limit.txt', () => {
    const s = readUsageScreen(screen('fable-near-limit.txt'), NOW)
    assert.equal(s.rows.length, 4)
    assert.equal(s.rows[3].title, 'Current week (Fable)')
    assert.equal(s.rows[3].pct, 97)
    assert.equal(s.rows[3].resetsAt, msk(9, 20, 20, 30))
  })

  test('extra-usage.txt', () => {
    const s = readUsageScreen(screen('extra-usage.txt'), NOW)
    const credits = s.rows.find(r => r.title === 'Usage credits')
    assert.ok(credits)
    assert.equal(credits.pct, 25)
    assert.equal(credits.reset, 'Nov 1 (Europe/Moscow)')
    assert.equal(credits.resetsAt, msk(10, 1, 0))
  })

  test('loading.txt', () => {
    const s = readUsageScreen(screen('loading.txt'), NOW)
    assert.equal(s.ok, false)
    assert.equal(s.loading, true)
    assert.deepEqual(s.rows, [])
  })

  test('refreshing.txt', () => {
    const s = readUsageScreen(screen('refreshing.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.loading, true)
    assert.equal(s.rows.length, 4)
  })

  test('error.txt', () => {
    const s = readUsageScreen(screen('error.txt'), NOW)
    assert.equal(s.ok, false)
    assert.equal(s.error, 'Failed to load usage data')
  })

  test('breakdown-unavailable.txt', () => {
    const s = readUsageScreen(screen('breakdown-unavailable.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.partial, 'Per-model breakdown unavailable (rate limited)')
  })

  test('partial.txt', () => {
    const s = readUsageScreen(screen('partial.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.partial, 'Partial usage data')
  })

  test('session-minutes.txt', () => {
    assert.deepEqual(brief(screen('session-minutes.txt')), [
      ['Current session', 76, '6:20am (Europe/Moscow)'],
      ['Current week (all models)', 47, 'Oct 21, 10am (Europe/Moscow)'],
      ['Current week (Fable)', 43, 'Oct 20, 8pm (Europe/Moscow)'],
    ])
  })
})

describe('readUsageScreen: other screens', () => {
  test("Claude Code's start screen, no tab", () => {
    const head = screen('max-fable.txt').split('\n').slice(0, 13).join('\n')
    const rule = '─'.repeat(100)
    const text = `${head}\n${rule}\n❯ \n${rule}\n`
    assert.deepEqual(readUsageScreen(text, NOW), { rows: [], ok: false, loading: false, error: null, partial: null })
  })

  test('words before the percent are not a row', () => {
    const s = readUsageScreen('● The context window is now 45% used\n\n  It will compact soon.', NOW)
    assert.deepEqual(s.rows, [])
    assert.equal(s.ok, false)
  })

  test('a percent line with no title above it in its block is not a row', () => {
    assert.deepEqual(readUsageScreen('\n  ███  23% used\n  Resets 7pm (UTC)\n', NOW).rows, [])
    assert.deepEqual(readUsageScreen('  23% used\n', NOW).rows, [])
  })

  test('the percent alone is a row, and a decimal percent reads', () => {
    const s = readUsageScreen('  Current session\n  97.5% used\n  Resets 7pm (Europe/Moscow)\n', NOW)
    assert.deepEqual(s.rows, [{ title: 'Current session', pct: 97.5, reset: '7pm (Europe/Moscow)', resetsAt: msk(9, 17, 19) }])
  })

  test('"Expires" stands where "Resets" is; trailing spaces mean nothing; other shades are meters', () => {
    const s = readUsageScreen('  Current session   \n  ▓▓▒▒░░■□     23% used   \n  Expires 7pm (Europe/Moscow)   \n', NOW)
    assert.deepEqual(s.rows, [{ title: 'Current session', pct: 23, reset: '7pm (Europe/Moscow)', resetsAt: msk(9, 17, 19) }])
  })

  test('the title is not taken past another percent line', () => {
    const s = readUsageScreen('  Current session\n  ██ 23% used\n  ██ 40% used\n', NOW)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct]), [['Current session', 23]])
  })

  test('the title is no further than six lines up', () => {
    const meters = Array.from({ length: 6 }, () => '  ████').join('\n')
    assert.equal(readUsageScreen(`  Current session\n${meters}\n  23% used\n`, NOW).rows.length, 0)
    const five = Array.from({ length: 5 }, () => '  ████').join('\n')
    assert.equal(readUsageScreen(`  Current session\n${five}\n  23% used\n`, NOW).rows.length, 1)
  })

  test('the reset is looked for no further than three lines under the percent', () => {
    const s = readUsageScreen('  Current session\n  ██ 23% used\n  a\n  b\n  c\n  Resets 7pm (UTC)\n', NOW)
    assert.equal(s.rows[0].reset, null)
    assert.equal(s.rows[0].resetsAt, null)
  })

  test('session-minutes.txt without its reset line: resetsAt null', () => {
    const text = screen('session-minutes.txt').replace('  Resets 6:20am (Europe/Moscow)\n', '')
    const s = readUsageScreen(text, NOW)
    assert.equal(s.rows[0].title, 'Current session')
    assert.equal(s.rows[0].resetsAt, null)
  })

  test('session-minutes.txt with "Resets soon": resetsAt null', () => {
    const text = screen('session-minutes.txt').replace('Resets 6:20am', 'Resets soon')
    const s = readUsageScreen(text, NOW)
    assert.equal(s.rows[0].title, 'Current session')
    assert.equal(s.rows[0].resetsAt, null)
  })

  test('a week and a model week with an empty wide meter, no session', () => {
    const text = [
      '> /usage', '', '  Settings:  Status   Config   Usage   Stats  (←/→ or tab to cycle)', '',
      '  Current week (all models)',
      '  ███████████████████████████████                    62% used',
      '  Resets Nov 4, 10am (UTC)', '',
      '  Current week (Fable)',
      '                                                     0% used',
      '  Resets Nov 4, 10am (UTC)', '',
      '  Esc to cancel',
    ].join('\n')
    const s = readUsageScreen(text, NOW)
    assert.equal(s.ok, true)
    const pw = planWindows(s.rows)
    assert.equal(pw.fiveHour, null)
    assert.equal(pw.sevenDay?.pct, 62)
    assert.equal(pw.sevenDay?.resetsAt, utc(2026, 10, 4, 10))
    assert.deepEqual(modelWeeks(s.rows), [{ label: 'Fable', pct: 0, resetsAt: utc(2026, 10, 4, 10) }])
  })

  test('error: the words after "Error:", else the known failures', () => {
    assert.equal(readUsageScreen('  Error: Something else went wrong  \n', NOW).error, 'Something else went wrong')
    assert.equal(readUsageScreen('  Usage endpoint is rate limited\n', NOW).error, 'Failed to load usage data')
    assert.equal(readUsageScreen('  nothing wrong\n', NOW).error, null)
  })

  test('partial: letter case aside, anything after the words included', () => {
    assert.equal(readUsageScreen('  PARTIAL USAGE DATA (some models)  \n', NOW).partial, 'PARTIAL USAGE DATA (some models)')
    assert.equal(readUsageScreen('  The breakdown: Partial usage data\n', NOW).partial, null)
  })

  test('loading: "Refreshing..." with three dots', () => {
    assert.equal(readUsageScreen('  Refreshing...\n', NOW).loading, true)
  })
})

describe('modelWeeks', () => {
  test('max-fable.txt at NOW', () => {
    assert.deepEqual(modelWeeks(readUsageScreen(screen('max-fable.txt'), NOW).rows), [
      { label: 'Sonnet', pct: 3, resetsAt: msk(9, 21, 10) },
      { label: 'Fable', pct: 41, resetsAt: msk(9, 20, 20) },
    ])
  })

  test('the name the plan gives is kept: Fable 5.1', () => {
    const text = screen('max-fable.txt').replace('Current week (Fable)', 'Current week (Fable 5.1)')
    assert.deepEqual(modelWeeks(readUsageScreen(text, NOW).rows).map(w => [w.label, w.pct]), [['Sonnet', 3], ['Fable 5.1', 41]])
  })

  test('no-models.txt and breakdown-unavailable.txt: none', () => {
    assert.deepEqual(modelWeeks(readUsageScreen(screen('no-models.txt'), NOW).rows), [])
    assert.deepEqual(modelWeeks(readUsageScreen(screen('breakdown-unavailable.txt'), NOW).rows), [])
  })

  test('narrow.txt: as wide, Sonnet 0', () => {
    assert.deepEqual(modelWeeks(readUsageScreen(screen('narrow.txt'), NOW).rows), [
      { label: 'Sonnet', pct: 0, resetsAt: msk(9, 21, 10) },
      { label: 'Fable', pct: 41, resetsAt: msk(9, 20, 20) },
    ])
  })

  test('extra-usage.txt: credits are a row, not a week', () => {
    assert.deepEqual(modelWeeks(readUsageScreen(screen('extra-usage.txt'), NOW).rows).map(w => w.label), ['Sonnet', 'Fable'])
  })

  test('session-minutes.txt at msk(9,18,2,5)', () => {
    assert.deepEqual(modelWeeks(readUsageScreen(screen('session-minutes.txt'), msk(9, 18, 2, 5)).rows), [
      { label: 'Fable', pct: 43, resetsAt: msk(9, 20, 20) },
    ])
  })

  test('empty and repeated labels are skipped, the first stays; letter case aside', () => {
    const rows = [
      { title: 'current WEEK (Opus)', pct: 1, reset: null, resetsAt: null },
      { title: 'Current week ( only)', pct: 2, reset: null, resetsAt: null },
      { title: 'Current week ()', pct: 3, reset: null, resetsAt: null },
      { title: 'Current week (Opus only)', pct: 4, reset: null, resetsAt: null },
      { title: 'Current week (ALL MODELS)', pct: 5, reset: null, resetsAt: null },
    ]
    assert.deepEqual(modelWeeks(rows), [{ label: 'Opus', pct: 1, resetsAt: null }])
  })
})

describe('planWindows', () => {
  const both = { fiveHour: { pct: 23, resetsAt: msk(9, 17, 19) }, sevenDay: { pct: 62, resetsAt: msk(9, 21, 10) } }
  for (const name of ['max-fable.txt', 'narrow.txt', 'no-models.txt', 'refreshing.txt']) {
    test(`${name} at NOW`, () => {
      assert.deepEqual(planWindows(readUsageScreen(screen(name), NOW).rows), both)
    })
  }

  test('loading.txt', () => {
    assert.deepEqual(planWindows(readUsageScreen(screen('loading.txt'), NOW).rows), { fiveHour: null, sevenDay: null })
  })

  test('session-minutes.txt at msk(9,18,2,5)', () => {
    assert.deepEqual(planWindows(readUsageScreen(screen('session-minutes.txt'), msk(9, 18, 2, 5)).rows), {
      fiveHour: { pct: 76, resetsAt: msk(9, 18, 6, 20) },
      sevenDay: { pct: 47, resetsAt: msk(9, 21, 10) },
    })
  })

  test('session-minutes.txt with the week resetting "Wed 10am", at msk(9,18,2,5)', () => {
    const text = screen('session-minutes.txt').replace('Resets Oct 21, 10am (Europe/Moscow)', 'Resets Wed 10am (Europe/Moscow)')
    assert.deepEqual(planWindows(readUsageScreen(text, msk(9, 18, 2, 5)).rows).sevenDay, { pct: 47, resetsAt: msk(9, 21, 10) })
  })
})

describe('parseReset', () => {
  const cases: [string, number, number | null][] = [
    ['2am (Europe/Moscow)', msk(9, 17, 1, 30), msk(9, 17, 2)],
    ['2am (Europe/Moscow)', msk(9, 17, 3), msk(9, 18, 2)],
    ['2:45pm (Europe/Moscow)', NOW, msk(9, 18, 14, 45)],
    ['12am (UTC)', utc(2026, 9, 17, 23, 0), utc(2026, 9, 18, 0, 0)],
    ['12pm (UTC)', utc(2026, 9, 17, 9, 0), utc(2026, 9, 17, 12, 0)],
    ['Jan 2, 10am (UTC)', utc(2026, 11, 30), utc(2027, 0, 2, 10)],
    ['Dec 30, 11pm (UTC)', utc(2027, 0, 1), utc(2026, 11, 30, 23)],
    ['Jan 2, 2027, 10am (UTC)', NOW, utc(2027, 0, 2, 10)],
    ['Oct 21, 10am (America/New_York)', NOW, utc(2026, 9, 21, 14)],
    ['Nov 3, 10am (America/New_York)', NOW, utc(2026, 10, 3, 15)],
    ['Oct 21, 10am', NOW, new Date(2026, 9, 21, 10).getTime()],
    ['Oct 21, 10am (Mars/Olympus_Mons)', NOW, new Date(2026, 9, 21, 10).getTime()],
    ['Thu 10am (Europe/Moscow)', NOW, msk(9, 22, 10)],
    ['Thursday at 10:30pm (Europe/Moscow)', NOW, msk(9, 22, 22, 30)],
    ['Sun, 9am (Europe/Moscow)', NOW, msk(9, 18, 9)],
    ['Sat 4:30pm (Europe/Moscow)', NOW, msk(9, 17, 16, 30)],
    ['Sat 2pm (Europe/Moscow)', NOW, msk(9, 24, 14)],
    ['Thu, Oct 22, 10am (Europe/Moscow)', NOW, msk(9, 22, 10)],
    ['Oct 21 at 10am (Europe/Moscow)', NOW, msk(9, 21, 10)],
    ['19:00 (Europe/Moscow)', NOW, msk(9, 17, 19)],
    ['02:00 (Europe/Moscow)', NOW, msk(9, 18, 2)],
    ['21 Oct (Europe/Moscow)', NOW, msk(9, 21, 0)],
    ['21 Oct, 19:00 (Europe/Moscow)', NOW, msk(9, 21, 19)],
    ['21 Oct 2026, 19:30 (Europe/Moscow)', NOW, msk(9, 21, 19, 30)],
    ['Oct 21, 19:00 (Europe/Moscow)', NOW, msk(9, 21, 19)],
    ['Wed 19:00 (Europe/Moscow)', NOW, msk(9, 21, 19)],
    ['Oct 21, 10am (Europe/Moscow)', NOW, msk(9, 21, 10)],
  ]
  for (const nothing of ['', 'soon', 'in 3 hours', 'Smarch 3, 10am', '25pm', 'Thu', 'Funday 10am', 'Thu 13pm', '24:00', '19:60', '19', 'Oct 21, 19', '21 Smarch']) {
    cases.push([nothing, NOW, null])
  }
  for (const [text, now, want] of cases) {
    test(`${JSON.stringify(text)} at ${new Date(now).toISOString()}`, () => {
      assert.equal(parseReset(text, now), want)
    })
  }

  test('a time less than 10 minutes gone is still today', () => {
    assert.equal(parseReset('2:55pm (Europe/Moscow)', NOW), msk(9, 17, 14, 55))
    assert.equal(parseReset('Sat 2:55pm (Europe/Moscow)', NOW), msk(9, 17, 14, 55))
  })

  test('months by full name, any case; a day past the month end rolls over', () => {
    assert.equal(parseReset('OCTOBER 21, 10AM (Europe/Moscow)', NOW), msk(9, 21, 10))
    assert.equal(parseReset('Feb 30, 2027 (UTC)', NOW), utc(2027, 2, 2))
    assert.equal(parseReset('Nov 31 (UTC)', NOW), utc(2026, 11, 1))
  })
})
