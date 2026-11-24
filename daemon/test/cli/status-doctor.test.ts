import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { allChecks, cmdDoctor, cmdStatus, recordNodePath } from '../../src/cli/core/index.ts'
import { makeDaemonSource, writeFile } from './helpers.ts'
import { type Kit, type KitOptions, kit } from './setup-kit.ts'

const FULL_STATUS = {
  daemonVersion: '0.28.99',
  lan: { listenOn: 47323, ips: ['192.168.1.20', '10.0.0.5'] },
  claude: { version: '2.1.9', path: '/x/claude' },
  codex: { present: true, isOn: true, linked: true, release: '0.200.0', lower: '0.150.0', location: null, issue: null, identity: { loggedIn: true, variety: 'chatgpt', tier: 'plus' } },
  hooks: { installed: true },
  statusLine: { installed: true },
  shell: { installed: false, supported: true },
  devices: [{ id: 'a', name: 'Pixel' }, { id: 'b', name: 'iPad' }],
  sessions: [{ condition: 'busy', tty: true }, { condition: 'your_turn' }, { condition: 'resting', tty: 'x' }, { condition: 'busy' }],
  account: { condition: 'capped', content: 'Usage limit until 15:00' },
  apk: null,
}

function installService(k: Kit): void {
  writeFile(k.m.serviceFile, 'unit')
}

