import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { execFileSync, spawnSync } from 'node:child_process'
import {
  SERVICE_NAME, commandFileText, installUserService, isOurCommandFile, lingerIsOn, removeUserService, servicePathValue,
  serviceUnitText, turnOnLingering, userManagerAnswers, userManagerEnv, userManagerReady, userServiceFacts, writeCommandFile, timing,
} from '../../src/cli/core/index.ts'
import { combine, systemdAnswers, testMachine } from './helpers.ts'

test('servicePathValue: node’s folder first, no folder twice', () => {
  assert.equal(servicePathValue({ home: '/home/ada' }, '/opt/node/bin/node'),
    '/opt/node/bin:/home/ada/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin')
  assert.equal(servicePathValue({ home: '/home/ada' }, '/usr/bin/node'),
    '/usr/bin:/home/ada/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/sbin:/bin')
})

test('serviceUnitText, line by line', () => {
  const text = serviceUnitText({ home: '/home/ada', daemonDir: '/home/ada/.local/share/hypernova/app/daemon', env: {} }, '/n/bin/node')
  assert.ok(text.endsWith('\n'))
  const lines = text.split('\n')
  assert.ok(lines[0].startsWith('#') && lines[0].includes('hypernova setup') && lines[0].includes('hypernova uninstall'))
  const rest = lines.filter((l) => !l.startsWith('#'))
  assert.deepEqual(rest, [
    '[Unit]',
    'Description=Hypernova, a control room for Claude Code',
    'After=network-online.target',
    'Wants=network-online.target',
    '',
    '[Service]',
    'Type=simple',
    'ExecStart="/n/bin/node" --disable-warning=ExperimentalWarning "/home/ada/.local/share/hypernova/app/daemon/src/main.ts"',
    'WorkingDirectory=/home/ada/.local/share/hypernova/app/daemon',
    'Environment="PATH=/n/bin:/home/ada/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"',
    'Environment="LANG=C.UTF-8"',
    'Restart=on-failure',
    'RestartSec=5',
    'KillMode=process',
    'StandardOutput=null',
    '',
    '[Install]',
    'WantedBy=default.target',
    '',
  ])
  // A comment right before KillMode and before StandardOutput.
  const at = (s: string) => lines.indexOf(s)
  assert.ok(lines[at('KillMode=process') - 1].startsWith('# '))
  assert.ok(lines[at('StandardOutput=null') - 1].startsWith('# '))
  assert.equal(lines.filter((l) => l.startsWith('#')).length, 3)
})

test('serviceUnitText escapes %, quotes and backslashes the systemd way', () => {
  const text = serviceUnitText({ home: '/h', daemonDir: '/opt/100%/da"emon', env: { HYPERNOVA_LOGS: 'C:\\x "y" 5%' } }, '/n%/bin/no"de')
  const lines = text.split('\n')
  assert.ok(lines.includes('ExecStart="/n%%/bin/no\\"de" --disable-warning=ExperimentalWarning "/opt/100%%/da\\"emon/src/main.ts"'))
  assert.ok(lines.includes('WorkingDirectory=/opt/100%%/da"emon'))
  assert.ok(lines.includes('Environment="HYPERNOVA_LOGS=C:\\\\x \\"y\\" 5%%"'))
  assert.ok(lines.includes('Environment="PATH=/n%%/bin:/h/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"'))
})

test('serviceUnitText writes only the carried variables that are set', () => {
  const text = serviceUnitText({ home: '/h', daemonDir: '/d', env: { HYPERNOVA_API_PORT: '1', HYPERNOVA_APP: '/a', SECRET: 's', HOME: '/h' } }, '/n/node')
  const envs = text.split('\n').filter((l) => l.startsWith('Environment='))
  assert.deepEqual(envs.slice(2), ['Environment="HYPERNOVA_API_PORT=1"', 'Environment="HYPERNOVA_APP=/a"'])
  assert.ok(!text.includes('SECRET'))
})

