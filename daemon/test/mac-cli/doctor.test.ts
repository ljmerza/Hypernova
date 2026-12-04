// R21, R22: doctor on a Mac.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import type { CheckRow } from '../../src/cli/core/index.ts'
import { cmdDoctor } from '../../src/cli/core/index.ts'
import { cliHost } from '../../src/cli/host.ts'
import { LAUNCH_LABEL } from '../../src/platform.ts'
import {
  CPU, NO_DOMAIN_ERROR, PLAN, PTY_ERROR, RUNNING_PID, TARGET, disabledText, disposeAfter, makeInstalled, makeWorld, sampleStatus, startDaemon,
} from './world.ts'
import type { FakeDaemon, World, WorldOptions } from './world.ts'

let daemon: FakeDaemon
before(async () => { daemon = await startDaemon() })
after(async () => { await daemon.close() })

const loopbackOnly = (_port: number): string[] => ['127.0.0.1']

function installedMac(t: { after(fn: () => void): void }, o: WorldOptions = {}): World {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort }, installed: ['npm', 'openssl', 'git'], ...o }))
  makeInstalled(w)
  return w
}

async function doctorRows(w: World): Promise<CheckRow[]> {
  await cmdDoctor(w.m, cliHost, { json: true }, [], { listenersOn: loopbackOnly })
  return JSON.parse(w.tools.text) as CheckRow[]
}

function row(rows: CheckRow[], name: string): CheckRow {
  const found = rows.find((r) => r.name === name)
  assert.ok(found, `a ${name} row in ${JSON.stringify(rows.map((r) => r.name))}`)
  return found
}

test('R21: doctor on an installed Mac is all LaunchAgent and nothing of systemd', async (t) => {
  const w = installedMac(t)
  const code = await cmdDoctor(w.m, cliHost, {}, [], { listenersOn: loopbackOnly })
  const out = w.tools.lines
  const text = w.tools.text
  assert.equal(code, 0, text)
  assert.ok(out.includes(`  ✓ macOS on ${CPU}`), text)
  assert.ok(out.includes(`  ✓ ${LAUNCH_LABEL} running (pid ${RUNNING_PID}), starts when you log in`), text)
  assert.ok(out.some((l) => l.startsWith('  · A Mac starts its LaunchAgent at login, not at boot')), text)
  assert.ok(out.includes(`  ✓ Claude Code signed in (${PLAN})`), text)
  assert.ok(!/systemd/i.test(text), 'systemd')
  assert.ok(!text.includes('systemctl'), 'systemctl')
  assert.ok(!/linger/i.test(text), 'lingering')
  assert.ok(!/menu bar/i.test(text), 'menu bar')
  assert.ok(!text.includes('apt-get'), 'apt-get')
  assert.ok(!out.some((l) => l.startsWith('  ✗ ')), text)
})

test('R21: doctor with no USER in the env still finds the running LaunchAgent and the signed-in Claude Code', async (t) => {
  const w = installedMac(t, { bareEnv: true })
  assert.equal(w.m.env.USER, undefined)
  const code = await cmdDoctor(w.m, cliHost, {}, [], { listenersOn: loopbackOnly })
  const out = w.tools.lines
  assert.equal(code, 0, w.tools.text)
  assert.ok(out.includes(`  ✓ ${LAUNCH_LABEL} running (pid ${RUNNING_PID}), starts when you log in`), w.tools.text)
  assert.ok(out.includes(`  ✓ Claude Code signed in (${PLAN})`), w.tools.text)
  assert.ok(!/systemd|linger|apt-get/i.test(w.tools.text), w.tools.text)
})

test('R21: doctor names the local route’s port, and finds the ports on loopback only by trying the machine’s own addresses', async (t) => {
  const status = sampleStatus()
  status.lan = { listenOn: 48233, ips: ['192.168.58.20'] }
  const own = await startDaemon(status)
  t.after(() => own.close())
  const w = installedMac(t, { ports: { apiPort: own.apiPort, localPort: own.localPort } })
  // No listener table: core connects to each of the machine's own addresses on both ports instead.
  await cmdDoctor(w.m, cliHost, { json: true }, [], { listenersOn: () => null })
  const rows = JSON.parse(w.tools.text) as CheckRow[]
  const lan = row(rows, 'lan')
  assert.match(lan.text, /\b48233\b/)
  assert.ok(lan.text.startsWith('Local network route on port 48233'), lan.text)
  const exposure = row(rows, 'exposure')
  assert.equal(exposure.mark, 'ok', JSON.stringify(exposure))
  assert.equal(row(rows, 'health').mark, 'ok')
  assert.ok(own.requests.some((r) => r.method === 'GET' && r.path.startsWith('/local/status')))
})

