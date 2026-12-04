// R18–R20, R23: status, pair and logs on a Mac.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { cmdLogs, cmdPair, cmdStatus } from '../../src/cli/core/index.ts'
import { cliHost } from '../../src/cli/host.ts'
import { LAUNCH_LABEL } from '../../src/platform.ts'
import {
  CLAUDE_VERSION, PAIR_LINK, PLAN, RUNNING_PID, TARGET, closedPort, disposeAfter, makeInstalled, makeWorld, sampleStatus, startDaemon,
} from './world.ts'
import type { FakeDaemon } from './world.ts'

let daemon: FakeDaemon
before(async () => { daemon = await startDaemon() })
after(async () => { await daemon.close() })

test('R18: status on a running Mac names the pid, the active label, login start and the Mac log', async (t) => {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort } }))
  makeInstalled(w)
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  const daemonLine = w.tools.lines.find((l) => l.trimStart().startsWith('Daemon '))
  assert.equal(daemonLine, `  ${'Daemon'.padEnd(12)} running (pid ${RUNNING_PID}), ${LAUNCH_LABEL} active, starts when you log in`)
  const logLine = w.tools.lines.find((l) => l.trimStart().startsWith('Log '))
  assert.equal(logLine, `  ${'Log'.padEnd(12)} ~/Library/Logs/Hypernova/daemon.log`)
})

test('R18: status --json reports the LaunchAgent’s facts as the service', async (t) => {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort } }))
  makeInstalled(w)
  assert.equal(await cmdStatus(w.m, cliHost, { json: true }, []), 0, w.tools.text)
  const json = JSON.parse(w.tools.text)
  assert.deepEqual(json.service, { installed: true, enabled: true, active: true, pid: RUNNING_PID })
  assert.equal(json.running, true)
  assert.equal(json.logs, path.join(w.m.logDir, 'daemon.log'))
})

function statusLine(lines: string[], key: string): string | undefined {
  return lines.find((l) => l.startsWith(`  ${key.padEnd(12)} `))
}

test('R18: status with no USER in the env still names the pid, the label and the Mac log', async (t) => {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort }, bareEnv: true }))
  assert.equal(w.m.env.USER, undefined)
  makeInstalled(w)
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  assert.equal(statusLine(w.tools.lines, 'Daemon'), `  ${'Daemon'.padEnd(12)} running (pid ${RUNNING_PID}), ${LAUNCH_LABEL} active, starts when you log in`)
  assert.equal(statusLine(w.tools.lines, 'Log'), `  ${'Log'.padEnd(12)} ~/Library/Logs/Hypernova/daemon.log`)
})

test('R18: status finds Claude Code in ~/.local/bin and says whether it is signed in', async (t) => {
  const ports = { apiPort: daemon.apiPort, localPort: daemon.localPort }
  const w = disposeAfter(t, makeWorld({ ports, bareEnv: true, claudeInHome: true, installed: ['npm', 'openssl'] }))
  makeInstalled(w)
  assert.equal(w.m.env.CLAUDE_BIN, undefined)
  assert.equal(w.tools.locate('claude'), null)
  assert.equal(w.claude, path.join(w.home, '.local', 'bin', 'claude'))

  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  assert.equal(statusLine(w.tools.lines, 'Claude Code'), `  ${'Claude Code'.padEnd(12)} ${CLAUDE_VERSION}, signed in (${PLAN})`, w.tools.text)
  assert.ok(w.tools.calls.some((c) => c.program === w.claude && c.args[0] === '--version'), 'its version was asked of the file in ~/.local/bin')

  w.settings.claudeSignedIn = false
  const from = w.tools.lines.length
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  assert.equal(statusLine(w.tools.lines.slice(from), 'Claude Code'), `  ${'Claude Code'.padEnd(12)} ${CLAUDE_VERSION}, not signed in: run claude once`, w.tools.text)
})

test('R18: status says Claude Code isn’t installed when it is nowhere', async (t) => {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort }, noClaude: true, installed: ['npm', 'openssl'] }))
  makeInstalled(w)
  assert.equal(w.m.env.CLAUDE_BIN, undefined)
  assert.equal(fs.existsSync(path.join(w.home, '.local', 'bin', 'claude')), false)
  assert.equal(w.tools.locate('claude'), null)
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  const line = statusLine(w.tools.lines, 'Claude Code')
  if (fs.existsSync('/opt/homebrew/bin/claude') || fs.existsSync('/usr/local/bin/claude')) {
    // Core finds that one; nothing runs it, since every exec goes to the stand-in Tools.
    t.diagnostic('a claude in /opt/homebrew/bin or /usr/local/bin exists here, so “isn’t installed” was not checked')
    assert.ok(line, w.tools.text)
    return
  }
  assert.equal(line, `  ${'Claude Code'.padEnd(12)} not installed (hypernova setup)`, w.tools.text)
  assert.equal(w.tools.ran('claude').length, 0)
})

