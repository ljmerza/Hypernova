import { test, describe, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openUsageProbe, PROBE_FLAGS, PROBE_VARS } from '../../../src/usage/probe/probe.ts'
import { readAllowanceScreen } from '../../../src/usage/probe/screen.ts'
import { BOX_SCREEN, FakeClock, FakeHost, TRUST_SCREEN, UUID, dialog, fixture } from './helpers.ts'

const hosts: FakeHost[] = []
afterEach(() => { for (const h of hosts.splice(0)) h.cleanup() })

function setup() {
  const clock = new FakeClock()
  const host = new FakeHost(clock)
  hosts.push(host)
  return { clock, host, probe: openUsageProbe(host, clock) }
}

/** Esc once, the terminal ended, the transcript deleted, in that order, at the very end. */
function assertCleanedUp(host: FakeHost): void {
  assert.deepEqual(host.called('pressKeys').map(c => c.args), [['term-1', '\x1b']])
  assert.equal(host.called('endTerminal').length, 1)
  assert.equal(host.called('deleteTranscript').length, 1)
  const names = host.names()
  const tail = names.slice(names.indexOf('pressKeys'))
  // Between the Esc and the end, only looks at the screen (the wait for the Esc to close /usage).
  assert.deepEqual(tail.filter(n => n !== 'killProcess' && n !== 'terminalScreen' && n !== 'terminalAlive'), ['pressKeys', 'endTerminal', 'deleteTranscript'])
}

