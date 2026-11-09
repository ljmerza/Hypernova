import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { CARRIED_VARS, commandFileText, openMachine, realTools, serviceUnitText, wslFactsFrom } from '../../src/cli/core/index.ts'
import { makeHome, standInHost, standInTools, testMachine } from './helpers.ts'

test('openMachine derives the folders from the host and the home', (t) => {
  const home = makeHome(t)
  const host = standInHost(home)
  const tools = standInTools()
  const m = openMachine(host, { env: { HOME: home, USER: 'ada' }, tools, os: 'linux' })
  assert.equal(m.home, home)
  assert.equal(m.os, 'linux')
  assert.equal(m.cpu, process.arch)
  assert.equal(m.account, 'ada')
  assert.equal(m.stateDir, path.join(home, '.local/share/hypernova'))
  assert.equal(m.logDir, path.join(home, '.local/state/hypernova'))
  assert.equal(m.programDir, path.join(m.stateDir, 'app'))
  assert.equal(m.daemonDir, path.join(m.stateDir, 'app', 'daemon'))
  assert.equal(m.nodesDir, path.join(m.stateDir, 'node'))
  assert.equal(m.nodeRecord, path.join(m.stateDir, 'node-path'))
  assert.equal(m.commandFile, path.join(home, '.local/bin/hypernova'))
  assert.equal(m.serviceDir, path.join(home, '.config/systemd/user'))
  assert.equal(m.serviceFile, path.join(home, '.config/systemd/user/hypernova.service'))
  assert.equal(m.apiPort, 47321)
  assert.equal(m.localPort, 47322)
  assert.equal(m.selfDaemonDir, host.selfDaemonDir)
  assert.equal(m.wsl, null)
  assert.equal(m.tools, tools)
})

test('home comes from HOME when not given', (t) => {
  const home = makeHome(t)
  const m = openMachine(standInHost(home), { env: { HOME: home }, tools: standInTools() })
  assert.equal(m.home, home)
})

test('HYPERNOVA_APP and its companions, when absolute; relative values are ignored', (t) => {
  const home = makeHome(t)
  const host = standInHost(home)
  const env = {
    HOME: home,
    HYPERNOVA_APP: path.join(home, 'opt-app'),
    HYPERNOVA_NODE_ROOT: path.join(home, 'nodes'),
    HYPERNOVA_NODE_PATH: path.join(home, 'rec', 'node-path'),
    HYPERNOVA_LAUNCHER: path.join(home, 'bin', 'hn'),
    HYPERNOVA_API_PORT: '5001',
    HYPERNOVA_LOCAL_PORT: '5002',
  }
  const m = openMachine(host, { env, tools: standInTools() })
  assert.equal(m.programDir, path.join(home, 'opt-app'))
  assert.equal(m.daemonDir, path.join(home, 'opt-app', 'daemon'))
  assert.equal(m.nodesDir, path.join(home, 'nodes'))
  assert.equal(m.nodeRecord, path.join(home, 'rec', 'node-path'))
  assert.equal(m.commandFile, path.join(home, 'bin', 'hn'))
  assert.equal(m.apiPort, 5001)
  assert.equal(m.localPort, 5002)

  const rel = openMachine(host, { env: { HOME: home, HYPERNOVA_APP: 'app', HYPERNOVA_NODE_ROOT: 'n', HYPERNOVA_NODE_PATH: 'p', HYPERNOVA_LAUNCHER: 'l' }, tools: standInTools() })
  assert.equal(rel.programDir, path.join(rel.stateDir, 'app'))
  assert.equal(rel.nodesDir, path.join(rel.stateDir, 'node'))
  assert.equal(rel.nodeRecord, path.join(rel.stateDir, 'node-path'))
  assert.equal(rel.commandFile, path.join(home, '.local/bin/hypernova'))
})

test('given fields win over everything', (t) => {
  const home = makeHome(t)
  const m = openMachine(standInHost(home), { env: { HOME: home }, tools: standInTools(), stateDir: path.join(home, 's'), daemonDir: '/x/daemon', uid: 7 })
  assert.equal(m.stateDir, path.join(home, 's'))
  assert.equal(m.programDir, path.join(home, 's', 'app'))
  assert.equal(m.daemonDir, '/x/daemon')
  assert.equal(m.uid, 7)
})

