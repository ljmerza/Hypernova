import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync, writeFileSync, chmodSync, readFileSync, existsSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { spawnSync } from 'node:child_process'
import {
  parsePmset,
  parseIoreg,
  batteryNews,
  steadyMinutes,
  openBattery,
  type Battery,
  type BatteryRead,
  type BatteryMessage,
} from '../../src/machine/battery.ts'

// ---- Recorded outputs ----

const BATT = "Now drawing from 'Battery Power'\n"
const AC = "Now drawing from 'AC Power'\n"
const line = (rest: string, sep = '\t') => ` -InternalBattery-0 (id=7209059)${sep}${rest} present: true\n`

const DIS_84 = BATT + line('84%; discharging; 5:12 remaining')
const DIS_84_SPACES = BATT + line('84%; discharging; 5:12 remaining', '   ')
const DIS_84_501 = BATT + line('84%; discharging; 5:01 remaining')
const DIS_84_2000 = BATT + line('84%; discharging; 20:00 remaining')
const DIS_84_1959 = BATT + line('84%; discharging; 19:59 remaining')
const DIS_84_NOEST = BATT + line('84%; discharging; (no estimate)')
const CHG_56 = AC + line('56%; charging; 1:23 remaining')
const FIN_98 = AC + line('98%; finishing charge; 0:09 remaining')
const FULL_100 = AC + line('100%; charged; 0:00 remaining')
const HOLD_80 = AC + line('80%; AC attached; not charging')
const DIS_28_CAP = BATT + line('28%; discharging; 20:00 remaining')
const DIS_27_CAP = BATT + line('27%; discharging; 20:00 remaining')
const DESKTOP = AC
const UPS = AC + ' -CP1500PFCLCD (id=12345)\t100%; charged; 0:00 remaining present: true\n'
const NO_BATTERY = 'No battery found\n'
const REMOVED = AC + ' -InternalBattery-0 (id=7209059)\t0%; AC attached; not charging present: false\n'

const ioreg = (toEmpty: number | null, toFull: number | null) =>
  [
    '+-o AppleSmartBattery  <class AppleSmartBattery, id 0x100000975, registered, matched, active, busy 0 (4 ms), retain 7>',
    '    {',
    '      "CurrentCapacity" = 27',
    '      "TimeRemaining" = 152',
    ...(toFull === null ? [] : [`      "AvgTimeToFull" = ${toFull}`]),
    '      "ExternalConnected" = No',
    '      "BatteryData" = {"Ra03"=55,"AvgTimeToEmpty"=9999,"AvgTimeToFull"=9999,"StateOfCharge"=27,"LifetimeData"={"UpdateTime"=1792094296}}',
    '      "BatteryInstalled" = Yes',
    ...(toEmpty === null ? [] : [`      "AvgTimeToEmpty" = ${toEmpty}`]),
    '      "IsCharging" = No',
    '    }',
    '',
  ].join('\n')

const IOREG_SAMPLE = ioreg(152, 65535)

// ---- parsePmset ----