test('R21: doctor against a daemon whose status has no codex key says Codex isn’t installed, as information', async (t) => {
  const status = sampleStatus()
  delete status.codex
  const own = await startDaemon(status)
  t.after(() => own.close())
  const w = installedMac(t, { ports: { apiPort: own.apiPort, localPort: own.localPort } })
  const rows = await doctorRows(w)
  const codex = rows.filter((r) => r.name === 'codex')
  assert.equal(codex.length, 1, JSON.stringify(codex))
  assert.equal(codex[0].mark, 'info')
  assert.equal(codex[0].text, 'Codex isn’t installed (optional).')
  assert.ok(codex[0].fix?.includes('npm i -g @openai/codex'), String(codex[0].fix))
  // Claude Code is here, so it is no fail for Codex's absence.
  assert.equal(row(rows, 'claude').mark, 'ok')
})

test('R22: doctor says the agent isn’t running, with the kickstart line and the error log, when launchd lacks it', async (t) => {
  const w = installedMac(t)
  w.launchd.loaded = false
  const r = row(await doctorRows(w), 'service')
  assert.equal(r.mark, 'fail')
  assert.match(r.text, /isn’t running/)
  assert.ok(r.text.includes(LAUNCH_LABEL))
  assert.ok(r.fix?.includes(`launchctl kickstart -k ${TARGET}`), String(r.fix))
  assert.ok(r.fix?.includes('daemon.stderr.log'), String(r.fix))
})

test('R22: doctor says the agent isn’t installed when its file is gone too', async (t) => {
  const w = installedMac(t)
  w.launchd.loaded = false
  fs.rmSync(w.m.serviceFile)
  const r = row(await doctorRows(w), 'service')
  assert.equal(r.mark, 'fail')
  assert.match(r.text, /isn’t installed/)
  assert.equal(r.fix, 'Run hypernova setup.')
})

test('R22: doctor warns about a disabled agent with the launchctl enable line', async (t) => {
  const w = installedMac(t)
  w.launchd.disabled = disabledText('disabled')
  const r = row(await doctorRows(w), 'service')
  assert.equal(r.mark, 'warn')
  assert.equal(r.fix, `launchctl enable ${TARGET}`)
  assert.ok(r.fix.startsWith('launchctl enable gui/'))
})

test('R22: doctor warns when nobody is logged in at the Mac’s screen', async (t) => {
  const w = installedMac(t)
  w.launchd.screen = false
  const r = row(await doctorRows(w), 'service')
  assert.equal(r.mark, 'warn')
  assert.ok(r.text.includes('Nobody is logged in at this Mac’s screen'), r.text)
  assert.ok(r.text.includes(NO_DOMAIN_ERROR), r.text)
})

test('R22: doctor’s terminal module failure on a Mac points at xcode-select, not apt-get', async (t) => {
  const w = installedMac(t, { settings: { ptyWorks: false } })
  const r = row(await doctorRows(w), 'pty')
  assert.equal(r.mark, 'fail')
  assert.ok(r.text.includes(PTY_ERROR.slice(0, 40)), r.text)
  assert.ok(r.fix?.includes('xcode-select --install'), String(r.fix))
  assert.ok(!r.fix?.includes('apt-get'), String(r.fix))
})

test('R22: doctor warns about missing Command Line Tools when xcode-select fails and there is no other git', async (t) => {
  const w = installedMac(t, { settings: { xcodeTools: false } })
  const rows = await doctorRows(w)
  assert.ok(w.tools.ran('xcode-select').some((c) => c.args.join(' ') === '-p'))
  const otherGit = fs.existsSync('/opt/homebrew/bin/git') || fs.existsSync('/usr/local/bin/git')
  if (otherGit) {
    // Core accepts Homebrew's or /usr/local's git in place of the Command Line Tools: no row then.
    assert.equal(rows.find((r) => r.name === 'xcode'), undefined)
    t.diagnostic('a git in /opt/homebrew/bin or /usr/local/bin exists here, so only its absence of a row was checked')
    return
  }
  const r = row(rows, 'xcode')
  assert.equal(r.mark, 'warn')
  assert.equal(r.fix, 'xcode-select --install')
})

test('R22: doctor has no xcode row when xcode-select answers', async (t) => {
  const w = installedMac(t)
  const rows = await doctorRows(w)
  assert.equal(rows.find((r) => r.name === 'xcode'), undefined)
  assert.equal(row(rows, 'service').mark, 'ok')
})
