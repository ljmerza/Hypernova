import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openIntegration } from '../../src/hooks/integration.ts'
import { fakeIntegration, PREFIX, type FakeIntegration } from '../hooks-support/integration-host.ts'

const URL_NOW = PREFIX + 'current-secret-0123'
const REQUIRED = ['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'UserPromptSubmit', 'Stop', 'Notification', 'SessionStart', 'SessionEnd']
const OPTIONAL = ['StopFailure', 'SubagentStop', 'PermissionDenied']
const TOOL = new Set(['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionDenied'])

const OUR_INTERRUPT = { hooks: [{ type: 'http', url: URL_NOW, timeout: 10 }] }
const THEIR_INTERRUPT = { hooks: [{ type: 'command', command: 'say stopped' }] }
const ADDED = 'hooks: added Interrupt'
const TOOK_OUT = 'hooks: took out Interrupt, which this Claude Code doesn\'t know'

/** Change 3: our SessionStart entry is a command running our script (from `support`), timeout 5. */
const ELSEWHERE = '/elsewhere/hypernova'
function startCommand(support: string): string {
  const p = `"${path.join(support, 'bin', 'hypernova-session-start.sh').replace(/["\\$`]/g, (c) => '\\' + c)}"`
  return `[ -f ${p} ] && bash ${p} || :`
}

function ourGroup(event: string, url = URL_NOW, support = ELSEWHERE) {
  if (event === 'SessionStart') return { hooks: [{ type: 'command', command: startCommand(support), timeout: 5 }] }
  const hook = { type: 'http', url, timeout: event === 'PermissionRequest' ? 660 : 10 }
  return TOOL.has(event) ? { matcher: '*', hooks: [hook] } : { hooks: [hook] }
}

function fullInstall(extra: Record<string, unknown> = {}, support = ELSEWHERE): Record<string, unknown> {
  return { ...Object.fromEntries([...REQUIRED, ...OPTIONAL].map((e) => [e, [ourGroup(e, URL_NOW, support)]])), ...extra }
}

function backups(f: FakeIntegration): string[] {
  try {
    return fs.readdirSync(path.join(f.support, 'backups')).filter((n) => n.startsWith('settings-'))
  } catch {
    return []
  }
}

function hooksOf(f: FakeIntegration): Record<string, unknown[]> {
  return f.readSettings().hooks as Record<string, unknown[]>
}

function logLines(f: FakeIntegration): string[] {
  return f.logs.map((l) => l.join(' '))
}

// ---- install

test('install with interruptKnown true: one group of ours, no matcher, timeout 10, after theirs; twice leaves one', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: { Interrupt: [THEIR_INTERRUPT] } })
  const integ = openIntegration(f.host)
  integ.install()
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT, OUR_INTERRUPT])
  assert.equal(f.interrupt.asked, 1)
  integ.install()
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT, OUR_INTERRUPT])
})

test('install with interruptKnown true on a fresh file adds Interrupt alone', () => {
  const f = fakeIntegration({ interruptIs: true })
  openIntegration(f.host).install()
  assert.deepEqual(hooksOf(f).Interrupt, [OUR_INTERRUPT])
})

test('install with interruptKnown false: ours taken out, theirs kept; only ours: the event removed', () => {
  const f = fakeIntegration({ interruptIs: false })
  f.writeSettings({ hooks: { Interrupt: [OUR_INTERRUPT, THEIR_INTERRUPT] } })
  openIntegration(f.host).install()
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT])

  const g = fakeIntegration({ interruptIs: false })
  g.writeSettings({ hooks: { Interrupt: [OUR_INTERRUPT] } })
  openIntegration(g.host).install()
  assert.equal('Interrupt' in hooksOf(g), false)

  // A group mixing ours and theirs keeps theirs.
  const h = fakeIntegration({ interruptIs: false })
  h.writeSettings({ hooks: { Interrupt: [{ hooks: [THEIR_INTERRUPT.hooks[0], OUR_INTERRUPT.hooks[0]] }] } })
  openIntegration(h.host).install()
  assert.deepEqual(hooksOf(h).Interrupt, [THEIR_INTERRUPT])
})

test('install with interruptKnown false and no Interrupt leaves none', () => {
  const f = fakeIntegration({ interruptIs: false })
  openIntegration(f.host).install()
  assert.equal('Interrupt' in hooksOf(f), false)
})

test('install with interruptKnown null leaves Interrupt exactly as it is', () => {
  const odd = [{ hooks: [{ type: 'http', url: PREFIX + 'old-secret', timeout: 3 }] }, THEIR_INTERRUPT, {}]
  const f = fakeIntegration()
  f.writeSettings({ hooks: { Interrupt: odd } })
  openIntegration(f.host).install()
  assert.equal(JSON.stringify(hooksOf(f).Interrupt), JSON.stringify(odd))
  assert.equal(f.interrupt.asked, 1)

  const g = fakeIntegration()
  openIntegration(g.host).install()
  assert.equal('Interrupt' in hooksOf(g), false)
})

