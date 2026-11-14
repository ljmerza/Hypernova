import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openWindows } from '../../../src/terms/window/window.ts'
import { settle, standIn, tempDir } from './standin.ts'

const HELP = `Usage: claude [options] [command] [prompt]

  fake      looks like a name but comes before Commands:
  other|alias  also before
Options:
  -d, --debug          Enable debug mode
Commands: (not the first line that starts with it? yes, it is)
  config                 Manage configuration
    nested               more indented: not a name
  mcp                    Configure and manage MCP servers
   three                 three spaces: not a name
  plugin|plugins         Manage plugins
  setup-token            Set up a token
  doctor_2 [options]     Check health
  Upper                  not lower-case
  9lives                 not a letter
\tinstall              tab: not a name
  update|upgrade|        trailing bar
Commands:
  later                  after a second Commands: line, still counted
`

const EXPECTED = ['config', 'mcp', 'plugin', 'plugins', 'setup-token', 'doctor_2', 'update', 'upgrade', 'later']

function setup() {
  const t = tempDir()
  const s = standIn(t.dir)
  s.claude.path = '/stand-in/claude'
  const w = openWindows(s.host)
  const file = path.join(t.dir, 'claude-commands.json')
  return { t, s, w, file }
}

test('commands: runs <claude> --help with 15 s, returns at once, writes names in order', async () => {
  const { t, s, w, file } = setup()
  try {
    let release!: (v: string) => void
    s.answer = () => new Promise<string>((resolve) => (release = resolve))
    const result = w.refreshClaudeCommands()
    assert.equal(result, undefined)
    assert.deepEqual(s.calls, [{ file: '/stand-in/claude', args: ['--help'], timeoutMs: 15000 }])
    await settle()
    assert.ok(!fs.existsSync(file), 'nothing written before the run finishes')
    release(HELP)
    await settle()
    assert.equal(fs.readFileSync(file, 'utf8'), JSON.stringify(EXPECTED) + '\n')
    assert.equal(fs.statSync(file).mode & 0o777, 0o644)
    assert.deepEqual(s.logs, [])
  } finally {
    t.cleanup()
  }
})

test('commands: replaces an older list, mode 0644', async () => {
  const { t, s, w, file } = setup()
  try {
    fs.writeFileSync(file, '["old"]\n', { mode: 0o600 })
    s.answer = () => 'Commands:\n  mcp  x\n'
    w.refreshClaudeCommands()
    await settle()
    assert.equal(fs.readFileSync(file, 'utf8'), '["mcp"]\n')
    assert.equal(fs.statSync(file).mode & 0o777, 0o644)
  } finally {
    t.cleanup()
  }
})

test('commands: nothing written with no names, no Commands: line, or a failing run', async () => {
  for (const answer of [
    'Commands:\n    indented  only\n   three\n',
    '  mcp  but no commands heading\n',
    new Error('boom'),
  ]) {
    const { t, s, w, file } = setup()
    try {
      fs.writeFileSync(file, '["keep"]\n')
      s.answer = () => answer
      w.refreshClaudeCommands()
      await settle()
      await settle()
      assert.equal(fs.readFileSync(file, 'utf8'), '["keep"]\n')
      assert.equal(s.calls.length, 1)
    } finally {
      t.cleanup()
    }
  }
})

test('commands: nothing at all when Claude Code is not installed', async () => {
  const { t, s, w, file } = setup()
  try {
    s.claude.path = null
    w.refreshClaudeCommands()
    await settle()
    assert.deepEqual(s.calls, [])
    assert.ok(!fs.existsSync(file))
  } finally {
    t.cleanup()
  }
})

test('commands: CRLF help text', async () => {
  const { t, s, w, file } = setup()
  try {
    s.answer = () => 'Commands:\r\n  mcp  x\r\n  doctor\r\n'
    w.refreshClaudeCommands()
    await settle()
    assert.equal(fs.readFileSync(file, 'utf8'), '["mcp","doctor"]\n')
  } finally {
    t.cleanup()
  }
})
