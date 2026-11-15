import { test, describe, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, writeFileSync, utimesSync, existsSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { openUsageProbe } from '../../../src/usage/probe/probe.ts'
import { FakeClock, FakeHost, fixture, settle } from './helpers.ts'

const hosts: FakeHost[] = []
afterEach(() => { for (const h of hosts.splice(0)) h.cleanup() })

const MIN = 60_000
const HOUR = 60 * MIN
const DAY = 24 * HOUR

function setup() {
  const clock = new FakeClock()
  const host = new FakeHost(clock)
  hosts.push(host)
  return { clock, host, probe: openUsageProbe(host, clock) }
}

const looks = (host: FakeHost): string[] => host.called('debugStart').map(c => (c.args[0] as { reason: string }).reason)

describe('waitMs', () => {
  test('the usual waits', () => {
    const { probe } = setup()
    assert.equal(probe.waitMs(), 15 * MIN)
    assert.equal(probe.waitMs(true), 2 * MIN)
    assert.equal(probe.waitMs(true, false), 2 * MIN)
    assert.equal(probe.waitMs(false, true), 15 * MIN)
    assert.equal(probe.waitMs(false, false), 60 * MIN)
  })

  test('after failures: doubled per failure, at most 4 hours', async () => {
    const { host, probe } = setup()
    host.claude = null
    await probe.probeUsage('x')
    assert.deepEqual([probe.waitMs(true), probe.waitMs(), probe.waitMs(false, false)], [4 * MIN, 30 * MIN, 120 * MIN])
    await probe.probeUsage('x')
    assert.deepEqual([probe.waitMs(true), probe.waitMs(), probe.waitMs(false, false)], [8 * MIN, 60 * MIN, 240 * MIN])
    await probe.probeUsage('x')
    assert.deepEqual([probe.waitMs(true), probe.waitMs(), probe.waitMs(false, false)], [16 * MIN, 120 * MIN, 240 * MIN])
    for (let i = 0; i < 10; i++) await probe.probeUsage('x')
    assert.equal(probe.waitMs(true), 240 * MIN)
  })
})

describe('timedLookDue', () => {
  test('null when no client is connected', () => {
    const { host, probe } = setup()
    host.clients = 0
    assert.equal(probe.timedLookDue(), null)
  })

  test('null while a look is under way (and while a bare runProbe runs)', async () => {
    const { host, probe } = setup()
    let open!: () => void
    host.sdkGate = new Promise(r => { open = r })
    const p = probe.probeUsage('x')
    assert.equal(probe.timedLookDue(), null)
    open()
    await p
    const { host: h2, probe: p2 } = setup()
    let release!: () => void
    const gate = new Promise<void>(r => { release = r })
    const realType = h2.typeInto.bind(h2)
    h2.typeInto = async (id, t) => { await gate; return realType(id, t) }
    const r = p2.runProbe()
    await settle()
    assert.equal(p2.timedLookDue(), null)
    release()
    await r
    assert.equal(p2.timedLookDue(), 'every 15 minutes')
  })

  test('null when the usage is stale', () => {
    const { host, probe } = setup()
    host.stale = true
    assert.equal(probe.timedLookDue(), null)
  })

  test('each reason, when no look has been made yet', async () => {
    const { clock, host, probe } = setup()
    host.working = true
    assert.equal(probe.timedLookDue(), 'while working')
    host.working = false
    assert.equal(probe.timedLookDue(), 'every 15 minutes')
    host.phones = 0
    assert.equal(probe.timedLookDue(), 'hourly')
    host.rowScreens = [fixture('partial.txt')]
    const t0 = clock.t
    await probe.probeUsage('x')
    assert.equal(probe.timedLookDue(t0 + 2 * MIN - 1), null)
    assert.equal(probe.timedLookDue(t0 + 2 * MIN), 'again after an unavailable breakdown')
  })

  test('"while working" waits 2 minutes; "every 15 minutes" 15; "hourly" 60', async () => {
    const { clock, host, probe } = setup()
    host.sdk = { ok: true, fiveHour: null, sevenDay: null, noFive: false, models: [], at: clock.t }
    const t0 = clock.t
    await probe.probeUsage('x')
    host.working = true
    assert.equal(probe.timedLookDue(t0 + 2 * MIN - 1), null)
    assert.equal(probe.timedLookDue(t0 + 2 * MIN), 'while working')
    host.working = false
    assert.equal(probe.timedLookDue(t0 + 15 * MIN - 1), null)
    assert.equal(probe.timedLookDue(t0 + 15 * MIN), 'every 15 minutes')
    host.phones = 0
    assert.equal(probe.timedLookDue(t0 + 60 * MIN - 1), null)
    assert.equal(probe.timedLookDue(t0 + 60 * MIN), 'hourly')
    // The default now is the probe's clock.
    clock.t = t0 + 60 * MIN
    assert.equal(probe.timedLookDue(), 'hourly')
  })

  test('at a 5-hour or weekly limit, working does not count', async () => {
    const { clock, host, probe } = setup()
    host.sdk = { ok: true, fiveHour: null, sevenDay: null, noFive: false, models: [], at: clock.t }
    await probe.probeUsage('x')
    host.working = true
    const later = clock.t + 3 * MIN
    for (const window of ['five_hour', 'seven_day']) {
      host.accountNow = { state: 'limited', limit: { window, resetsAt: later + HOUR }, since: clock.t }
      assert.equal(probe.timedLookDue(later), null)
      assert.equal(probe.timedLookDue(clock.t + 15 * MIN), 'every 15 minutes')
    }
    host.accountNow = { state: 'limited', limit: { window: 'overage' }, since: clock.t }
    assert.equal(probe.timedLookDue(later), 'while working')
    host.accountNow = { state: 'limited', limit: null }
    assert.equal(probe.timedLookDue(later), 'while working')
    host.accountNow = { state: 'ok', limit: { window: 'five_hour' } }
    assert.equal(probe.timedLookDue(later), 'while working')
  })

  test('after failures the wait doubles', async () => {
    const { clock, host, probe } = setup()
    host.claude = null
    const t0 = clock.t
    await probe.probeUsage('x')
    assert.equal(probe.timedLookDue(t0 + 30 * MIN - 1), null)
    assert.equal(probe.timedLookDue(t0 + 30 * MIN), 'every 15 minutes')
  })
})

describe('refreshUsage', () => {
  test('first ever: a look "asked", then the usage', async () => {
    const { host, probe } = setup()
    assert.deepEqual(await probe.refreshUsage(), { the: 'usage' })
    assert.deepEqual(looks(host), ['asked'])
  })

  test('joins a look under way', async () => {
    const { host, probe } = setup()
    let open!: () => void
    host.sdkGate = new Promise(r => { open = r })
    const look = probe.probeUsage('hourly')
    const asked = probe.refreshUsage()
    await settle()
    assert.equal(host.called('usage').length, 0)
    open()
    await look
    assert.deepEqual(await asked, { the: 'usage' })
    assert.deepEqual(looks(host), ['hourly'])
    assert.equal(host.called('askSdk').length, 1)
  })

  test('skips the look within 30 s of the last one', async () => {
    const { clock, host, probe } = setup()
    await probe.probeUsage('hourly')
    const t0 = host.called('debugStart')[0].t
    clock.t = t0 + 30_000
    assert.deepEqual(await probe.refreshUsage(), { the: 'usage' })
    assert.deepEqual(looks(host), ['hourly'])
    clock.t = t0 + 30_001
    await probe.refreshUsage()
    assert.deepEqual(looks(host), ['hourly', 'asked'])
  })

  test('skips the look when the usage is stale', async () => {
    const { host, probe } = setup()
    host.stale = true
    assert.deepEqual(await probe.refreshUsage(), { the: 'usage' })
    assert.deepEqual(looks(host), [])
  })

  test('works taken off the object', async () => {
    const { host, probe } = setup()
    const { refreshUsage } = probe
    assert.deepEqual(await refreshUsage(), { the: 'usage' })
    assert.equal(looks(host).length, 1)
  })
})

describe('sweepStatusLines', () => {
  function folderWith(dir: string, now: number, files: [string, number][]): void {
    mkdirSync(dir, { recursive: true })
    for (const [name, age] of files) {
      const path = join(dir, name)
      if (name.endsWith('/')) mkdirSync(path)
      else writeFileSync(path, '{}')
      const t = (now - age) / 1000
      utimesSync(path, t, t)
    }
  }

  test('deletes the *.json files older than 7 days, and only those', () => {
    const { host, probe } = setup()
    const now = Math.floor(Date.now() / 1000) * 1000
    const dir = join(host.root, 'lines')
    folderWith(dir, now, [
      ['old.json', 8 * DAY], ['older.json', 400 * DAY], ['new.json', DAY], ['week.json', 7 * DAY], ['just-over.json', 7 * DAY + 1000],
      ['old.txt', 30 * DAY], ['old.json.bak', 30 * DAY], ['folder.json/', 30 * DAY],
    ])
    assert.equal(probe.sweepStatusLines(dir, now), 3)
    assert.deepEqual(readdirSync(dir).sort(), ['folder.json', 'new.json', 'old.json.bak', 'old.txt', 'week.json'])
  })

  test('the defaults: the host\'s folder and the probe\'s clock', () => {
    const { clock, host, probe } = setup()
    folderWith(host.statusLineFolder, clock.t, [['a.json', 8 * DAY], ['b.json', 6 * DAY]])
    const { sweepStatusLines } = probe
    assert.equal(sweepStatusLines(), 1)
    assert.equal(existsSync(join(host.statusLineFolder, 'b.json')), true)
  })

  test('a missing folder is 0', () => {
    const { host, probe } = setup()
    assert.equal(probe.sweepStatusLines(join(host.root, 'nowhere')), 0)
  })
})

describe('start', () => {
  test('sweeps at once and every 6 hours', async () => {
    const { clock, host, probe } = setup()
    host.clients = 0
    mkdirSync(host.statusLineFolder, { recursive: true })
    const old = (name: string, age: number) => {
      const p = join(host.statusLineFolder, name)
      writeFileSync(p, '{}')
      const t = (clock.t - age) / 1000
      utimesSync(p, t, t)
    }
    old('a.json', 8 * DAY)
    old('b.json', 7 * DAY - HOUR)
    probe.start()
    assert.deepEqual(readdirSync(host.statusLineFolder), ['b.json'])
    await clock.advance(6 * HOUR - 1000)
    assert.deepEqual(readdirSync(host.statusLineFolder), ['b.json'])
    await clock.advance(1000)
    assert.deepEqual(readdirSync(host.statusLineFolder), [])
  })

  test('every 15 s, a look with the reason timedLookDue gives', async () => {
    const { clock, host, probe } = setup()
    host.sdk = { ok: true, fiveHour: null, sevenDay: null, noFive: false, models: [], at: clock.t }
    probe.start()
    await clock.advance(14_999)
    assert.deepEqual(looks(host), [])
    await clock.advance(1)
    assert.deepEqual(looks(host), ['every 15 minutes'])
    await clock.advance(15 * MIN - 15_000)
    assert.deepEqual(looks(host), ['every 15 minutes'])
    await clock.advance(15_000)
    assert.deepEqual(looks(host), ['every 15 minutes', 'every 15 minutes'])
    host.clients = 0
    await clock.advance(2 * HOUR)
    assert.equal(looks(host).length, 2)
    host.clients = 1
    host.phones = 0
    host.working = true
    await clock.advance(15_000)
    assert.deepEqual(looks(host).slice(2), ['while working'])
  })

  test('called twice, still one set of timers', () => {
    const { clock, probe } = setup()
    probe.start()
    const n = clock.timers.length
    probe.start()
    assert.equal(clock.timers.length, n)
  })

  const limited = (window: string, resetsAt: number, since: number) => ({ t: 'account', account: { state: 'limited', limit: { window, resetsAt }, since } })

  test('a new limit episode looks 5 s later; the same one twice does not; a different one does', async () => {
    const { clock, host, probe } = setup()
    host.clients = 0 // no timed looks
    host.sdk = { ok: true, fiveHour: null, sevenDay: null, noFive: false, models: [], at: clock.t }
    probe.start()
    const send = host.broadcast!
    send(limited('five_hour', 1000, 1))
    await clock.advance(4_999)
    assert.deepEqual(looks(host), [])
    await clock.advance(1)
    assert.deepEqual(looks(host), ['a limit was hit'])

    send(limited('five_hour', 1000, 1))
    await clock.advance(60_000)
    assert.deepEqual(looks(host), ['a limit was hit'])

    send(limited('seven_day', 1000, 1))
    await clock.advance(5_000)
    assert.equal(looks(host).length, 2)
    send(limited('seven_day', 2000, 1))
    await clock.advance(5_000)
    assert.equal(looks(host).length, 3)
    send(limited('seven_day', 2000, 2))
    await clock.advance(5_000)
    assert.equal(looks(host).length, 4)
  })

  test('another account state forgets the episode; other messages change nothing', async () => {
    const { clock, host, probe } = setup()
    host.clients = 0
    host.sdk = { ok: true, fiveHour: null, sevenDay: null, noFive: false, models: [], at: clock.t }
    probe.start()
    const send = host.broadcast!
    send(limited('five_hour', 1000, 1))
    await clock.advance(5_000)
    send({ t: 'session', account: { state: 'ok' } })
    send(null)
    send('account')
    send({ t: 'account' })
    send(limited('five_hour', 1000, 1))
    await clock.advance(5_000)
    assert.equal(looks(host).length, 1)
    send({ t: 'account', account: { state: 'ok', limit: null, since: null } })
    send(limited('five_hour', 1000, 1))
    await clock.advance(5_000)
    assert.equal(looks(host).length, 2)
  })

  test('the real clock: every timer start() makes is unref\'d', () => {
    const clock = new FakeClock()
    const host = new FakeHost(clock)
    hosts.push(host)
    host.clients = 0
    const made: NodeJS.Timeout[] = []
    const realInterval = globalThis.setInterval
    const realTimeout = globalThis.setTimeout
    globalThis.setInterval = ((f: () => void, ms: number) => { const t = realInterval(f, ms); made.push(t); return t }) as typeof setInterval
    globalThis.setTimeout = ((f: () => void, ms: number) => { const t = realTimeout(f, ms); made.push(t); return t }) as typeof setTimeout
    try {
      const probe = openUsageProbe(host) // the real clock
      probe.start()
      host.broadcast!({ t: 'account', account: { state: 'limited', limit: { window: 'five_hour', resetsAt: 1 }, since: 1 } })
    } finally {
      globalThis.setInterval = realInterval
      globalThis.setTimeout = realTimeout
    }
    assert.equal(made.length, 3)
    for (const t of made) {
      assert.equal(t.hasRef(), false)
      clearTimeout(t)
    }
  })
})
