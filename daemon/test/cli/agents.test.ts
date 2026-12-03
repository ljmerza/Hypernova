import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { applyIntegration, claudeAgentsDefault, fetchClaude, locateClaude, readClaudeLogin, readClaudeVersion } from '../../src/cli/core/index.ts'
import { REAL, closedPort, makeHome, startDaemon, testMachine, writeFile } from './helpers.ts'

test('claudeAgentsDefault: a missing file is written with claudeAgents on', (t) => {
  const { m } = testMachine(t)
  assert.equal(claudeAgentsDefault(m), 'set')
  const file = path.join(m.stateDir, 'settings.json')
  assert.equal(fs.readFileSync(file, 'utf8'), '{\n  "claudeAgents": true\n}\n')
  assert.equal(fs.statSync(file).mode & 0o777, 0o600)
  assert.equal(fs.statSync(m.stateDir).mode & 0o777, 0o700)
  assert.deepEqual(fs.readdirSync(m.stateDir), ['settings.json'])
})

test('claudeAgentsDefault: other keys are kept', (t) => {
  const { m } = testMachine(t)
  writeFile(path.join(m.stateDir, 'settings.json'), '{"lanAccess":false,"nested":{"a":[1,2]}}')
  assert.equal(claudeAgentsDefault(m), 'set')
  assert.equal(fs.readFileSync(path.join(m.stateDir, 'settings.json'), 'utf8'),
    '{\n  "lanAccess": false,\n  "nested": {\n    "a": [\n      1,\n      2\n    ]\n  },\n  "claudeAgents": true\n}\n')
})

test('claudeAgentsDefault: a non-boolean claudeAgents is replaced', (t) => {
  const { m } = testMachine(t)
  writeFile(path.join(m.stateDir, 'settings.json'), '{"claudeAgents":"yes"}')
  assert.equal(claudeAgentsDefault(m), 'set')
  assert.equal(JSON.parse(fs.readFileSync(path.join(m.stateDir, 'settings.json'), 'utf8')).claudeAgents, true)
})

test('claudeAgentsDefault keeps a boolean and anything that isn’t a JSON object, untouched', (t) => {
  const { m } = testMachine(t)
  const file = path.join(m.stateDir, 'settings.json')
  for (const text of ['{"claudeAgents":false}', '{"claudeAgents": true, "x": 1}', '[1,2]', '"text"', 'null', '{broken', '']) {
    writeFile(file, text)
    const before = fs.statSync(file).mtimeMs
    assert.equal(claudeAgentsDefault(m), 'kept', text)
    assert.equal(fs.readFileSync(file, 'utf8'), text)
    assert.equal(fs.statSync(file).mtimeMs, before)
  }
})

test('findClaude: CLAUDE_BIN, the host’s locations, then PATH', (t) => {
  const { m, host, home, tools } = testMachine(t)
  assert.equal(locateClaude(m, host), null)
  tools.located.set('claude', '/usr/local/bin/claude')
  assert.equal(locateClaude(m, host), '/usr/local/bin/claude')
  const local = path.join(home, '.local', 'bin', 'claude')
  writeFile(local, '')
  assert.equal(locateClaude(m, host), local)
  const custom = path.join(home, 'custom-claude')
  m.env.CLAUDE_BIN = custom
  assert.equal(locateClaude(m, host), local, 'a CLAUDE_BIN that doesn’t exist is passed over')
  writeFile(custom, '')
  assert.equal(locateClaude(m, host), custom)
})

test('findClaude under WSL: a Windows path counts as not found', (t) => {
  const { m, host, tools } = testMachine(t)
  tools.located.set('claude', '/mnt/c/Users/ada/AppData/claude')
  assert.equal(locateClaude(m, host), '/mnt/c/Users/ada/AppData/claude')
  m.wsl = { version: 2, systemdRunning: true, container: false, distroName: 'Ubuntu' }
  assert.equal(locateClaude(m, host), null)
})

test('readClaudeVersion', async (t) => {
  const { m } = testMachine(t, { answer: (c) => (c.base === 'claude' ? { stdout: '2.1.7 (Claude Code)\n' } : undefined) })
  assert.equal(await readClaudeVersion(m, '/x/claude'), '2.1.7')
  const bad = testMachine(t, { answer: (c) => (c.base === 'claude' ? { code: 1, stdout: '2.1.7' } : undefined) })
  assert.equal(await readClaudeVersion(bad.m, '/x/claude'), null)
})

test('readClaudeLogin keeps only loggedIn and the plan', async (t) => {
  const json = JSON.stringify({ loggedIn: true, subscriptionType: 'max', email: 'ada@example.invalid', orgName: 'Example Org', authMethod: 'claude.ai' })
  const { m, tools } = testMachine(t, { answer: (c) => (c.base === 'claude' ? { stdout: json } : undefined) })
  const r = await readClaudeLogin(m, '/x/claude')
  assert.deepEqual(r, { loggedIn: true, plan: 'max' })
  assert.deepEqual(Object.keys(r!), ['loggedIn', 'plan'])
  assert.deepEqual(tools.calls[0].args, ['auth', 'status', '--json'])
  assert.equal(tools.calls[0].opts?.timeoutMs, 15000)
  assert.ok(!JSON.stringify(r).includes('example'))
})

