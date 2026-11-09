import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { cmdSetup, commandFileText, isOurCommandFile, serviceUnitText } from '../../src/cli/core/index.ts'
import { kit } from './setup-kit.ts'

function noSignIn(calls: { base: string; args: string[] }[]): void {
  for (const c of calls) {
    if (c.base !== 'claude') continue
    assert.ok(!c.args.some((a) => /login|setup-token|signin|sign-in/i.test(a)), `claude ${c.args.join(' ')}`)
  }
}

test('setup end to end on Linux', async (t) => {
  const k = await kit(t, { status: { codex: null } })
  const { m, host, tools } = k
  m.env.PATH = `${path.join(k.home, '.local', 'bin')}:${m.env.PATH}`
  const code = await cmdSetup(m, host, { from: k.repo }, [])
  const out = tools.lines
  assert.equal(code, 0, k.text())
  assert.match(out[0], /^Hypernova setup on ada@\S/)
  assert.equal(out[1], '')
  const expected = [
    `  ✓ Node.js v24.22.2 · ${process.execPath}`,
    '  → Installing the daemon’s packages and building its terminal module (a minute or two)…',
    '  ✓ The daemon installed in ~/.local/share/hypernova/app/daemon · shared terminals ready (terminal module built)',
    '  ✓ The hypernova command · ~/.local/bin/hypernova',
    '  ✓ Claude Code 2.1.7 · ~/.local/bin/claude',
    '  ✓ Sessions run in claude agents (Claude Code’s background sessions). To turn it off: Settings → Agents & providers in the app.',
    '  ✓ The service: hypernova.service, running, starts at boot with nobody logged in',
    '  ✓ Hooks and the status line in Claude Code’s settings; the claude function in ~/.bashrc',
    '  · Codex isn’t installed (optional).',
    "      For Codex: npm i -g @openai/codex   (needs Node.js and npm; or Codex's own build from its GitHub releases, in ~/.local/bin)",
    '      codex login --device-auth',
    '      hypernova codex on',
    '',
    'Done. Next:',
    '  1. Pair your phone: hypernova pair',
    '  2. Check everything: hypernova doctor',
  ]
  assert.deepEqual(out.slice(2), expected)
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), serviceUnitText(m, process.execPath))
  assert.equal(fs.readFileSync(m.commandFile, 'utf8'), commandFileText(m, process.execPath))
  assert.ok(isOurCommandFile(m.commandFile))
  assert.equal(fs.readFileSync(m.nodeRecord, 'utf8'), process.execPath + '\n')
  assert.deepEqual(JSON.parse(fs.readFileSync(path.join(m.stateDir, 'settings.json'), 'utf8')), { claudeAgents: true })
  const posts = k.d!.requests.filter((r) => r.method === 'POST').map((r) => [r.url, r.body])
  assert.deepEqual(posts, [['/local/settings', { claudeAgents: true }], ['/local/integration/install', undefined]])
  const sys = tools.calls.filter((c) => c.base === 'systemctl').map((c) => c.args.slice(1).join(' '))
  assert.deepEqual(sys, ['show-environment', 'daemon-reload', 'enable hypernova.service', 'restart hypernova.service'])
  noSignIn(tools.calls)
})

test('setup: the command not on PATH yet (Linux words)', async (t) => {
  const k = await kit(t, { env: { PATH: '/usr/bin:/bin' } })
  await cmdSetup(k.m, k.host, { from: k.repo }, [])
  const i = k.tools.lines.indexOf('  ! The hypernova command · ~/.local/bin/hypernova')
  assert.ok(i > 0, k.text())
  assert.equal(k.tools.lines[i + 1], '      Not on your PATH yet: log in again (Ubuntu adds ~/.local/bin at login), or run it by its full path.')
})

test('setup: no systemd at all', async (t) => {
  const k = await kit(t, { systemd: 'none', env: { PATH: '' } })
  k.m.env.PATH = `${path.join(k.home, '.local', 'bin')}:/usr/bin`
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0)
  const text = k.text()
  assert.ok(text.includes('  ! No systemd user service here: This system has no systemd (a container?).\n      Start the daemon with: hypernova run   (a container’s command does this)'), text)
  assert.ok(text.includes('  ✓ The hypernova command'))
  assert.ok(!fs.existsSync(k.m.serviceFile))
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl' || c.base === 'loginctl'))
})

