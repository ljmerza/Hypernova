// The computer's battery, read from `pmset -g batt` and `ioreg -rn AppleSmartBattery` once a minute.

import { execFile } from 'node:child_process'
import type {
  Power,
  BatteryClock,
  BatteryHost,
  PowerRead,
  BatteryReader,
  PowerTimes,
  Forecast,
} from './contract.ts'

export type {
  Power as Battery,
  BatteryClock,
  BatteryHost,
  BatteryMessage,
  PowerRead as BatteryRead,
  BatteryReader,
  PowerTimes as BatteryTimes,
  Forecast as Estimate,
} from './contract.ts'

/** pmset's own estimate caps here (20 hours): at or over it, it's no estimate. */
const PMSET_CEILING_MIN = 20 * 60
/** The battery's "no estimate". */
const NO_ESTIMATE = 65535
/** The battery's own estimate is steadied over this long. */
const STABLE_MS = 5 * 60_000
const READ_EVERY_MS = 60_000
const LOOK_EVERY_MS = 10_000
const RUN_TIMEOUT_MS = 5_000
const RUN_MAX_BUFFER = 256 * 1024

// ---- Parsing ----

export function readPmset(out: string, times: PowerTimes | null = null): Power | null {
  const lines = out.split(/\r?\n/)
  const line = lines.find(l => l.includes('InternalBattery'))
  if (line === undefined) return null
  if (/present:\s*false/i.test(line)) return null

  const pct = /(\d+)\s*%/.exec(line)
  if (!pct) return null
  const percent = Math.min(100, Math.max(0, Number(pct[1])))
  const parts = line.slice(pct.index + pct[0].length).split(';')
  const state = (parts[1] ?? '').trim().toLowerCase()
  const rest = parts.slice(2).join(';')

  const charging = state === 'charging' || state === 'finishing charge'
  const discharging = state === 'discharging'

  const source = /drawing from\s+'([^']*)'/i.exec(out)
  const onAC = source ? source[1]!.trim().toLowerCase() === 'ac power' : !discharging

  let minutesLeft: number | null = null
  if (charging || discharging) {
    if (times) {
      const m = discharging ? times.toEmpty : times.toFull
      minutesLeft = m !== null && Number.isFinite(m) && m > 0 ? m : null
    } else {
      const r = /(\d+):(\d{2})\s*remaining/i.exec(rest)
      if (r) {
        const m = Number(r[1]) * 60 + Number(r[2])
        if (m > 0 && m < PMSET_CEILING_MIN) minutesLeft = m
      }
    }
  }
  return { charge: percent, plugged: charging, onMains: onAC, runtimeLeft: minutesLeft }
}

export function readIoreg(out: string): PowerTimes | null {
  let toEmpty: number | null = null
  let toFull: number | null = null
  let found = false
  for (const line of out.split(/\r?\n/)) {
    const m = /^\s*"(AvgTimeToEmpty|AvgTimeToFull)"\s*=\s*(\d{1,6})\s*$/.exec(line)
    if (!m) continue
    found = true
    const n = Number(m[2])
    const v = n > 0 && n < NO_ESTIMATE ? n : null
    if (m[1] === 'AvgTimeToEmpty') toEmpty = v
    else toFull = v
  }
  return found ? { toEmpty, toFull } : null
}

export function powerNews(prev: Power | null, next: Power | null): boolean {
  if (prev === null || next === null) return prev !== next
  return (
    Math.abs(next.charge - prev.charge) >= 1 ||
    next.plugged !== prev.plugged ||
    next.onMains !== prev.onMains
  )
}

// ---- Steadying ----

function toGo(e: { charging: boolean; percent: number }): number {
  return e.charging ? 100 - e.percent : e.percent
}

