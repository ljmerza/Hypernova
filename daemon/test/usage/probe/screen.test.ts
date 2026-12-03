import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { readAllowanceScreen, llmWeeks, planBuckets, readRefill } from '../../../src/usage/probe/screen.ts'
import type { MeterRow } from '../../../src/usage/probe/screen.ts'

const fixtureText = (file: string): string => readFileSync(join(import.meta.dirname, 'fixtures', file), 'utf8')

// The screens' clock (CHANGE-1.md): Monday 19 October 2026, 10:00 in India (UTC+5:30, no daylight saving).
const NOW = Date.UTC(2026, 9, 19, 4, 30)
const IST_MS = (5 * 60 + 30) * 60_000
const ist = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h, mi) - IST_MS

// readRefill's own table (SPEC.md): Saturday 17 October 2026, 15:00 in Moscow (UTC+3, no daylight saving).
const MSK_NOW = Date.UTC(2026, 9, 17, 12)
const MSK_MS = 3 * 60 * 60_000
const msk = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h, mi) - MSK_MS
const utc = (y: number, mo: number, d: number, h = 0, mi = 0): number => Date.UTC(y, mo, d, h, mi)

const read = (file: string, now = NOW) => readAllowanceScreen(fixtureText(file), now)
const rowsOf = (text: string, now = NOW): MeterRow[] => readAllowanceScreen(text, now).rows
const triples = (rows: MeterRow[]) => rows.map(({ title, pct, reset }) => [title, pct, reset])

describe('readUsageScreen: the eleven screens', () => {
  test('max-fable.txt', () => {
    const screen = read('max-fable.txt')
    assert.deepEqual(
      { ok: screen.ok, loading: screen.loading, error: screen.error, partial: screen.partial },
      { ok: true, loading: false, error: null, partial: null },
    )
    assert.deepEqual(triples(screen.rows), [
      ['Current session', 38, '11:30am (Asia/Kolkata)'],
      ['Current week (all models)', 54, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Sonnet only)', 6, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Fable)', 29, 'Oct 22, 6pm (Asia/Kolkata)'],
    ])
    const [session, week, , fable] = screen.rows
    assert.equal(session.resetsAt, ist(9, 19, 11, 30))
    assert.equal(week.resetsAt, ist(9, 23, 9))
    assert.equal(fable.resetsAt, ist(9, 22, 18))
    // exactly the five fields
    assert.deepEqual(Object.keys(screen).sort(), ['error', 'loading', 'ok', 'partial', 'rows'])
  })

  test('no-models.txt', () => {
    const screen = read('no-models.txt')
    assert.ok(screen.ok)
    assert.deepEqual(screen.rows.map(r => r.title), ['Current session', 'Current week (all models)'])
  })

  test('narrow.txt', () => {
    const narrow = read('narrow.txt')
    assert.ok(narrow.ok)
    assert.deepEqual(narrow.rows.map(r => [r.title, r.pct]), [
      ['Current session', 38],
      ['Current week (all models)', 54],
      ['Current week (Sonnet only)', 0],
      ['Current week (Fable)', 29],
    ])
    const resets = (rows: MeterRow[]) => rows.map(r => ({ reset: r.reset, resetsAt: r.resetsAt }))
    assert.deepEqual(resets(narrow.rows), resets(read('max-fable.txt').rows))
  })

  test('fable-near-limit.txt', () => {
    const { rows } = read('fable-near-limit.txt')
    assert.equal(rows.length, 4)
    const fable = rows[3]
    assert.deepEqual(fable, {
      title: 'Current week (Fable)',
      pct: 96,
      reset: 'Oct 22, 6:45pm (Asia/Kolkata)',
      resetsAt: ist(9, 22, 18, 45),
    })
    // the note under Fable is not a row, and the other rows are those of max-fable.txt
    assert.deepEqual(rows.slice(0, 3), read('max-fable.txt').rows.slice(0, 3))
    assert.equal(rows.filter(r => /usage credits/i.test(r.title)).length, 0)
  })

  test('extra-usage.txt', () => {
    const credits = read('extra-usage.txt').rows.filter(r => r.title === 'Usage credits')
    assert.deepEqual(credits, [{ title: 'Usage credits', pct: 31, reset: 'Nov 1 (Asia/Kolkata)', resetsAt: ist(10, 1) }])
  })

  test('loading.txt', () => {
    const screen = read('loading.txt')
    assert.equal(screen.ok, false)
    assert.equal(screen.loading, true)
    assert.equal(screen.rows.length, 0)
  })

  test('refreshing.txt', () => {
    const screen = read('refreshing.txt')
    assert.equal(screen.ok, true)
    assert.equal(screen.loading, true)
    assert.equal(screen.rows.length, 4)
  })

  test('error.txt', () => {
    const screen = read('error.txt')
    assert.equal(screen.ok, false)
    assert.equal(screen.error, 'Failed to load usage data')
  })

  test('breakdown-unavailable.txt', () => {
    const screen = read('breakdown-unavailable.txt')
    assert.equal(screen.ok, true)
    assert.equal(screen.partial, 'Per-model breakdown unavailable (rate limited)')
  })

  test('partial.txt', () => {
    const screen = read('partial.txt')
    assert.equal(screen.ok, true)
    assert.equal(screen.partial, 'Partial usage data (rate limited)')
  })

  test('session-minutes.txt', () => {
    const { rows } = read('session-minutes.txt')
    assert.deepEqual(triples(rows), [
      ['Current session', 81, '6:15am (Asia/Kolkata)'],
      ['Current week (all models)', 44, 'Oct 23, 9am (Asia/Kolkata)'],
      ['Current week (Fable)', 35, 'Oct 22, 6pm (Asia/Kolkata)'],
    ])
    // 6:15am is already past at 10:00, so it is tomorrow's
    assert.equal(rows[0].resetsAt, ist(9, 20, 6, 15))
  })
})