describe('runProbe', () => {
  test('no program given: no_claude at once, nothing started, no folder made', async () => {
    const { host, probe } = setup()
    assert.deepEqual(await probe.runProbe({ file: null }), { ok: false, why: 'no_claude', screen: null, text: null })
    assert.deepEqual(host.names(), [])
  })

  test('no program found: no_claude at once, nothing started, no folder made', async () => {
    const { host, probe } = setup()
    host.claude = null
    assert.deepEqual(await probe.runProbe(), { ok: false, why: 'no_claude', screen: null, text: null })
    assert.deepEqual(host.names(), ['findClaude'])
  })

  test('trust question, box, loading, rows: read and fresh, and exactly what it starts, types and presses', async () => {
    const { clock, host, probe } = setup()
    host.boxScreens = [null, TRUST_SCREEN, TRUST_SCREEN, BOX_SCREEN]
    host.rowScreens = [fixture('loading.txt'), fixture('loading.txt'), fixture('max-fable.txt')]
    const t0 = clock.t
    const r = await probe.runProbe()

    assert.equal(r.ok, true)
    assert.equal(r.why, 'read')
    assert.equal(r.text, fixture('max-fable.txt'))
    assert.equal(typeof r.at, 'number')
    assert.deepEqual(r.screen, readAllowanceScreen(fixture('max-fable.txt'), r.at!))
    // Fresh as of the moment the rows were read: the last read before the Esc.
    const escAt = host.calls.indexOf(host.called('pressKeys')[0])
    const reads = host.calls.slice(0, escAt).filter(c => c.name === 'terminalScreen')
    assert.equal(r.at, reads[reads.length - 1].t)

    assert.deepEqual(host.called('hideFolder').map(c => c.args), [[host.folder]])
    const [start] = host.called('startTerminal')
    const o = start.args[0] as { id: string; cwd: string; file: string; args: string[]; extraEnv: Record<string, string>; cols: number; rows: number; sessionId: string }
    assert.equal(o.id, 'term-1')
    assert.equal(o.cwd, host.folder)
    assert.equal(o.file, '/stand-in/claude-never-run')
    assert.match(o.sessionId, UUID)
    assert.deepEqual(o.args, [...PROBE_FLAGS, '--session-id', o.sessionId])
    assert.equal(o.args.length, 5)
    assert.deepEqual(o.extraEnv, PROBE_VARS)
    assert.equal(o.cols, 100)
    assert.equal(o.rows, 50)
    // Which transcript folders existed was noted before the terminal started.
    assert.ok(host.names().indexOf('transcriptFolders') < host.names().indexOf('startTerminal'))

    assert.deepEqual(host.called('typeInto').map(c => c.args), [['term-1', '/usage']])
    // 700 ms between the box being seen and the typing.
    const boxSeen = host.called('terminalScreen').filter(c => c.t < host.called('typeInto')[0].t).pop()!
    assert.equal(host.called('typeInto')[0].t - boxSeen.t, 700)
    assertCleanedUp(host)
    assert.deepEqual(host.called('deleteTranscript')[0].args, [
      host.claudeConfigDir, host.folder, o.sessionId,
      { [`${host.claudeConfigDir}/projects/existing`]: true, [`${host.claudeConfigDir}/projects/new-one`]: false },
    ])
    assert.equal(host.called('killProcess').length, 0)
    // Looks every 300 ms for the box, linking each time; every 400 ms for the rows.
    assert.equal(host.called('linkTerminal').length, 4)
    // Then 100 ms after the Esc, one look shows the rows gone, and the terminal is ended.
    assert.deepEqual(clock.sleeps, [300, 300, 300, 700, 400, 400, 100])
    assert.equal(clock.t - t0, 300 * 3 + 700 + 400 * 2 + 100)
  })

  test('options: file, size and config folder are used as given', async () => {
    const { host, probe } = setup()
    const r = await probe.runProbe({ file: '/stand-in/other', cols: 120, rows: 60, configDir: `${host.root}/other-config` })
    assert.equal(r.ok, true)
    const o = host.called('startTerminal')[0].args[0] as { file: string; cols: number; rows: number }
    assert.deepEqual([o.file, o.cols, o.rows], ['/stand-in/other', 120, 60])
    assert.equal(host.called('findClaude').length, 0)
    assert.deepEqual(host.called('transcriptFolders')[0].args, [`${host.root}/other-config`, host.folder])
    assert.equal(host.called('deleteTranscript')[0].args[0], `${host.root}/other-config`)
  })

  test('a dialog: blocked by its title, nothing typed, the terminal ended', async () => {
    const { host, probe } = setup()
    host.boxScreens = [dialog('Update available', 'Install now', 'Later')]
    const r = await probe.runProbe()
    assert.equal(r.ok, false)
    assert.equal(r.why, 'blocked: Update available')
    assert.equal(r.text, host.boxScreens[0])
    assert.equal(host.called('typeInto').length, 0)
    assertCleanedUp(host)
  })

  test('a dialog with no title: by its first option; with neither: "a dialog"', async () => {
    let { host, probe } = setup()
    host.boxScreens = [dialog('', 'Install now', 'Later')]
    assert.equal((await probe.runProbe()).why, 'blocked: Install now')
    assert.equal(host.called('typeInto').length, 0)
    ;({ host, probe } = setup())
    host.boxScreens = [dialog('')]
    assert.equal((await probe.runProbe()).why, 'blocked: a dialog')
    assert.equal(host.called('typeInto').length, 0)
    assertCleanedUp(host)
  })

  test('the terminal gone while waiting for the box: ended', async () => {
    const { host, probe } = setup()
    host.boxScreens = [null]
    host.alive = false
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'ended'])
    assert.equal(host.called('typeInto').length, 0)
    assertCleanedUp(host)
  })

  test('the terminal gone while waiting for the rows: ended', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('loading.txt'), null]
    const realTypeInto = host.typeInto.bind(host)
    host.typeInto = async (id, text) => {
      const t = await realTypeInto(id, text)
      host.alive = false
      return t
    }
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'ended'])
    assert.equal(r.text, fixture('loading.txt'))
    assert.equal(r.screen?.loading, true)
    assertCleanedUp(host)
  })

  test('an unreadable screen while alive is looked at again', async () => {
    const { host, probe } = setup()
    host.boxScreens = [null, null, BOX_SCREEN]
    host.rowScreens = [null, fixture('max-fable.txt')]
    assert.equal((await probe.runProbe()).why, 'read')
  })

  test('no box in 30 s: no_input', async () => {
    const { clock, host, probe } = setup()
    host.boxScreens = ['  Starting…\n']
    const t0 = clock.t
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'no_input'])
    assert.ok(clock.t - t0 >= 30_000 && clock.t - t0 < 30_300 + 1)
    assert.equal(host.called('typeInto').length, 0)
    assertCleanedUp(host)
  })

  test('"Refreshing…" for over 8 s: read, but not fresh (at null)', async () => {
    const { clock, host, probe } = setup()
    host.rowScreens = [fixture('refreshing.txt')]
    const r = await probe.runProbe()
    assert.equal(r.ok, true)
    assert.equal(r.why, 'read')
    assert.equal(r.at, null)
    assert.equal(r.screen?.loading, true)
    const escAt = host.calls.indexOf(host.called('pressKeys')[0])
    const reads = host.calls.slice(0, escAt).filter(c => c.name === 'terminalScreen' && c.t > host.called('typeInto')[0].t - 1)
    assert.ok(reads[reads.length - 1].t - reads[0].t > 8000)
    assert.ok(reads[reads.length - 2].t - reads[0].t <= 8000)
    assert.ok(clock.t > 0)
    assertCleanedUp(host)
  })

  test('"Refreshing…" then fresh numbers within 8 s: read and fresh', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('refreshing.txt'), fixture('refreshing.txt'), fixture('max-fable.txt')]
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    assert.equal(typeof r.at, 'number')
  })

  test('the screen says an error: error: Failed to load usage data', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('loading.txt'), fixture('error.txt')]
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'error: Failed to load usage data'])
    assert.equal(r.screen?.error, 'Failed to load usage data')
    assertCleanedUp(host)
  })

  test('no rows in 20 s: no_screen', async () => {
    const { clock, host, probe } = setup()
    host.rowScreens = [fixture('loading.txt')]
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'no_screen'])
    const typedAt = host.called('typeInto')[0].t
    assert.ok(clock.t - typedAt >= 20_000 && clock.t - typedAt <= 20_400)
    assertCleanedUp(host)
  })

  test('typing refused: not_typed: <reason>', async () => {
    const { host, probe } = setup()
    host.typed = { ok: false, reason: 'no input box' }
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'not_typed: no input box'])
    assert.equal(host.called('typeInto').length, 1)
    assertCleanedUp(host)
  })

  test('a host that throws while starting: failed, logged, and still ended and deleted', async () => {
    const { host, probe } = setup()
    host.startThrows = new Error('pty exploded')
    const r = await probe.runProbe()
    assert.deepEqual(r, { ok: false, why: 'failed', screen: null, text: null })
    assert.ok(host.logs.some(l => l.startsWith('usage probe failed') && l.includes('pty exploded')))
    assert.equal(host.called('typeInto').length, 0)
    assertCleanedUp(host)
  })

  test('anything else that throws: failed, and still ended and deleted', async () => {
    const { host, probe } = setup()
    host.terminalScreen = async () => { throw new Error('screen gone wrong') }
    const r = await probe.runProbe()
    assert.deepEqual([r.ok, r.why], [false, 'failed'])
    assertCleanedUp(host)
  })

  test('cleanup steps that throw do not stop the others', async () => {
    const { host, probe } = setup()
    host.pressKeys = () => { throw new Error('no keys') }
    host.endThrows = true
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    assert.equal(host.called('killProcess').length, 1)
    assert.equal(host.called('deleteTranscript').length, 1)
  })

  test('an end that returns false: killProcess(pid)', async () => {
    const { host, probe } = setup()
    host.endResult = false
    await probe.runProbe()
    assert.deepEqual(host.called('killProcess').map(c => c.args), [[4242]])
    const names = host.names()
    assert.ok(names.indexOf('endTerminal') < names.indexOf('killProcess'))
    assert.ok(names.indexOf('killProcess') < names.indexOf('deleteTranscript'))
  })

  test('an end that returns false with no process id: nothing to kill', async () => {
    const { host, probe } = setup()
    host.endResult = false
    host.pid = null
    await probe.runProbe()
    assert.equal(host.called('killProcess').length, 0)
    assert.equal(host.called('deleteTranscript').length, 1)
  })

  test('works taken off the object', async () => {
    const { probe } = setup()
    const { runProbe } = probe
    assert.equal((await runProbe()).why, 'read')
  })
})

