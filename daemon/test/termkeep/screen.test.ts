import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  locateBox, boxWords, typedFromRow, splitForTyping, looksBusy, readSpinner, readMode, readMenu, signingIn,
  type BufferLine,
} from '../../src/termkeep/screen.ts'

const here = dirname(fileURLToPath(import.meta.url))
const FIX = join(here, '..', 'fixtures')
const screen = (rel: string): string[] => readFileSync(join(FIX, rel), 'utf8').split('\n')
const dir = (rel: string): string[] => readdirSync(join(FIX, rel)).filter(f => f.endsWith('.txt')).map(f => join(rel, f))

const RULE = '─'.repeat(80)
const DASH = '╌'.repeat(80)

describe('findBox', () => {
  test('a box in the middle of a transcript of rules', () => {
    const lines = [
      'old output', RULE, ' some tool card', RULE, 'more text',
      'a', 'b', 'c', 'd', 'e', 'f', 'g',
      RULE, '❯ hello', RULE, '  ⏵⏵ accept edits on', 'x', 'y', 'z', 'w',
    ]
    const box = locateBox(lines)
    assert.deepEqual(box, {
      top: 12, bottom: 14,
      above: ['b', 'c', 'd', 'e', 'f', 'g'],
      below: ['  ⏵⏵ accept edits on', 'x', 'y', 'z'],
    })
  })

  test('a rule pair with no prompt mark is not a box', () => {
    assert.equal(locateBox([RULE, ' Bash command', RULE]), null)
    assert.equal(locateBox([RULE, RULE]), null)
  })

  test('the bottom rule may be 16 lines below its top, not 17', () => {
    const at16 = [RULE, '> hi', ...Array(14).fill('text'), RULE]
    assert.equal(at16.length - 1, 16)
    assert.deepEqual(locateBox(at16)?.top, 0)
    const at17 = [RULE, '> hi', ...Array(15).fill('text'), RULE]
    assert.equal(locateBox(at17), null)
  })

  test('the nearest rule above decides, further candidates are tried', () => {
    // bottom rule's nearest rule has no prompt; the earlier pair is the box
    const lines = [RULE, '❯ typed', RULE, 'transcript', RULE, 'no mark', RULE]
    assert.deepEqual(locateBox(lines)?.top, 0)
    assert.deepEqual(locateBox(lines)?.bottom, 2)
  })

  test('box as the first and the last thing on the screen; edges', () => {
    const first = locateBox([RULE, '! ls', RULE])
    assert.deepEqual(first, { top: 0, bottom: 2, above: [], below: [] })
    const last = locateBox(['a', 'b', RULE, '❯ ', RULE, 'mode'])
    assert.deepEqual(last, { top: 2, bottom: 4, above: ['a', 'b'], below: ['mode'] })
  })

  test('rules with text at their end and leading spaces count', () => {
    const box = locateBox(['  ' + RULE + ' title ─', '  ❯ x', RULE + ' ◐ medium'])
    assert.equal(box?.top, 0)
  })

  test('the fixture with a queued message', () => {
    const lines = screen('spinner-screens/queued-while-a-command-runs-2.1.317.txt')
    const box = locateBox(lines)
    assert.ok(box)
    assert.equal(boxWords(lines, box), 'Press up to edit queued messages')
    assert.equal(looksBusy(box), true)
    assert.deepEqual(readSpinner(box.above), { seconds: 9, tokens: 800 })
    assert.equal(readMode(box.below), 'default')
  })

  test('never throws on odd input', () => {
    assert.equal(locateBox([]), null)
    assert.equal(locateBox(['']), null)
    assert.equal(locateBox([RULE]), null)
    assert.equal(locateBox([undefined as unknown as string, RULE, null as unknown as string, RULE]), null)
  })
})

describe('boxWords', () => {
  test('multi-line box', () => {
    const lines = ['x', RULE, '❯ first line', '  second line', '', RULE]
    assert.equal(boxWords(lines, { top: 1, bottom: 5 }), 'first line\n  second line')
  })
  test('shell prompt, at most one space removed', () => {
    const lines = [RULE, '  !  ls -la', RULE]
    assert.equal(boxWords(lines, { top: 0, bottom: 2 }), 'ls -la')
    assert.equal(boxWords([RULE, '! git status', RULE], { top: 0, bottom: 2 }), 'git status')
  })
  test('empty box', () => {
    assert.equal(boxWords([RULE, '❯ ', RULE], { top: 0, bottom: 2 }), '')
    assert.equal(boxWords([], { top: 0, bottom: 2 }), '')
  })
})