test('setup: a user manager that doesn’t start', async (t) => {
  const k = await kit(t, { systemd: { managerUp: false, linger: 'no', enableLinger: 1 }, locate: ['make', 'g++', 'python3', 'npm', 'systemctl', 'loginctl'] })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0)
  assert.ok(k.text().includes('  ! systemd’s user manager isn’t running for ada: Failed to connect to bus: No medium found\n      Turn on lingering, which starts it: sudo loginctl enable-linger ada\n      or log in as ada over ssh; then run hypernova setup again.'), k.text())
  assert.ok(!fs.existsSync(k.m.serviceFile))
})

test('setup: a refused linger', async (t) => {
  const k = await kit(t, { systemd: { linger: 'no', enableLinger: 1, sudoLinger: 1 }, locate: ['make', 'g++', 'python3', 'npm', 'systemctl', 'loginctl', 'sudo'] })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0)
  const text = k.text()
  assert.ok(text.includes('  ! Lingering is off: the service would stop when you log out.\n      Turn it on: sudo loginctl enable-linger ada'), text)
  assert.ok(text.includes('  ✓ The service: hypernova.service, running, starts at boot\n'))
  assert.ok(!text.includes('with nobody logged in'))
})

test('setup: a service that never answers', async (t) => {
  const k = await kit(t, { daemon: false })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 1)
  const text = k.text()
  assert.ok(text.includes('  ✗ hypernova.service started but doesn’t answer.\n      hypernova logs shows why.'), text)
  assert.ok(text.includes('Setup finished with problems (above). Then:'))
  // With the daemon down the integration ran through the daemon's own file.
  assert.ok(text.includes('  ✓ Hooks and the status line in Claude Code’s settings; the claude function in ~/.bashrc'))
  assert.ok(k.tools.calls.some((c) => c.args.some((a) => a.endsWith(path.join('src', 'cli', 'integration.ts')))))
})

test('setup: installing the service fails with systemctl’s words', async (t) => {
  const k = await kit(t, { systemd: { failOn: 'enable', failText: 'Unit file is masked.' } })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 1)
  assert.ok(k.text().includes('  ✗ The service couldn’t be installed.\n      systemctl --user enable hypernova.service: Unit file is masked.'), k.text())
})

test('setup: WSL without systemd leaves systemd alone', async (t) => {
  const k = await kit(t, { given: { wsl: { version: 2, systemdRunning: false, container: false, distroName: 'Ubuntu-24.04' } } })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0)
  const text = k.text()
  assert.ok(text.includes('  ! WSL doesn’t run systemd here, so there’s no service yet: Hypernova would stop with the terminal it runs in.\n      Turn it on: add these two lines to /etc/wsl.conf (sudo nano /etc/wsl.conf)\n        [boot]\n        systemd=true\n      then in PowerShell on Windows: wsl --shutdown, open Ubuntu-24.04 again and run hypernova setup.\n      (https://learn.microsoft.com/windows/wsl/systemd)\n      Until then: hypernova run, in a terminal you keep open.'), text)
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl' || c.base === 'loginctl'))
  assert.ok(text.includes('  1. Keep WSL running for the phone: instanceIdleTimeout=-1 under [general] in %UserProfile%\\.wslconfig on Windows (docs/INSTALL.md, “Windows (experimental)”).'))
  assert.ok(text.includes('  2. Pair your phone: hypernova pair (WSL keeps this PC off the Wi‑Fi unless its networking is mirrored)'))
})

test('setup on a Mac with a screen session', async (t) => {
  const k = await kit(t, { os: 'darwin', systemd: 'none', env: { PATH: '/usr/bin' } })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0, k.text())
  const text = k.text()
  assert.deepEqual(k.host.record.mac.installs, [process.execPath])
  assert.ok(text.includes('  ✓ The service: the LaunchAgent, running, starts when you log in'))
  assert.ok(text.includes('  ! The hypernova command · ~/.local/bin/hypernova\n      Not on your PATH yet: open a new terminal (the block setup adds to ~/.zshrc puts ~/.local/bin there; with another shell, add it yourself), or run it by its full path.'))
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl' || c.base === 'launchctl'))
})

