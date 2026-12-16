import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  HELP_TEXT, cmdAutoUpdate, cmdClientLogs, cmdCodex, cmdLan, cmdLogs, cmdUninstall, followLog, parseCommandLine, recordNodePath, runCommand, timing,
} from '../../src/cli/core/index.ts'
import type { CommandFlags } from '../../src/cli/core/contract.ts'
import { writeFile } from './helpers.ts'
import { kit } from './setup-kit.ts'

// ------------------------------------------------------------------ logs

test('logs: the last n lines', async (t) => {
  const k = await kit(t, { daemon: false })
  const lines = Array.from({ length: 150 }, (_, i) => `line ${i + 1}`)
  writeFile(path.join(k.m.logDir, 'daemon.log'), lines.join('\n') + '\n')
  assert.equal(await cmdLogs(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.lines, lines.slice(-100))
  k.tools.lines.length = 0
  await cmdLogs(k.m, k.host, { n: '3' }, [])
  assert.deepEqual(k.tools.lines, ['line 148', 'line 149', 'line 150'])
  k.tools.lines.length = 0
  await cmdLogs(k.m, k.host, { lines: '2' }, [])
  assert.deepEqual(k.tools.lines, ['line 149', 'line 150'])
  k.tools.lines.length = 0
  await cmdLogs(k.m, k.host, { n: '-4' }, [])
  assert.deepEqual(k.tools.lines, ['line 150'])
  k.tools.lines.length = 0
  await cmdLogs(k.m, k.host, { n: 'lots' }, [])
  assert.equal(k.tools.lines.length, 100)
  k.tools.lines.length = 0
  await cmdLogs(k.m, k.host, { n: true }, [])
  assert.equal(k.tools.lines.length, 100)
})

test('logs: a count of 0 means the default 100, a negative count means 1', async (t) => {
  const k = await kit(t, { daemon: false })
  const lines = Array.from({ length: 150 }, (_, i) => `line ${i + 1}`)
  writeFile(path.join(k.m.logDir, 'daemon.log'), lines.join('\n') + '\n')
  for (const flags of [{ n: '0' }, { lines: '0' }] as CommandFlags[]) {
    k.tools.lines.length = 0
    await cmdLogs(k.m, k.host, flags, [])
    assert.deepEqual(k.tools.lines, lines.slice(-100), JSON.stringify(flags))
  }
  for (const argv of [['logs', '-n', '0'], ['logs', '--lines', '0'], ['logs', '-n=0'], ['logs', '--lines=0']]) {
    const { flags } = parseCommandLine(argv)
    k.tools.lines.length = 0
    await cmdLogs(k.m, k.host, flags, [])
    assert.deepEqual(k.tools.lines, lines.slice(-100), argv.join(' '))
  }
  for (const flags of [{ n: '-1' }, { lines: '-30' }] as CommandFlags[]) {
    k.tools.lines.length = 0
    await cmdLogs(k.m, k.host, flags, [])
    assert.deepEqual(k.tools.lines, ['line 150'], JSON.stringify(flags))
  }
})

test('logs: a file without a final newline, and a short file', async (t) => {
  const k = await kit(t, { daemon: false })
  writeFile(path.join(k.m.logDir, 'daemon.log'), 'a\n\nb')
  await cmdLogs(k.m, k.host, { n: '5' }, [])
  assert.deepEqual(k.tools.lines, ['a', '', 'b'])
})

test('logs: only the last 4 MiB are read', async (t) => {
  const k = await kit(t, { daemon: false })
  const line = 'x'.repeat(1023) + '\n'
  writeFile(path.join(k.m.logDir, 'daemon.log'), 'FIRST\n' + line.repeat(5 * 1024) + 'LAST\n')
  await cmdLogs(k.m, k.host, { n: '100000' }, [])
  assert.equal(k.tools.lines.at(-1), 'LAST')
  assert.ok(!k.tools.lines.includes('FIRST'))
  assert.ok(k.tools.lines.length <= 4 * 1024 + 1)
  assert.ok(k.tools.lines.every((l) => l === 'LAST' || l.length === 1023))
})

test('logs: none yet, --terminals and --debug', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await cmdLogs(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['No log yet at ~/.local/state/hypernova/daemon.log: the daemon hasn’t run here.'])
  k.tools.lines.length = 0
  assert.equal(await cmdLogs(k.m, k.host, { debug: true }, []), 1)
  assert.deepEqual(k.tools.lines, ['No debug log yet at ~/.local/state/hypernova/debug.log: hypernova debug on starts one.'])
  k.tools.lines.length = 0
  assert.equal(await cmdLogs(k.m, k.host, { terminals: true }, []), 1)
  assert.deepEqual(k.tools.lines, ['No log yet at ~/.local/state/hypernova/terminals.log: the daemon hasn’t run here.'])

  writeFile(path.join(k.m.logDir, 'terminals.log'), 'term\n')
  writeFile(path.join(k.m.logDir, 'debug.log'), 'debug\n')
  k.tools.lines.length = 0
  assert.equal(await cmdLogs(k.m, k.host, { terminals: true }, []), 0)
  assert.equal(await cmdLogs(k.m, k.host, { debug: true }, []), 0)
  assert.deepEqual(k.tools.lines, ['term', 'debug'])
})

