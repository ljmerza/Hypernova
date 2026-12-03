import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { readAllowanceScreen, llmWeeks, planBuckets, readRefill } from '../../../src/usage/probe/screen.ts'

const FIX = join(import.meta.dirname, 'fixtures')
const screen = (name: string): string => readFileSync(join(FIX, name), 'utf8')

/** The screens' NOW (CHANGE-1.md): Monday 19 October 2026, 10:00 in India. */
const NOW = Date.UTC(2026, 9, 19, 4, 30)
/** That wall time in India (Asia/Kolkata, UTC+5:30, no daylight saving). */
const ist = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h - 5, mi - 30)
/** parseReset's own table (SPEC.md, unchanged): Saturday 17 October 2026, 15:00 in Moscow. */
const MSK_NOW = Date.UTC(2026, 9, 17, 12, 0)
/** That wall time in Moscow (UTC+3, no daylight saving). */
const msk = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h - 3, mi)
const utc = (y: number, mo: number, d: number, h = 0, mi = 0): number => Date.UTC(y, mo, d, h, mi)
const brief = (text: string, now = NOW) => readAllowanceScreen(text, now).rows.map(r => [r.title, r.pct, r.reset])

describe('readUsageScreen: the eleven screens', () => {
  test('max-fable.txt', () => {
    const s = readAllowanceScreen(screen('max-fable.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.loading, false)
    assert.equal(s.error, null)
    assert.equal(s.partial, null)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct, r.reset]), [
      ['Current session', 38, '11:30am (Asia/Kolkata)'],
      ['Current week (all models)', 54, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Sonnet only)', 6, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Fable)', 29, 'Oct 22, 6pm (Asia/Kolkata)'],
    ])
    assert.equal(s.rows[0].resetsAt, ist(9, 19, 11, 30))
    assert.equal(s.rows[1].resetsAt, ist(9, 23, 9))
    assert.equal(s.rows[3].resetsAt, ist(9, 22, 18))
    assert.deepEqual(Object.keys(s).sort(), ['error', 'loading', 'ok', 'partial', 'rows'])
  })

  test('no-models.txt', () => {
    const s = readAllowanceScreen(screen('no-models.txt'), NOW)
    assert.equal(s.ok, true)
    assert.deepEqual(s.rows.map(r => r.title), ['Current session', 'Current week (all models)'])
  })

  test('narrow.txt', () => {
    const s = readAllowanceScreen(screen('narrow.txt'), NOW)
    assert.equal(s.ok, true)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct]), [
      ['Current session', 38],
      ['Current week (all models)', 54],
      ['Current week (Sonnet only)', 0],
      ['Current week (Fable)', 29],
    ])
    const wide = readAllowanceScreen(screen('max-fable.txt'), NOW)
    assert.deepEqual(s.rows.map(r => [r.reset, r.resetsAt]), wide.rows.map(r => [r.reset, r.resetsAt]))
  })

  test('fable-near-limit.txt', () => {
    const s = readAllowanceScreen(screen('fable-near-limit.txt'), NOW)
    assert.equal(s.rows.length, 4)
    assert.equal(s.rows[3].title, 'Current week (Fable)')
    assert.equal(s.rows[3].pct, 96)
    assert.equal(s.rows[3].reset, 'Oct 22, 6:45pm (Asia/Kolkata)')
    assert.equal(s.rows[3].resetsAt, ist(9, 22, 18, 45))
    // the note line under the Fable row is not a row and changes no other row
    assert.deepEqual(s.rows.slice(0, 3), readAllowanceScreen(screen('max-fable.txt'), NOW).rows.slice(0, 3))
    assert.ok(!s.rows.some(r => /usage credits/i.test(r.title)))
  })

  test('extra-usage.txt', () => {
    const s = readAllowanceScreen(screen('extra-usage.txt'), NOW)
    const credits = s.rows.find(r => r.title === 'Usage credits')
    assert.ok(credits)
    assert.equal(credits.pct, 31)
    assert.equal(credits.reset, 'Nov 1 (Asia/Kolkata)')
    assert.equal(credits.resetsAt, ist(10, 1, 0, 0))
  })

  test('loading.txt', () => {
    const s = readAllowanceScreen(screen('loading.txt'), NOW)
    assert.equal(s.ok, false)
    assert.equal(s.loading, true)
    assert.deepEqual(s.rows, [])
  })

  test('refreshing.txt', () => {
    const s = readAllowanceScreen(screen('refreshing.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.loading, true)
    assert.equal(s.rows.length, 4)
  })

  test('error.txt', () => {
    const s = readAllowanceScreen(screen('error.txt'), NOW)
    assert.equal(s.ok, false)
    assert.equal(s.error, 'Failed to load usage data')
  })

  test('breakdown-unavailable.txt', () => {
    const s = readAllowanceScreen(screen('breakdown-unavailable.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.partial, 'Per-model breakdown unavailable (rate limited)')
  })

  test('partial.txt', () => {
    const s = readAllowanceScreen(screen('partial.txt'), NOW)
    assert.equal(s.ok, true)
    assert.equal(s.partial, 'Partial usage data (rate limited)')
  })

  test('session-minutes.txt', () => {
    assert.deepEqual(brief(screen('session-minutes.txt')), [
      ['Current session', 81, '6:15am (Asia/Kolkata)'],
      ['Current week (all models)', 44, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Fable)', 35, 'Oct 22, 6pm (Asia/Kolkata)'],
    ])
    // the next 6:15am after NOW is tomorrow's
    assert.equal(readAllowanceScreen(screen('session-minutes.txt'), NOW).rows[0].resetsAt, ist(9, 20, 6, 15))
  })
})

describe('readUsageScreen: other screens', () => {
  test("Claude Code's start screen, no tab", () => {
    // Claude Code's welcome header: every line above `❯ /usage`
    const lines = screen('max-fable.txt').split('\n')
    const head = lines.slice(0, lines.findIndex(l => l.startsWith('❯ /usage'))).join('\n')
    const rule = '─'.repeat(100)
    const text = `${head}\n${rule}\n❯ \n${rule}\n`
    assert.deepEqual(readAllowanceScreen(text, NOW), { rows: [], ok: false, loading: false, error: null, partial: null })
  })

  test('words before the percent are not a row', () => {
    const s = readAllowanceScreen('● The context window is now 45% used\n\n  It will compact soon.', NOW)
    assert.deepEqual(s.rows, [])
    assert.equal(s.ok, false)
  })

  test('a percent line with no title above it in its block is not a row', () => {
    assert.deepEqual(readAllowanceScreen('\n  ███  23% used\n  Resets 7pm (UTC)\n', NOW).rows, [])
    assert.deepEqual(readAllowanceScreen('  23% used\n', NOW).rows, [])
  })

  test('the percent alone is a row, and a decimal percent reads', () => {
    const s = readAllowanceScreen('  Current session\n  97.5% used\n  Resets 7pm (Asia/Kolkata)\n', NOW)
    assert.deepEqual(s.rows, [{ title: 'Current session', pct: 97.5, reset: '7pm (Asia/Kolkata)', resetsAt: ist(9, 19, 19) }])
  })

  test('"Expires" stands where "Resets" is; trailing spaces mean nothing; other shades are meters', () => {
    const s = readAllowanceScreen('  Current session   \n  ▓▓▒▒░░■□     23% used   \n  Expires 7pm (Asia/Kolkata)   \n', NOW)
    assert.deepEqual(s.rows, [{ title: 'Current session', pct: 23, reset: '7pm (Asia/Kolkata)', resetsAt: ist(9, 19, 19) }])
  })

  test('the title is not taken past another percent line', () => {
    const s = readAllowanceScreen('  Current session\n  ██ 23% used\n  ██ 40% used\n', NOW)
    assert.deepEqual(s.rows.map(r => [r.title, r.pct]), [['Current session', 23]])
  })

  test('the title is no further than six lines up', () => {
    const meters = Array.from({ length: 6 }, () => '  ████').join('\n')
    assert.equal(readAllowanceScreen(`  Current session\n${meters}\n  23% used\n`, NOW).rows.length, 0)
    const five = Array.from({ length: 5 }, () => '  ████').join('\n')
    assert.equal(readAllowanceScreen(`  Current session\n${five}\n  23% used\n`, NOW).rows.length, 1)
  })

  test('the reset is looked for no further than three lines under the percent', () => {
    const s = readAllowanceScreen('  Current session\n  ██ 23% used\n  a\n  b\n  c\n  Resets 7pm (UTC)\n', NOW)
    assert.equal(s.rows[0].reset, null)
    assert.equal(s.rows[0].resetsAt, null)
  })

  test('session-minutes.txt without its reset line: resetsAt null', () => {
    const text = screen('session-minutes.txt').replace('  Resets 6:15am (Asia/Kolkata)\n', '')
    const s = readAllowanceScreen(text, NOW)
    assert.equal(s.rows[0].title, 'Current session')
    assert.equal(s.rows[0].resetsAt, null)
  })

  test('session-minutes.txt with "Resets soon": resetsAt null', () => {
    const text = screen('session-minutes.txt').replace('Resets 6:15am', 'Resets soon')
    const s = readAllowanceScreen(text, NOW)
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
    const s = readAllowanceScreen(text, NOW)
    assert.equal(s.ok, true)
    const pw = planBuckets(s.rows)
    assert.equal(pw.fiveHour, null)
    assert.equal(pw.sevenDay?.pct, 62)
    assert.equal(pw.sevenDay?.resetsAt, utc(2026, 10, 4, 10))
    assert.deepEqual(llmWeeks(s.rows), [{ label: 'Fable', pct: 0, resetsAt: utc(2026, 10, 4, 10) }])
  })

  test('error: the words after "Error:", else the known failures', () => {
    assert.equal(readAllowanceScreen('  Error: Something else went wrong  \n', NOW).error, 'Something else went wrong')
    assert.equal(readAllowanceScreen('  Usage endpoint is rate limited\n', NOW).error, 'Failed to load usage data')
    assert.equal(readAllowanceScreen('  nothing wrong\n', NOW).error, null)
  })

  test('partial: letter case aside, anything after the words included', () => {
    assert.equal(readAllowanceScreen('  PARTIAL USAGE DATA (some models)  \n', NOW).partial, 'PARTIAL USAGE DATA (some models)')
    assert.equal(readAllowanceScreen('  The breakdown: Partial usage data\n', NOW).partial, null)
  })

  test('loading: "Refreshing..." with three dots', () => {
    assert.equal(readAllowanceScreen('  Refreshing...\n', NOW).loading, true)
  })
})

describe('modelWeeks', () => {
  test('max-fable.txt at NOW', () => {
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('max-fable.txt'), NOW).rows), [
      { label: 'Sonnet', pct: 6, resetsAt: ist(9, 23, 9) },
      { label: 'Fable', pct: 29, resetsAt: ist(9, 22, 18) },
    ])
  })

  test('the name the plan gives is kept: Fable 5.1', () => {
    const text = screen('max-fable.txt').replace('Current week (Fable)', 'Current week (Fable 5.1)')
    assert.deepEqual(llmWeeks(readAllowanceScreen(text, NOW).rows).map(w => [w.label, w.pct]), [['Sonnet', 6], ['Fable 5.1', 29]])
  })

  test('no-models.txt and breakdown-unavailable.txt: none', () => {
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('no-models.txt'), NOW).rows), [])
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('breakdown-unavailable.txt'), NOW).rows), [])
  })

  test('narrow.txt: as wide, Sonnet 0', () => {
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('narrow.txt'), NOW).rows), [
      { label: 'Sonnet', pct: 0, resetsAt: ist(9, 23, 9) },
      { label: 'Fable', pct: 29, resetsAt: ist(9, 22, 18) },
    ])
  })

  test('extra-usage.txt: credits are a row, not a week', () => {
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('extra-usage.txt'), NOW).rows).map(w => w.label), ['Sonnet', 'Fable'])
  })

  test('session-minutes.txt at ist(9,20,2,5)', () => {
    assert.deepEqual(llmWeeks(readAllowanceScreen(screen('session-minutes.txt'), ist(9, 20, 2, 5)).rows), [
      { label: 'Fable', pct: 35, resetsAt: ist(9, 22, 18) },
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
    assert.deepEqual(llmWeeks(rows), [{ label: 'Opus', pct: 1, resetsAt: null }])
  })
})