export function stableMinutes(recent: Forecast[]): number | null {
  if (recent.length === 0) return null
  const newest = recent[recent.length - 1]!
  const going = recent.filter(e => toGo(e) > 0 && e.minutes > 0)
  if (toGo(newest) <= 0 || going.length === 0) return newest.minutes
  const pace = going.reduce((s, e) => s + toGo(e) / e.minutes, 0) / going.length
  return Math.max(1, Math.round(toGo(newest) / pace))
}

// ---- Reading ----

function run(file: string, args: string[]): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(
      file,
      args,
      { timeout: RUN_TIMEOUT_MS, maxBuffer: RUN_MAX_BUFFER, encoding: 'utf8', windowsHide: true },
      (err, stdout) => (err ? reject(err) : resolve(stdout)),
    )
  })
}

function errCode(e: unknown): unknown {
  return typeof e === 'object' && e !== null && 'code' in e ? (e as { code: unknown }).code : undefined
}

export function openBattery(host: BatteryHost, clock: BatteryClock = {}): BatteryReader {
  const now = clock.now ?? (() => Date.now())
  const setI = clock.setInterval ?? ((fn: () => void, ms: number) => setInterval(fn, ms))
  const clearI =
    clock.clearInterval ?? ((h: unknown) => clearInterval(h as ReturnType<typeof setInterval>))
  const pmsetPath = host.pmsetPath ?? '/usr/bin/pmset'
  const ioregPath = host.ioregPath ?? '/usr/sbin/ioreg'

  let current: Power | null = null
  let kept: Forecast[] = []
  let reading = false
  let lastRead: number | null = null
  let started = false
  let dead = false
  let timer: unknown = null

  function steadyBattery(b: Power | null, fromBattery: boolean, at: number): Power | null {
    if (b === null || b.runtimeLeft === null || !fromBattery) {
      kept = []
      return b
    }
    kept = kept.filter(e => e.charging === b.plugged && e.at <= at && at - e.at < STABLE_MS)
    kept.push({ at, charging: b.plugged, percent: b.charge, minutes: b.runtimeLeft })
    return { ...b, runtimeLeft: stableMinutes(kept) }
  }

  function getBattery(): Power | null {
    return current
  }

  function noteBattery(next: Power | null): void {
    const prev = current
    current = next
    if (powerNews(prev, next)) host.broadcast({ topic: 'power.changed', power: next })
  }

  async function runPrograms(): Promise<PowerRead> {
    const [p, i] = await Promise.allSettled([
      run(pmsetPath, ['-g', 'batt']),
      run(ioregPath, ['-rn', 'AppleSmartBattery']),
    ])
    if (p.status === 'rejected' && errCode(p.reason) === 'ENOENT') throw p.reason
    return {
      pmset: p.status === 'fulfilled' ? p.value : null,
      ioreg: i.status === 'fulfilled' ? i.value : null,
    }
  }

  function stopTimer(): void {
    if (timer !== null) clearI(timer)
    timer = null
  }

  async function readBattery(read: () => Promise<PowerRead> = runPrograms): Promise<void> {
    if (reading) return
    reading = true
    lastRead = now()
    try {
      let got: PowerRead
      try {
        got = await read()
      } catch (e) {
        host.log('battery: pmset unavailable', errCode(e))
        dead = true
        stopTimer()
        noteBattery(null)
        return
      }
      if (got.pmset === null) return
      const times = got.ioreg === null ? null : readIoreg(got.ioreg)
      noteBattery(steadyBattery(readPmset(got.pmset, times), times !== null, now()))
    } finally {
      reading = false
    }
  }

  function startBattery(): void {
    if (started) return
    started = true
    void readBattery()
    if (dead) return
    timer = setI(() => {
      const t = now()
      if (lastRead === null || t - lastRead >= READ_EVERY_MS || t < lastRead) void readBattery()
    }, LOOK_EVERY_MS)
    ;(timer as { unref?: () => unknown } | null)?.unref?.()
  }

  return { steadyBattery, getBattery, noteBattery, readBattery, startBattery }
}