test('readClaudeLogin: exit 1 is “not signed in”, nonsense is null', async (t) => {
  const out = testMachine(t, { answer: (c) => (c.base === 'claude' ? { code: 1, stdout: '{"loggedIn":false}' } : undefined) })
  assert.deepEqual(await readClaudeLogin(out.m, '/x/claude'), { loggedIn: false, plan: null })
  for (const stdout of ['', 'not json', '{"loggedIn":"yes"}', '[true]']) {
    const x = testMachine(t, { answer: (c) => (c.base === 'claude' ? { stdout } : undefined) })
    assert.equal(await readClaudeLogin(x.m, '/x/claude'), null, stdout)
  }
})

test('fetchClaude runs Anthropic’s installer with the terminal, then finds claude', async (t) => {
  const home = makeHome(t)
  const { m, host, tools } = testMachine(t, {
    home,
    locate: ['curl', 'bash'],
    answer: (c) => {
      if (c.base === 'bash') { writeFile(path.join(home, '.local', 'bin', 'claude'), ''); return { code: 0 } }
      return undefined
    },
  })
  assert.equal(await fetchClaude(m, host), path.join(home, '.local', 'bin', 'claude'))
  const call = tools.calls[0]
  assert.equal(call.program, '/stand-in/bin/bash')
  assert.deepEqual(call.args, ['-c', 'set -o pipefail; curl -fsSL https://claude.ai/install.sh | bash'])
  assert.equal(call.opts?.inheritTerminal, true)
  assert.equal(call.opts?.timeoutMs, 15 * 60 * 1000)
})

test('fetchClaude with HYPERNOVA_CLAUDE_INSTALLER, and its failures', async (t) => {
  const { m, host, tools } = testMachine(t, { env: { HYPERNOVA_CLAUDE_INSTALLER: '/tmp/installer.sh' }, answer: (c) => (c.base === 'bash' ? { code: 0 } : undefined) })
  await assert.rejects(fetchClaude(m, host), { message: 'Claude Code’s installer finished, but there’s no claude in ~/.local/bin.' })
  assert.deepEqual(tools.calls[0], { program: '/bin/bash', base: 'bash', args: ['/tmp/installer.sh'], opts: { inheritTerminal: true, timeoutMs: 900000 } })

  const stopped = testMachine(t, { locate: ['curl'], answer: (c) => (c.base === 'bash' ? { code: 22 } : undefined) })
  await assert.rejects(fetchClaude(stopped.m, stopped.host), { message: 'Claude Code’s installer stopped (exit 22). Run it yourself to see why: curl -fsSL https://claude.ai/install.sh | bash' })

  const noCurl = testMachine(t, { locate: [] })
  await assert.rejects(fetchClaude(noCurl.m, noCurl.host), { message: 'Installing Claude Code needs curl: sudo apt-get install -y curl' })
  assert.equal(noCurl.tools.calls.length, 0)
})

test('applyIntegration through the running daemon', async (t) => {
  const d = await startDaemon(t)
  const { m } = testMachine(t, { apiPort: d.apiPort, localPort: d.localPort })
  const on = await applyIntegration(m, true)
  assert.deepEqual(on, d.integration)
  const off = await applyIntegration(m, false)
  assert.equal(off.hooks.installed, false)
  assert.deepEqual(d.requests.filter((r) => r.method === 'POST').map((r) => r.url), ['/local/integration/install', '/local/integration/uninstall'])
})

function integrationDaemon(dir: string, script: string): void {
  writeFile(path.join(dir, 'src', 'cli', 'integration.ts'), script)
  fs.mkdirSync(path.join(dir, 'node_modules', 'ws'), { recursive: true })
}

test('applyIntegration with the daemon down runs the daemon’s integration.ts with node', async (t) => {
  const port = await closedPort()
  const { m, tools } = testMachine(t, { localPort: port, apiPort: port, answer: (c) => (c.program === process.execPath ? REAL : undefined) })
  integrationDaemon(m.daemonDir, [
    'const word: string = process.argv[2]',
    'console.log("installing hooks…")',
    'console.log(JSON.stringify({ hooks: { installed: word === "install" }, statusLine: { installed: true, supported: true }, shell: { installed: false, supported: false }, cwd: process.cwd() }))',
  ].join('\n'))
  const r = await applyIntegration(m, true) as any
  assert.equal(r.hooks.installed, true)
  assert.equal(r.shell.supported, false)
  assert.equal(fs.realpathSync(r.cwd), fs.realpathSync(m.daemonDir))
  const call = tools.calls[0]
  assert.equal(call.program, process.execPath)
  assert.deepEqual(call.args, ['--disable-warning=ExperimentalWarning', path.join(m.daemonDir, 'src', 'cli', 'integration.ts'), 'install'])
  assert.equal(call.opts?.timeoutMs, 60000)
  assert.equal((await applyIntegration(m, false) as any).hooks.installed, false)
})

test('applyIntegration with the daemon down: failures and odd output', async (t) => {
  const port = await closedPort()
  const { m } = testMachine(t, { localPort: port, apiPort: port, answer: (c) => (c.program === process.execPath ? REAL : undefined) })
  await assert.rejects(applyIntegration(m, true), { message: 'The daemon isn’t installed, so nothing knows its hooks. Run hypernova setup first.' })

  integrationDaemon(m.daemonDir, 'console.error("one"); console.error("two"); console.error("three"); console.error("four"); process.exit(2)')
  await assert.rejects(applyIntegration(m, true), { message: 'two three four' })

  integrationDaemon(m.daemonDir, 'process.exit(4)')
  await assert.rejects(applyIntegration(m, true), { message: 'exit 4' })

  integrationDaemon(m.daemonDir, 'console.log("all done, no JSON")')
  await assert.rejects(applyIntegration(m, true), { message: 'The integration step said something unexpected: all done, no JSON' })
})