describe('typedFromRow', () => {
  type C = { ch: string; dim?: boolean; inv?: boolean }
  // Build a row from a tiny markup: [I] inverse next char, [D] dim from here on.
  function parse(markup: string, width = 30): BufferLine {
    const cells: C[] = []
    let dim = false
    let inv = false
    for (let k = 0; k < markup.length; k++) {
      if (markup.startsWith('[I]', k)) { inv = true; k += 2; continue }
      if (markup.startsWith('[D]', k)) { dim = true; k += 2; continue }
      cells.push({ ch: markup[k], dim, inv })
      inv = false
    }
    while (cells.length < width) cells.push({ ch: '' })
    return fromCells(cells)
  }
  function fromCells(cells: C[], length = cells.length): BufferLine {
    return {
      length,
      getCell(x: number) {
        const c = cells[x]
        if (!c) return undefined
        return { getChars: () => c.ch, isDim: () => (c.dim ? 1 : 0), isInverse: () => (c.inv ? 1 : 0) }
      },
    }
  }
  const typed = (m: string) => typedFromRow(parse(m)).trim()

  test('the spec examples', () => {
    assert.equal(typed('[I]P[D]ress up to edit'), '')
    assert.equal(typed('[I]A [D]different hint'), '')
    assert.equal(typed('x /he[I]l[D]p'), 'x /he')
    assert.equal(typed('hello[I] '), 'hello')
    assert.equal(typed('hel[I]lo'), 'hello')
    assert.equal(typed('[I]h'), 'h')
    assert.equal(typed('[I]x /he'), 'x /he')
    assert.equal(typed('[I]a b'), 'a b')
  })

  test('the result is as long as the row', () => {
    assert.equal(typedFromRow(parse('ab', 10)).length, 10)
  })

  test('an undefined cell ends the row early', () => {
    const cells: C[] = [{ ch: 'a' }, { ch: 'b' }]
    assert.equal(typedFromRow(fromCells(cells, 10)), 'ab')
  })

  test("a wide character's empty second cell is a space", () => {
    const cells: C[] = [{ ch: '日' }, { ch: '' }, { ch: 'x' }]
    assert.equal(typedFromRow(fromCells(cells)), '日 x')
  })

  test('inverse followed only by blanks then the end counts as typed', () => {
    const cells: C[] = [{ ch: 'a', inv: true }, { ch: ' ' }, { ch: '' }]
    assert.equal(typedFromRow(fromCells(cells)), 'a  ')
  })
})

describe('splitForTyping', () => {
  test('200 characters stays whole, 201 splits', () => {
    const t200 = '/skill ' + 'a'.repeat(193)
    assert.equal(t200.length, 200)
    assert.deepEqual(splitForTyping(t200), [t200])
    const t201 = t200 + 'b'
    assert.deepEqual(splitForTyping(t201), ['/skill ', 'a'.repeat(193) + 'b'])
  })
  test('a newline in the words splits', () => {
    assert.deepEqual(splitForTyping('/review  first\nsecond'), ['/review ', 'first\nsecond'])
  })
  test('a name with .:-_', () => {
    const t = '/my.plugin:do-it_now ' + 'x'.repeat(250)
    assert.deepEqual(splitForTyping(t), ['/my.plugin:do-it_now ', 'x'.repeat(250)])
  })
  test('no words, or only spaces, stays whole', () => {
    assert.deepEqual(splitForTyping('/clear'), ['/clear'])
    const spaces = '/clear' + ' '.repeat(300)
    assert.deepEqual(splitForTyping(spaces), [spaces])
    assert.deepEqual(splitForTyping('/x\n'), ['/x\n'])
  })
  test('anything else stays whole', () => {
    const long = 'plain ' + 'y'.repeat(300)
    assert.deepEqual(splitForTyping(long), [long])
    assert.deepEqual(splitForTyping('/-bad ' + 'z'.repeat(300)), ['/-bad ' + 'z'.repeat(300)])
    assert.deepEqual(splitForTyping(''), [''])
    assert.deepEqual(splitForTyping('/a b'), ['/a b'])
  })
})