test('logs -f: follows what’s added, and starts again when the file shrinks', async (t) => {
  const k = await kit(t, { daemon: false })
  const file = path.join(k.m.logDir, 'daemon.log')
  writeFile(file, 'one\n')
  const size = fs.statSync(file).size
  const stop = new AbortController()
  const following = followLog(k.m, file, size, { intervalMs: 15, signal: stop.signal })
  const wait = (ms: number) => new Promise((r) => setTimeout(r, ms))
  fs.appendFileSync(file, 'two\nthr')
  await wait(80)
  assert.deepEqual(k.tools.lines, ['two'])
  fs.appendFileSync(file, 'ee\n')
  await wait(80)
  assert.deepEqual(k.tools.lines, ['two', 'three'])
  fs.writeFileSync(file, 'new\n')
  await wait(80)
  assert.deepEqual(k.tools.lines, ['two', 'three', 'new'])
  stop.abort()
  await following
})

test('logs -f through the command never returns on its own', async (t) => {
  const k = await kit(t, { daemon: false })
  const file = path.join(k.m.logDir, 'daemon.log')
  writeFile(file, 'start\n')
  const stop = new AbortController()
  timing.followSignal = stop.signal
  t.after(() => { timing.followSignal = undefined })
  let settled = false
  const running = cmdLogs(k.m, k.host, { f: true }, []).then((code) => { settled = true; return code })
  await new Promise((r) => setTimeout(r, 40))
  fs.appendFileSync(file, 'more\n')
  await new Promise((r) => setTimeout(r, 200))
  assert.deepEqual(k.tools.lines, ['start', 'more'])
  assert.equal(settled, false)
  // Only the test's own stop signal ends it.
  stop.abort()
  assert.equal(await running, 0)
})

// ------------------------------------------------------------------ client-logs