test('a carried variable set to the empty string writes no line, in the unit and the command file', () => {
  const env = { HYPERNOVA_SUPPORT: '', HYPERNOVA_API_PORT: '1', HYPERNOVA_APP: '', HYPERNOVA_LAUNCHER: '/l' }
  const unit = serviceUnitText({ home: '/h', daemonDir: '/d', env }, '/n/node')
  const envs = unit.split('\n').filter((l) => l.startsWith('Environment='))
  assert.deepEqual(envs.slice(2), ['Environment="HYPERNOVA_API_PORT=1"', 'Environment="HYPERNOVA_LAUNCHER=/l"'])
  assert.ok(!unit.includes('HYPERNOVA_SUPPORT'))
  assert.ok(!unit.includes('HYPERNOVA_APP'))
  assert.equal(unit, serviceUnitText({ home: '/h', daemonDir: '/d', env: { HYPERNOVA_API_PORT: '1', HYPERNOVA_LAUNCHER: '/l' } }, '/n/node'))
  const cmd = commandFileText({ daemonDir: '/d', env }, '/n/node')
  const exports = cmd.split('\n').filter((l) => l.startsWith('export '))
  assert.deepEqual(exports, ["export HYPERNOVA_API_PORT='1'", "export HYPERNOVA_LAUNCHER='/l'"])
  assert.equal(cmd, commandFileText({ daemonDir: '/d', env: { HYPERNOVA_API_PORT: '1', HYPERNOVA_LAUNCHER: '/l' } }, '/n/node'))
})

test('commandFileText is exact', () => {
  const text = commandFileText({ daemonDir: '/d/daemon', env: {} }, '/n/bin/node')
  assert.equal(text, [
    '#!/bin/sh',
    "# Hypernova's command (written by `hypernova setup`; `hypernova uninstall` removes it).",
    "N='/n/bin/node'",
    "C='/d/daemon/src/cli/hypernova.ts'",
    'if [ ! -x "$N" ] || [ ! -f "$C" ]; then',
    '  echo "hypernova: its files are gone. Install it again: curl -fsSL https://ljmerza.github.io/Hypernova/get.sh | bash" >&2',
    '  exit 1',
    'fi',
    'exec "$N" --disable-warning=ExperimentalWarning "$C" "$@"',
    '',
  ].join('\n'))
})

test('commandFileText single-quote escaping', () => {
  const text = commandFileText({ daemonDir: "/it's/daemon", env: { HYPERNOVA_SUPPORT: "a'b" } }, "/n'/node")
  const lines = text.split('\n')
  assert.equal(lines[2], "export HYPERNOVA_SUPPORT='a'\\''b'")
  assert.equal(lines[3], "N='/n'\\''/node'")
  assert.equal(lines[4], "C='/it'\\''s/daemon/src/cli/hypernova.ts'")
  // The shell reads them back as written.
  const out = execFileSync('/bin/sh', ['-c', `${lines[2]}\n${lines[3]}\nprintf '%s|%s' "$HYPERNOVA_SUPPORT" "$N"`], { encoding: 'utf8' })
  assert.equal(out, "a'b|/n'/node")
})

test('the command file, run with sh when its files are gone, says so and exits 1', (t) => {
  const { m, home } = testMachine(t)
  writeCommandFile(m, path.join(home, 'no-such-node'))
  assert.equal(fs.statSync(m.commandFile).mode & 0o777, 0o755)
  const r = spawnSync('/bin/sh', [m.commandFile, 'status'], { encoding: 'utf8', env: { PATH: '/usr/bin:/bin', HOME: home } })
  assert.equal(r.status, 1)
  assert.equal(r.stderr, 'hypernova: its files are gone. Install it again: curl -fsSL https://ljmerza.github.io/Hypernova/get.sh | bash\n')
})

test('the command file runs node with the command when its files are there', (t) => {
  const { m, home } = testMachine(t)
  const fakeNode = path.join(home, 'fakebin', 'node')
  fs.writeFileSync(fakeNode, '#!/bin/sh\nprintf "%s\\n" "$@"\n', { mode: 0o755 })
  fs.mkdirSync(path.join(m.daemonDir, 'src', 'cli'), { recursive: true })
  fs.writeFileSync(path.join(m.daemonDir, 'src', 'cli', 'hypernova.ts'), '')
  writeCommandFile(m, fakeNode)
  const r = spawnSync('/bin/sh', [m.commandFile, 'pair', '--no-wait'], { encoding: 'utf8', env: { PATH: '/usr/bin:/bin' } })
  assert.equal(r.status, 0)
  assert.deepEqual(r.stdout.trim().split('\n'), ['--disable-warning=ExperimentalWarning', path.join(m.daemonDir, 'src/cli/hypernova.ts'), 'pair', '--no-wait'])
})

