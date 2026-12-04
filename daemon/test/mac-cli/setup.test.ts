// R14–R17: setup and uninstall on a Mac.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { buildToolsMissing, cmdSetup, cmdUninstall } from '../../src/cli/core/index.ts'
import { cliHost } from '../../src/cli/host.ts'
import { plistText } from '../../src/cli/launchd.ts'
import { LAUNCH_LABEL } from '../../src/platform.ts'
import {
  BOOTSTRAP_ERROR, DOMAIN, NO_DOMAIN_ERROR, PTY_ERROR, disposeAfter, makeCheckoutSource, makeDaemonSource, makeWorld, rowsMarked, sampleStatus, startDaemon,
} from './world.ts'
import type { FakeDaemon, WorldOptions } from './world.ts'

let daemon: FakeDaemon
before(async () => { daemon = await startDaemon() })
after(async () => { await daemon.close() })

function macWorld(t: { after(fn: () => void): void }, o: WorldOptions = {}) {
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: daemon.apiPort, localPort: daemon.localPort }, ...o }))
  return { w, from: makeDaemonSource(w) }
}

function requestsSince(n: number): string[] {
  return daemon.requests.slice(n).map((r) => `${r.method} ${r.path}`)
}

const NO_LINUX_SERVICE = (base: string) => base === 'systemctl' || base === 'loginctl' || base.startsWith('systemd')

test('R14: setup on a fresh Mac home installs the LaunchAgent, the daemon and the command, and uninstall takes them away', async (t) => {
  const { w, from } = macWorld(t, { installed: ['npm', 'claude', 'openssl'], settings: { claudeSignedIn: false } })
  const { m, tools } = w
  const seen = daemon.requests.length

  const code = await cmdSetup(m, cliHost, { from }, [])
  const out = tools.lines
  assert.equal(code, 0, tools.text)

  const serviceRow = rowsMarked(out, '✓').find((l) => l.includes(LAUNCH_LABEL))
  assert.ok(serviceRow, tools.text)
  assert.match(serviceRow, /running/)
  assert.match(serviceRow, /starts when you log in/)

  const node = fs.readFileSync(m.nodeRecord, 'utf8').trim()
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), plistText(m, node))
  assert.equal(m.serviceFile, path.join(w.home, 'Library', 'LaunchAgents', `${LAUNCH_LABEL}.plist`))
  assert.ok(fs.existsSync(path.join(m.daemonDir, 'src', 'main.ts')))
  assert.ok(fs.existsSync(m.commandFile))
  assert.ok(requestsSince(seen).includes('POST /local/integration/install'))
  assert.ok(w.tools.launchctlCalls().some((a) => a[0] === 'bootstrap' && a[1] === DOMAIN && a[2] === m.serviceFile))
  assert.deepEqual(tools.calls.filter((c) => NO_LINUX_SERVICE(path.basename(c.program))), [])

  assert.ok(tools.text.includes('run `claude` once on this Mac'), tools.text)

  const commandRow = out.findIndex((l) => l.startsWith('  ! The hypernova command'))
  assert.ok(commandRow >= 0, tools.text)
  assert.ok(out[commandRow].includes('~/.local/bin/hypernova'))
  assert.match(out[commandRow + 1], /Not on your PATH yet: open a new terminal/)
  assert.ok(!/Ubuntu/.test(tools.text))

  const record = JSON.parse(fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8'))
  assert.equal(record.source, 'package')
  assert.equal(record.version, '0.31.2')
  assert.equal(typeof record.at, 'number')

  // Uninstall, keeping the paired phones and settings.
  const printed = tools.lines.length
  const seenBefore = daemon.requests.length
  const callsBefore = tools.calls.length
  assert.equal(await cmdUninstall(m, cliHost, { yes: true }, []), 0)
  const said = tools.lines.slice(printed)
  const saidText = said.join('\n')
  assert.ok(requestsSince(seenBefore).includes('POST /local/integration/uninstall'))
  assert.ok(tools.calls.slice(callsBefore).some((c) => c.program === '/bin/launchctl' && c.args[0] === 'bootout'))
  assert.equal(fs.existsSync(m.serviceFile), false)
  assert.equal(fs.existsSync(m.commandFile), false)
  assert.equal(fs.existsSync(m.programDir), false)
  assert.ok(fs.statSync(m.stateDir).isDirectory())
  assert.ok(rowsMarked(said, '✓').includes(`  ✓ ${LAUNCH_LABEL} stopped and removed`), saidText)
  assert.ok(!/linger/i.test(saidText), saidText)
  assert.ok(!/menu bar/i.test(saidText), saidText)

  // And with purge, the state folder goes too.
  assert.equal(await cmdUninstall(m, cliHost, { yes: true, purge: true }, []), 0)
  assert.equal(fs.existsSync(m.stateDir), false)
})