test('client-logs: lines, --json, --latest, none', async (t) => {
  const rows = [
    { device: 'd1', deviceName: 'Pixel', path: '/s/client-logs/d1/b.log', name: 'b.log', size: 10, at: 2 },
    { device: 'd2', deviceName: null, path: '/s/client-logs/d2/a.log', name: 'a.log', size: 5, at: 1 },
  ]
  const k = await kit(t, { daemon: false, hostOver: { clientLogs: { list: () => rows, lines: (r: typeof rows) => r.map((x) => `${x.deviceName ?? x.device}: ${x.path}`) } } })
  assert.equal(await cmdClientLogs(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.lines, ['Pixel: /s/client-logs/d1/b.log', 'd2: /s/client-logs/d2/a.log'])
  k.tools.lines.length = 0
  assert.equal(await cmdClientLogs(k.m, k.host, { json: true }, []), 0)
  assert.deepEqual(JSON.parse(k.tools.lines.join('\n')), rows)
  k.tools.lines.length = 0
  assert.equal(await cmdClientLogs(k.m, k.host, { latest: true }, []), 0)
  assert.deepEqual(k.tools.lines, ['/s/client-logs/d1/b.log'])

  const none = await kit(t, { daemon: false })
  assert.equal(await cmdClientLogs(none.m, none.host, { latest: true }, []), 1)
  assert.deepEqual(none.tools.lines, [])
})

// ------------------------------------------------------------------ lan

test('lan: usage', async (t) => {
  const k = await kit(t)
  assert.equal(await cmdLan(k.m, k.host, {}, []), 2)
  assert.equal(await cmdLan(k.m, k.host, {}, ['maybe']), 2)
  assert.deepEqual(k.tools.lines, Array(2).fill('hypernova lan on|off: the phone’s direct route on the same network (device certificates, private addresses only).'))
  assert.equal(k.d!.requests.length, 0)
})

test('lan on and off', async (t) => {
  const k = await kit(t, { status: { lan: { listenOn: 47323, ips: ['192.168.1.20'] } } })
  assert.equal(await cmdLan(k.m, k.host, {}, ['on']), 0)
  assert.deepEqual(k.tools.lines, ['  ✓ Local route on, port 47323 on 192.168.1.20.'])
  assert.deepEqual(k.d!.requests.find((r) => r.method === 'POST')!.body, { lanAccess: true })

  const off = await kit(t, { status: { lan: null } })
  assert.equal(await cmdLan(off.m, off.host, {}, ['off']), 0)
  assert.deepEqual(off.tools.lines, ['  ✓ Local route off.'])
  assert.deepEqual(off.d!.requests.find((r) => r.method === 'POST')!.body, { lanAccess: false })

  const bare = await kit(t, { status: { lan: { listenOn: 5000, ips: [] } } })
  await cmdLan(bare.m, bare.host, {}, ['on'])
  assert.deepEqual(bare.tools.lines, ['  ✓ Local route on, port 5000.'])
})

test('lan under WSL behind the NAT, and in a container', async (t) => {
  const wsl = { version: 2 as const, systemdRunning: true, container: false, distroName: 'Ubuntu' }
  const k = await kit(t, { status: { lan: { listenOn: 47323, ips: [] } }, given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'nat' } })
  await cmdLan(k.m, k.host, {}, ['on'])
  assert.deepEqual(k.tools.lines.slice(1), [
    '  ! Behind WSL’s NAT network no phone can reach this port, and pairing links leave its addresses out.',
    '      Mirrored networking makes it reachable (docs/INSTALL.md, “Windows (experimental)”); hypernova lan off turns it off again.',
  ])
  const c = await kit(t, { status: { lan: { listenOn: 47323, ips: [] } }, given: { wsl: { ...wsl, container: true } } })
  await cmdLan(c.m, c.host, {}, ['on'])
  assert.deepEqual(c.tools.lines.slice(1), [
    '  ! Behind the container’s network no phone can reach this port, and pairing links leave its addresses out.',
    '      hypernova lan off turns the route off again.',
  ])
  const mir = await kit(t, { status: { lan: { listenOn: 47323, ips: [] } }, given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'mirrored' } })
  await cmdLan(mir.m, mir.host, {}, ['on'])
  assert.equal(mir.tools.lines.length, 1)
})

test('lan: errors', async (t) => {
  const down = await kit(t, { daemon: false })
  assert.equal(await cmdLan(down.m, down.host, {}, ['on']), 1)
  assert.deepEqual(down.tools.lines, ['  ✗ The daemon isn’t running.'])
  const refused = await kit(t)
  refused.d!.fail.set('POST /local/settings', { status: 403, body: { error: { code: 'forbidden', message: 'The admin token doesn’t match.' } } })
  assert.equal(await cmdLan(refused.m, refused.host, {}, ['on']), 1)
  assert.deepEqual(refused.tools.lines, ['  ✗ The admin token doesn’t match.'])
})

// ------------------------------------------------------------------ auto-update

test('auto-update: usage and a daemon too old', async (t) => {
  const k = await kit(t, { status: {} })
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, ['sometimes']), 2)
  assert.deepEqual(k.tools.lines, ['hypernova auto-update [on|off]: this server installs newer Hypernova releases by itself; sessions keep running through its restart.'])
  k.tools.lines.length = 0
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ This daemon is too old to update itself.'])
  assert.ok(!k.d!.requests.some((r) => r.method === 'POST'))
})

