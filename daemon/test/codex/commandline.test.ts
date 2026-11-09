import { test } from 'node:test'
import assert from 'node:assert/strict'
import { terminalStart } from '../../src/codex/commandline.ts'

test('plain codex and a prompt are the terminal interface', () => {
  assert.deepEqual(terminalStart([]), { resume: null })
  assert.deepEqual(terminalStart(['fix the tests']), { resume: null })
})

test('options with values, flags and name=value forms', () => {
  assert.deepEqual(terminalStart(['-m', 'gpt-5', '-s', 'read-only', 'go']), { resume: null })
  assert.deepEqual(terminalStart(['--model', 'x', '--ask-for-approval', 'on-request', '-C', '/tmp', '--add-dir', '/a']), { resume: null })
  assert.deepEqual(terminalStart(['--search', '--no-alt-screen', '--full-auto', 'a prompt']), { resume: null })
  assert.deepEqual(terminalStart(['-c', 'k=v']), { resume: null })
  assert.deepEqual(terminalStart(['--config=k=v', 'prompt']), { resume: null })
  assert.deepEqual(terminalStart(['--profile', 'work', '--enable', 'feat', '--disable', 'other']), { resume: null })
})

test('resume and fork', () => {
  assert.deepEqual(terminalStart(['resume', 'abcdef12-3456']), { resume: 'abcdef12-3456' })
  assert.deepEqual(terminalStart(['resume', '--last']), { resume: null })
  assert.deepEqual(terminalStart(['resume']), { resume: null })
  assert.deepEqual(terminalStart(['fork', 'abcdef12-3456']), { resume: null })
  assert.deepEqual(terminalStart(['resume', 'abcdef12-3456', '-m', 'x']), { resume: 'abcdef12-3456' })
})

test('refused command lines', () => {
  for (const sub of ['exec', 'e', 'review', 'login', 'logout', 'mcp', 'app-server', 'help', 'cloud', 'features', 'apply', 'a']) {
    assert.equal(terminalStart([sub]), null, sub)
  }
  assert.equal(terminalStart(['-m', 'x', 'exec']), null)
  assert.equal(terminalStart(['--help']), null)
  assert.equal(terminalStart(['-h']), null)
  assert.equal(terminalStart(['-m']), null)
  assert.equal(terminalStart(['-m', '--search']), null)
  assert.equal(terminalStart(['one', 'two']), null)
  assert.equal(terminalStart(['resume', 'short']), null)
  assert.equal(terminalStart(['resume', 'bad id with spaces!']), null)
  assert.equal(terminalStart(['fork', 'bad/id/123456']), null)
  assert.equal(terminalStart(['--unknown']), null)
})
