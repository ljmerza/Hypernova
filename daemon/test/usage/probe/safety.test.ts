// The rules of the job, each proven across every path a look can take:
//   1. nothing typed but `/usage`, no key but one Esc at the end, no dialog answered;
//   2. every terminal started is ended before the look returns, and its transcript deleted;
//   3. two looks never run at once.
// And the probe's own source starts no process, sends no signal and takes no folder from HOME.
import { test, describe, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { openUsageProbe } from '../../../src/usage/probe/probe.ts'
import { BOX_SCREEN, FakeClock, FakeHost, TRUST_SCREEN, dialog, fixture, settle } from './helpers.ts'

const hosts: FakeHost[] = []
afterEach(() => { for (const h of hosts.splice(0)) h.cleanup() })

function setup() {
  const clock = new FakeClock()
  const host = new FakeHost(clock)
  hosts.push(host)
  return { clock, host, probe: openUsageProbe(host, clock) }
}

/** Every way a look can go, as a change to the stand-in. */
const PATHS: [string, string, (h: FakeHost) => void][] = [
  ['read', 'read', () => {}],
  ['read after the trust question', 'read', h => { h.boxScreens = [TRUST_SCREEN, BOX_SCREEN] }],
  ['read, not fresh', 'read', h => { h.rowScreens = [fixture('refreshing.txt')] }],
  ['read, partial', 'read', h => { h.rowScreens = [fixture('partial.txt')] }],
  ['a dialog', 'blocked: Update available', h => { h.boxScreens = [dialog('Update available', 'Yes', 'No')] }],
  ['a dialog after the trust question', 'blocked: Pick a theme', h => { h.boxScreens = [TRUST_SCREEN, dialog('Pick a theme', 'Dark')] }],
  ['ended waiting for the box', 'ended', h => { h.boxScreens = [null]; h.alive = false }],
  ['ended waiting for the rows', 'ended', h => { h.rowScreens = [null]; h.alive = false }],
  ['no box', 'no_input', h => { h.boxScreens = ['  …\n'] }],
  ['no rows', 'no_screen', h => { h.rowScreens = [fixture('loading.txt')] }],
  ['an error on screen', 'error: Failed to load usage data', h => { h.rowScreens = [fixture('error.txt')] }],
  ['typing refused', 'not_typed: busy', h => { h.typed = { ok: false, reason: 'busy' } }],
  ['start throws', 'failed', h => { h.startThrows = new Error('boom') }],
  ['start gives no pid', 'read', h => { h.pid = null }],
  ['reading throws', 'failed', h => { h.terminalScreen = async () => { throw new Error('boom') } }],
  ['typing throws', 'failed', h => { h.typeInto = async () => { throw new Error('boom') } }],
  ['the end fails', 'read', h => { h.endResult = false }],
  ['the end throws', 'read', h => { h.endThrows = true }],
]

function assertRules(host: FakeHost): void {
  const starts = host.called('startTerminal')
  assert.equal(starts.length, 1)
  const o = starts[0].args[0] as { id: string; sessionId: string }
  // 1. Only `/usage`, at most once; only Esc, exactly once, after everything else the terminal saw.
  for (const c of host.called('typeInto')) assert.deepEqual(c.args, [o.id, '/usage'])
  assert.ok(host.called('typeInto').length <= 1)
  assert.deepEqual(host.called('pressKeys').map(c => c.args), [[o.id, '\x1b']])
  const names = host.names()
  const esc = names.indexOf('pressKeys')
  for (const n of ['typeInto', 'linkTerminal']) assert.ok(names.lastIndexOf(n) < esc, n)
  // After the Esc the screen is only looked at (waiting for the Esc to close /usage), and never after the end.
  assert.ok(names.lastIndexOf('terminalScreen') < names.indexOf('endTerminal'), 'terminalScreen')
  assert.ok(names.lastIndexOf('terminalAlive') < names.indexOf('endTerminal'), 'terminalAlive')
  // 2. Ended, and the transcript of exactly that session deleted, after the Esc.
  assert.deepEqual(host.called('endTerminal').map(c => c.args), [[o.id]])
  assert.ok(esc < names.indexOf('endTerminal'))
  const del = host.called('deleteTranscript')
  assert.equal(del.length, 1)
  assert.equal(del[0].args[2], o.sessionId)
  assert.ok(names.indexOf('endTerminal') < names.indexOf('deleteTranscript'))
  // A kill only when the end didn't work, and only of the terminal's own process.
  const kills = host.called('killProcess')
  const endWorked = host.endResult && !host.endThrows
  assert.equal(kills.length, !endWorked && host.pid !== null ? 1 : 0)
  for (const k of kills) assert.deepEqual(k.args, [host.pid])
  if (kills.length) assert.ok(names.indexOf('endTerminal') < names.indexOf('killProcess') && names.indexOf('killProcess') < names.indexOf('deleteTranscript'))
}

describe('the rules on every path of runProbe', () => {
  for (const [name, why, arrange] of PATHS) {
    test(name, async () => {
      const { host, probe } = setup()
      arrange(host)
      const r = await probe.runProbe()
      assert.equal(r.why, why)
      assertRules(host)
    })
  }
})

describe('the rules on every path of probeUsage', () => {
  for (const [name, why, arrange] of PATHS) {
    test(name, async () => {
      const { host, probe } = setup()
      arrange(host)
      const ok = await probe.probeUsage('hourly')
      assert.equal(ok, why === 'read')
      assertRules(host)
    })
  }
})

describe('no dialog is answered', () => {
  test('the trust question and a dialog get no key, no typing, until the one Esc at the end', async () => {
    const { host, probe } = setup()
    host.boxScreens = [TRUST_SCREEN, TRUST_SCREEN, dialog('Do you want to continue?', 'Yes', 'No')]
    const r = await probe.runProbe()
    assert.equal(r.why, 'blocked: Do you want to continue?')
    assert.equal(host.called('typeInto').length, 0)
    assert.equal(host.called('pressKeys').length, 1)
    assert.equal(host.names().filter(n => n === 'pressKeys' || n === 'typeInto').join(), 'pressKeys')
  })
})

describe('two looks never run at once', () => {
  /** A stand-in that counts its open terminals and slows each look down. */
  function slowHost() {
    const s = setup()
    let open = 0
    let most = 0
    const start = s.host.startTerminal.bind(s.host)
    s.host.startTerminal = o => { open += 1; most = Math.max(most, open); return start(o) }
    const end = s.host.endTerminal.bind(s.host)
    s.host.endTerminal = async id => { open -= 1; return end(id) }
    const screen = s.host.terminalScreen.bind(s.host)
    s.host.terminalScreen = async id => { await new Promise(r => setImmediate(r)); return screen(id) }
    s.host.rowScreens = [fixture('loading.txt'), fixture('loading.txt'), fixture('max-fable.txt')]
    return { ...s, most: () => most, open: () => open }
  }

  test('probeUsage while one runs joins it', async () => {
    const s = slowHost()
    const results = await Promise.all([s.probe.probeUsage('a'), s.probe.probeUsage('b'), s.probe.probeUsage('c')])
    assert.deepEqual(results, [true, true, true])
    assert.equal(s.host.called('startTerminal').length, 1)
    assert.equal(s.most(), 1)
    assert.equal(s.open(), 0)
  })

  test('runProbe while one runs gets that one, and probeUsage during a bare runProbe starts no second terminal', async () => {
    const s = slowHost()
    const a = s.probe.runProbe()
    const b = s.probe.runProbe({ cols: 80 })
    assert.equal(a, b)
    const c = s.probe.probeUsage('hourly')
    const refreshed = s.probe.refreshUsage()
    await Promise.all([a, b, c, refreshed])
    assert.equal(s.host.called('startTerminal').length, 1)
    assert.equal(s.most(), 1)
  })

  test('timer ticks and a limit episode while a look runs start nothing new', async () => {
    const s = slowHost()
    let open!: () => void
    s.host.sdkGate = new Promise(r => { open = r })
    s.probe.start()
    const look = s.probe.probeUsage('asked')
    s.host.broadcast!({ topic: 'identity.changed', identity: { condition: 'capped', cap: { bucket: 'short_window', refillTime: 1 }, beganTime: 1 } })
    await s.clock.advance(60_000)
    assert.equal(s.host.called('askSdk').length, 1)
    open()
    await look
    await settle()
    assert.equal(s.host.called('startTerminal').length, 1)
    assert.equal(s.most(), 1)
  })

  test('looks one after another each end their terminal first', async () => {
    const s = slowHost()
    for (let i = 0; i < 3; i++) {
      await s.probe.probeUsage('x')
      assert.equal(s.open(), 0)
    }
    assert.equal(s.host.called('startTerminal').length, 3)
    assert.equal(s.host.called('deleteTranscript').length, 3)
    assert.equal(s.most(), 1)
    // Each look its own session id.
    const ids = new Set(s.host.called('startTerminal').map(c => (c.args[0] as { sessionId: string }).sessionId))
    assert.equal(ids.size, 3)
  })
})

describe('the source itself', () => {
  const source = ['probe.ts', 'screen.ts', 'contract.ts']
    .map(f => readFileSync(join(import.meta.dirname, '../../../src/usage/probe', f), 'utf8'))
    .join('\n')
    // Comments may name things; only the code counts.
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:'"`])\/\/.*$/gm, '$1')

  test('starts no process, sends no signal', () => {
    for (const bad of ['child_process', 'process.kill', 'execFile', 'worker_threads', 'node:cluster']) {
      assert.equal(source.includes(bad), false, bad)
    }
    // Calls to spawn/exec/fork that aren't methods (a RegExp's .exec is fine).
    assert.doesNotMatch(source, /(?<![.\w])(?:spawn|spawnSync|exec|execSync|fork)\s*\(/)
  })

  test('takes no folder from HOME and names no claude path', () => {
    for (const bad of ['homedir', 'process.env', '/opt/claude', 'HOME', '/home']) {
      assert.equal(source.includes(bad), false, bad)
    }
    assert.doesNotMatch(source, /[~/'"`]\.claude\b/)
  })

  test('imports nothing outside work/ but node built-ins', () => {
    const imports = [...source.matchAll(/from\s+'([^']+)'/g)].map(m => m[1])
    for (const i of imports) assert.ok(i.startsWith('node:') || i.startsWith('./'), i)
  })

  test('the only text typed and the only key pressed', () => {
    const probe = readFileSync(join(import.meta.dirname, '../../../src/usage/probe', 'probe.ts'), 'utf8')
    assert.deepEqual([...probe.matchAll(/host\.typeInto\(([^)]*)\)/g)].map(m => m[1]), ['id, USAGE_COMMAND'])
    assert.deepEqual([...probe.matchAll(/host\.pressKeys\(([^)]*)\)/g)].map(m => m[1]), ['term.id, ESC'])
    assert.match(probe, /const USAGE_COMMAND = '\/usage'/)
    assert.match(probe, /const ESC = '\\x1b'/)
  })
})
