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
  assert.deepEqual(tail.filter(n => n !== 'killProcess'), ['pressKeys', 'endTerminal', 'deleteTranscript'])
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
    // Fresh as of the moment the rows were read: the read after the last sleep before cleanup.
    const reads = host.called('terminalScreen')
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
    assert.deepEqual(clock.sleeps, [300, 300, 300, 700, 400, 400])
    assert.equal(clock.t - t0, 300 * 3 + 700 + 400 * 2)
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
    const reads = host.called('terminalScreen').filter(c => c.t > host.called('typeInto')[0].t - 1)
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