test('R18: status shows the local route’s port and addresses, an account that isn’t fine, and no Codex', async (t) => {
  const status = sampleStatus()
  status.lan = { listenOn: 48219, ips: ['192.168.58.20', '10.77.0.4'] }
  status.account = { condition: 'capped', content: 'the weekly limit resets Thursday at 09:00 (sample words)' }
  delete status.codex
  const own = await startDaemon(status)
  t.after(() => own.close())
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: own.apiPort, localPort: own.localPort } }))
  makeInstalled(w)
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  const lines = w.tools.lines
  assert.equal(statusLine(lines, 'Local route'), `  ${'Local route'.padEnd(12)} port 48219 on 192.168.58.20, 10.77.0.4`, w.tools.text)
  assert.equal(statusLine(lines, 'Account'), `  ${'Account'.padEnd(12)} limited: the weekly limit resets Thursday at 09:00 (sample words)`, w.tools.text)
  assert.equal(statusLine(lines, 'Codex'), `  ${'Codex'.padEnd(12)} not installed (optional: hypernova codex)`, w.tools.text)
  assert.ok(own.requests.some((r) => r.method === 'GET' && r.path === '/local/status'))

  // An account that is fine has no Account line.
  own.status.account = { condition: 'fine', content: '' }
  const from = lines.length
  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 0, w.tools.text)
  assert.equal(statusLine(w.tools.lines.slice(from), 'Account'), undefined)
})

test('R19: status and pair with the daemon stopped and no agent say how to start it with launchctl', async (t) => {
  const ports = { apiPort: await closedPort(), localPort: await closedPort() }
  const w = disposeAfter(t, makeWorld({ ports }))

  assert.equal(await cmdStatus(w.m, cliHost, {}, []), 1)
  const status = w.tools.text
  assert.ok(w.tools.lines.some((l) => /Daemon\s+not running, no service installed$/.test(l)), status)
  assert.ok(status.includes(`Start it: launchctl kickstart -k ${TARGET} (or hypernova run)`), status)
  assert.ok(!status.includes('systemctl'))

  const from = w.tools.lines.length
  assert.equal(await cmdPair(w.m, cliHost, { 'no-wait': true, 'no-qr': true }, []), 1)
  const pairLines = w.tools.lines.slice(from)
  const pair = pairLines.join('\n')
  const i = pairLines.indexOf('  ✗ The daemon isn’t running.')
  assert.ok(i >= 0, pair)
  assert.ok(pairLines[i + 1].includes(`launchctl kickstart -k ${TARGET}`), pair)
  assert.ok(!pair.includes('systemctl'))
  assert.ok(!/menu bar/i.test(pair))
})

test('R20: pair on a Mac with the daemon answering prints the pairing link', async (t) => {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort } }))
  const seen = daemon.requests.length
  assert.equal(await cmdPair(w.m, cliHost, { 'no-wait': true, 'no-qr': true }, []), 0, w.tools.text)
  assert.ok(w.tools.lines.includes(`  ${PAIR_LINK}`), w.tools.text)
  assert.ok(daemon.requests.slice(seen).some((r) => r.method === 'POST' && r.path === '/local/pair/start'))
})

test('R23: logs says there is no log yet at the Mac log path, then prints just the last line', async (t) => {
  const w = disposeAfter(t, makeWorld())
  assert.equal(await cmdLogs(w.m, cliHost, {}, []), 1)
  assert.ok(w.tools.text.includes('No log yet at ~/Library/Logs/Hypernova/daemon.log'), w.tools.text)

  fs.mkdirSync(w.m.logDir, { recursive: true })
  fs.writeFileSync(path.join(w.m.logDir, 'daemon.log'), [
    '2026-11-30T08:01:12Z listening on 127.0.0.1',
    '2026-11-30T08:01:13Z a sample line',
    '2026-11-30T08:02:44Z the last sample line',
    '',
  ].join('\n'))
  const from = w.tools.lines.length
  assert.equal(await cmdLogs(w.m, cliHost, { n: '1' }, []), 0)
  assert.deepEqual(w.tools.lines.slice(from), ['2026-11-30T08:02:44Z the last sample line'])
})