test('writeCommandFile makes it 0755 even over an existing file', (t) => {
  const { m } = testMachine(t)
  fs.mkdirSync(path.dirname(m.commandFile), { recursive: true })
  fs.writeFileSync(m.commandFile, 'old', { mode: 0o600 })
  writeCommandFile(m, '/n/node')
  assert.equal(fs.statSync(m.commandFile).mode & 0o777, 0o755)
  assert.ok(isOurCommandFile(m.commandFile))
})

test('isOurCommandFile', (t) => {
  const { home } = testMachine(t)
  const p = path.join(home, 'cmd')
  assert.equal(isOurCommandFile(p), false)
  fs.writeFileSync(p, '#!/bin/sh\necho someone else\n')
  assert.equal(isOurCommandFile(p), false)
  fs.writeFileSync(p, "#!/bin/sh\n# Hypernova's command (written by `hypernova setup` in 0.20)\nexec x\n")
  assert.equal(isOurCommandFile(p), true)
  fs.writeFileSync(p, "# Hypernova's command (written by hypernova setup)\n")
  assert.equal(isOurCommandFile(p), false)
  fs.rmSync(p)
  fs.mkdirSync(p)
  assert.equal(isOurCommandFile(p), false)
})

test('userManagerEnv fills in what exists and keeps what is set', () => {
  const exists = (p: string) => p === '/run/user/1000' || p === '/run/user/1000/bus'
  assert.deepEqual(userManagerEnv({ env: { A: '1' }, uid: 1000 }, exists),
    { A: '1', XDG_RUNTIME_DIR: '/run/user/1000', DBUS_SESSION_BUS_ADDRESS: 'unix:path=/run/user/1000/bus' })
  assert.deepEqual(userManagerEnv({ env: { XDG_RUNTIME_DIR: '/x', DBUS_SESSION_BUS_ADDRESS: 'y' }, uid: 1000 }, exists),
    { XDG_RUNTIME_DIR: '/x', DBUS_SESSION_BUS_ADDRESS: 'y' })
  assert.deepEqual(userManagerEnv({ env: { XDG_RUNTIME_DIR: '/x' }, uid: 1000 }, (p) => p === '/x/bus'),
    { XDG_RUNTIME_DIR: '/x', DBUS_SESSION_BUS_ADDRESS: 'unix:path=/x/bus' })
  assert.deepEqual(userManagerEnv({ env: {}, uid: 1000 }, () => false), {})
  const env = { A: '1' }
  userManagerEnv({ env, uid: 1000 }, exists)
  assert.deepEqual(env, { A: '1' })
})

test('userManagerAnswers: no systemctl, answering, and not answering', async (t) => {
  const none = testMachine(t, { locate: [] })
  assert.deepEqual(await userManagerAnswers(none.m), { ok: false, why: 'This system has no systemd (a container?).' })
  assert.equal(none.tools.calls.length, 0)

  const up = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers() })
  assert.deepEqual(await userManagerAnswers(up.m), { ok: true, why: '' })
  const call = up.tools.calls[0]
  assert.equal(call.program, 'systemctl')
  assert.deepEqual(call.args, ['--user', 'show-environment'])
  assert.equal(call.opts?.timeoutMs, 30000)
  assert.ok(call.opts?.env)

  const down = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers({ managerUp: false }) })
  assert.deepEqual(await userManagerAnswers(down.m), { ok: false, why: 'Failed to connect to bus: No medium found' })

  const silent = testMachine(t, { locate: ['systemctl'], answer: (c) => (c.base === 'systemctl' ? { code: 1 } : undefined) })
  assert.deepEqual(await userManagerAnswers(silent.m), { ok: false, why: 'systemctl --user didn’t answer.' })
})