test('install refuses an Interrupt that is not an array', () => {
  const f = fakeIntegration({ interruptIs: true })
  const text = f.writeSettings({ hooks: { Interrupt: { hooks: [] } } })
  assert.throws(() => openIntegration(f.host).install())
  assert.equal(f.readSettingsText(), text)
})

test('status().hooks.installed is the same with and without our Interrupt', () => {
  for (const known of [true, false]) {
    const f = fakeIntegration({ interruptIs: known })
    const st = openIntegration(f.host).install()
    assert.equal(st.hooks.installed, true)
  }
  const f = fakeIntegration()
  f.writeSettings({ hooks: fullInstall() })
  const integ = openIntegration(f.host)
  assert.equal(integ.status().hooks.installed, true)
  f.writeSettings({ hooks: fullInstall({ Interrupt: [OUR_INTERRUPT] }) })
  assert.equal(integ.status().hooks.installed, true)
  // Only Interrupt of ours: not installed.
  f.writeSettings({ hooks: { Interrupt: [OUR_INTERRUPT] } })
  assert.equal(integ.status().hooks.installed, false)
})

test('addMissingHooks never adds Interrupt', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall({ StopFailure: undefined }) })
  assert.equal(openIntegration(f.host).addMissingHooks(), true)
  assert.equal('Interrupt' in hooksOf(f), false)
})

// ---- syncInterrupt

test('syncInterrupt adds ours when known and missing: backup, log, true; theirs kept', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall({ Interrupt: [THEIR_INTERRUPT] }), model: 'opus' })
  assert.equal(openIntegration(f.host).syncInterrupt(), true)
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT, OUR_INTERRUPT])
  assert.equal(f.readSettings().model, 'opus')
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [ADDED])
  assert.equal(f.interrupt.asked, 1)
})

test('syncInterrupt adds ours when the event is missing altogether', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall() })
  assert.equal(openIntegration(f.host).syncInterrupt(), true)
  assert.deepEqual(hooksOf(f).Interrupt, [OUR_INTERRUPT])
})

test('syncInterrupt takes ours out when not known: backup, log, true; theirs kept, or the event dropped', () => {
  const f = fakeIntegration({ interruptIs: false })
  f.writeSettings({ hooks: fullInstall({ Interrupt: [THEIR_INTERRUPT, OUR_INTERRUPT] }) })
  assert.equal(openIntegration(f.host).syncInterrupt(), true)
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT])
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [TOOK_OUT])

  const g = fakeIntegration({ interruptIs: false })
  g.writeSettings({ hooks: fullInstall({ Interrupt: [OUR_INTERRUPT] }) })
  assert.equal(openIntegration(g.host).syncInterrupt(), true)
  assert.equal('Interrupt' in hooksOf(g), false)
})

test('syncInterrupt does nothing for null, an already-right file, a non-array Interrupt', () => {
  const cases: [boolean | null, Record<string, unknown>][] = [
    [null, fullInstall()],
    [null, fullInstall({ Interrupt: [OUR_INTERRUPT] })],
    [true, fullInstall({ Interrupt: [THEIR_INTERRUPT, OUR_INTERRUPT] })],
    [false, fullInstall()],
    [false, fullInstall({ Interrupt: [THEIR_INTERRUPT] })],
    [true, fullInstall({ Interrupt: { hooks: [] } })],
    [false, fullInstall({ Interrupt: 'x' })],
  ]
  for (const [known, hooks] of cases) {
    const f = fakeIntegration({ interruptIs: known })
    const text = f.writeSettings({ hooks })
    assert.equal(openIntegration(f.host).syncInterrupt(), false, JSON.stringify([known, hooks.Interrupt]))
    assert.equal(f.readSettingsText(), text)
    assert.equal(backups(f).length, 0)
  }
})

test('syncInterrupt does nothing before the required hooks are installed, and does not ask', () => {
  for (const hooks of [undefined, {}, fullInstall({ Stop: undefined }), { Interrupt: [THEIR_INTERRUPT] }]) {
    const f = fakeIntegration({ interruptIs: true })
    const text = f.writeSettings(hooks === undefined ? { model: 'opus' } : { hooks })
    assert.equal(openIntegration(f.host).syncInterrupt(), false)
    assert.equal(f.readSettingsText(), text)
    assert.equal(f.interrupt.asked, 0)
  }
  // No settings file at all: nothing made.
  const g = fakeIntegration({ interruptIs: true })
  assert.equal(openIntegration(g.host).syncInterrupt(), false)
  assert.equal(fs.existsSync(g.settingsFile), false)
})

