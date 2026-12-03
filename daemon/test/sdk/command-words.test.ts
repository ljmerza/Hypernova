import assert from 'node:assert/strict'
import { describe, test } from 'node:test'
import {
  HIDDEN_COMMANDS,
  IMMEDIATE_COMMANDS,
  isBuiltinShortcut,
  isImmediateCommand,
  LOCAL_COMMANDS,
  RUNS_NOW_COMMANDS,
  splitCommand,
  TAKES_NO_WORDS_COMMANDS,
  TERMINAL_COMMANDS,
  waitsInQueue,
} from '../../src/commands/words.ts'

// The sets as the specification's table gives them, copied here on purpose: a name dropped from or
// added to the code makes these tests fail.
const words = (text: string) => text.split(',').map((name) => name.trim())
const LOCAL = words(
  'add-dir, advisor, agents, allowed-tools, autocompact, clear, color, compact, config, context, cost, doctor, effort, exit, export, fast, help, hooks, ide, login, logout, mcp, memory, model, new, output-style, permissions, plugin, privacy-settings, quit, rate-limit-options, reload-plugins, reload-skills, rename, reset, resume, rewind, settings, skills, stats, status, theme, todos, upgrade, usage, usage-credits',
)
const IMMEDIATE = words(
  'artifacts, autocompact, brief, btw, bug, color, daemon, feedback, focus, goal, hooks, import, loops, mcp, permissions, plugin, rename, skill-doctor, skills, status, stop, tasks, usage, version, wellbeing, workflows',
)
const RUNS_NOW_EXTRA = words('config, cost, effort, fast, help, model, name, settings, stats')
const TAKES_NO_WORDS = words('clear, context, cost, new, reload-skills, reset, stats, usage')
const HIDDEN = words('color, exit, focus, heapdump, ide, quit, statusline, terminal-setup, vim, workflow-launch-exec')
const TERMINAL = words(
  'artifacts, auto-mode-setup, background, bug, cloud-plugins, config, copy, daemon, design-login, desktop, diff, export, feedback, help, hooks, import, install-github-app, loops, mcp, memory, mobile, passes, permissions, plugin, powerup, privacy-settings, rate-limit-options, remote-control, remote-env, resume, rewind, scroll-speed, session, settings, setup-bedrock, setup-vertex, skill-doctor, skills, status, tasks, theme, tui, upgrade, usage, usage-credits, web-setup, wellbeing, workflows',
)
const RUNS_NOW = [...IMMEDIATE, ...RUNS_NOW_EXTRA]

/** Every name in any table, and a few that are in none: the universe the membership checks run over. */
const EVERY_NAME = [
  ...new Set([...LOCAL, ...IMMEDIATE, ...RUNS_NOW_EXTRA, ...TAKES_NO_WORDS, ...HIDDEN, ...TERMINAL]),
  'review',
  'lexer-fix',
  'deploy_now',
  'zz9',
]

describe('the name sets', () => {
  test('each exported set is exactly the table’s', () => {
    assert.deepEqual([...LOCAL_COMMANDS].sort(), [...LOCAL].sort())
    assert.deepEqual([...IMMEDIATE_COMMANDS].sort(), [...IMMEDIATE].sort())
    assert.deepEqual([...RUNS_NOW_COMMANDS].sort(), [...RUNS_NOW].sort())
    assert.deepEqual([...TAKES_NO_WORDS_COMMANDS].sort(), [...TAKES_NO_WORDS].sort())
    assert.deepEqual([...HIDDEN_COMMANDS].sort(), [...HIDDEN].sort())
    assert.deepEqual([...TERMINAL_COMMANDS].sort(), [...TERMINAL].sort())
    assert.equal(LOCAL.length, 46)
    assert.equal(IMMEDIATE.length, 26)
    assert.equal(RUNS_NOW.length, 35)
    assert.equal(TERMINAL.length, 48)
  })

  test('the exported sets cannot be changed', () => {
    assert.throws(() => (LOCAL_COMMANDS as string[]).push('sneaky'))
    assert.equal(isBuiltinShortcut('sneaky'), false)
  })
})

describe('isBuiltinCommand', () => {
  test('true for every local name and no other', () => {
    for (const name of EVERY_NAME) assert.equal(isBuiltinShortcut(name), LOCAL.includes(name), name)
  })

  test('exact match only', () => {
    for (const name of ['/model', ' model', 'model ', 'Model', 'mode', 'models', '', 'usage-credit']) {
      assert.equal(isBuiltinShortcut(name), false, JSON.stringify(name))
    }
  })
})