test('auto-update: on, with everything to say', async (t) => {
  const at = Date.UTC(2026, 10, 1, 12, 0)
  const next = Date.UTC(2026, 10, 9, 18, 30)
  const update = { automatic: true, present: false, cause: 'installed from a checkout', condition: 'setting_up', aim: 'v0.29.0', previous: { startPoint: 'v0.28.0', toward: 'v0.28.99', moment: at }, failure: { marker: 'v0.29.0', because: 'checksum mismatch', remedy: next } }
  const k = await kit(t, { status: { update } })
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, ['on']), 0)
  assert.deepEqual(k.d!.requests.find((r) => r.method === 'POST')!.body, { autoUpdate: true })
  assert.deepEqual(k.tools.lines, [
    '  ✓ Auto-update is on: newer releases install themselves; sessions keep running through the restart.',
    '  ! Auto-update isn’t available here: installed from a checkout',
    '  → Installing v0.29.0…',
    '  ! Updating to v0.29.0 failed: checksum mismatch.',
    `      It tries again after ${new Date(next).toLocaleString()}.`,
    `  · Last updated itself from v0.28.0 to v0.28.99, ${new Date(at).toLocaleString()}.`,
  ])
})

test('auto-update: off, unavailable, a failure it won’t retry', async (t) => {
  const update = { automatic: false, present: false, cause: 'no release channel', condition: 'resting', aim: null, previous: null, failure: { marker: 'v0.29.0', because: '', remedy: null } }
  const k = await kit(t, { status: { update } })
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, ['off']), 0)
  assert.deepEqual(k.d!.requests.find((r) => r.method === 'POST')!.body, { autoUpdate: false })
  assert.deepEqual(k.tools.lines, [
    '  · Auto-update is off.',
    '      hypernova auto-update on turns it on.',
    '  · Auto-update isn’t available here: no release channel',
    '  ! Updating to v0.29.0 failed.',
    '      It won’t try that release again until auto-update is turned off and on.',
  ])
})

test('auto-update: the daemon down', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await cmdAutoUpdate(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ The daemon isn’t running.'])
})

// ------------------------------------------------------------------ codex

const CX = { present: true, isOn: false, linked: false, release: '0.200.0', lower: '0.150.0', location: '/x/codex', issue: null, identity: { loggedIn: true, variety: 'chatgpt', tier: 'pro' } }

test('codex: usage', async (t) => {
  const k = await kit(t)
  assert.equal(await cmdCodex(k.m, k.host, {}, ['sideways']), 2)
  assert.deepEqual(k.tools.lines, ['hypernova codex [on|off]: OpenAI’s Codex for Hypernova: what’s found here, or turn it on or off.'])
})