test('the carried variables reach the command file and the unit, in order', (t) => {
  const { m } = testMachine(t, { env: { HYPERNOVA_LAUNCHER: '/l/hn', HYPERNOVA_SUPPORT: 'yes', HYPERNOVA_LAN_PORT: '5003', OTHER: 'no' } })
  const unit = serviceUnitText(m, '/n/bin/node')
  const envLines = unit.split('\n').filter((l) => l.startsWith('Environment='))
  assert.deepEqual(envLines.slice(2), [
    'Environment="HYPERNOVA_SUPPORT=yes"',
    'Environment="HYPERNOVA_LAN_PORT=5003"',
    'Environment="HYPERNOVA_LAUNCHER=/l/hn"',
  ])
  const cmd = commandFileText(m, '/n/bin/node')
  assert.deepEqual(cmd.split('\n').filter((l) => l.startsWith('export ')), [
    "export HYPERNOVA_SUPPORT='yes'",
    "export HYPERNOVA_LAN_PORT='5003'",
    "export HYPERNOVA_LAUNCHER='/l/hn'",
  ])
  assert.ok(!unit.includes('OTHER') && !cmd.includes('OTHER'))
  assert.equal(CARRIED_VARS.length, 9)
})

test('wslFactsFrom', () => {
  const host = {
    wslFromKernel: (env: NodeJS.ProcessEnv) => (env.K ? { version: 2 as const } : null),
    runningInContainer: (env: NodeJS.ProcessEnv) => env.C === '1',
  }
  assert.equal(wslFactsFrom(host, {}), null)
  assert.deepEqual(wslFactsFrom(host, { K: '1', WSL_DISTRO_NAME: 'Debian' }, (p) => p === '/run/systemd/system'),
    { version: 2, systemdRunning: true, container: false, distroName: 'Debian' })
  assert.deepEqual(wslFactsFrom(host, { K: '1', C: '1', WSL_DISTRO_NAME: '' }, () => false),
    { version: 2, systemdRunning: false, container: true, distroName: null })
})

test('wslFactsFrom passes the kernel reader through', () => {
  let seen: (() => string) | undefined
  const host = { wslFromKernel: (_e: NodeJS.ProcessEnv, r?: () => string) => { seen = r; return { version: 1 as const } }, runningInContainer: () => false }
  const reader = () => '5.15.0-microsoft-standard'
  assert.equal(wslFactsFrom(host, {}, () => false, reader)?.version, 1)
  assert.equal(seen, reader)
})

test('realTools runs a /bin/sh script, captures output, writes stdin and reports exit codes', async (t) => {
  const home = makeHome(t)
  const script = path.join(home, 'echo.sh')
  fs.writeFileSync(script, '#!/bin/sh\nread line\necho "out:$line:$1:$FOO"\necho err >&2\nexit 3\n', { mode: 0o755 })
  const tools = realTools({ PATH: '/usr/bin:/bin' }, [])
  const r = await tools.exec('/bin/sh', [script, 'arg'], { stdin: 'hello\n', env: { FOO: 'bar', PATH: '/usr/bin:/bin' } })
  assert.equal(r.code, 3)
  assert.equal(r.stdout, 'out:hello:arg:bar\n')
  assert.equal(r.stderr, 'err\n')
  assert.equal(r.notFound, false)
})

test('realTools: a missing program resolves with notFound, never rejects', async (t) => {
  const home = makeHome(t)
  const r = await realTools({ PATH: home }, []).exec(path.join(home, 'nope'), [])
  assert.equal(r.code, null)
  assert.equal(r.notFound, true)
  assert.ok(r.stderr.length > 0)
})

test('realTools: a timeout kills the program', async (t) => {
  const home = makeHome(t)
  const script = path.join(home, 'slow.sh')
  fs.writeFileSync(script, 'sleep 5\n')
  const started = Date.now()
  const r = await realTools({ PATH: '/usr/bin:/bin' }, []).exec('/bin/sh', [script], { timeoutMs: 200 })
  assert.notEqual(r.code, 0)
  assert.ok(Date.now() - started < 4000)
})

test('realTools: locate looks in PATH then the system folders', (t) => {
  const home = makeHome(t)
  fs.mkdirSync(path.join(home, 'a'))
  fs.mkdirSync(path.join(home, 'b'))
  fs.writeFileSync(path.join(home, 'b', 'tool'), '')
  fs.writeFileSync(path.join(home, 'sys-tool'), '')
  const tools = realTools({ PATH: `${path.join(home, 'a')}:${path.join(home, 'b')}` }, [home])
  assert.equal(tools.locate('tool'), path.join(home, 'b', 'tool'))
  assert.equal(tools.locate('sys-tool'), path.join(home, 'sys-tool'))
  assert.equal(tools.locate('absent'), null)
})