test('lingerIsOn', async (t) => {
  assert.equal(await lingerIsOn(testMachine(t, { locate: [] }).m), null)
  const on = testMachine(t, { locate: ['loginctl'], answer: systemdAnswers({ linger: 'yes' }) })
  assert.equal(await lingerIsOn(on.m), true)
  assert.deepEqual(on.tools.calls[0].args, ['show-user', 'ada', '--property=Linger', '--value'])
  assert.equal(await lingerIsOn(testMachine(t, { locate: ['loginctl'], answer: systemdAnswers({ linger: 'no' }) }).m), false)
  assert.equal(await lingerIsOn(testMachine(t, { locate: ['loginctl'], answer: (c) => (c.base === 'loginctl' ? { code: 1 } : undefined) }).m), null)
})

test('turnOnLingering’s four answers', async (t) => {
  assert.equal(await turnOnLingering(testMachine(t, { locate: [] }).m), 'no-loginctl')
  assert.equal(await turnOnLingering(testMachine(t, { locate: ['loginctl'], answer: systemdAnswers({ linger: 'yes' }) }).m), 'already-on')

  const self = testMachine(t, { locate: ['loginctl'], answer: systemdAnswers({ linger: 'no' }) })
  assert.equal(await turnOnLingering(self.m), 'turned-on')
  assert.deepEqual(self.tools.calls[1].args, ['enable-linger', 'ada'])

  const viaSudo = testMachine(t, { locate: ['loginctl', 'sudo'], answer: systemdAnswers({ linger: 'no', enableLinger: 1, sudoLinger: 0 }) })
  assert.equal(await turnOnLingering(viaSudo.m), 'turned-on')
  assert.deepEqual(viaSudo.tools.calls[2], { program: 'sudo', base: 'sudo', args: ['-n', 'loginctl', 'enable-linger', 'ada'], opts: { timeoutMs: 15000 } })

  const refused = testMachine(t, { locate: ['loginctl', 'sudo'], answer: systemdAnswers({ linger: 'no', enableLinger: 1, sudoLinger: 1 }) })
  assert.equal(await turnOnLingering(refused.m), 'needs-admin')

  const noSudo = testMachine(t, { locate: ['loginctl'], answer: systemdAnswers({ linger: 'no', enableLinger: 1 }) })
  assert.equal(await turnOnLingering(noSudo.m), 'needs-admin')
  assert.ok(!noSudo.tools.calls.some((c) => c.base === 'sudo'))
})

test('userManagerReady: no systemd at all', async (t) => {
  const { m, host, tools } = testMachine(t, { locate: ['loginctl'] })
  assert.deepEqual(await userManagerReady(m, host), { ok: false, why: 'This system has no systemd (a container?).', linger: 'no-loginctl' })
  assert.equal(tools.calls.length, 0)
})

test('userManagerReady waits for the manager once lingering starts it', async (t) => {
  const saved = timing.managerPollMs
  timing.managerPollMs = 10
  t.after(() => { timing.managerPollMs = saved })
  let asks = 0
  const { m, host } = testMachine(t, {
    locate: ['systemctl', 'loginctl'],
    answer: combine((c) => {
      if (c.base === 'systemctl' && c.args[1] === 'show-environment') return ++asks >= 3 ? { code: 0 } : { code: 1, stderr: 'no bus' }
      return undefined
    }, systemdAnswers({ linger: 'no' })),
  })
  assert.deepEqual(await userManagerReady(m, host, 2000), { ok: true, why: '', linger: 'turned-on' })
  assert.equal(asks, 3)
})

test('userManagerReady gives up at the deadline, and doesn’t wait when lingering was refused', async (t) => {
  const saved = timing.managerPollMs
  timing.managerPollMs = 10
  t.after(() => { timing.managerPollMs = saved })
  const never = testMachine(t, { locate: ['systemctl', 'loginctl'], answer: systemdAnswers({ managerUp: false, linger: 'yes' }) })
  const r = await userManagerReady(never.m, never.host, 100)
  assert.deepEqual(r, { ok: false, why: 'Failed to connect to bus: No medium found', linger: 'already-on' })
  assert.ok(never.tools.calls.filter((c) => c.args[1] === 'show-environment').length > 2)

  const refused = testMachine(t, { locate: ['systemctl', 'loginctl'], answer: systemdAnswers({ managerUp: false, linger: 'no', enableLinger: 1 }) })
  const r2 = await userManagerReady(refused.m, refused.host, 5000)
  assert.equal(r2.linger, 'needs-admin')
  assert.equal(r2.ok, false)
  assert.equal(refused.tools.calls.filter((c) => c.args[1] === 'show-environment').length, 1)
})