describe('readUsageScreen: other screens', () => {
  test("Claude Code's start screen, no tab", () => {
    // The welcome header (every line above `❯ /usage`), a rule, an empty prompt, a rule.
    const all = fixtureText('max-fable.txt').split('\n')
    const prompt = all.findIndex(line => line.startsWith('❯ /usage'))
    assert.ok(prompt > 0)
    const rule = '─'.repeat(100)
    const start = [...all.slice(0, prompt), rule, '❯ ', rule, ''].join('\n')
    assert.deepEqual(readAllowanceScreen(start, NOW), { rows: [], ok: false, loading: false, error: null, partial: null })
  })

  test('words before the percent are not a row', () => {
    const screen = readAllowanceScreen('● The context window is now 45% used\n\n  It will compact soon.', NOW)
    assert.equal(screen.rows.length, 0)
    assert.equal(screen.ok, false)
  })

  test('a percent line with no title above it in its block is not a row', () => {
    assert.deepEqual(rowsOf('\n  ███  23% used\n  Resets 7pm (UTC)\n'), [])
    assert.deepEqual(rowsOf('  23% used\n'), [])
  })

  test('the percent alone is a row, and a decimal percent reads', () => {
    assert.deepEqual(rowsOf('  Current session\n  97.5% used\n  Resets 7pm (Asia/Kolkata)\n'), [
      { title: 'Current session', pct: 97.5, reset: '7pm (Asia/Kolkata)', resetsAt: ist(9, 19, 19) },
    ])
  })

  test('"Expires" stands where "Resets" is; trailing spaces mean nothing; other shades are meters', () => {
    const text = ['  Current session   ', '  ▓▓▒▒░░■□     23% used   ', '  Expires 7pm (Asia/Kolkata)   ', ''].join('\n')
    assert.deepEqual(rowsOf(text), [
      { title: 'Current session', pct: 23, reset: '7pm (Asia/Kolkata)', resetsAt: ist(9, 19, 19) },
    ])
  })

  test('the title is not taken past another percent line', () => {
    const rows = rowsOf('  Current session\n  ██ 23% used\n  ██ 40% used\n')
    assert.deepEqual(rows.map(r => [r.title, r.pct]), [['Current session', 23]])
  })

  test('the title is no further than six lines up', () => {
    const withMeters = (n: number) => ['  Current session', ...Array(n).fill('  ████'), '  23% used', ''].join('\n')
    assert.equal(rowsOf(withMeters(6)).length, 0)
    assert.equal(rowsOf(withMeters(5)).length, 1)
  })

  test('the reset is looked for no further than three lines under the percent', () => {
    const [row] = rowsOf('  Current session\n  ██ 23% used\n  a\n  b\n  c\n  Resets 7pm (UTC)\n')
    assert.equal(row.reset, null)
    assert.equal(row.resetsAt, null)
  })

  test('session-minutes.txt without its reset line: resetsAt null', () => {
    const original = fixtureText('session-minutes.txt')
    const text = original.replace('  Resets 6:15am (Asia/Kolkata)\n', '')
    assert.notEqual(text, original)
    const [session] = rowsOf(text)
    assert.equal(session.title, 'Current session')
    assert.equal(session.resetsAt, null)
  })

  test('session-minutes.txt with "Resets soon": resetsAt null', () => {
    const original = fixtureText('session-minutes.txt')
    const text = original.replace('Resets 6:15am', 'Resets soon')
    assert.notEqual(text, original)
    const [session] = rowsOf(text)
    assert.equal(session.title, 'Current session')
    assert.equal(session.resetsAt, null)
  })

  test('a week and a model week with an empty wide meter, no session', () => {
    const text = [
      '> /usage',
      '',
      '  Settings:  Status   Config   Usage   Stats  (←/→ or tab to cycle)',
      '',
      '  Current week (all models)',
      `  ${'█'.repeat(31)}${' '.repeat(20)}62% used`,
      '  Resets Nov 4, 10am (UTC)',
      '',
      '  Current week (Fable)',
      `${' '.repeat(53)}0% used`,
      '  Resets Nov 4, 10am (UTC)',
      '',
      '  Esc to cancel',
    ].join('\n')
    const screen = readAllowanceScreen(text, NOW)
    assert.ok(screen.ok)
    const { fiveHour, sevenDay } = planBuckets(screen.rows)
    assert.equal(fiveHour, null)
    assert.equal(sevenDay?.pct, 62)
    assert.equal(sevenDay?.resetsAt, utc(2026, 10, 4, 10))
    assert.deepEqual(llmWeeks(screen.rows), [{ label: 'Fable', pct: 0, resetsAt: utc(2026, 10, 4, 10) }])
  })

  test('error: the words after "Error:", else the known failures', () => {
    const errorOf = (text: string) => readAllowanceScreen(text, NOW).error
    assert.equal(errorOf('  Error: Something else went wrong  \n'), 'Something else went wrong')
    assert.equal(errorOf('  Usage endpoint is rate limited\n'), 'Failed to load usage data')
    assert.equal(errorOf('  nothing wrong\n'), null)
  })

  test('partial: letter case aside, anything after the words included', () => {
    const partialOf = (text: string) => readAllowanceScreen(text, NOW).partial
    assert.equal(partialOf('  PARTIAL USAGE DATA (some models)  \n'), 'PARTIAL USAGE DATA (some models)')
    assert.equal(partialOf('  The breakdown: Partial usage data\n'), null)
  })

  test('loading: "Refreshing..." with three dots', () => {
    assert.ok(readAllowanceScreen('  Refreshing...\n', NOW).loading)
  })
})