describe('runProbe: the Esc arrives before the terminal ends', () => {
  /** The calls between the Esc and the end of the terminal. */
  function betweenEscAndEnd(host: FakeHost) {
    const esc = host.calls.indexOf(host.called('pressKeys')[0])
    const end = host.calls.indexOf(host.called('endTerminal')[0])
    assert.ok(esc >= 0 && esc < end)
    return { esc: host.calls[esc], end: host.calls[end], between: host.calls.slice(esc + 1, end) }
  }

  test('after a read: not ended while the rows are still there, ended once they are gone', async () => {
    const { clock, host, probe } = setup()
    const rows = fixture('max-fable.txt')
    host.escScreens = [rows, rows, rows, BOX_SCREEN]
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    assert.equal(r.text, rows)
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.deepEqual(between.map(c => c.name), ['terminalScreen', 'terminalScreen', 'terminalScreen', 'terminalScreen'])
    // About every 100 ms; ended right after the read that shows the rows gone.
    assert.deepEqual(between.map(c => c.t - esc.t), [100, 200, 300, 400])
    assert.equal(end.t - esc.t, 400)
    assert.deepEqual(clock.sleeps.slice(-4), [100, 100, 100, 100])
    assertCleanedUp(host)
    assert.equal(host.called('typeInto').length, 1)
  })

  test('after a read under "Refreshing…": the same wait', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('refreshing.txt')]
    host.escScreens = [fixture('refreshing.txt'), BOX_SCREEN]
    const r = await probe.runProbe()
    assert.deepEqual([r.why, r.at], ['read', null])
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.equal(between.length, 2)
    assert.equal(end.t - esc.t, 200)
    assertCleanedUp(host)
  })

  test('a screen that never changes: ended after 3 s', async () => {
    const { host, probe } = setup()
    host.escScreens = [fixture('max-fable.txt')]
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.equal(end.t - esc.t, 3000)
    assert.equal(between.length, 30)
    assert.ok(between.every(c => c.name === 'terminalScreen'))
    assertCleanedUp(host)
  })

  test('an unreadable screen while the terminal is alive: still waited on', async () => {
    const { host, probe } = setup()
    host.escScreens = [null, null, BOX_SCREEN]
    await probe.runProbe()
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.deepEqual(between.map(c => c.name), ['terminalScreen', 'terminalAlive', 'terminalScreen', 'terminalAlive', 'terminalScreen'])
    assert.equal(end.t - esc.t, 300)
    assertCleanedUp(host)
  })

  test('a terminal that goes away while waiting ends the wait at once', async () => {
    const { host, probe } = setup()
    host.escScreens = [fixture('max-fable.txt'), null]
    const realPress = host.pressKeys.bind(host)
    host.pressKeys = (id, keys) => {
      realPress(id, keys)
      host.alive = false // gone, but it still shows its last screen once
    }
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.deepEqual(between.map(c => c.name), ['terminalScreen', 'terminalScreen', 'terminalAlive'])
    assert.equal(end.t - esc.t, 200)
    assertCleanedUp(host)
  })

  test('the screen call throwing while waiting: logged, and the terminal ended as before', async () => {
    const { host, probe } = setup()
    host.escScreens = [fixture('max-fable.txt')]
    const realPress = host.pressKeys.bind(host)
    host.pressKeys = (id, keys) => {
      realPress(id, keys)
      host.terminalScreen = async () => { throw new Error('screen gone wrong') }
    }
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    assert.ok(host.logs.some(l => l.includes('screen gone wrong')))
    const { esc, end } = betweenEscAndEnd(host)
    assert.equal(end.t - esc.t, 100)
    assert.equal(host.called('pressKeys').length, 1)
    assert.equal(host.called('endTerminal').length, 1)
    assert.equal(host.called('deleteTranscript').length, 1)
  })

  const failedBeforeTheRows: [string, string, (h: FakeHost) => void][] = [
    ['no rows in 20 s', 'no_screen', h => { h.rowScreens = [fixture('loading.txt')] }],
    ['an error on screen', 'error: Failed to load usage data', h => { h.rowScreens = [fixture('error.txt')] }],
    ['ended waiting for the rows', 'ended', h => { h.rowScreens = [null]; h.alive = false }],
    ['typing refused', 'not_typed: busy', h => { h.typed = { ok: false, reason: 'busy' } }],
    ['a dialog', 'blocked: Pick a theme', h => { h.boxScreens = [dialog('Pick a theme', 'Dark')] }],
    ['no box', 'no_input', h => { h.boxScreens = ['  …\n'] }],
    ['start throws', 'failed', h => { h.startThrows = new Error('boom') }],
  ]
  for (const [name, why, arrange] of failedBeforeTheRows) {
    test(`a look that failed before the rows (${name}): ended with no wait`, async () => {
      const { clock, host, probe } = setup()
      arrange(host)
      // Were the probe to wait, this screen would hold it for the full 3 s.
      host.escScreens = [fixture('max-fable.txt')]
      const r = await probe.runProbe()
      assert.equal(r.why, why)
      const { esc, end, between } = betweenEscAndEnd(host)
      assert.deepEqual(between, [])
      assert.equal(end.t, esc.t)
      assert.notEqual(clock.sleeps.at(-1), 100)
      assertCleanedUp(host)
    })
  }

  test('an Esc that could not be pressed: no wait, the terminal ended', async () => {
    const { host, probe } = setup()
    host.escScreens = [fixture('max-fable.txt')]
    host.pressKeys = (id, keys) => {
      host.calls.push({ name: 'pressKeys', args: [id, keys], t: host.clock.t })
      throw new Error('no keys')
    }
    const r = await probe.runProbe()
    assert.equal(r.why, 'read')
    const { esc, end, between } = betweenEscAndEnd(host)
    assert.deepEqual(between, [])
    assert.equal(end.t, esc.t)
    assert.equal(host.called('pressKeys').length, 1)
  })
})