describe('parsePmset', () => {
  test('discharging 84%, 5:12 remaining', () => {
    assert.deepEqual(parsePmset(DIS_84), { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 })
  })
  test('the same with spaces for the tab', () => {
    assert.deepEqual(parsePmset(DIS_84_SPACES), { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 })
  })
  test('20:00 is the cap (null); 19:59 is 1199', () => {
    assert.equal(parsePmset(DIS_84_2000)!.runtimeLeft, null)
    assert.equal(parsePmset(DIS_84_1959)!.runtimeLeft, 1199)
  })
  test('(no estimate)', () => {
    assert.deepEqual(parsePmset(DIS_84_NOEST), { charge: 84, plugged: false, onMains: false, runtimeLeft: null })
  })
  test('charging 56%, 1:23 on AC', () => {
    assert.deepEqual(parsePmset(CHG_56), { charge: 56, plugged: true, onMains: true, runtimeLeft: 83 })
  })
  test('finishing charge 98%, 0:09', () => {
    assert.deepEqual(parsePmset(FIN_98), { charge: 98, plugged: true, onMains: true, runtimeLeft: 9 })
  })
  test('charged 100%', () => {
    assert.deepEqual(parsePmset(FULL_100), { charge: 100, plugged: false, onMains: true, runtimeLeft: null })
  })
  test('AC attached 80%', () => {
    assert.deepEqual(parsePmset(HOLD_80), { charge: 80, plugged: false, onMains: true, runtimeLeft: null })
  })
  test('discharging 28% at 20:00 with ioreg toEmpty 402, toFull 65535', () => {
    const times = parseIoreg(ioreg(402, 65535))
    assert.deepEqual(parsePmset(DIS_28_CAP, times), { charge: 28, plugged: false, onMains: false, runtimeLeft: 402 })
  })
  test('the same at 27% with toEmpty 152', () => {
    const b = parsePmset(DIS_27_CAP, parseIoreg(IOREG_SAMPLE))
    assert.deepEqual(b, { charge: 27, plugged: false, onMains: false, runtimeLeft: 152 })
  })
  test('discharging 28% at 20:00 without times', () => {
    assert.equal(parsePmset(DIS_28_CAP)!.runtimeLeft, null)
    assert.equal(parsePmset(DIS_28_CAP, null)!.runtimeLeft, null)
  })
  test('discharging 84%, both 65535', () => {
    const times = parseIoreg(ioreg(65535, 65535))
    assert.deepEqual(times, { toEmpty: null, toFull: null })
    assert.equal(parsePmset(DIS_84, times)!.runtimeLeft, null)
  })
  test('charging 56%, toEmpty 65535, toFull 47', () => {
    assert.equal(parsePmset(CHG_56, parseIoreg(ioreg(65535, 47)))!.runtimeLeft, 47)
    assert.equal(parsePmset(CHG_56, { toEmpty: null, toFull: 47 })!.runtimeLeft, 47)
  })
  test('charging 56%, both 65535', () => {
    assert.equal(parsePmset(CHG_56, parseIoreg(ioreg(65535, 65535)))!.runtimeLeft, null)
  })
  test('charged 100%, toEmpty 65535, toFull 0', () => {
    assert.equal(parsePmset(FULL_100, parseIoreg(ioreg(65535, 0)))!.runtimeLeft, null)
  })
  test('AC attached 80%, toEmpty 300, toFull 120', () => {
    assert.deepEqual(parsePmset(HOLD_80, { toEmpty: 300, toFull: 120 }), {
      charge: 80,
      plugged: false,
      onMains: true,
      runtimeLeft: null,
    })
  })
  for (const [name, out] of [
    ['desktop (first line only)', DESKTOP],
    ['UPS', UPS],
    ['No battery found', NO_BATTERY],
    ['removed', REMOVED],
    ['empty', ''],
  ] as const) {
    test(`${name} → null, with any times`, () => {
      assert.equal(parsePmset(out), null)
      assert.equal(parsePmset(out, { toEmpty: 100, toFull: 100 }), null)
      assert.equal(parsePmset(out, { toEmpty: null, toFull: null }), null)
    })
  }
  test('present: FALSE in any case → null', () => {
    assert.equal(parsePmset(AC + ' -InternalBattery-0 (id=1)\t50%; AC attached; not charging Present: False\n'), null)
  })
  test('without the first line, on AC is any state but discharging', () => {
    assert.equal(parsePmset(line('84%; discharging; 5:12 remaining'))!.onMains, false)
    assert.equal(parsePmset(line('56%; charging; 1:23 remaining'))!.onMains, true)
    assert.equal(parsePmset(line('100%; charged; 0:00 remaining'))!.onMains, true)
    assert.equal(parsePmset(line('80%; AC attached; not charging'))!.onMains, true)
  })
  test('states in any case; discharging is not charging', () => {
    const b = parsePmset(BATT + line('50%; DISCHARGING; 1:00 remaining'))!
    assert.equal(b.plugged, false)
    assert.equal(b.runtimeLeft, 60)
    assert.equal(parsePmset(AC + line('50%; Finishing Charge; 0:30 remaining'))!.plugged, true)
  })
  test('0:00 remaining while discharging is no estimate', () => {
    assert.equal(parsePmset(BATT + line('5%; discharging; 0:00 remaining'))!.runtimeLeft, null)
  })
  test('percentage kept within 0–100', () => {
    assert.equal(parsePmset(AC + line('130%; charged; 0:00 remaining'))!.charge, 100)
  })
})