test('setup on a Mac without a screen session', async (t) => {
  const k = await kit(t, { os: 'darwin', systemd: 'none', macOver: { screenSession: async () => ({ ok: false, why: 'nobody is logged in at the console' }) } })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 0)
  assert.deepEqual(k.host.record.mac.installs, [])
  assert.ok(k.text().includes('  ! Nobody is logged in at this Mac’s screen, so there’s no service yet: nobody is logged in at the console\n      Log in at the screen (System Settings → Users & Groups → Automatic login, for a Mac that should come back by itself after a restart), then run hypernova setup again.\n      Until then: hypernova run, in a terminal you keep open.'), k.text())
})

test('setup on a Mac: install throws, or the agent never answers', async (t) => {
  const k = await kit(t, { os: 'darwin', systemd: 'none', macOver: { install: async () => { throw new Error('Load failed: 5: Input/output error') } } })
  assert.equal(await cmdSetup(k.m, k.host, { from: k.repo }, []), 1)
  assert.ok(k.text().includes('  ✗ The service couldn’t be installed.\n      Load failed: 5: Input/output error\n      If macOS turned it off: System Settings → General → Login Items & Extensions, under Allow in the Background. Over ssh, run hypernova setup in a terminal at the screen instead.'), k.text())

  const quiet = await kit(t, { os: 'darwin', systemd: 'none', daemon: false })
  assert.equal(await cmdSetup(quiet.m, quiet.host, { from: quiet.repo }, []), 1)
  assert.ok(quiet.text().includes('  ✗ the LaunchAgent started but doesn’t answer.\n      hypernova logs shows why, and ~/.local/state/hypernova/launchd.err what the daemon couldn’t log.'), quiet.text())
})

test('setup: no Node.js to be had stops at once', async (t) => {
  const k = await kit(t, { env: { HYPERNOVA_NODE_DIST: 'http://127.0.0.1:1' }, extra: (c) => (c.args[0] === '--version' && c.base !== 'claude' ? { stdout: 'v22.1.0\n' } : undefined) })
  const code = await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(code, 1)
  const out = k.tools.lines
  assert.equal(out[2], '  ✗ Node.js 24 isn’t available.')
  assert.match(out[3], /^ {6}Couldn’t read Node.js’s release list \(.*\)\. Check this server’s internet connection\.$/)
  assert.equal(out.length, 4)
})

test('setup: the daemon can’t be installed stops at once', async (t) => {
  const k = await kit(t)
  const code = await cmdSetup(k.m, k.host, { from: path.join(k.home, 'empty') }, [])
  assert.equal(code, 1)
  assert.deepEqual(k.tools.lines.slice(3), ['  ✗ The daemon couldn’t be installed.', `      ${path.join(k.home, 'empty')} doesn’t hold Hypernova’s daemon (no daemon/package.json there).`])
  assert.ok(!fs.existsSync(k.m.commandFile))
})

test('setup: Claude Code skipped, installed, or failing to install', async (t) => {
  const skipped = await kit(t, { claude: 'absent' })
  assert.equal(await cmdSetup(skipped.m, skipped.host, { from: skipped.repo, 'no-claude': true }, []), 0)
  assert.ok(skipped.text().includes('  ! Claude Code isn’t installed (skipped).\n      curl -fsSL https://claude.ai/install.sh | bash'))
  assert.ok(!skipped.tools.calls.some((c) => c.base === 'bash'))

  const installs = await kit(t, { claude: 'installs', locate: ['make', 'g++', 'python3', 'npm', 'systemctl', 'loginctl', 'curl'] })
  assert.equal(await cmdSetup(installs.m, installs.host, { from: installs.repo }, []), 0)
  const text = installs.text()
  assert.ok(text.includes('  → Installing Claude Code with Anthropic’s installer (claude.ai/install.sh)…\n  ✓ Claude Code 2.1.7 · ~/.local/bin/claude'), text)
  noSignIn(installs.tools.calls)

  const fails = await kit(t, { claude: 'absent', locate: ['make', 'g++', 'python3', 'npm', 'systemctl', 'loginctl', 'curl'], status: { codex: null } })
  assert.equal(await cmdSetup(fails.m, fails.host, { from: fails.repo }, []), 1)
  const ft = fails.text()
  assert.ok(ft.includes('  ✗ Claude Code couldn’t be installed.\n      Claude Code’s installer stopped (exit 1). Run it yourself to see why: curl -fsSL https://claude.ai/install.sh | bash'), ft)
  assert.ok(ft.includes('  ! Neither Claude Code nor Codex is installed.\n      For Codex: npm i -g @openai/codex'))
  assert.ok(ft.includes('Setup finished with problems (above). Then:'))
})