describe('modelWeeks', () => {
  const weeksOf = (file: string, now = NOW) => llmWeeks(read(file, now).rows)

  test('max-fable.txt at NOW', () => {
    assert.deepEqual(weeksOf('max-fable.txt'), [
      { label: 'Sonnet', pct: 6, resetsAt: ist(9, 23, 9) },
      { label: 'Fable', pct: 29, resetsAt: ist(9, 22, 18) },
    ])
  })

  test('the name the plan gives is kept: Fable 5.1', () => {
    const text = fixtureText('max-fable.txt').replace('Current week (Fable)', 'Current week (Fable 5.1)')
    assert.deepEqual(llmWeeks(rowsOf(text)).map(({ label, pct }) => `${label} ${pct}`), ['Sonnet 6', 'Fable 5.1 29'])
  })

  test('no-models.txt and breakdown-unavailable.txt: none', () => {
    assert.deepEqual(weeksOf('no-models.txt'), [])
    assert.deepEqual(weeksOf('breakdown-unavailable.txt'), [])
  })

  test('narrow.txt: as wide, Sonnet 0', () => {
    const wide = weeksOf('max-fable.txt').map(w => (w.label === 'Sonnet' ? { ...w, pct: 0 } : w))
    assert.deepEqual(weeksOf('narrow.txt'), wide)
    assert.deepEqual(weeksOf('narrow.txt')[0], { label: 'Sonnet', pct: 0, resetsAt: ist(9, 23, 9) })
  })

  test('extra-usage.txt: credits are a row, not a week', () => {
    assert.deepEqual(weeksOf('extra-usage.txt').map(w => w.label), ['Sonnet', 'Fable'])
  })

  test('session-minutes.txt at ist(9,20,2,5)', () => {
    assert.deepEqual(weeksOf('session-minutes.txt', ist(9, 20, 2, 5)), [{ label: 'Fable', pct: 35, resetsAt: ist(9, 22, 18) }])
  })

  test('empty and repeated labels are skipped, the first stays; letter case aside', () => {
    const row = (title: string, pct: number): MeterRow => ({ title, pct, reset: null, resetsAt: null })
    const rows = [
      row('current WEEK (Opus)', 1),
      row('Current week ( only)', 2),
      row('Current week ()', 3),
      row('Current week (Opus only)', 4),
      row('Current week (ALL MODELS)', 5),
    ]
    assert.deepEqual(llmWeeks(rows), [{ label: 'Opus', pct: 1, resetsAt: null }])
  })
})