test('installUserService writes the unit and runs reload, enable, restart', async (t) => {
  const { m, tools } = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers() })
  await installUserService(m, '/n/bin/node')
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), serviceUnitText(m, '/n/bin/node'))
  assert.equal(fs.statSync(m.serviceFile).mode & 0o777, 0o644)
  assert.deepEqual(tools.calls.map((c) => c.args), [['--user', 'daemon-reload'], ['--user', 'enable', SERVICE_NAME], ['--user', 'restart', SERVICE_NAME]])
})

test('installUserService throws with systemctl’s own words', async (t) => {
  const { m } = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers({ failOn: 'enable', failText: 'Failed to enable unit: Access denied\n' }) })
  await assert.rejects(installUserService(m, '/n/node'), { message: 'systemctl --user enable hypernova.service: Failed to enable unit: Access denied' })
  const silent = testMachine(t, { locate: ['systemctl'], answer: (c) => (c.base === 'systemctl' ? (c.args[1] === 'restart' ? { code: 5 } : { code: 0 }) : undefined) })
  await assert.rejects(installUserService(silent.m, '/n/node'), { message: 'systemctl --user restart hypernova.service: exit 5' })
})

test('removeUserService: disable, remove, reload', async (t) => {
  const { m, tools } = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers() })
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, 'x')
  assert.deepEqual(await removeUserService(m), [])
  assert.equal(fs.existsSync(m.serviceFile), false)
  assert.deepEqual(tools.calls.map((c) => c.args.slice(1).join(' ')), ['show-environment', 'disable --now hypernova.service', 'daemon-reload'])
})

test('removeUserService notes a failing disable when the unit is there', async (t) => {
  const { m } = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers({ failOn: 'disable', failText: 'Access denied\n' }) })
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, 'x')
  assert.deepEqual(await removeUserService(m), ['systemctl --user disable --now hypernova.service: Access denied'])
  assert.equal(fs.existsSync(m.serviceFile), false)
  const absent = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers({ failOn: 'disable' }) })
  assert.deepEqual(await removeUserService(absent.m), [])
})

test('removeUserService without a manager just removes the file', async (t) => {
  const { m, tools } = testMachine(t, { locate: [] })
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, 'x')
  assert.deepEqual(await removeUserService(m), [])
  assert.equal(fs.existsSync(m.serviceFile), false)
  assert.equal(tools.calls.length, 0)
})

test('userServiceFacts', async (t) => {
  const { m } = testMachine(t, { locate: ['systemctl'], answer: systemdAnswers() })
  assert.deepEqual(await userServiceFacts(m), { installed: false, enabled: true, active: true, pid: 4321 })
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, 'x')
  assert.equal((await userServiceFacts(m)).installed, true)

  const stopped = testMachine(t, {
    locate: ['systemctl'],
    answer: (c) => {
      if (c.base !== 'systemctl') return undefined
      const w = c.args[1]
      if (w === 'is-enabled') return { code: 1, stdout: 'disabled\n' }
      if (w === 'is-active') return { code: 3, stdout: 'inactive\n' }
      if (w === 'show') return { stdout: '0\n' }
      return { code: 0 }
    },
  })
  assert.deepEqual(await userServiceFacts(stopped.m), { installed: false, enabled: false, active: false, pid: null })

  const noManager = testMachine(t, { locate: [] })
  fs.mkdirSync(noManager.m.serviceDir, { recursive: true })
  fs.writeFileSync(noManager.m.serviceFile, 'x')
  assert.deepEqual(await userServiceFacts(noManager.m), { installed: true, enabled: false, active: false, pid: null })
})