// ---- parseIoreg ----

describe('parseIoreg', () => {
  test('the sample: toEmpty 152, toFull null', () => {
    assert.deepEqual(parseIoreg(IOREG_SAMPLE), { toEmpty: 152, toFull: null })
  })
  test("'' → null", () => {
    assert.equal(parseIoreg(''), null)
  })
  test('keys only inside a nested dictionary → null', () => {
    assert.equal(parseIoreg(ioreg(null, null)), null)
  })
  test('one key missing reads as null', () => {
    assert.deepEqual(parseIoreg(ioreg(null, 47)), { toEmpty: null, toFull: 47 })
  })
  test('0 and 65535 are no estimate; 65534 is minutes', () => {
    assert.deepEqual(parseIoreg(ioreg(0, 65534)), { toEmpty: null, toFull: 65534 })
  })
  test('more than 6 digits is not read', () => {
    assert.equal(parseIoreg('  "AvgTimeToEmpty" = 1234567\n'), null)
  })
})

// ---- batteryNews ----

describe('batteryNews', () => {
  const b: Battery = { charge: 50, plugged: false, onMains: false, runtimeLeft: 100 }
  test('both null: false', () => assert.equal(batteryNews(null, null), false))
  test('coming or going', () => {
    assert.equal(batteryNews(null, b), true)
    assert.equal(batteryNews(b, null), true)
  })
  test('percent by 1 or more', () => {
    assert.equal(batteryNews(b, { ...b, charge: 51 }), true)
    assert.equal(batteryNews(b, { ...b, charge: 49 }), true)
    assert.equal(batteryNews(b, { ...b, charge: 50.5 }), false)
  })
  test('charging or power source', () => {
    assert.equal(batteryNews(b, { ...b, plugged: true }), true)
    assert.equal(batteryNews(b, { ...b, onMains: true }), true)
  })
  test('not the minutes alone', () => {
    assert.equal(batteryNews(b, { ...b, runtimeLeft: 3 }), false)
    assert.equal(batteryNews(b, { ...b, runtimeLeft: null }), false)
  })
})

// ---- Steadying ----

describe('steadyMinutes', () => {
  test('[] → null', () => assert.equal(steadyMinutes([]), null))
  test('nothing to go: the newest minutes', () => {
    assert.equal(steadyMinutes([{ at: 0, charging: true, percent: 100, minutes: 5 }]), 5)
    assert.equal(
      steadyMinutes([
        { at: 0, charging: false, percent: 40, minutes: 100 },
        { at: 1, charging: false, percent: 0, minutes: 7 },
      ]),
      7,
    )
  })
  test('the pace, not the minutes, is averaged', () => {
    // 20% over 200 min and 19% over 95 min: mean pace 0.15 %/min → 19 / 0.15 = 126.7
    assert.equal(
      steadyMinutes([
        { at: 0, charging: false, percent: 20, minutes: 200 },
        { at: 60_000, charging: false, percent: 19, minutes: 95 },
      ]),
      127,
    )
  })
  test('at least 1', () => {
    assert.equal(
      steadyMinutes([
        { at: 0, charging: false, percent: 1, minutes: 1 },
        { at: 1, charging: false, percent: 1, minutes: 1 },
      ]),
      1,
    )
  })
})