test('codex: what’s found', async (t) => {
  const k = await kit(t, { status: { codex: CX, claude: { path: '/x/claude' } } })
  assert.equal(await cmdCodex(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.lines, ['  · Codex 0.200.0 (/x/codex), off for Hypernova.', '      hypernova codex on'])
  assert.ok(!k.d!.requests.some((r) => r.method === 'POST'))
  const none = await kit(t, { status: { codex: null } })
  await cmdCodex(none.m, none.host, {}, [])
  assert.equal(none.tools.lines[0], '  · Codex isn’t installed (optional).')
})

test('codex on', async (t) => {
  let turnedOn = false
  const k = await kit(t, { status: () => ({ codex: turnedOn ? { ...CX, isOn: true, linked: true } : CX, claude: { path: '/x/claude' }, shell: { installed: true } }) })
  k.d!.status = () => {
    const last = k.d!.requests.filter((r) => r.url === '/local/settings').at(-1)
    turnedOn = last?.body?.codex === true
    return { codex: turnedOn ? { ...CX, isOn: true, linked: true } : CX, claude: { path: '/x/claude' }, shell: { installed: true } }
  }
  assert.equal(await cmdCodex(k.m, k.host, {}, ['on']), 0)
  assert.deepEqual(k.d!.requests.filter((r) => r.method === 'POST').map((r) => [r.url, r.body]), [['/local/settings', { codex: true }], ['/api/codex-engine/recheck', undefined]])
  assert.deepEqual(k.tools.lines, [
    '  ✓ Codex 0.200.0, on for Hypernova (/x/codex)',
    '  ✓ Codex signed in (ChatGPT Pro)',
    '  · `codex` in a new terminal runs in a shared terminal your phone can see (~/.bashrc).',
  ])
})

test('change 2: turning Codex on asks the server to recheck on /api/codex-engine/recheck with Protocol: 2', async (t) => {
  const k = await kit(t, { status: { codex: CX, claude: { path: '/x/claude' } } })
  assert.equal(await cmdCodex(k.m, k.host, {}, ['on']), 0)
  const recheck = k.d!.requests.filter((r) => r.url === '/api/codex-engine/recheck')
  assert.equal(recheck.length, 1)
  assert.equal(recheck[0].method, 'POST')
  assert.equal(recheck[0].port, 'local')
  assert.equal(recheck[0].headers.protocol, '2')
  assert.ok(!k.d!.requests.some((r) => r.url.startsWith('/v1/codex')))
  // The /local/… calls around it are unchanged.
  assert.deepEqual(k.d!.requests.filter((r) => r.method === 'POST').map((r) => r.url), ['/local/settings', '/api/codex-engine/recheck'])
})

test('codex off', async (t) => {
  const k = await kit(t, { status: { codex: CX, claude: null } })
  assert.equal(await cmdCodex(k.m, k.host, {}, ['off']), 0)
  assert.deepEqual(k.d!.requests.filter((r) => r.method === 'POST').map((r) => r.body), [{ codex: false }])
  assert.deepEqual(k.tools.lines, ['  ! Codex 0.200.0 (/x/codex), off for Hypernova.', '      hypernova codex on'])
})

test('codex on refused when Codex is too old or missing', async (t) => {
  const k = await kit(t, { status: { codex: { ...CX, present: false, release: '0.100.0' }, claude: { path: '/x/claude' } } })
  assert.equal(await cmdCodex(k.m, k.host, {}, ['on']), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ Codex 0.100.0 is too old: Hypernova needs 0.150.0 or later (/x/codex).', '      codex update'])
  assert.ok(!k.d!.requests.some((r) => r.method === 'POST'))
  const none = await kit(t, { status: { codex: null } })
  assert.equal(await cmdCodex(none.m, none.host, {}, ['on']), 1)
  assert.equal(none.tools.lines[0], '  ✗ Codex isn’t installed (optional).')
})

test('codex: the daemon down, and an error', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await cmdCodex(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ The daemon isn’t running.', '      systemctl --user start hypernova   (or: hypernova run)'])
  const e = await kit(t, { status: { codex: CX } })
  e.d!.fail.set('POST /local/settings', { status: 500, body: { error: { code: 'x', message: 'Codex wouldn’t start.' } } })
  assert.equal(await cmdCodex(e.m, e.host, {}, ['off']), 1)
  assert.deepEqual(e.tools.lines, ['  ✗ Codex wouldn’t start.'])
})

// ------------------------------------------------------------------ uninstall

async function afterSetup(t: Parameters<typeof kit>[0], o: Parameters<typeof kit>[1] = {}) {
  const k = await kit(t, o)
  const nodeBin = path.join(k.m.nodesDir, 'v24.30.0', 'bin', 'node')
  writeFile(nodeBin, '')
  recordNodePath(k.m, nodeBin)
  writeFile(path.join(k.m.daemonDir, 'src', 'main.ts'), '')
  writeFile(path.join(k.m.stateDir, 'bin', 'hn'), '')
  writeFile(path.join(k.m.stateDir, 'devices.json'), '[]')
  writeFile(path.join(k.m.logDir, 'daemon.log'), 'x\n')
  writeFile(k.m.serviceFile, 'unit')
  writeFile(k.m.commandFile, "#!/bin/sh\n# Hypernova's command (written by `hypernova setup`; `hypernova uninstall` removes it).\n")
  return k
}

test('uninstall refuses without a terminal to ask in', async (t) => {
  const k = await afterSetup(t)
  assert.equal(await cmdUninstall(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['Uninstall asks first, and there is no terminal to ask in. Run it with --yes to remove Hypernova without asking (add --purge for the paired phones and settings too).'])
  assert.ok(fs.existsSync(k.m.commandFile) && fs.existsSync(k.m.daemonDir))
})

test('uninstall asks, and a no removes nothing', async (t) => {
  const k = await afterSetup(t, { stdinTerminal: true, askAnswer: ' No ' })
  assert.equal(await cmdUninstall(k.m, k.host, { purge: true }, []), 1)
  assert.deepEqual(k.tools.asked, ['Remove Hypernova, its paired phones and settings from this server? [y/N] '])
  assert.deepEqual(k.tools.lines, ['Nothing removed.'])
  assert.ok(fs.existsSync(k.m.commandFile))
})

test('uninstall asks, and a yes removes it', async (t) => {
  const k = await afterSetup(t, { stdinTerminal: true, askAnswer: 'YES\n' })
  assert.equal(await cmdUninstall(k.m, k.host, {}, []), 0)
  assert.deepEqual(k.tools.asked, ['Remove Hypernova (its paired phones and settings stay) from this server? [y/N] '])
  assert.ok(!fs.existsSync(k.m.commandFile))
})

test('uninstall --yes keeps the state', async (t) => {
  const k = await afterSetup(t)
  assert.equal(await cmdUninstall(k.m, k.host, { yes: true }, []), 0)
  assert.deepEqual(k.tools.lines, [
    '  ✓ Hooks, status line and the claude function removed',
    '  ✓ hypernova.service stopped and removed',
    '  ✓ The command, the daemon and its Node.js removed',
    '  · Kept: paired phones and settings in ~/.local/share/hypernova (hypernova uninstall --purge removes them; reinstalling picks them up).',
    '  · Claude Code and its sign-in stay, and so do Codex and its own. Shared sessions still open keep running until you close them.',
    '  · Lingering stays on for ada (other services of yours may use it). To turn it off: sudo loginctl disable-linger ada',
  ])
  for (const gone of [k.m.commandFile, k.m.programDir, k.m.nodesDir, k.m.nodeRecord, path.join(k.m.stateDir, 'bin'), k.m.serviceFile]) {
    assert.ok(!fs.existsSync(gone), gone)
  }
  assert.ok(fs.existsSync(path.join(k.m.stateDir, 'devices.json')))
  assert.ok(fs.existsSync(path.join(k.m.logDir, 'daemon.log')))
  assert.ok(k.d!.requests.some((r) => r.url === '/local/integration/uninstall'))
  assert.ok(!k.tools.calls.some((c) => c.args.includes('disable-linger')))
  assert.deepEqual(k.tools.calls.filter((c) => c.base === 'systemctl').map((c) => c.args.slice(1).join(' ')), ['show-environment', 'disable --now hypernova.service', 'daemon-reload'])
})

test('uninstall --yes --purge removes the state and logs', async (t) => {
  const k = await afterSetup(t, { systemd: { linger: 'no' } })
  assert.equal(await cmdUninstall(k.m, k.host, { yes: true, purge: true }, []), 0)
  assert.ok(k.tools.lines.includes('  ✓ Paired phones, settings and logs removed'))
  assert.ok(!k.text().includes('Lingering stays on'))
  assert.ok(!fs.existsSync(k.m.stateDir))
  assert.ok(!fs.existsSync(k.m.logDir))
})

test('uninstall leaves someone else’s file at the command path alone', async (t) => {
  const k = await afterSetup(t)
  fs.writeFileSync(k.m.commandFile, '#!/bin/sh\necho not ours\n')
  await cmdUninstall(k.m, k.host, { yes: true }, [])
  assert.equal(fs.readFileSync(k.m.commandFile, 'utf8'), '#!/bin/sh\necho not ours\n')
})

test('uninstall with a Node.js of its own elsewhere, and the notes', async (t) => {
  const k = await afterSetup(t, { daemon: false, systemd: { failOn: 'disable', failText: 'Access denied' } })
  recordNodePath(k.m, process.execPath)
  assert.equal(await cmdUninstall(k.m, k.host, { yes: true }, []), 0)
  const out = k.tools.lines
  assert.ok(out.includes('  ✓ The command, the daemon removed'), k.text())
  assert.deepEqual(out.slice(-2), [
    '  ! The integration couldn’t be removed (The daemon isn’t installed, so nothing knows its hooks. Run hypernova setup first.). Its hooks point at Hypernova’s local port, so they do nothing once it’s gone.',
    '  ! systemctl --user disable --now hypernova.service: Access denied',
  ])
  assert.ok(!out.includes('  ✓ Hooks, status line and the claude function removed'))
})

test('uninstall on a Mac', async (t) => {
  const k = await afterSetup(t, { os: 'darwin', systemd: 'none', macOver: { remove: async () => ['launchctl bootout: 5: Input/output error'] } })
  assert.equal(await cmdUninstall(k.m, k.host, { '--yes': true, yes: true }, []), 0)
  assert.ok(k.tools.lines.includes('  ✓ the LaunchAgent stopped and removed'))
  assert.equal(k.tools.lines.at(-1), '  ! launchctl bootout: 5: Input/output error')
  assert.ok(!k.text().includes('Lingering'))
  assert.ok(!k.tools.calls.some((c) => c.base === 'systemctl' || c.base === 'loginctl'))
})

// ------------------------------------------------------------------ runCommand

test('runCommand: version, help, unknown', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await runCommand(k.m, k.host, parseCommandLine(['--version'])), 0)
  assert.deepEqual(k.tools.lines, ['hypernova 0.28.99'])
  k.tools.lines.length = 0
  assert.equal(await runCommand(k.m, k.host, parseCommandLine([])), 0)
  assert.equal(k.tools.lines.join('\n') + '\n', HELP_TEXT)
  k.tools.lines.length = 0
  assert.equal(await runCommand(k.m, k.host, parseCommandLine(['frobnicate'])), 2)
  assert.equal(k.tools.lines[0], 'hypernova: no command “frobnicate”.')
  assert.equal(k.tools.lines[1], '')
  assert.equal(k.tools.lines.slice(2).join('\n') + '\n', HELP_TEXT)
})

test('the help text, exactly', () => {
  const lines = HELP_TEXT.split('\n')
  assert.equal(lines[0], 'hypernova: the Hypernova server, which runs Claude Code and Codex sessions for your phone and desktop')
  assert.equal(lines[1], '')
  assert.equal(lines.at(-2), 'Docs: docs/LINUX.md in https://github.com/ljmerza/Hypernova')
  assert.equal(lines.at(-1), '')
  assert.equal(lines.length, 26)
  assert.ok(lines.includes('  hypernova uninstall   remove Hypernova from this server (--purge: also forget paired phones'))
})

test('runCommand: run, debug and the table', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await runCommand(k.m, k.host, parseCommandLine(['run'])), 0)
  assert.equal(k.host.record.daemonRuns, 1)
  assert.equal(k.m.env.HYPERNOVA_LOG_STDOUT, '1')
  k.m.env.HYPERNOVA_LOG_STDOUT = '0'
  await runCommand(k.m, k.host, parseCommandLine(['run']))
  assert.equal(k.m.env.HYPERNOVA_LOG_STDOUT, '0')

  assert.equal(await runCommand(k.m, k.host, parseCommandLine(['debug', 'on', '--hours', '2'])), 7)
  assert.deepEqual(k.host.record.debug, [{ flags: { hours: '2' }, words: ['on'] }])

  // Commands reached through their aliases.
  for (const [argv, code, first] of [
    [['log'], 1, 'No log yet at'],
    [['logs', '--terminals'], 1, 'No log yet at ~/.local/state/hypernova/terminals.log'],
    [['lan'], 2, 'hypernova lan on|off'],
    [['autoupdate', 'x'], 2, 'hypernova auto-update [on|off]'],
    [['auto-update', 'x'], 2, 'hypernova auto-update [on|off]'],
    [['codex', 'x'], 2, 'hypernova codex [on|off]'],
    [['uninstall', '--pruge'], 1, 'Uninstall asks first'],
    [['client-logs', '--latest'], 1, undefined],
    [['pair'], 1, '  ✗ The daemon isn’t running.'],
    [['status'], 1, 'Hypernova on'],
  ] as [string[], number, string | undefined][]) {
    k.tools.lines.length = 0
    assert.equal(await runCommand(k.m, k.host, parseCommandLine(argv)), code, argv.join(' '))
    if (first !== undefined) assert.ok(k.tools.lines[0]?.startsWith(first), `${argv.join(' ')}: ${k.tools.lines[0]}`)
  }
})

test('runCommand: integrate, setup and install, doctor', async (t) => {
  const k = await kit(t)
  assert.equal(await runCommand(k.m, k.host, parseCommandLine(['integrate'])), 0)
  assert.ok(k.d!.requests.some((r) => r.url === '/local/integration/install'))

  const down = await kit(t, { daemon: false })
  assert.equal(await runCommand(down.m, down.host, parseCommandLine(['integrate'])), 1)
  assert.deepEqual(down.tools.lines, ['hypernova: The daemon isn’t installed, so nothing knows its hooks. Run hypernova setup first.'])

  const s = await kit(t)
  assert.equal(await runCommand(s.m, s.host, parseCommandLine(['install', '--from', s.repo, '--no-service'])), 0)
  assert.ok(s.tools.lines[0].startsWith('Hypernova setup on ada@'))

  const d = await kit(t, { daemon: false })
  assert.equal(await runCommand(d.m, d.host, parseCommandLine(['doctor', '--json']), { listenersOn: () => [] }), 1)
  assert.ok(Array.isArray(JSON.parse(d.tools.lines.join('\n'))))
})