describe('looksBusy and readSpinner', () => {
  const entries = JSON.parse(readFileSync(join(FIX, 'spinner-screens', 'lines-2.1.317.json'), 'utf8')) as
    { line: string; seconds?: number | null; tokens?: number | null; none?: boolean }[]

  for (const e of entries) {
    test(`readSpinner ${JSON.stringify(e.line)}`, () => {
      const got = readSpinner([e.line])
      if (e.none) assert.equal(got, null)
      else assert.deepEqual(got, { seconds: e.seconds ?? null, tokens: e.tokens ?? null })
    })
  }

  test('looksBusy on the fixture lines', () => {
    assert.equal(looksBusy({ above: ['✢ Flambéing… (1m 11s'], below: [] }), true)
    assert.equal(looksBusy({ above: ['· Brewing…'], below: [] }), true)
    assert.equal(looksBusy({ above: ['  ⎿ Running…'], below: [] }), true)
    assert.equal(looksBusy({ above: ['✻ Worked for 26s · done 4:53 PM'], below: [] }), false)
    assert.equal(looksBusy({ above: ['● Sleeping 26 · 22s'], below: [] }), false)
    assert.equal(looksBusy({ above: ['ab Brewing…'], below: [] }), false)
    assert.equal(looksBusy({ above: [], below: ['  ⏵⏵ accept edits on · ESC to Interrupt'] }), true)
    assert.equal(looksBusy({ above: [], below: [] }), false)
    for (const e of entries) {
      if (!e.none) assert.equal(looksBusy({ above: [e.line], below: [] }), true, e.line)
    }
  })

  test('the last spinner-like line decides', () => {
    assert.deepEqual(readSpinner(['✢ Brewing… (5s)', 'text', '✻ Roosting… (1m 3s · ↓ 2.9k tokens)', 'tail']),
      { seconds: 63, tokens: 2900 })
    assert.equal(readSpinner(['✢ Brewing… (5s)', '✢ Brewing… (running hook)']), null)
    // a line without "(" isn't a spinner for readSpinner; look further up
    assert.deepEqual(readSpinner(['✢ Brewing… (5s)', '· Herding…']), { seconds: 5, tokens: null })
  })

  test('durations and token units', () => {
    assert.deepEqual(readSpinner(['* Brewing… (1d 2h 3m 4s · ↓ 1.5m tokens)']),
      { seconds: 93784, tokens: 1500000 })
    assert.deepEqual(readSpinner(['* Brewing… (↓ 1,234 Tokens · 2h)']), { seconds: 7200, tokens: 1234 })
    assert.deepEqual(readSpinner(['* Brewing… (↓ 2B token)']), { seconds: null, tokens: 2000000000 })
    assert.equal(readSpinner([]), null)
  })
})

describe('readMode', () => {
  test('each phrase', () => {
    assert.equal(readMode(['  ⏸ manual mode on']), 'default')
    assert.equal(readMode(['⏵⏵ accept edits on (shift+tab to cycle)']), 'acceptEdits')
    assert.equal(readMode(['⏸ plan mode on']), 'plan')
    assert.equal(readMode(['⏵⏵ auto mode on']), 'auto')
    assert.equal(readMode(['⏵⏵ bypass permissions on']), 'bypassPermissions')
  })
  test('case-insensitive and ordered', () => {
    assert.equal(readMode(['PLAN MODE ON']), 'plan')
    assert.equal(readMode(['auto mode on', 'accept edits on']), 'acceptEdits')
  })
  test('none', () => {
    assert.equal(readMode([]), null)
    assert.equal(readMode(['? for shortcuts']), null)
  })
})

