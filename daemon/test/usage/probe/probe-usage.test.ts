import { test, describe, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openUsageProbe, PROBE_VARS } from '../../../src/usage/probe/probe.ts'
import { FakeClock, FakeHost, fixture } from './helpers.ts'

const hosts: FakeHost[] = []
afterEach(() => { for (const h of hosts.splice(0)) h.cleanup() })

const MIN = 60_000
/** Monday 19 October 2026, 10:00 in India (CHANGE-1.md). */
const NOW = Date.UTC(2026, 9, 19, 4, 30)
/** That wall time in India (Asia/Kolkata, UTC+5:30). */
const ist = (mo: number, d: number, h = 0, mi = 0): number => Date.UTC(2026, mo, d, h - 5, mi - 30)

function setup() {
  const clock = new FakeClock(NOW)
  const host = new FakeHost(clock)
  hosts.push(host)
  return { clock, host, probe: openUsageProbe(host, clock) }
}

const SDK_OK = {
  ok: true as const,
  fiveHour: { pct: 38, resetsAt: ist(9, 19, 11, 30) },
  sevenDay: { pct: 54, resetsAt: ist(9, 23, 9) },
  noFive: false,
  models: [{ label: 'Fable', pct: 29, resetsAt: ist(9, 22, 18) }],
  at: NOW - 1000,
}

