import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseCommandLine } from '../../src/cli/core/index.ts'

test('no arguments means help', () => {
  assert.deepEqual(parseCommandLine([]), { command: 'help', flags: {}, words: [] })
})

test('--help, -h, --version and -v as the first argument', () => {
  assert.equal(parseCommandLine(['--help']).command, 'help')
  assert.equal(parseCommandLine(['-h']).command, 'help')
  assert.equal(parseCommandLine(['--version']).command, 'version')
  assert.equal(parseCommandLine(['-v']).command, 'version')
})

test('-v and --help later are ordinary flags', () => {
  assert.deepEqual(parseCommandLine(['status', '-v']), { command: 'status', flags: { v: true }, words: [] })
  assert.deepEqual(parseCommandLine(['doctor', '--help']), { command: 'doctor', flags: { help: true }, words: [] })
})

test('valued flags take the next argument, with one or two dashes', () => {
  assert.deepEqual(parseCommandLine(['logs', '-n', '20']), { command: 'logs', flags: { n: '20' }, words: [] })
  assert.deepEqual(parseCommandLine(['logs', '--lines', '5']).flags, { lines: '5' })
  assert.deepEqual(parseCommandLine(['setup', '--from', '/src']).flags, { from: '/src' })
  assert.deepEqual(parseCommandLine(['debug', 'bundle', '--out', 'x.txt']), { command: 'debug', flags: { out: 'x.txt' }, words: ['bundle'] })
  for (const name of ['data', 'data-file', 'token', 'hours']) {
    assert.deepEqual(parseCommandLine(['debug', `--${name}`, 'v']).flags, { [name]: 'v' })
  }
})

test('a valued flag at the end is true', () => {
  assert.deepEqual(parseCommandLine(['logs', '-n']).flags, { n: true })
})

test('--name=value works for any name', () => {
  assert.deepEqual(parseCommandLine(['logs', '--n=7', '--colour=never', '-x=1']).flags, { n: '7', colour: 'never', x: '1' })
})

test('a flag that takes no value doesn’t swallow the next word', () => {
  assert.deepEqual(parseCommandLine(['uninstall', '--purge', 'now']), { command: 'uninstall', flags: { purge: true }, words: ['now'] })
  assert.deepEqual(parseCommandLine(['--yes', 'uninstall']), { command: 'uninstall', flags: { yes: true }, words: [] })
  assert.deepEqual(parseCommandLine(['lan', '--json', 'on']), { command: 'lan', flags: { json: true }, words: ['on'] })
})

test('the first word is the command and the rest are words', () => {
  assert.deepEqual(parseCommandLine(['debug', 'on', '--hours', '3', 'extra']), { command: 'debug', flags: { hours: '3' }, words: ['on', 'extra'] })
})

test('unknown flags are kept, not refused', () => {
  assert.deepEqual(parseCommandLine(['uninstall', '--pruge']), { command: 'uninstall', flags: { pruge: true }, words: [] })
})