describe('readMenu', () => {
  test('attach-ask-rule permission', () => {
    const menu = readMenu(screen('permission-screens/attach-ask-rule.txt'))
    assert.ok(menu)
    assert.equal(menu.title, 'Bash command')
    assert.deepEqual(menu.options.map(o => o.label), ['Yes', 'No'])
    assert.equal(menu.cursor, 0)
    assert.equal(menu.cancel, true)
    assert.equal(menu.more, false)
    assert.equal(menu.steps, null)
    assert.ok(menu.permission)
    assert.equal(menu.permission.tool, 'Bash command')
    assert.equal(menu.permission.question, 'Do you want to proceed?')
    assert.equal(menu.permission.command,
      '/media/cubxi/docker/projects/arc/.venv/bin/python /media/cubxi/docker/projects/arc/scratch/deploy/check.py ' +
      'http://192.168.1.76:8108 /healthz / /variants/1/ /variants/1/blend/ /compare/?v=1 /accuracy/ /devices/')
    assert.equal(menu.permission.why, null)
    assert.equal(menu.body.at(-1), 'Do you want to proceed?')
    assert.ok(!menu.body.includes('Bash command'))
    assert.match(menu.id, /^[0-9a-f]{12}$/)
  })

  test('subagent-ask permission strips the dialog count', () => {
    const menu = readMenu(screen('permission-screens/subagent-ask.txt'))
    assert.ok(menu?.permission)
    assert.equal(menu.title, 'Bash command · from the general-purpose agent')
    assert.equal(menu.permission.command, 'ls /media/cubxi/docker/projects/hypernova/daemon/test')
    assert.deepEqual(menu.options.map(o => o.label), [
      'Yes', 'Yes, and don’t ask again for ls commands in /media/cubxi/docker/projects/hypernova', 'No'])
    assert.deepEqual(menu.body, ["List the daemon's tests", 'Do you want to proceed?'])
  })

  test('two-questions', () => {
    const menu = readMenu(screen('question-screens/two-questions.txt'))
    assert.ok(menu)
    assert.deepEqual(menu.steps, { labels: ['Versioning', 'First version'], answered: [false, false] })
    assert.equal(menu.title, 'Which versioning scheme should releases use?')
    assert.deepEqual(menu.options.map(o => o.label),
      ['Semver', 'CalVer', 'Build number', 'Type something.', 'Chat about this'])
    assert.equal(menu.options[0].detail, 'MAJOR.MINOR.PATCH, bumped from the commit types')
    assert.equal(menu.options[3].detail, null)
    assert.equal(menu.cursor, 0)
    assert.equal(menu.cancel, true)
    assert.equal(menu.permission, null)
    assert.deepEqual(menu.body, [])
  })

  test('review', () => {
    const menu = readMenu(screen('question-screens/review.txt'))
    assert.ok(menu)
    assert.equal(menu.title, 'Review your answers')
    assert.deepEqual(menu.options.map(o => o.label), ['Submit answers', 'Cancel'])
    assert.deepEqual(menu.steps, { labels: ['Versioning', 'First version'], answered: [true, false] })
    assert.ok(menu.body.includes('Ready to submit your answers?'))
    assert.equal(menu.cursor, 0)
    assert.equal(menu.cancel, true)
    assert.equal(menu.permission, null)
  })

  test('limit menus', () => {
    for (const f of ['limit-screens/menu-arm.txt', 'limit-screens/menu-armed.txt']) {
      const menu = readMenu(screen(f))
      assert.ok(menu, f)
      assert.equal(menu.title, 'What do you want to do?')
      assert.equal(menu.options.length, 3)
      assert.equal(menu.options[0].label, 'Stop and wait for limit to reset')
      assert.equal(menu.cancel, true)
      assert.equal(menu.permission, null)
    }
  })

  test('login method menu', () => {
    const menu = readMenu(screen('login-screens/console-method.txt'))
    assert.ok(menu)
    assert.equal(menu.title, 'Login')
    assert.equal(menu.options.length, 3)
    assert.equal(menu.permission, null)
  })

  const built = (cmd2 = '   touch /tmp/hn-tests/perm-ok') => [
    RULE,
    ' Bash command',
    '',
    ' Create the perm-ok file in /tmp/hn-tests',
    DASH,
    '   mkdir -p /tmp/hn-tests',
    cmd2,
    DASH,
    '',
    ' Do you want to proceed?',
    ' ❯ 1. Yes',
    '   2. Yes, and always allow access to /tmp/hn-tests from this project',
    '   3. Yes, and switch to auto mode · auto mode handles these prompts for you',
    '   4. No',
    '',
    ' Esc to cancel · Tab to amend',
  ]

  test('a dialog built from lines', () => {
    const menu = readMenu(built())
    assert.ok(menu?.permission)
    assert.equal(menu.permission.command, 'mkdir -p /tmp/hn-tests\ntouch /tmp/hn-tests/perm-ok')
    assert.equal(menu.permission.tool, 'Bash command')
    assert.equal(menu.options.length, 4)
    assert.equal(menu.options[3].label, 'No')
    assert.equal(menu.options[2].label, 'Yes, and switch to auto mode · auto mode handles these prompts for you')
    assert.deepEqual(menu.body, ['Create the perm-ok file in /tmp/hn-tests', 'Do you want to proceed?'])
    assert.equal(menu.alt, null)
  })

  test('ids: different commands differ, the same screen twice is equal', () => {
    const a = readMenu(built())
    const b = readMenu(built('   touch /tmp/hn-tests/other'))
    const a2 = readMenu(built())
    assert.ok(a && b && a2)
    assert.notEqual(a.id, b.id)
    assert.equal(a.id, a2.id)
  })

  test('explain receives the paragraphs after the command block', () => {
    let got: string[] | null = null
    const menu = readMenu(built(), p => { got = p; return { said: p.length } })
    assert.deepEqual(got, ['Do you want to proceed?'])
    assert.deepEqual(menu?.permission?.why, { said: 1 })
    const attach = readMenu(screen('permission-screens/attach-ask-rule.txt'), p => p)
    assert.deepEqual(attach?.permission?.why, [
      'Ask rule Bash(python:*) overrides auto mode for this command.',
      '/permissions to let auto mode decide',
      'Do you want to proceed?',
    ])
    assert.equal(readMenu(built())?.permission?.why, null)
  })

  test('explain without a command block gets the remaining paragraphs', () => {
    const lines = [RULE, ' Fetch', ' Fetch https://example.com', '', ' Do you want to proceed?',
      ' ❯ 1. Yes', '   2. No', '', ' Esc to cancel']
    const menu = readMenu(lines, p => p)
    assert.ok(menu?.permission)
    assert.equal(menu.permission.command, null)
    assert.deepEqual(menu.permission.why, ['Fetch https://example.com', 'Do you want to proceed?'])
  })

  test('a screen with the box on it, or no cursor: null', () => {
    assert.equal(readMenu(screen('spinner-screens/queued-while-a-command-runs-2.1.317.txt')), null)
    assert.equal(readMenu([RULE, ' Pick', ' ❯ 1. a', '   2. b', '', ' Esc to cancel', RULE, '❯ hi', RULE]), null)
    assert.equal(readMenu([RULE, ' Pick', '   1. a', '   2. b', '', ' Esc to cancel']), null)
    assert.equal(readMenu([]), null)
    assert.equal(readMenu(['']), null)
  })

  test('fewer than two options: null', () => {
    assert.equal(readMenu([RULE, ' Pick', ' ❯ 1. only', '', ' Esc to cancel']), null)
  })

  test('no footer: needs numbering and a rule above', () => {
    const list = [' Pick one', ' ❯ 1. a', '   2. b']
    assert.equal(readMenu(['text', ...list]), null)
    const menu = readMenu(['text', RULE, ...list])
    assert.ok(menu)
    assert.deepEqual(menu.options.map(o => o.label), ['a', 'b'])
    assert.equal(menu.title, 'Pick one')
    assert.equal(menu.cancel, false)
    // a rule below spoils it
    assert.equal(readMenu(['text', RULE, ...list, RULE]), null)
    // out-of-order numbers spoil it
    assert.equal(readMenu([RULE, ' ❯ 1. a', '   3. b']), null)
  })

  test('more from ↓/↑ markers and a … +3 line', () => {
    const base = [RULE, ' Pick a file']
    const down = readMenu([...base, ' ❯ alpha', '   beta', ' ↓ gamma', '', ' Enter to select · Esc to cancel'])
    assert.equal(down?.more, true)
    assert.deepEqual(down?.options.map(o => o.label), ['alpha', 'beta', 'gamma'])
    const up = readMenu([...base, ' ↑ alpha', ' ❯ beta', '', ' Enter to select · Esc to cancel'])
    assert.equal(up?.more, true)
    assert.equal(up?.cursor, 1)
    const plus = readMenu([...base, ' ❯ alpha', '   beta', '     … +3', '', ' Enter to select · Esc to cancel'])
    assert.equal(plus?.more, true)
    assert.equal(plus?.options.length, 2)
    const none = readMenu([...base, ' ❯ alpha', '   beta', '', ' Enter to select · Esc to cancel'])
    assert.equal(none?.more, false)
    const words = readMenu([...base, ' ❯ alpha', '   beta', '   ↓ 4 more', ' Enter to select'])
    assert.equal(words?.more, true)
    assert.equal(words?.options.length, 2)
  })

  test('current marks and two-column options', () => {
    const menu = readMenu([
      RULE,
      ' Select model',
      '',
      ' ❯ 1. Default      Opus 5.5 for everything ✓',
      '   2. Sonnet       Fast and capable',
      '   3. Haiku ✔',
      '',
      ' Enter to set as default · s to use this session only · Esc to exit',
    ])
    assert.ok(menu)
    assert.deepEqual(menu.options, [
      { label: 'Default', detail: 'Opus 5.5 for everything', current: true },
      { label: 'Sonnet', detail: 'Fast and capable', current: false },
      { label: 'Haiku', detail: null, current: true },
    ])
    assert.deepEqual(menu.alt, { enter: 'set as default', key: 's', label: 'use this session only' })
    assert.equal(menu.cancel, true)
    assert.equal(menu.title, 'Select model')
  })

  test('wrapped option text and wrapped descriptions', () => {
    const long = 'w'.repeat(70)
    const menu = readMenu([
      RULE,
      ' Q',
      ' ❯ 1. ' + long,
      '      tail of the label',
      '   2. b',
      '      first desc',
      '      second desc ' + 'z'.repeat(60),
      '      wrapped',
      '',
      ' Esc to cancel',
    ])
    assert.ok(menu)
    assert.equal(menu.options[0].label, long + ' tail of the label')
    assert.equal(menu.options[1].detail, 'first desc · second desc ' + 'z'.repeat(60) + ' wrapped')
  })

  test('numbering continues above a rule', () => {
    const menu = readMenu([
      RULE, ' Q?', '  1. a', '  2. b', RULE, '❯ 3. c', '', ' Enter to select · Esc to cancel',
    ])
    assert.deepEqual(menu?.options.map(o => o.label), ['a', 'b', 'c'])
    assert.equal(menu?.cursor, 2)
  })

  test('long paragraphs and title', () => {
    const longTitle = 'T'.repeat(81)
    const menu = readMenu([RULE, ' ' + longTitle, '', ' ' + 'p'.repeat(450), ' ❯ 1. a', '   2. b', ' Esc to cancel'])
    assert.ok(menu)
    assert.equal(menu.title, null)
    assert.equal(menu.body[0], longTitle)
    assert.equal(menu.body[1], 'p'.repeat(399) + '…')
  })

  test('never throws on odd shapes', () => {
    const odd = ['❯', '❯ ', ' ❯ x', '', '❯ ' + '─'.repeat(9), '↓', '   ', '\t❯\tq', '❯ 1.', '  2.']
    for (let k = 0; k < odd.length; k++) {
      assert.doesNotThrow(() => readMenu(odd.slice(k)))
      assert.doesNotThrow(() => readMenu(odd.slice(0, k)))
      assert.doesNotThrow(() => signingIn(odd.slice(k)))
    }
  })
})