describe('steadyBattery: the recorded sequence', () => {
  const t0 = 1_800_000_000_000
  const M = 60_000
  const dis = (percent: number, minutesLeft: number | null): Battery => ({
    charge: percent,
    plugged: false,
    onMains: false,
    runtimeLeft: minutesLeft,
  })
  const chg = (percent: number, minutesLeft: number | null): Battery => ({
    charge: percent,
    plugged: true,
    onMains: true,
    runtimeLeft: minutesLeft,
  })
  /** The harmonic mean: what averaging the pace at one percentage gives. */
  const hm = (xs: number[]) => Math.round(xs.length / xs.reduce((s, x) => s + 1 / x, 0))

  test('every step', () => {
    const r = openBattery({ broadcast() {}, log() {} })
    const s = r.steadyBattery
    // 28%, a minute apart.
    const seq = [373, 414, 410, 392, 460]
    const got = seq.map((m, i) => s(dis(28, m), true, t0 + i * M)!.runtimeLeft)
    assert.deepEqual(got, seq.map((_, i) => hm(seq.slice(0, i + 1))))
    assert.deepEqual(got, [373, 392, 398, 397, 408])
    // At t0 + 5 min, the first has dropped out.
    const five = s(dis(28, 402), true, t0 + 5 * M)!
    assert.equal(five.runtimeLeft, hm([414, 410, 392, 460, 402]))
    assert.equal(five.runtimeLeft, 414)
    assert.deepEqual(five, dis(28, 414))

    // A 30-minute gap: started over.
    const g = t0 + 35 * M
    assert.equal(s(dis(20, 200), true, g)!.runtimeLeft, 200)
    assert.equal(s(dis(19, 95), true, g + M)!.runtimeLeft, 127)

    // Plugged in.
    const p = g + 2 * M
    assert.equal(s(chg(30, 90), true, p)!.runtimeLeft, 90)
    assert.equal(s(chg(31, 70), true, p + M)!.runtimeLeft, 78)
    assert.equal(s(chg(60, 40), true, p + 28 * M)!.runtimeLeft, 40)
    assert.deepEqual(s(chg(99, 1), true, p + 29 * M), chg(99, 1))

    // pmset's time (not the battery's own): as it is, and the average starts over.
    const q = p + 30 * M
    assert.equal(s(dis(28, 250), false, q)!.runtimeLeft, 250)
    assert.equal(s(dis(28, 400), true, q + M)!.runtimeLeft, 400)

    // No minutes: as it is, started over.
    assert.deepEqual(s(dis(28, null), true, q + 2 * M), dis(28, null))
    assert.equal(s(dis(28, 100), true, q + 3 * M)!.runtimeLeft, 100)

    assert.equal(s(null, false, q + 4 * M), null)
  })

  test('estimates after now do not count', () => {
    const r = openBattery({ broadcast() {}, log() {} })
    r.steadyBattery(dis(28, 100), true, t0 + M)
    assert.equal(r.steadyBattery(dis(28, 400), true, t0)!.runtimeLeft, 400)
  })

  test('exactly 5 minutes before no longer counts', () => {
    const r = openBattery({ broadcast() {}, log() {} })
    r.steadyBattery(dis(28, 100), true, t0)
    assert.equal(r.steadyBattery(dis(28, 400), true, t0 + 5 * M)!.runtimeLeft, 400)
    assert.equal(r.steadyBattery(dis(28, 200), true, t0 + 5 * M + 1)!.runtimeLeft, hm([400, 200]))
  })

  test('null b: null, and started over', () => {
    const r = openBattery({ broadcast() {}, log() {} })
    r.steadyBattery(dis(28, 100), true, t0)
    assert.equal(r.steadyBattery(null, true, t0 + M), null)
    assert.equal(r.steadyBattery(dis(28, 400), true, t0 + 2 * M)!.runtimeLeft, 400)
  })
})

// ---- Reading ----

function recorder() {
  const msgs: BatteryMessage[] = []
  const logs: unknown[][] = []
  return { msgs, logs, host: { broadcast: (m: BatteryMessage) => void msgs.push(m), log: (...p: unknown[]) => void logs.push(p) } }
}
const reads = (r: BatteryRead) => async () => r