test('status, running', async (t) => {
  const k = await kit(t, { status: FULL_STATUS })
  installService(k)
  assert.equal(await cmdStatus(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.lines, [
    'Hypernova 0.28.99 on box',
    '  Daemon       running (pid 4321), hypernova.service active, starts at boot',
    `  Phone API    127.0.0.1:${k.m.apiPort}`,
    '  Local route  port 47323 on 192.168.1.20, 10.0.0.5',
    '  Claude Code  2.1.9, signed in (max)',
    '  Codex        0.200.0, on, signed in',
    '  Integration  hooks, status line',
    '  Devices      2 paired (Pixel, iPad)',
    '  Sessions     2 working, 1 need you, 1 idle; 2 in shared terminals',
    '  Account      limited: Usage limit until 15:00',
    '  Log          ~/.local/state/hypernova/daemon.log',
  ])
  assert.ok(!k.text().includes('example.invalid'))
})

test('status, running with little known', async (t) => {
  const k = await kit(t, { status: { lan: null, codex: null, sessions: [{ condition: 'launching' }], account: { condition: 'fine' } }, claude: 'absent' })
  assert.equal(await cmdStatus(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.lines, [
    'Hypernova on box',
    '  Daemon       running (pid 4321), no service installed',
    `  Phone API    127.0.0.1:${k.m.apiPort}`,
    '  Local route  off',
    '  Claude Code  not installed (hypernova setup)',
    '  Codex        not installed (optional: hypernova codex)',
    '  Integration  not installed (hypernova setup)',
    '  Devices      none yet (hypernova pair)',
    '  Sessions     1 open; 0 in shared terminals',
    '  Log          ~/.local/state/hypernova/daemon.log',
  ])
})

test('status: Codex’s other answers and a signed-out Claude Code', async (t) => {
  const codex = FULL_STATUS.codex
  const cases: [any, string][] = [
    [{ ...codex, present: false, release: '0.1.0' }, '0.1.0, too old: needs 0.150.0 (codex update)'],
    [{ ...codex, present: false, release: null }, '?, too old: needs 0.150.0 (codex update)'],
    [{ ...codex, isOn: false }, '0.200.0, off for Hypernova (hypernova codex on)'],
    [{ ...codex, identity: { loggedIn: false, variety: null, tier: null }, issue: 'app-server exited' }, '0.200.0, on, not signed in: codex login --device-auth; app-server exited'],
    [{ ...codex, identity: null }, '0.200.0, on'],
  ]
  for (const [cx, words] of cases) {
    const k = await kit(t, { status: { codex: cx }, login: { loggedIn: false } })
    await cmdStatus(k.m, k.host, {}, [])
    assert.ok(k.tools.lines.includes(`  Codex        ${words}`), k.text())
    assert.ok(k.tools.lines.includes('  Claude Code  2.1.7, not signed in: run claude once'), k.text())
  }
})

test('status, not running', async (t) => {
  const k = await kit(t, { daemon: false, systemd: { managerUp: true } , extra: (c) => {
    if (c.base !== 'systemctl') return undefined
    if (c.args[1] === 'is-active') return { code: 3, stdout: 'inactive\n' }
    if (c.args[1] === 'show') return { stdout: '0\n' }
    return undefined
  } })
  installService(k)
  assert.equal(await cmdStatus(k.m, k.host, {}, []), 1)
  const out = k.tools.lines
  assert.match(out[0], /^Hypernova on \S/)
  assert.deepEqual(out.slice(1), [
    '  Daemon       not running, hypernova.service stopped, starts at boot',
    '',
    '  Start it: systemctl --user start hypernova (or hypernova run). Why it stopped: hypernova logs',
  ])
})

test('status on a Mac uses the LaunchAgent', async (t) => {
  const k = await kit(t, { os: 'darwin', systemd: 'none', status: {} })
  await cmdStatus(k.m, k.host, {}, [])
  assert.equal(k.tools.lines[1], '  Daemon       running (pid 4242), the LaunchAgent active, starts when you log in')
  const down = await kit(t, { os: 'darwin', systemd: 'none', daemon: false })
  await cmdStatus(down.m, down.host, {}, [])
  assert.equal(down.tools.lines.at(-1), '  Start it: launchctl kickstart gui/501/dev.hypernova.daemon (or hypernova run). Why it stopped: hypernova logs')
})

test('status --json', async (t) => {
  const k = await kit(t, { status: FULL_STATUS })
  installService(k)
  assert.equal(await cmdStatus(k.m, k.host, { json: true }, []), 0)
  const j = JSON.parse(k.tools.lines.join('\n'))
  assert.deepEqual(j, {
    running: true,
    name: 'box',
    service: { installed: true, enabled: true, active: true, pid: 4321 },
    status: FULL_STATUS,
    claude: { path: path.join(k.home, '.local', 'bin', 'claude'), signedIn: true, plan: 'max' },
    logs: path.join(k.m.logDir, 'daemon.log'),
  })
  assert.equal(k.tools.lines.join('\n'), JSON.stringify(j, null, 2))
  assert.ok(!k.text().includes('example.invalid'))

  const down = await kit(t, { daemon: false, claude: 'absent' })
  assert.equal(await cmdStatus(down.m, down.host, { json: true }, []), 1)
  const dj = JSON.parse(down.tools.lines.join('\n'))
  assert.equal(dj.running, false)
  assert.equal(dj.name, null)
  assert.equal(dj.status, null)
  assert.equal(dj.claude, null)
})

// ------------------------------------------------------------------ doctor

/** A healthy install for the doctor to look at. */
async function healthy(t: Parameters<typeof kit>[0], o: KitOptions = {}): Promise<Kit> {
  const k = await kit(t, { status: { ...FULL_STATUS, shell: { installed: true, supported: true } }, hostOver: { isPublicIpv4: () => false }, ...o })
  recordNodePath(k.m, process.execPath)
  makeDaemonSource(k.m.programDir)
  fs.mkdirSync(path.join(k.m.daemonDir, 'node_modules', 'node-pty'), { recursive: true })
  installService(k)
  writeFile(path.join(k.m.logDir, 'daemon.log'), 'started\n')
  return k
}

const loopbackOnly = () => ['127.0.0.1']

test('doctor: everything working', async (t) => {
  const k = await healthy(t)
  const code = await cmdDoctor(k.m, k.host, {}, [], { listenersOn: loopbackOnly })
  assert.equal(code, 0, k.text())
  const cpu = process.arch
  const goodCpu = cpu === 'x64' || cpu === 'arm64'
  const expected = [
    'Hypernova doctor',
    `  ${goodCpu ? '✓' : '!'} Linux on ${cpu}`,
    ...(goodCpu ? [] : ['      Hypernova is built and tested on x86_64 and arm64 only.']),
    `  ✓ Node.js v24.22.2 (${process.execPath})`,
    '  ✓ The daemon in ~/.local/share/hypernova/app/daemon',
    '  ✓ Shared terminals: node-pty works',
    '  ✓ hypernova.service running (pid 4321), starts at boot',
    '  ✓ Lingering on: runs with nobody logged in',
    `  ✓ Daemon answering as “box” on 127.0.0.1:${k.m.apiPort} (phone API) and :${k.m.localPort} (local)`,
    '  ✓ Phone API and local API on loopback only',
    '  ✓ Local network route on port 47323, device certificates required',
    '  ✓ Claude Code 2.1.7 (~/.local/bin/claude)',
    '  ✓ Claude Code signed in (max)',
    '  ✓ Claude Code’s SDK 0.2.1 in the daemon’s packages',
    '  ✓ Hooks and the status line in Claude Code’s settings',
    '  ✓ `claude` in your shell starts a shared terminal',
    '  ✓ Codex 0.200.0, on for Hypernova',
    '  ✓ Codex signed in (ChatGPT Plus)',
    '  · Log: ~/.local/state/hypernova/daemon.log',
    '',
    goodCpu ? 'All good.' : 'Working; 1 thing worth a look.',
  ]
  assert.deepEqual(k.tools.lines, expected)
  assert.ok(k.d!.requests.some((r) => r.url === '/local/status?fresh=1'))
})

test('doctor --json: the rows, and nothing secret', async (t) => {
  const k = await healthy(t)
  writeFile(path.join(k.m.stateDir, 'admin-token'), 'tok-secret-doctor\n')
  const code = await cmdDoctor(k.m, k.host, { json: true }, [], { listenersOn: loopbackOnly })
  assert.equal(code, 0)
  const rows = JSON.parse(k.tools.lines.join('\n'))
  assert.deepEqual(rows.map((r: any) => r.name), ['system', 'node', 'daemon', 'pty', 'service', 'linger', 'health', 'exposure', 'lan', 'claude', 'login', 'sdk', 'integration', 'shell', 'codex', 'codex-login', 'logs'])
  assert.ok(!k.text().includes('tok-secret-doctor'))
  assert.ok(!k.text().includes('example.invalid'))
})

test('doctor: nothing installed and nothing running', async (t) => {
  const k = await kit(t, { daemon: false, claude: 'absent', locate: ['g++', 'systemctl', 'loginctl'], systemd: { linger: 'no' } })
  const code = await cmdDoctor(k.m, k.host, { json: true }, [], { listenersOn: () => [] })
  assert.equal(code, 1)
  const rows = JSON.parse(k.tools.lines.join('\n'))
  const by = (n: string) => rows.find((r: any) => r.name === n)
  assert.deepEqual(by('node'), { name: 'node', mark: 'fail', text: 'No Node.js recorded for the service.', fix: 'Run hypernova setup (it downloads Node.js 24 from nodejs.org).' })
  assert.deepEqual(by('daemon'), { name: 'daemon', mark: 'fail', text: 'The daemon isn’t installed.', fix: 'Run scripts/install-linux.sh, or hypernova setup from the repository.' })
  assert.deepEqual(by('build'), { name: 'build', mark: 'warn', text: 'Missing build tools: make, python3 (the terminal module is built from source on Linux).', fix: 'sudo apt-get install -y build-essential python3' })
  assert.deepEqual(by('openssl'), { name: 'openssl', mark: 'warn', text: 'No openssl: the local network route has no certificates.', fix: 'sudo apt-get install -y openssl' })
  assert.deepEqual(by('service'), { name: 'service', mark: 'fail', text: 'hypernova.service isn’t installed.', fix: 'Run hypernova setup.' })
  assert.deepEqual(by('linger'), { name: 'linger', mark: 'warn', text: 'Lingering is off: the service stops when you log out and waits for a login after a reboot.', fix: 'sudo loginctl enable-linger ada' })
  assert.deepEqual(by('health'), { name: 'health', mark: 'fail', text: `The daemon doesn’t answer on 127.0.0.1:${k.m.apiPort} and :${k.m.localPort}.`, fix: 'hypernova logs shows why; systemctl --user restart hypernova starts it again.' })
  assert.equal(by('exposure'), undefined)
  assert.equal(by('lan'), undefined)
  assert.equal(by('claude').mark, 'fail')
  assert.equal(by('claude').text, 'Claude Code isn’t installed, and neither is Codex: there’s no agent to work with.')
  assert.equal(by('sdk'), undefined)
  assert.equal(by('integration'), undefined)
  assert.equal(by('codex'), undefined)
  assert.deepEqual(rows.at(-1), { name: 'logs', mark: 'info', text: 'Log: ~/.local/state/hypernova/daemon.log (not written yet)' })

  const k2 = await kit(t, { daemon: false, claude: 'absent', locate: ['g++', 'systemctl', 'loginctl'], systemd: { linger: 'no' } })
  assert.equal(await cmdDoctor(k2.m, k2.host, {}, [], { listenersOn: () => [] }), 1)
  assert.match(k2.tools.lines.at(-1)!, /^\d+ problems to fix, \d+ worth a look\.$/)
})

test('doctor: an old Node.js, a broken terminal module, a stopped service', async (t) => {
  const k = await healthy(t, {
    extra: (c) => {
      if (c.args[0] === '--version' && c.base !== 'claude') return { stdout: 'v24.1.0\n' }
      if (c.args[0] === '-e') return { code: 1, stderr: 'Error: Cannot find module\n  at x' }
      if (c.base === 'systemctl' && c.args[1] === 'is-active') return { code: 3, stdout: 'failed\n' }
      return undefined
    },
  })
  const rows = await allChecks(k.m, k.host, { listenersOn: loopbackOnly })
  const by = (n: string) => rows.find((r) => r.name === n)!
  assert.deepEqual(by('node'), { name: 'node', mark: 'fail', text: 'Node.js v24.1.0 is too old or lacks the October 2026 security fixes: Hypernova needs 24.22.1 or newer.', fix: 'Run hypernova setup: it downloads the newest Node.js 24 into Hypernova’s own folder.' })
  assert.deepEqual(by('pty'), { name: 'pty', mark: 'fail', text: 'Shared terminals can’t start: node-pty doesn’t load (Error: Cannot find module at x).', fix: 'Run hypernova setup to build it again.' })
  assert.deepEqual(by('service'), { name: 'service', mark: 'fail', text: 'hypernova.service isn’t running.', fix: 'systemctl --user restart hypernova, then hypernova logs to see why it stopped.' })
})

test('doctor: a disabled service, no manager, and root', async (t) => {
  const k = await healthy(t, { extra: (c) => (c.base === 'systemctl' && c.args[1] === 'is-enabled' ? { code: 1, stdout: 'disabled\n' } : undefined) })
  k.m.uid = 0
  const rows = await allChecks(k.m, k.host, { listenersOn: loopbackOnly })
  const by = (n: string) => rows.find((r) => r.name === n)!
  assert.deepEqual(by('service'), { name: 'service', mark: 'warn', text: 'hypernova.service running (pid 4321), but not enabled at boot', fix: 'systemctl --user enable hypernova' })
  assert.equal(by('user').mark, 'warn')
  assert.ok(by('user').text.startsWith('Running as root:'))

  const none = await healthy(t, { systemd: 'none', locate: ['make', 'g++', 'python3', 'openssl'] })
  const rows2 = await allChecks(none.m, none.host, { listenersOn: loopbackOnly })
  assert.deepEqual(rows2.find((r) => r.name === 'service'), {
    name: 'service', mark: 'warn', text: 'No systemd user service here: This system has no systemd (a container?).',
    fix: 'Start the daemon yourself with hypernova run (a container’s command does), or log in as this user directly (ssh) so systemd starts your user manager.',
  })
  assert.equal(rows2.find((r) => r.name === 'linger'), undefined)
})

test('doctor: exposure on all addresses', async (t) => {
  const k = await healthy(t)
  const code = await cmdDoctor(k.m, k.host, { json: true }, [], { listenersOn: (port) => (port === k.m.apiPort ? ['0.0.0.0', '127.0.0.1'] : ['::', '::1', '::ffff:127.0.0.1']) })
  assert.equal(code, 1)
  const rows = JSON.parse(k.tools.lines.join('\n'))
  assert.deepEqual(rows.find((r: any) => r.name === 'exposure'), {
    name: 'exposure', mark: 'fail',
    text: `Something listens on 0.0.0.0:${k.m.apiPort}, [::]:${k.m.localPort}: Hypernova’s ports must be on loopback only.`,
    fix: 'Another program (a proxy, a port forward) exposes them. Stop it; the phone reaches the daemon through the local network route.',
  })
})

test('doctor: with no kernel tables it tries this machine’s own addresses', async (t) => {
  const k = await healthy(t)
  const rows = await allChecks(k.m, k.host, { listenersOn: () => null })
  // The stand-in daemon listens on 127.0.0.1 only.
  assert.deepEqual(rows.find((r) => r.name === 'exposure'), { name: 'exposure', mark: 'ok', text: 'Phone API and local API on loopback only' })
})

test('doctor: Codex alone', async (t) => {
  const codex = { ...FULL_STATUS.codex, identity: { loggedIn: false, variety: null, tier: null } }
  const k = await healthy(t, { claude: 'absent', status: { ...FULL_STATUS, codex } })
  const rows = await allChecks(k.m, k.host, { listenersOn: loopbackOnly })
  const names = rows.map((r) => r.name)
  assert.deepEqual(rows.find((r) => r.name === 'claude'), { name: 'claude', mark: 'info', text: 'Claude Code isn’t installed: Hypernova works with Codex here.', fix: 'To add it: hypernova setup (Anthropic’s installer)' })
  assert.ok(!names.includes('integration') && !names.includes('shell') && !names.includes('login'))
  assert.equal(rows.find((r) => r.name === 'codex-login')!.mark, 'fail')
  assert.ok(names.includes('sdk'))
})

test('doctor: Claude Code that doesn’t run, or isn’t signed in; hooks missing; shells', async (t) => {
  const broken = await healthy(t, { claudeVersion: null })
  const r1 = await allChecks(broken.m, broken.host, { listenersOn: loopbackOnly })
  assert.deepEqual(r1.find((r) => r.name === 'claude'), { name: 'claude', mark: 'fail', text: 'Claude Code at ~/.local/bin/claude doesn’t run.', fix: 'Install it again: curl -fsSL https://claude.ai/install.sh | bash' })
  assert.equal(r1.find((r) => r.name === 'login'), undefined)

  const out = await healthy(t, { login: { loggedIn: false }, status: { ...FULL_STATUS, hooks: { installed: false }, shell: { installed: false, supported: true } } })
  const r2 = await allChecks(out.m, out.host, { listenersOn: loopbackOnly })
  assert.deepEqual(r2.find((r) => r.name === 'login'), { name: 'login', mark: 'fail', text: 'Claude Code isn’t signed in.', fix: 'Run claude once on this server and follow its sign-in.' })
  assert.deepEqual(r2.find((r) => r.name === 'integration'), { name: 'integration', mark: 'fail', text: 'Claude Code’s hooks aren’t installed: the phone won’t see approvals.', fix: 'hypernova setup' })
  assert.deepEqual(r2.find((r) => r.name === 'shell'), { name: 'shell', mark: 'warn', text: 'The `claude` shell function isn’t installed: sessions typed in a terminal aren’t shared with the phone.', fix: 'hypernova setup' })

  const fish = await healthy(t, { status: { ...FULL_STATUS, shell: { installed: false, supported: false } }, hostOver: { isPublicIpv4: () => false, sdkInfo: () => ({ installed: false, version: null }) } })
  const r3 = await allChecks(fish.m, fish.host, { listenersOn: loopbackOnly })
  assert.deepEqual(r3.find((r) => r.name === 'shell'), { name: 'shell', mark: 'info', text: 'Your login shell isn’t bash or zsh: `claude` stays plain (phone sessions still share their terminals).' })
  assert.equal(r3.find((r) => r.name === 'sdk')!.mark, 'warn')
})

test('doctor: the local route off, and on with a public address', async (t) => {
  const off = await healthy(t, { status: { ...FULL_STATUS, lan: null } })
  const r1 = await allChecks(off.m, off.host, { listenersOn: loopbackOnly })
  assert.deepEqual(r1.find((r) => r.name === 'lan'), { name: 'lan', mark: 'warn', text: 'Local network route off: it is the phone’s only way in, so no phone can reach this server.', fix: 'hypernova lan on   (only on a network you trust)' })

  const own = Object.values(os.networkInterfaces()).flat().filter((a) => a && a.family === 'IPv4' && !a.internal).map((a) => a!.address)
  const pub = await healthy(t, { hostOver: { isPublicIpv4: () => true } })
  const r2 = await allChecks(pub.m, pub.host, { listenersOn: loopbackOnly })
  const lan = r2.find((r) => r.name === 'lan')!
  if (own.length) {
    assert.equal(lan.mark, 'warn')
    assert.equal(lan.text, `Local network route on port 47323 (${own.join(', ')}), device certificates required`)
    assert.equal(lan.fix, `This server has a public address (${own.join(', ')}): turn the local route off unless the phone shares its network:\n  hypernova lan off`)
  } else {
    assert.equal(lan.mark, 'ok')
  }
})

test('doctor under WSL', async (t) => {
  const wsl = { version: 2 as const, systemdRunning: false, container: false, distroName: 'Ubuntu' }
  const k = await healthy(t, { given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'nat' }, systemd: { managerUp: false } })
  const rows = await allChecks(k.m, k.host, { listenersOn: loopbackOnly })
  const names = rows.map((r) => r.name)
  assert.deepEqual(names.slice(0, 4), ['system', 'wsl', 'wsl-systemd', 'wsl-awake'])
  assert.equal(names.at(-2), 'wsl-network')
  assert.equal(rows.find((r) => r.name === 'service')!.fix, 'Turn on systemd for WSL (above), then hypernova setup. Until then: hypernova run, in a terminal you keep open.')
  assert.deepEqual(rows.find((r) => r.name === 'lan'), { name: 'lan', mark: 'warn', text: 'Local network route on port 47323, but behind WSL’s NAT network no phone can reach it', fix: 'hypernova lan off   (or mirrored networking, below)' })
})

test('doctor on a Mac', async (t) => {
  const k = await healthy(t, { os: 'darwin', systemd: 'none', extra: (c) => (c.base === 'xcode-select' ? { code: 2 } : undefined) })
  const rows = await allChecks(k.m, k.host, { listenersOn: loopbackOnly })
  const by = (n: string) => rows.find((r) => r.name === n)
  assert.ok(by('system')!.text.startsWith('macOS on '))
  if (!fs.existsSync('/opt/homebrew/bin/git') && !fs.existsSync('/usr/local/bin/git')) assert.equal(by('xcode')!.mark, 'warn')
  assert.deepEqual(by('service'), { name: 'service', mark: 'ok', text: 'the LaunchAgent running (pid 4242), starts when you log in' })
  assert.equal(by('autostart')!.mark, 'info')
  assert.equal(by('health')!.fix, undefined)
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl' || c.base === 'launchctl'))

  const noScreen = await healthy(t, { os: 'darwin', systemd: 'none', macOver: { screenSession: async () => ({ ok: false, why: 'at the login window' }) } })
  const rows2 = await allChecks(noScreen.m, noScreen.host, { listenersOn: loopbackOnly })
  assert.equal(rows2.find((r) => r.name === 'service')!.text, 'Nobody is logged in at this Mac’s screen, so the service has no session to run in: at the login window')

  const stopped = await healthy(t, { os: 'darwin', systemd: 'none', daemon: false, macOver: { state: async () => ({ installed: true, enabled: false, active: false, pid: null }) } })
  const rows3 = await allChecks(stopped.m, stopped.host, { listenersOn: loopbackOnly })
  assert.deepEqual(rows3.find((r) => r.name === 'service'), { name: 'service', mark: 'fail', text: 'the LaunchAgent isn’t running.', fix: 'launchctl kickstart -k gui/501/dev.hypernova.daemon, or hypernova setup; hypernova logs and ~/.local/state/hypernova/launchd.err say why it stopped.' })
  assert.equal(rows3.find((r) => r.name === 'health')!.fix, 'hypernova logs shows why; launchctl kickstart -k gui/501/dev.hypernova.daemon starts it again.')
})