describe('planWindows', () => {
  const bucketsOf = (text: string, now = NOW) => planBuckets(rowsOf(text, now))
  const sessionMinutes = { fiveHour: { pct: 81, resetsAt: ist(9, 20, 6, 15) }, sevenDay: { pct: 44, resetsAt: ist(9, 23, 9) } }

  for (const file of ['max-fable.txt', 'narrow.txt', 'no-models.txt', 'refreshing.txt']) {
    test(`${file} at NOW`, () => {
      assert.deepEqual(bucketsOf(fixtureText(file)), {
        fiveHour: { pct: 38, resetsAt: ist(9, 19, 11, 30) },
        sevenDay: { pct: 54, resetsAt: ist(9, 23, 9) },
      })
    })
  }

  test('loading.txt', () => {
    assert.deepEqual(bucketsOf(fixtureText('loading.txt')), { fiveHour: null, sevenDay: null })
  })

  test('session-minutes.txt at NOW', () => {
    assert.deepEqual(bucketsOf(fixtureText('session-minutes.txt')), sessionMinutes)
  })

  test('session-minutes.txt at ist(9,20,2,5)', () => {
    assert.deepEqual(bucketsOf(fixtureText('session-minutes.txt'), ist(9, 20, 2, 5)), sessionMinutes)
  })

  test('session-minutes.txt with the week resetting "Fri 9am", at ist(9,20,2,5)', () => {
    const original = fixtureText('session-minutes.txt')
    const text = original.replace('Resets Oct 23, 9am (Asia/Kolkata)', 'Resets Fri 9am (Asia/Kolkata)')
    assert.notEqual(text, original)
    assert.deepEqual(bucketsOf(text, ist(9, 20, 2, 5)).sevenDay, { pct: 44, resetsAt: ist(9, 23, 9) })
  })
})