describe('probeUsage', () => {
  test('two calls at once share one look', async () => {
    const { host, probe } = setup()
    let open!: () => void
    host.sdkGate = new Promise(r => { open = r })
    const a = probe.probeUsage('first')
    const b = probe.probeUsage('second')
    assert.equal(a, b)
    open()
    assert.deepEqual(await Promise.all([a, b]), [true, true])
    assert.equal(host.called('askSdk').length, 1)
    assert.equal(host.called('startTerminal').length, 1)
    assert.deepEqual(host.called('debugStart').map(c => c.args), [[{ reason: 'first' }]])
    // Once it is over, a new call makes a new look.
    await probe.probeUsage('third')
    assert.equal(host.called('askSdk').length, 2)
  })

  test('the SDK path offers what the SDK gave and starts no terminal', async () => {
    const { clock, host, probe } = setup()
    host.sdk = SDK_OK
    const realAsk = host.askSdk.bind(host)
    host.askSdk = async (f, e) => { clock.t += 250; return realAsk(f, e) }
    assert.equal(await probe.probeUsage('hourly'), true)
    assert.deepEqual(host.called('askSdk').map(c => c.args), [[host.folder, PROBE_VARS]])
    assert.ok(host.names().indexOf('hideFolder') < host.names().indexOf('askSdk'))
    assert.deepEqual(host.called('offerPlanWindows').map(c => c.args), [[SDK_OK.fiveHour, SDK_OK.sevenDay, SDK_OK.at, false]])
    assert.deepEqual(host.called('offerModelWeeks').map(c => c.args), [[SDK_OK.models, SDK_OK.at]])
    assert.deepEqual(host.called('setProbeHealth').map(c => c.args), [[true, null]])
    assert.deepEqual(host.called('debugEnd').map(c => c.args), [[{ reason: 'hourly', ok: true, read: 'sdk', ms: 250 }]])
    assert.deepEqual(host.logs, ['usage probe (hourly), by the SDK: 5-hour 38%, week 54%, Fable 29%'])
    for (const name of ['newTerminalId', 'startTerminal', 'typeInto', 'pressKeys', 'endTerminal', 'findClaude']) {
      assert.equal(host.called(name).length, 0, name)
    }
  })

  test('the SDK path: noFive only when the look says so, has no 5-hour window and has a week', async () => {
    const cases: [typeof SDK_OK['fiveHour'] | null, typeof SDK_OK['sevenDay'] | null, boolean, boolean, string][] = [
      [null, SDK_OK.sevenDay, true, true, 'no 5-hour window, week 54%'],
      [null, SDK_OK.sevenDay, false, false, 'week 54%'],
      [SDK_OK.fiveHour, SDK_OK.sevenDay, true, false, '5-hour 38%, week 54%'],
      [null, null, true, false, ''],
    ]
    for (const [fiveHour, sevenDay, saysNoFive, noFive, said] of cases) {
      const { host, probe } = setup()
      host.sdk = { ...SDK_OK, fiveHour, sevenDay, noFive: saysNoFive, models: [] }
      await probe.probeUsage('x')
      assert.equal(host.called('offerPlanWindows')[0].args[3], noFive)
      assert.equal(host.logs[0], `usage probe (x), by the SDK: ${said}`)
    }
  })

  test('a failing SDK falls back to the screen', async () => {
    const { host, probe } = setup()
    host.sdk = { ok: false, why: 'not signed in to the SDK' }
    assert.equal(await probe.probeUsage('every 15 minutes'), true)
    assert.equal(host.called('startTerminal').length, 1)
    const [offer] = host.called('offerPlanWindows')
    assert.deepEqual(offer.args.slice(0, 2), [{ pct: 38, resetsAt: ist(9, 19, 11, 30) }, { pct: 54, resetsAt: ist(9, 23, 9) }])
    assert.equal(typeof offer.args[2], 'number')
    assert.equal(offer.args[3], false)
    // The weeks are offered with no time.
    assert.deepEqual(host.called('offerModelWeeks').map(c => c.args), [[[
      { label: 'Sonnet', pct: 6, resetsAt: ist(9, 23, 9) },
      { label: 'Fable', pct: 29, resetsAt: ist(9, 22, 18) },
    ]]])
    assert.deepEqual(host.called('setProbeHealth').map(c => c.args), [[true, null]])
    const [end] = host.called('debugEnd')
    const fields = end.args[0] as { reason: string; ok: boolean; read: string; ms: number }
    assert.deepEqual({ ...fields, ms: 0 }, { reason: 'every 15 minutes', ok: true, read: 'read', ms: 0 })
    assert.ok(fields.ms > 0)
    assert.deepEqual(host.logs, [
      "usage probe (every 15 minutes): the SDK's usage call gave nothing (not signed in to the SDK), so reading the screen",
      'usage probe (every 15 minutes): 5-hour 38%, week 54%; Sonnet 6%, Fable 29%',
    ])
  })

  test('the screen path: a week and no session row is noFive, and no model weeks are said', async () => {
    const { host, probe } = setup()
    host.rowScreens = [[
      '  Current week (all models)', '  ███  62% used', '  Resets Nov 4, 10am (UTC)', '',
    ].join('\n')]
    await probe.probeUsage('x')
    assert.deepEqual(host.called('offerPlanWindows')[0].args.slice(0, 2), [null, { pct: 62, resetsAt: Date.UTC(2026, 10, 4, 10) }])
    assert.equal(host.called('offerPlanWindows')[0].args[3], true)
    assert.equal(host.logs[1], 'usage probe (x): no 5-hour window, week 62%; no per-model weeks')
  })

  test('the screen path, read but not fresh: no plan windows offered, nothing said but the weeks', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('refreshing.txt')]
    assert.equal(await probe.probeUsage('x'), true)
    assert.equal(host.called('offerPlanWindows').length, 0)
    assert.equal(host.called('offerModelWeeks').length, 1)
    assert.equal(host.logs[1], 'usage probe (x): Sonnet 6%, Fable 29%')
  })

  for (const name of ['partial.txt', 'breakdown-unavailable.txt']) {
    test(`${name}: the weeks marked stale and kept, again in 2 minutes; the next good look offers them`, async () => {
      const { host, probe } = setup()
      host.rowScreens = [fixture(name)]
      assert.equal(probe.waitMs(), 15 * MIN)
      assert.equal(await probe.probeUsage('hourly'), true)
      assert.equal(host.called('markModelWeeksStale').length, 1)
      assert.equal(host.called('offerModelWeeks').length, 0)
      assert.equal(host.called('offerPlanWindows').length, 1)
      assert.deepEqual(host.called('setProbeHealth').map(c => c.args), [[true, null]])
      const partial = name === 'partial.txt' ? 'Partial usage data (rate limited)' : 'Per-model breakdown unavailable (rate limited)'
      assert.equal(host.logs[1], `usage probe (hourly): 5-hour 38%, week 54%; per-model weeks unavailable (${partial}); keeping the last ones, again in 2 minutes`)
      assert.equal(probe.waitMs(), 2 * MIN)
      assert.equal(probe.waitMs(false, false), 2 * MIN)
      assert.equal(probe.waitMs(true), 2 * MIN)

      host.rowScreens = [fixture('max-fable.txt')]
      assert.equal(await probe.probeUsage('again after an unavailable breakdown'), true)
      assert.equal(host.called('offerModelWeeks').length, 1)
      assert.equal(probe.waitMs(), 15 * MIN)
    })
  }

  test('partial and not fresh: nothing said before the breakdown', async () => {
    const { host, probe } = setup()
    host.rowScreens = [`${fixture('partial.txt')}\n  Refreshing…\n`]
    await probe.probeUsage('x')
    assert.equal(host.logs[1], 'usage probe (x): per-model weeks unavailable (Partial usage data (rate limited)); keeping the last ones, again in 2 minutes')
  })

  test('three failures in a row set the health with the first failure\'s start; the wait doubles', async () => {
    const { clock, host, probe } = setup()
    host.claude = null
    const starts: number[] = []
    for (let i = 0; i < 4; i++) {
      starts.push(clock.t)
      assert.equal(await probe.probeUsage('hourly'), false)
      assert.equal(probe.waitMs(), Math.min(15 * MIN * 2 ** (i + 1), 240 * MIN))
      clock.t += 5 * MIN
    }
    assert.deepEqual(host.called('setProbeHealth').map(c => c.args), [[false, starts[0]], [false, starts[0]]])
    assert.equal(probe.waitMs(true), Math.min(2 * MIN * 16, 240 * MIN))
    assert.equal(host.logs[1], "usage probe (hourly) couldn't read /usage: no_claude")
    assert.deepEqual(host.called('debugEnd')[0].args, [{ reason: 'hourly', ok: false, read: 'no_claude', ms: 0 }])

    // A good look clears it all.
    host.claude = '/stand-in/claude-never-run'
    assert.equal(await probe.probeUsage('hourly'), true)
    assert.deepEqual(host.called('setProbeHealth').pop()!.args, [true, null])
    assert.equal(probe.waitMs(), 15 * MIN)
    // And the next run of failures counts from its own first start.
    host.claude = null
    const again: number[] = []
    for (let i = 0; i < 3; i++) {
      clock.t += MIN
      again.push(clock.t)
      await probe.probeUsage('hourly')
    }
    assert.deepEqual(host.called('setProbeHealth').pop()!.args, [false, again[0]])
  })

  test('an SDK success clears the failures', async () => {
    const { host, probe } = setup()
    host.claude = null
    await probe.probeUsage('x')
    assert.equal(probe.waitMs(), 30 * MIN)
    host.sdk = SDK_OK
    await probe.probeUsage('x')
    assert.equal(probe.waitMs(), 15 * MIN)
  })

  test('a failure log carries the last 4 non-blank lines of the screen, trimmed, cut to 300', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('loading.txt')]
    await probe.probeUsage('hourly')
    const rule = '─'.repeat(100)
    assert.equal(host.logs[1], `usage probe (hourly) couldn't read /usage: no_screen [${rule} / Settings:  Status   Config   Usage   Stats / Loading usage data… / Esc to cancel]`)

    const { host: h2, probe: p2 } = setup()
    h2.rowScreens = [`  a\n\n  ${'x'.repeat(400)}   \n\n`]
    await p2.probeUsage('y')
    assert.equal(h2.logs[1], `usage probe (y) couldn't read /usage: no_screen [${`a / ${'x'.repeat(400)}`.slice(0, 300)}]`)
  })

  test('a failure with no screen text logs no brackets', async () => {
    const { host, probe } = setup()
    host.boxScreens = [null]
    host.alive = false
    await probe.probeUsage('hourly')
    assert.equal(host.logs[1], "usage probe (hourly) couldn't read /usage: ended")
  })

  test('an error screen is a failure', async () => {
    const { host, probe } = setup()
    host.rowScreens = [fixture('error.txt')]
    assert.equal(await probe.probeUsage('x'), false)
    assert.match(host.logs[1], /^usage probe \(x\) couldn't read \/usage: error: Failed to load usage data \[/)
  })

  test('works taken off the object', async () => {
    const { host } = setup()
    host.sdk = SDK_OK
    const { probeUsage, waitMs } = openUsageProbe(host, new FakeClock())
    assert.equal(await probeUsage('x'), true)
    assert.equal(waitMs(), 15 * MIN)
  })
})