describe('isImmediateCommand', () => {
  test('the specification’s examples', () => {
    assert.equal(isImmediateCommand('/btw is the build green?'), true)
    assert.equal(isImmediateCommand('  /hooks'), true)
    assert.equal(isImmediateCommand('/compact'), false)
    assert.equal(isImmediateCommand('/btwx'), false)
  })

  test('true for every immediate name alone or with words, and no other name', () => {
    for (const name of EVERY_NAME) {
      const expected = IMMEDIATE.includes(name)
      assert.equal(isImmediateCommand(`/${name}`), expected, name)
      assert.equal(isImmediateCommand(`/${name} and some words`), expected, `${name} with words`)
    }
  })

  test('the edges', () => {
    assert.equal(isImmediateCommand('\n\t /status'), true, 'leading whitespace and line breaks')
    assert.equal(isImmediateCommand('/btw\nwhat about the tests?'), true, 'a line break after the name')
    assert.equal(isImmediateCommand('/btw\tquick'), true)
    assert.equal(isImmediateCommand('/stop '), true)
    assert.equal(isImmediateCommand('btw is it green'), false, 'no slash')
    assert.equal(isImmediateCommand('/ btw'), false, 'a space before the name')
    assert.equal(isImmediateCommand('//btw'), false)
    assert.equal(isImmediateCommand('/BTW'), false, 'names are lower-case')
    assert.equal(isImmediateCommand('/btw:x'), false, 'the name must end at whitespace or the end')
    assert.equal(isImmediateCommand('/btw/x'), false)
    assert.equal(isImmediateCommand('/mcp-extra'), false, 'a name that only starts like a listed one')
    assert.equal(isImmediateCommand('/skills2'), false)
    assert.equal(isImmediateCommand('/skill'), false, 'a name a listed one only starts with')
    assert.equal(isImmediateCommand('please /btw'), false, 'not at the start')
    assert.equal(isImmediateCommand('!ls'), false)
    assert.equal(isImmediateCommand('/'), false)
    assert.equal(isImmediateCommand(''), false)
    assert.equal(isImmediateCommand('   '), false)
  })
})

describe('waitsInQueue', () => {
  test('the specification’s examples', () => {
    assert.equal(waitsInQueue('/review 42'), true)
    assert.equal(waitsInQueue('/model'), false)
    assert.equal(waitsInQueue('/name Lexer'), false)
    assert.equal(waitsInQueue('/srv/data/x.csv look'), false)
    assert.equal(waitsInQueue('/plug:skill go'), true)
  })

  test('false for every runs-now name, true for every other name', () => {
    for (const name of EVERY_NAME) {
      const expected = !RUNS_NOW.includes(name)
      assert.equal(waitsInQueue(`/${name}`), expected, name)
      assert.equal(waitsInQueue(`  /${name}\nwith words`), expected, `${name} with words`)
    }
  })

  test('the edges', () => {
    assert.equal(waitsInQueue('   /compact'), true, 'leading whitespace')
    assert.equal(waitsInQueue('\n/compact keep names'), true, 'a leading line break')
    assert.equal(waitsInQueue('/compact\nkeep names'), true, 'a line break after the word')
    assert.equal(waitsInQueue('/Review'), true, 'any word, not only command names')
    assert.equal(waitsInQueue('/1st-thing'), true)
    assert.equal(waitsInQueue('/model-x'), true, 'a word that only starts like a runs-now one')
    assert.equal(waitsInQueue('/srv/x'), false, 'a path')
    assert.equal(waitsInQueue('/review/'), false)
    assert.equal(waitsInQueue('/'), false)
    assert.equal(waitsInQueue('/ review'), false)
    assert.equal(waitsInQueue('!ls'), false)
    assert.equal(waitsInQueue('look at /review'), false, 'plain words')
    assert.equal(waitsInQueue('review'), false)
    assert.equal(waitsInQueue(''), false, 'an empty text')
    assert.equal(waitsInQueue(' \n '), false)
  })
})

describe('splitCommand', () => {
  test('the specification’s examples', () => {
    assert.deepEqual(splitCommand('/stats and then summarise'), { command: '/stats', words: 'and then summarise' })
    assert.deepEqual(splitCommand('/reset\n\nfirst line\nsecond'), { command: '/reset', words: 'first line\nsecond' })
    assert.equal(splitCommand('/compact keep names'), null)
    assert.equal(splitCommand('/resets now'), null)
    assert.equal(splitCommand('/new'), null)
  })

  test('splits every takes-no-words name and no other name', () => {
    for (const name of EVERY_NAME) {
      const expected = TAKES_NO_WORDS.includes(name) ? { command: `/${name}`, words: 'tell me more' } : null
      assert.deepEqual(splitCommand(`/${name} tell me more`), expected, name)
      assert.equal(splitCommand(`/${name}`), null, `${name} alone`)
    }
  })

  test('the edges', () => {
    assert.deepEqual(splitCommand('  \n/clear   then\n  rebuild it  \n'), { command: '/clear', words: 'then\n  rebuild it' })
    assert.deepEqual(splitCommand('/usage\tin tabs'), { command: '/usage', words: 'in tabs' })
    assert.deepEqual(splitCommand('/cost /model too'), { command: '/cost', words: '/model too' })
    assert.equal(splitCommand('/clear   '), null, 'a command alone, with trailing spaces')
    assert.equal(splitCommand('/clear\n\n'), null)
    assert.equal(splitCommand('/clearly now'), null, 'a name that only starts like one of them')
    assert.equal(splitCommand('/reload-skills-all now'), null)
    assert.equal(splitCommand('/clear:x now'), null)
    assert.equal(splitCommand('/Clear now'), null)
    assert.equal(splitCommand('please /clear now'), null, 'text that doesn’t start with a command')
    assert.equal(splitCommand('!clear now'), null)
    assert.equal(splitCommand(''), null)
  })
})