describe('planWindows', () => {
  const both = { fiveHour: { pct: 38, resetsAt: ist(9, 19, 11, 30) }, sevenDay: { pct: 54, resetsAt: ist(9, 23, 9) } }
  for (const name of ['max-fable.txt', 'narrow.txt', 'no-models.txt', 'refreshing.txt']) {
    test(`${name} at NOW`, () => {
      assert.deepEqual(planBuckets(readAllowanceScreen(screen(name), NOW).rows), both)
    })
  }

  test('loading.txt', () => {
    assert.deepEqual(planBuckets(readAllowanceScreen(screen('loading.txt'), NOW).rows), { fiveHour: null, sevenDay: null })
  })

  test('session-minutes.txt at NOW', () => {
    assert.deepEqual(planBuckets(readAllowanceScreen(screen('session-minutes.txt'), NOW).rows), {
      fiveHour: { pct: 81, resetsAt: ist(9, 20, 6, 15) },
      sevenDay: { pct: 44, resetsAt: ist(9, 23, 9) },
    })
  })

  test('session-minutes.txt at ist(9,20,2,5)', () => {
    assert.deepEqual(planBuckets(readAllowanceScreen(screen('session-minutes.txt'), ist(9, 20, 2, 5)).rows), {
      fiveHour: { pct: 81, resetsAt: ist(9, 20, 6, 15) },
      sevenDay: { pct: 44, resetsAt: ist(9, 23, 9) },
    })
  })

  test('session-minutes.txt with the week resetting "Fri 9am", at ist(9,20,2,5)', () => {
    const text = screen('session-minutes.txt').replace('Resets Oct 23, 9am (Asia/Kolkata)', 'Resets Fri 9am (Asia/Kolkata)')
    assert.notEqual(text, screen('session-minutes.txt'))
    assert.deepEqual(planBuckets(readAllowanceScreen(text, ist(9, 20, 2, 5)).rows).sevenDay, { pct: 44, resetsAt: ist(9, 23, 9) })
  })
})