test('setup: a missing Claude Code version closes up the space', async (t) => {
  const k = await kit(t, { claudeVersion: null })
  await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.ok(k.tools.lines.includes('  ✓ Claude Code · ~/.local/bin/claude'), k.text())
})

test('setup: --no-service and --no-integration', async (t) => {
  const k = await kit(t)
  assert.equal(await cmdSetup(k.m, k.host, { from: k.repo, 'no-service': true, 'no-integration': true }, []), 0)
  const text = k.text()
  assert.ok(text.includes('  · The service: skipped (--no-service).'))
  assert.ok(text.includes('  · The integration: left for the first start (--no-integration).'))
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl'))
  assert.ok(!k.d!.requests.some((r) => r.url.startsWith('/local/integration')))
  // The daemon was already running, so the setting still went to it.
  assert.ok(k.d!.requests.some((r) => r.url === '/local/settings'))
})

test('setup: settings.json with claudeAgents already set is kept, and nothing is posted', async (t) => {
  const k = await kit(t)
  fs.mkdirSync(k.m.stateDir, { recursive: true })
  fs.writeFileSync(path.join(k.m.stateDir, 'settings.json'), '{"claudeAgents":false}')
  await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.equal(fs.readFileSync(path.join(k.m.stateDir, 'settings.json'), 'utf8'), '{"claudeAgents":false}')
  assert.ok(!k.text().includes('Sessions run in claude agents'))
  assert.ok(!k.d!.requests.some((r) => r.url === '/local/settings'))
})

test('setup: the integration with an unsupported shell, hooks missing, and failing', async (t) => {
  const k = await kit(t)
  k.d!.integration = { hooks: { installed: false }, statusLine: { installed: false, supported: true }, shell: { installed: false, supported: false } }
  await cmdSetup(k.m, k.host, { from: k.repo }, [])
  assert.ok(k.text().includes('  ! Hooks and the status line in Claude Code’s settings\n      Your login shell isn’t bash or zsh, so `claude` stays plain; sessions from the phone are shared all the same.'), k.text())

  const f = await kit(t)
  f.d!.fail.set('POST /local/integration/install', { status: 500, body: { error: { code: 'io', message: 'Couldn’t write the settings.' } } })
  assert.equal(await cmdSetup(f.m, f.host, { from: f.repo }, []), 1)
  assert.ok(f.text().includes('  ✗ The integration couldn’t be installed.\n      Couldn’t write the settings.'))
})

test('setup: what’s left, with Codex off and Claude Code signed out', async (t) => {
  const codex = { available: true, enabled: false, connected: false, version: '0.200.0', min: '0.150.0', path: null, problem: null, account: null }
  const k = await kit(t, { status: { codex }, login: { loggedIn: false } })
  await cmdSetup(k.m, k.host, { from: k.repo }, [])
  const out = k.tools.lines
  assert.ok(out.includes('  · Codex 0.200.0, off for Hypernova.'), k.text())
  const at = out.indexOf('Done. Next:')
  assert.deepEqual(out.slice(at), [
    'Done. Next:',
    '  1. Sign in to Claude: run `claude` once on this server and follow its steps.',
    '  2. Use Codex too: hypernova codex on',
    '  3. Pair your phone: hypernova pair',
    '  4. Check everything: hypernova doctor',
  ])
  noSignIn(k.tools.calls)
  assert.ok(!k.text().includes('example.invalid'))
})