test('syncInterrupt in a devCopy reads and writes nothing', () => {
  const f = fakeIntegration({ interruptIs: true, devCopy: true })
  const text = f.writeSettings({ hooks: fullInstall() })
  assert.equal(openIntegration(f.host).syncInterrupt(), false)
  assert.equal(f.readSettingsText(), text)
  assert.equal(f.interrupt.asked, 0)
})

test('syncInterrupt on a file that is not valid JSON: false, no throw, untouched, a fixed log line', () => {
  const f = fakeIntegration({ interruptIs: true })
  const text = f.writeSettings('{ "hooks": SECRETWORD ')
  let out: boolean | undefined
  assert.doesNotThrow(() => { out = openIntegration(f.host).syncInterrupt() })
  assert.equal(out, false)
  assert.equal(f.readSettingsText(), text)
  assert.equal(backups(f).length, 0)
  assert.equal(JSON.stringify(f.logs).includes('SECRETWORD'), false)
})

test('syncInterrupt never throws when interruptKnown throws', () => {
  const f = fakeIntegration({ interruptKnown: () => { throw new Error('SECRETWORD') } })
  const text = f.writeSettings({ hooks: fullInstall() })
  assert.equal(openIntegration(f.host).syncInterrupt(), false)
  assert.equal(f.readSettingsText(), text)
  assert.equal(JSON.stringify(f.logs).includes('SECRETWORD'), false)
})

test('syncInterrupt both ways on one file: true, false, true ends with one group of ours', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall({ Interrupt: [THEIR_INTERRUPT] }) })
  const integ = openIntegration(f.host)
  assert.equal(integ.syncInterrupt(), true)
  f.interrupt.known = false
  assert.equal(integ.syncInterrupt(), true)
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT])
  f.interrupt.known = true
  assert.equal(integ.syncInterrupt(), true)
  assert.equal(integ.syncInterrupt(), false)
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT, OUR_INTERRUPT])
  assert.deepEqual(logLines(f), [ADDED, TOOK_OUT, ADDED])
})

// ---- atStart

test('atStart with interruptKnown true on an installed file adds ours', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall({}, f.support) })
  openIntegration(f.host).atStart()
  assert.deepEqual(hooksOf(f).Interrupt, [OUR_INTERRUPT])
  assert.deepEqual(logLines(f), [ADDED])
})

test('atStart with interruptKnown false takes ours out', () => {
  const f = fakeIntegration({ interruptIs: false })
  f.writeSettings({ hooks: fullInstall({ Interrupt: [OUR_INTERRUPT, THEIR_INTERRUPT] }, f.support) })
  openIntegration(f.host).atStart()
  assert.deepEqual(hooksOf(f).Interrupt, [THEIR_INTERRUPT])
  assert.deepEqual(logLines(f), [TOOK_OUT])
})

test('atStart runs syncInterrupt after addMissingHooks, and heals a stale Interrupt url first', () => {
  const f = fakeIntegration({ interruptIs: true })
  const stale = { hooks: [{ type: 'http', url: PREFIX + 'old', timeout: 10 }] }
  f.writeSettings({ hooks: fullInstall({ StopFailure: undefined, Interrupt: [stale] }, f.support) })
  openIntegration(f.host).atStart()
  assert.deepEqual(hooksOf(f).Interrupt, [OUR_INTERRUPT])
  assert.deepEqual(logLines(f), ['hooks: the secret brought up to date', 'hooks: added StopFailure'])
})

test('atStart in a devCopy does not ask interruptKnown', () => {
  const f = fakeIntegration({ interruptIs: true, devCopy: true })
  const text = f.writeSettings({ hooks: fullInstall({}, f.support) })
  openIntegration(f.host).atStart()
  assert.equal(f.readSettingsText(), text)
  assert.equal(f.interrupt.asked, 0)
})

// ---- uninstall

test('uninstall removes our Interrupt and keeps someone else\'s', () => {
  const f = fakeIntegration({ interruptIs: true })
  f.writeSettings({ hooks: fullInstall({ Interrupt: [THEIR_INTERRUPT, OUR_INTERRUPT] }) })
  openIntegration(f.host).uninstall()
  assert.deepEqual(hooksOf(f), { Interrupt: [THEIR_INTERRUPT] })

  const g = fakeIntegration({ interruptIs: true })
  g.writeSettings({ hooks: fullInstall({ Interrupt: [OUR_INTERRUPT] }), model: 'opus' })
  openIntegration(g.host).uninstall()
  assert.deepEqual(g.readSettings(), { model: 'opus' })
})