describe('parseReset', () => {
  const cases: [string, number, number | null][] = [
    ['2am (Europe/Moscow)', msk(9, 17, 1, 30), msk(9, 17, 2)],
    ['2am (Europe/Moscow)', msk(9, 17, 3), msk(9, 18, 2)],
    ['2:45pm (Europe/Moscow)', MSK_NOW, msk(9, 18, 14, 45)],
    ['12am (UTC)', utc(2026, 9, 17, 23, 0), utc(2026, 9, 18, 0, 0)],
    ['12pm (UTC)', utc(2026, 9, 17, 9, 0), utc(2026, 9, 17, 12, 0)],
    ['Jan 2, 10am (UTC)', utc(2026, 11, 30), utc(2027, 0, 2, 10)],
    ['Dec 30, 11pm (UTC)', utc(2027, 0, 1), utc(2026, 11, 30, 23)],
    ['Jan 2, 2027, 10am (UTC)', MSK_NOW, utc(2027, 0, 2, 10)],
    ['Oct 21, 10am (America/New_York)', MSK_NOW, utc(2026, 9, 21, 14)],
    ['Nov 3, 10am (America/New_York)', MSK_NOW, utc(2026, 10, 3, 15)],
    ['Oct 21, 10am', MSK_NOW, new Date(2026, 9, 21, 10).getTime()],
    ['Oct 21, 10am (Mars/Olympus_Mons)', MSK_NOW, new Date(2026, 9, 21, 10).getTime()],
    ['Thu 10am (Europe/Moscow)', MSK_NOW, msk(9, 22, 10)],
    ['Thursday at 10:30pm (Europe/Moscow)', MSK_NOW, msk(9, 22, 22, 30)],
    ['Sun, 9am (Europe/Moscow)', MSK_NOW, msk(9, 18, 9)],
    ['Sat 4:30pm (Europe/Moscow)', MSK_NOW, msk(9, 17, 16, 30)],
    ['Sat 2pm (Europe/Moscow)', MSK_NOW, msk(9, 24, 14)],
    ['Thu, Oct 22, 10am (Europe/Moscow)', MSK_NOW, msk(9, 22, 10)],
    ['Oct 21 at 10am (Europe/Moscow)', MSK_NOW, msk(9, 21, 10)],
    ['19:00 (Europe/Moscow)', MSK_NOW, msk(9, 17, 19)],
    ['02:00 (Europe/Moscow)', MSK_NOW, msk(9, 18, 2)],
    ['21 Oct (Europe/Moscow)', MSK_NOW, msk(9, 21, 0)],
    ['21 Oct, 19:00 (Europe/Moscow)', MSK_NOW, msk(9, 21, 19)],
    ['21 Oct 2026, 19:30 (Europe/Moscow)', MSK_NOW, msk(9, 21, 19, 30)],
    ['Oct 21, 19:00 (Europe/Moscow)', MSK_NOW, msk(9, 21, 19)],
    ['Wed 19:00 (Europe/Moscow)', MSK_NOW, msk(9, 21, 19)],
    ['Oct 21, 10am (Europe/Moscow)', MSK_NOW, msk(9, 21, 10)],
  ]
  for (const nothing of ['', 'soon', 'in 3 hours', 'Smarch 3, 10am', '25pm', 'Thu', 'Funday 10am', 'Thu 13pm', '24:00', '19:60', '19', 'Oct 21, 19', '21 Smarch']) {
    cases.push([nothing, MSK_NOW, null])
  }
  for (const [text, now, want] of cases) {
    test(`${JSON.stringify(text)} at ${new Date(now).toISOString()}`, () => {
      assert.equal(readRefill(text, now), want)
    })
  }

  test('a time less than 10 minutes gone is still today', () => {
    assert.equal(readRefill('2:55pm (Europe/Moscow)', MSK_NOW), msk(9, 17, 14, 55))
    assert.equal(readRefill('Sat 2:55pm (Europe/Moscow)', MSK_NOW), msk(9, 17, 14, 55))
  })

  test('months by full name, any case; a day past the month end rolls over', () => {
    assert.equal(readRefill('OCTOBER 21, 10AM (Europe/Moscow)', MSK_NOW), msk(9, 21, 10))
    assert.equal(readRefill('Feb 30, 2027 (UTC)', MSK_NOW), utc(2027, 2, 2))
    assert.equal(readRefill('Nov 31 (UTC)', MSK_NOW), utc(2026, 11, 1))
  })
})