test('R14: a second setup, from a checkout with a .git folder and a font beside it, records checkout and copies the font, with no USER in the env', async (t) => {
  const { w, from } = macWorld(t, { bareEnv: true, installed: ['npm', 'openssl'] })
  const { m, tools } = w
  assert.equal(m.env.USER, undefined)
  assert.deepEqual(Object.keys(m.env).sort(), ['CLAUDE_BIN', 'HOME', 'PATH'])

  // The first setup, from the package folder.
  assert.equal(await cmdSetup(m, cliHost, { from }, []), 0, tools.text)
  const first = JSON.parse(fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8'))
  assert.equal(first.source, 'package')
  assert.equal(fs.existsSync(path.join(m.programDir, 'Fonts', 'JetBrainsMono.ttf')), false)

  // The second, from a checkout: the folder holding .git, with the daemon in its daemon folder.
  const font = Buffer.from([0x00, 0x01, 0x00, 0x00, 0x00, 0x0c, 0x80, 0x00, ...Buffer.from('sample font bytes, made up: ä<&>')])
  const { checkout, daemonDir } = makeCheckoutSource(w, font)
  const printed = tools.lines.length
  const code = await cmdSetup(m, cliHost, { from: checkout }, [])
  const said = tools.lines.slice(printed)
  assert.equal(code, 0, said.join('\n'))

  const record = JSON.parse(fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8'))
  assert.equal(record.source, 'checkout')
  assert.equal(record.version, '0.32.0-dev')
  assert.equal(fs.readFileSync(path.join(m.daemonDir, 'src', 'main.ts'), 'utf8'), fs.readFileSync(path.join(daemonDir, 'src', 'main.ts'), 'utf8'))
  assert.deepEqual(fs.readFileSync(path.join(m.programDir, 'Fonts', 'JetBrainsMono.ttf')), font)
  assert.equal(fs.existsSync(path.join(m.programDir, 'daemon.new')), false)
  assert.equal(fs.existsSync(path.join(m.programDir, 'daemon.old')), false)

  // The agent is installed again and runs from the same place.
  const node = fs.readFileSync(m.nodeRecord, 'utf8').trim()
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), plistText(m, node))
  assert.ok(rowsMarked(said, '✓').some((l) => l.includes(LAUNCH_LABEL) && /running, starts when you log in/.test(l)), said.join('\n'))
  assert.ok(!said.join('\n').includes('undefined'), said.join('\n'))
})

test('R14: setup against a daemon that doesn’t report Codex at all still succeeds and prints no Codex row', async (t) => {
  const status = sampleStatus()
  delete status.codex
  const quiet = await startDaemon(status)
  t.after(() => quiet.close())
  assert.equal(Object.hasOwn(quiet.status, 'codex'), false)
  const w = disposeAfter(t, makeWorld({ ports: { apiPort: quiet.apiPort, localPort: quiet.localPort }, installed: ['npm', 'openssl'] }))
  const from = makeDaemonSource(w)

  const code = await cmdSetup(w.m, cliHost, { from }, [])
  const text = w.tools.text
  assert.equal(code, 0, text)
  assert.ok(quiet.requests.some((r) => r.method === 'GET' && r.path === '/local/status'), 'setup asked the daemon for its status')
  assert.ok(rowsMarked(w.tools.lines, '✓').some((l) => l.includes(LAUNCH_LABEL)), text)
  assert.deepEqual(w.tools.lines.filter((l) => /codex/i.test(l)), [], 'no line mentions Codex')
})

test('R15: setup with nobody at the screen leaves the service for later and says how to get it', async (t) => {
  const { w, from } = macWorld(t)
  w.launchd.screen = false
  const code = await cmdSetup(w.m, cliHost, { from }, [])
  const text = w.tools.text
  assert.equal(code, 0, text)
  const row = w.tools.lines.find((l) => l.includes('Nobody is logged in at this Mac’s screen'))
  assert.ok(row, text)
  assert.ok(row.includes(NO_DOMAIN_ERROR), row)
  assert.ok(text.includes('Automatic login'))
  assert.ok(text.includes('hypernova run'))
  assert.equal(fs.existsSync(w.m.serviceFile), false)
  assert.equal(w.tools.launchctlCalls().some((a) => a[0] === 'bootstrap'), false)
})

test('R16: setup whose bootstrap keeps failing ends with problems and launchctl’s words', async (t) => {
  const { w, from } = macWorld(t)
  w.launchd.failBootstraps = Infinity
  const code = await cmdSetup(w.m, cliHost, { from }, [])
  const out = w.tools.lines
  assert.equal(code, 1, w.tools.text)
  const i = out.indexOf('  ✗ The service couldn’t be installed.')
  assert.ok(i >= 0, w.tools.text)
  assert.equal(out[i + 1].trim(), `launchctl bootstrap ${DOMAIN}: ${BOOTSTRAP_ERROR}`)
  assert.ok(out.slice(i).join('\n').includes('Login Items & Extensions'))
  const end = out.findIndex((l) => l.startsWith('Setup finished with problems'))
  assert.ok(end > i, w.tools.text)
  assert.ok(out.slice(end + 1).every((l) => /^ {2}\d+\. /.test(l)), 'only the numbered next steps follow')
})

test('R17: a Mac never reports missing compilers', (t) => {
  const w = disposeAfter(t, makeWorld({ installed: [] }))
  assert.deepEqual(buildToolsMissing(w.m), [])
})

test('R17: setup whose terminal module won’t load points at Apple’s Command Line Tools and cleans up', async (t) => {
  const { w, from } = macWorld(t, { installed: ['npm'], settings: { ptyWorks: false } })
  const code = await cmdSetup(w.m, cliHost, { from }, [])
  const out = w.tools.lines
  const text = w.tools.text
  assert.equal(code, 1, text)
  const i = out.indexOf('  ✗ The daemon couldn’t be installed.')
  assert.ok(i >= 0, text)
  const detail = out.slice(i + 1).filter((l) => l.startsWith('      ')).join('\n')
  assert.match(detail, /doesn’t work after building/)
  assert.ok(detail.includes(PTY_ERROR), detail)
  assert.match(detail, /On a Mac the terminal module comes prebuilt/)
  assert.match(detail, /Command Line Tools/)
  assert.ok(detail.includes('xcode-select --install'))
  assert.ok(w.tools.ran('npm').some((c) => c.args[0] === 'ci'), 'npm ci was tried')
  assert.ok(!text.includes('apt-get'))
  assert.equal(fs.existsSync(path.join(w.m.programDir, 'daemon.new')), false)
  assert.equal(fs.existsSync(w.m.serviceFile), false)
})