describe('readBattery: reads in a row', () => {
  test('the table', async () => {
    const { msgs, host } = recorder()
    const { readBattery, getBattery, noteBattery } = openBattery(host)

    await readBattery(reads({ pmset: DIS_84, ioreg: null }))
    assert.deepEqual(msgs, [{ topic: 'power.changed', power: { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 } }])

    await readBattery(reads({ pmset: DIS_84_501, ioreg: null }))
    assert.equal(getBattery()!.runtimeLeft, 301)
    assert.equal(msgs.length, 1)

    await readBattery(reads({ pmset: null, ioreg: IOREG_SAMPLE }))
    assert.equal(getBattery()!.charge, 84)
    assert.equal(getBattery()!.runtimeLeft, 301)
    assert.equal(msgs.length, 1)

    await readBattery(reads({ pmset: DIS_84, ioreg: ioreg(140, 65535) }))
    assert.equal(getBattery()!.runtimeLeft, 140)

    await readBattery(reads({ pmset: DIS_84, ioreg: ioreg(70, 65535) }))
    assert.equal(getBattery()!.runtimeLeft, 93)
    assert.equal(msgs.length, 1)

    await readBattery(reads({ pmset: CHG_56, ioreg: null }))
    assert.equal(msgs.length, 2)
    assert.deepEqual(msgs[1], { topic: 'power.changed', power: { charge: 56, plugged: true, onMains: true, runtimeLeft: 83 } })

    noteBattery(null)
    assert.equal(msgs.length, 3)
    assert.deepEqual(msgs[2], { topic: 'power.changed', power: null })

    await readBattery(reads({ pmset: DESKTOP, ioreg: '' }))
    await readBattery(reads({ pmset: DESKTOP, ioreg: '' }))
    assert.equal(msgs.length, 3)
    assert.equal(getBattery(), null)
  })

  test('the members work taken off the object', async () => {
    const { msgs, host } = recorder()
    const r = openBattery(host)
    const { readBattery, getBattery } = r
    await readBattery.call(undefined, reads({ pmset: CHG_56, ioreg: null }))
    assert.equal(getBattery.call(undefined)!.charge, 56)
    assert.equal(msgs.length, 1)
  })

  test('one read at a time', async () => {
    const { host } = recorder()
    const { readBattery, getBattery } = openBattery(host)
    let release!: () => void
    let calls = 0
    const slow = () => {
      calls++
      return new Promise<BatteryRead>(res => {
        release = () => res({ pmset: DIS_84, ioreg: null })
      })
    }
    const first = readBattery(slow)
    await readBattery(reads({ pmset: CHG_56, ioreg: null })) // returns at once, reading nothing
    assert.equal(getBattery(), null)
    assert.equal(calls, 1)
    release()
    await first
    assert.equal(getBattery()!.charge, 84)
    await readBattery(reads({ pmset: CHG_56, ioreg: null }))
    assert.equal(getBattery()!.charge, 56)
  })

  test('a read that throws: logged with the code, null noted', async () => {
    const { msgs, logs, host } = recorder()
    const { readBattery, getBattery } = openBattery(host)
    await readBattery(reads({ pmset: DIS_84, ioreg: null }))
    await readBattery(async () => {
      throw Object.assign(new Error('nope'), { code: 'ENOENT' })
    })
    assert.deepEqual(logs, [['battery: pmset unavailable', 'ENOENT']])
    assert.equal(getBattery(), null)
    assert.deepEqual(msgs.at(-1), { topic: 'power.changed', power: null })
  })
})

// ---- The minute timer, by a fake wall clock ----

function fakeClock(start: number) {
  const state = {
    t: start,
    fns: [] as { fn: () => void; ms: number; unrefd: boolean; cleared: boolean }[],
  }
  const clock = {
    now: () => state.t,
    setInterval: (fn: () => void, ms: number) => {
      const h = { fn, ms, unrefd: false, cleared: false, unref() { h.unrefd = true; return h } }
      state.fns.push(h)
      return h
    },
    clearInterval: (h: unknown) => {
      ;(h as { cleared: boolean }).cleared = true
    },
  }
  const tick = () => {
    for (const h of state.fns) if (!h.cleared) h.fn()
  }
  return { state, clock, tick }
}