describe('parseReset', () => {
  const table: { text: string; now: number; want: number | null }[] = [
    { text: '2am (Europe/Moscow)', now: msk(9, 17, 1, 30), want: msk(9, 17, 2) },
    { text: '2am (Europe/Moscow)', now: msk(9, 17, 3), want: msk(9, 18, 2) },
    { text: '2:45pm (Europe/Moscow)', now: MSK_NOW, want: msk(9, 18, 14, 45) },
    { text: '12am (UTC)', now: utc(2026, 9, 17, 23), want: utc(2026, 9, 18, 0) },
    { text: '12pm (UTC)', now: utc(2026, 9, 17, 9), want: utc(2026, 9, 17, 12) },
    { text: 'Jan 2, 10am (UTC)', now: utc(2026, 11, 30), want: utc(2027, 0, 2, 10) },
    { text: 'Dec 30, 11pm (UTC)', now: utc(2027, 0, 1), want: utc(2026, 11, 30, 23) },
    { text: 'Jan 2, 2027, 10am (UTC)', now: MSK_NOW, want: utc(2027, 0, 2, 10) },
    { text: 'Oct 21, 10am (America/New_York)', now: MSK_NOW, want: utc(2026, 9, 21, 14) },
    { text: 'Nov 3, 10am (America/New_York)', now: MSK_NOW, want: utc(2026, 10, 3, 15) },
    { text: 'Oct 21, 10am', now: MSK_NOW, want: new Date(2026, 9, 21, 10).getTime() },
    { text: 'Oct 21, 10am (Mars/Olympus_Mons)', now: MSK_NOW, want: new Date(2026, 9, 21, 10).getTime() },
    { text: 'Thu 10am (Europe/Moscow)', now: MSK_NOW, want: msk(9, 22, 10) },
    { text: 'Thursday at 10:30pm (Europe/Moscow)', now: MSK_NOW, want: msk(9, 22, 22, 30) },
    { text: 'Sun, 9am (Europe/Moscow)', now: MSK_NOW, want: msk(9, 18, 9) },
    { text: 'Sat 4:30pm (Europe/Moscow)', now: MSK_NOW, want: msk(9, 17, 16, 30) },
    { text: 'Sat 2pm (Europe/Moscow)', now: MSK_NOW, want: msk(9, 24, 14) },
    { text: 'Thu, Oct 22, 10am (Europe/Moscow)', now: MSK_NOW, want: msk(9, 22, 10) },
    { text: 'Oct 21 at 10am (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 10) },
    { text: '19:00 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 17, 19) },
    { text: '02:00 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 18, 2) },
    { text: '21 Oct (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 0) },
    { text: '21 Oct, 19:00 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 19) },
    { text: '21 Oct 2026, 19:30 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 19, 30) },
    { text: 'Oct 21, 19:00 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 19) },
    { text: 'Wed 19:00 (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 19) },
    { text: 'Oct 21, 10am (Europe/Moscow)', now: MSK_NOW, want: msk(9, 21, 10) },
    ...['', 'soon', 'in 3 hours', 'Smarch 3, 10am', '25pm', 'Thu', 'Funday 10am', 'Thu 13pm', '24:00', '19:60', '19', 'Oct 21, 19', '21 Smarch']
      .map(text => ({ text, now: MSK_NOW, want: null })),
  ]

  for (const { text, now, want } of table) {
    test(`${JSON.stringify(text)} at ${new Date(now).toISOString()}`, () => {
      assert.equal(readRefill(text, now), want)
    })
  }

  test('a time less than 10 minutes gone is still today', () => {
    // 14:55 is five minutes before MSK_NOW
    assert.equal(readRefill('2:55pm (Europe/Moscow)', MSK_NOW), msk(9, 17, 14, 55))
    assert.equal(readRefill('Sat 2:55pm (Europe/Moscow)', MSK_NOW), msk(9, 17, 14, 55))
  })

  test('months by full name, any case; a day past the month end rolls over', () => {
    assert.equal(readRefill('OCTOBER 21, 10AM (Europe/Moscow)', MSK_NOW), msk(9, 21, 10))
    assert.equal(readRefill('Feb 30, 2027 (UTC)', MSK_NOW), utc(2027, 2, 2))
    assert.equal(readRefill('Nov 31 (UTC)', MSK_NOW), utc(2026, 11, 1))
  })
})