describe('signingIn', () => {
  for (const f of dir('login-screens')) {
    test(`true on ${f}`, () => assert.equal(signingIn(screen(f)), true))
  }
  for (const f of [...dir('permission-screens'), ...dir('question-screens')]) {
    test(`false on ${f}`, () => assert.equal(signingIn(screen(f)), false))
  }
  test('false on an empty screen', () => {
    assert.equal(signingIn(['']), false)
    assert.equal(signingIn([]), false)
  })
  test('the words with a box under them: false', () => {
    assert.equal(signingIn(['● The docs say', ' Select login method:', '', RULE, '❯ ok', RULE]), false)
  })
  test('the words under a permission dialog: false', () => {
    const lines = [
      'Select login method: is printed by the CLI',
      RULE,
      ' Bash command',
      ' grep "Select login method:" -r .',
      '',
      ' Do you want to proceed?',
      ' ❯ 1. Yes',
      '   2. No',
      '',
      ' Esc to cancel',
    ]
    assert.equal(signingIn(lines), false)
  })
  test('a heavy rule followed by Login', () => {
    assert.equal(signingIn(['▔'.repeat(40) + ' ◐ medium', '', '  Login  ', 'anything']), true)
    assert.equal(signingIn(['▔'.repeat(40), 'Logout']), false)
    assert.equal(signingIn(['Paste code here if promptedly']), false)
  })
})