const flush = () => new Promise<void>(res => setImmediate(res))

describe('startBattery: the minute timer', () => {
  let dir = ''
  const setup = () => {
    dir = mkdtempSync(join(tmpdir(), 'battery-timer-'))
    const count = join(dir, 'count')
    const pmset = join(dir, 'pmset')
    writeFileSync(pmset, `#!/bin/sh\necho x >> '${count}'\ncat <<'EOF'\n${DIS_84}EOF\n`)
    chmodSync(pmset, 0o755)
    const ioregP = join(dir, 'ioreg-missing')
    return { pmset, ioreg: ioregP, count }
  }
  const countOf = (f: string) => (existsSync(f) ? readFileSync(f, 'utf8').split('\n').filter(Boolean).length : 0)
  /** Waits for the n-th read (up to 4 s), or, when none is expected (none = true), 300 ms. */
  const settle = async (count: string, n: number, none = false) => {
    const tries = none ? 30 : 400
    for (let i = 0; i < tries && countOf(count) < n; i++) await new Promise(r => setTimeout(r, 10))
    for (let i = 0; i < 20; i++) await flush()
    await new Promise(r => setTimeout(r, 50))
  }

  test('a read now; at 60 s, none at 59 s, one when the clock goes back; once; unref’d', async () => {
    const { pmset, ioreg: io, count } = setup()
    try {
      const { host } = recorder()
      const fc = fakeClock(1_000_000)
      const r = openBattery({ ...host, pmsetPath: pmset, ioregPath: io }, fc.clock)
      r.startBattery()
      r.startBattery()
      assert.equal(fc.state.fns.length, 1, 'one timer')
      assert.equal(fc.state.fns[0]!.ms, 10_000)
      assert.equal(fc.state.fns[0]!.unrefd, true)
      await settle(count, 1)
      assert.equal(countOf(count), 1)
      assert.deepEqual(r.getBattery(), { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 })

      fc.state.t += 59_000
      fc.tick()
      await settle(count, 2, true)
      assert.equal(countOf(count), 1, 'none at 59 s')

      fc.state.t += 1_000
      fc.tick()
      await settle(count, 2)
      assert.equal(countOf(count), 2, 'one at 60 s')

      fc.state.t += 10_000
      fc.tick()
      await settle(count, 3, true)
      assert.equal(countOf(count), 2, 'none 10 s later')

      fc.state.t -= 3_600_000 // the clock went back
      fc.tick()
      await settle(count, 3)
      assert.equal(countOf(count), 3, 'one when the clock went back')
      assert.equal(fc.state.fns[0]!.cleared, false)
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('the real timer is unref’d', () => {
    // With the real setInterval, a process holding only the battery timer exits on its own.
    dir = mkdtempSync(join(tmpdir(), 'battery-unref-'))
    try {
      const script = join(dir, 'run.ts')
      const mod = new URL('../../src/machine/battery.ts', import.meta.url).pathname
      writeFileSync(
        script,
        `import { openBattery } from ${JSON.stringify(mod)}\n` +
          `const r = openBattery({ broadcast() {}, log() {}, pmsetPath: ${JSON.stringify(join(dir, 'none'))}, ioregPath: ${JSON.stringify(join(dir, 'none2'))} })\n` +
          `r.startBattery()\n` +
          // Keep it from ENOENT-stopping the timer: also check a fresh one with a pmset that exists.
          `const ok = ${JSON.stringify(join(dir, 'pmset'))}\n` +
          `const r2 = openBattery({ broadcast() {}, log() {}, pmsetPath: ok, ioregPath: ${JSON.stringify(join(dir, 'none2'))} })\n` +
          `r2.startBattery()\n`,
      )
      writeFileSync(join(dir, 'pmset'), `#!/bin/sh\ncat <<'EOF'\n${DIS_84}EOF\n`)
      chmodSync(join(dir, 'pmset'), 0o755)
      const res = spawnSync(process.execPath, [script], { timeout: 20_000, encoding: 'utf8', cwd: dir })
      assert.equal(res.error, undefined, 'the process exited on its own')
      assert.equal(res.status, 0, res.stderr)
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('the real handle has no ref', async () => {
    dir = mkdtempSync(join(tmpdir(), 'battery-ref-'))
    try {
      const pmset = join(dir, 'pmset')
      writeFileSync(pmset, `#!/bin/sh\ncat <<'EOF'\n${DIS_84}EOF\n`)
      chmodSync(pmset, 0o755)
      const handles: ReturnType<typeof setInterval>[] = []
      const r = openBattery(
        { broadcast() {}, log() {}, pmsetPath: pmset, ioregPath: join(dir, 'none') },
        {
          setInterval: (fn, ms) => {
            const h = setInterval(fn, ms)
            handles.push(h)
            return h
          },
        },
      )
      r.startBattery()
      assert.equal(handles.length, 1)
      assert.equal(handles[0]!.hasRef(), false)
      for (let i = 0; i < 300 && r.getBattery() === null; i++) await new Promise(res => setTimeout(res, 10))
      assert.equal(r.getBattery()!.charge, 84)
      clearInterval(handles[0])
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('pmset not there: logged, null, the timer stopped for good', async () => {
    dir = mkdtempSync(join(tmpdir(), 'battery-enoent-'))
    try {
      const { msgs, logs, host } = recorder()
      const fc = fakeClock(5_000_000)
      const r = openBattery(
        { ...host, pmsetPath: join(dir, 'does-not-exist'), ioregPath: join(dir, 'nor-this') },
        fc.clock,
      )
      r.startBattery()
      for (let i = 0; i < 300 && logs.length === 0; i++) await new Promise(res => setTimeout(res, 10))
      assert.deepEqual(logs, [['battery: pmset unavailable', 'ENOENT']])
      assert.equal(r.getBattery(), null)
      assert.equal(fc.state.fns.length, 1)
      assert.equal(fc.state.fns[0]!.cleared, true, 'the timer stopped')
      assert.deepEqual(msgs, []) // null to null: nothing to tell
      r.startBattery()
      assert.equal(fc.state.fns.length, 1, 'never started again')
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })
})

// ---- The default read, with stand-in programs ----

describe('the default read with stand-in programs', () => {
  const stand = (dir: string, name: string, body: string) => {
    const p = join(dir, name)
    writeFileSync(p, `#!/bin/sh\n${body}\n`)
    chmodSync(p, 0o755)
    return p
  }
  const printing = (dir: string, name: string, out: string, argsFile?: string) =>
    stand(dir, name, `${argsFile ? `echo "$@" > '${argsFile}'\n` : ''}cat <<'EOF'\n${out}EOF`)

  test('the samples, with their arguments', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const pa = join(dir, 'pmset-args')
      const ia = join(dir, 'ioreg-args')
      const { msgs, host } = recorder()
      const r = openBattery({
        ...host,
        pmsetPath: printing(dir, 'pmset', DIS_27_CAP, pa),
        ioregPath: printing(dir, 'ioreg', IOREG_SAMPLE, ia),
      })
      await r.readBattery()
      assert.deepEqual(r.getBattery(), { charge: 27, plugged: false, onMains: false, runtimeLeft: 152 })
      assert.equal(msgs.length, 1)
      assert.equal(readFileSync(pa, 'utf8').trim(), '-g batt')
      assert.equal(readFileSync(ia, 'utf8').trim(), '-rn AppleSmartBattery')
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('ioreg missing: pmset’s time', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const { host } = recorder()
      const r = openBattery({ ...host, pmsetPath: printing(dir, 'pmset', DIS_84), ioregPath: join(dir, 'no-ioreg') })
      await r.readBattery()
      assert.deepEqual(r.getBattery(), { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 })
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('ioreg failing: pmset’s time', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const { host } = recorder()
      const r = openBattery({
        ...host,
        pmsetPath: printing(dir, 'pmset', DIS_84),
        ioregPath: stand(dir, 'ioreg', `cat <<'EOF'\n${IOREG_SAMPLE}EOF\nexit 3`),
      })
      await r.readBattery()
      assert.equal(r.getBattery()!.runtimeLeft, 312)
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('a desktop’s ioreg prints nothing: pmset’s time', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const { host } = recorder()
      const r = openBattery({ ...host, pmsetPath: printing(dir, 'pmset', DIS_84), ioregPath: stand(dir, 'ioreg', 'true') })
      await r.readBattery()
      assert.equal(r.getBattery()!.runtimeLeft, 312)
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('a pmset that fails (exit non-zero): no change', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const { msgs, logs, host } = recorder()
      const pmset = printing(dir, 'pmset', DIS_84)
      const r = openBattery({ ...host, pmsetPath: pmset, ioregPath: join(dir, 'no-ioreg') })
      await r.readBattery()
      assert.equal(msgs.length, 1)
      stand(dir, 'pmset', `cat <<'EOF'\n${CHG_56}EOF\nexit 1`)
      await r.readBattery()
      assert.deepEqual(r.getBattery(), { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 })
      assert.equal(msgs.length, 1)
      assert.deepEqual(logs, [])
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })

  test('pmsetPath that does not exist: logged, null, timer stopped', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'battery-read-'))
    try {
      const { logs, host } = recorder()
      const fc = fakeClock(0)
      const r = openBattery({ ...host, pmsetPath: join(dir, 'nope'), ioregPath: join(dir, 'nope2') }, fc.clock)
      r.startBattery()
      await r.readBattery() // a read may already be running: wait for the log below instead
      for (let i = 0; i < 300 && logs.length === 0; i++) await new Promise(res => setTimeout(res, 10))
      assert.equal(logs[0]![0], 'battery: pmset unavailable')
      assert.equal(logs[0]![1], 'ENOENT')
      assert.equal(r.getBattery(), null)
      assert.equal(fc.state.fns[0]!.cleared, true)
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })
})

// ---- Change 1: the wire's new names ----

describe('change 1: the wire names', () => {
  test('change 1: a battery change sends exactly the new message shape (wire/after/ws-battery.json)', async () => {
    const { msgs, host } = recorder()
    const r = openBattery(host)
    await r.readBattery(reads({ pmset: DIS_84, ioreg: null }))
    assert.equal(msgs.length, 1)
    assert.deepEqual(msgs[0], {
      topic: 'power.changed',
      power: { charge: 84, plugged: false, onMains: false, runtimeLeft: 312 },
    })
    assert.deepEqual(Object.keys(msgs[0]!).sort(), ['power', 'topic'])
    assert.equal('t' in msgs[0]!, false)
    assert.equal('battery' in msgs[0]!, false)
    // The very fixture the apps read, as JSON on the wire.
    const fixture = new URL('../../wire/after/ws-battery.json', import.meta.url)
    if (existsSync(fixture)) {
      assert.deepEqual(JSON.parse(JSON.stringify(msgs[0])), JSON.parse(readFileSync(fixture, 'utf8')))
    }
    r.noteBattery(null)
    assert.deepEqual(msgs[1], { topic: 'power.changed', power: null })
  })

  test('change 1: getBattery() has exactly the new keys', async () => {
    const { host } = recorder()
    const r = openBattery(host)
    await r.readBattery(reads({ pmset: CHG_56, ioreg: ioreg(65535, 47) }))
    const b = r.getBattery()!
    assert.deepEqual(Object.keys(b).sort(), ['charge', 'onMains', 'plugged', 'runtimeLeft'])
    assert.deepEqual(b, { charge: 56, plugged: true, onMains: true, runtimeLeft: 47 })
    for (const old of ['percent', 'charging', 'onAC', 'minutesLeft']) assert.equal(old in b, false, old)
    assert.deepEqual(Object.keys(parsePmset(DIS_84)!).sort(), ['charge', 'onMains', 'plugged', 'runtimeLeft'])
  })
})
