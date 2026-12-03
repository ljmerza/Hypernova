// SPEC §3: tries at a pairing code, per source address (pairAllowed/pairFailed/resetPairLimits and PairLimiter).
import { after, beforeEach, describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from '../helpers/e2e.ts'

const scratch = scratchDir('hn-lan-pairing-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
process.env.HYPERNOVA_LAN_PORT = '0'
process.env.HYPERNOVA_WSL = '0'
delete process.env.HYPERNOVA_WSL_NETWORKING
delete process.env.HYPERNOVA_ADVERTISE // never set; an inherited one must not change lanInfo()

const lan = await import('../../src/lan.ts')
const { PairLimiter, PAIR_MAX_SOURCES, PAIR_MAX_WRONG, PAIR_WINDOW_MS } = await import('../../src/lan-limits.ts')
const { settings } = await import('../../src/store.ts')
settings.lanAccess = true

after(() => rmSync(scratch, { recursive: true, force: true }))

const MIN = 60_000
/** A distinct private IPv4 source for n = 0…65535. */
const source = (n: number): string => `10.20.${Math.floor(n / 256)}.${n % 256}`

const failTimes = (ip: string, times: number): void => {
  for (let i = 0; i < times; i++) lan.enrolFailed(ip)
}

function assertBlocked(gate: ReturnType<typeof lan.enrolAllowed>, what: string): number {
  assert.equal(gate.ok, false, `${what} should be blocked`)
  if (gate.ok) return 0
  assert.ok(gate.retryAfterSeconds > 0, `${what}: retryAfterSeconds ${gate.retryAfterSeconds} above 0`)
  assert.ok(gate.retryAfterSeconds <= 600, `${what}: retryAfterSeconds ${gate.retryAfterSeconds} at most 600`)
  return gate.retryAfterSeconds
}

describe('§3 pairAllowed with the real clock', () => {
  beforeEach(() => lan.resetEnrolLimits())

  test('the constants: 5 wrong tries within 10 minutes, at most 1024 sources', () => {
    assert.equal(PAIR_MAX_WRONG, 5)
    assert.equal(PAIR_WINDOW_MS, 10 * MIN)
    assert.equal(PAIR_MAX_SOURCES, 1024)
  })

  test('a source may try until its fifth wrong try; then not ok, with retryAfterSeconds in (0, 600]', () => {
    const ip = '192.168.1.50'
    for (let i = 1; i <= 4; i++) {
      lan.enrolFailed(ip)
      assert.deepEqual(lan.enrolAllowed(ip), { ok: true }, `still allowed after ${i} wrong`)
    }
    lan.enrolFailed(ip)
    const wait = assertBlocked(lan.enrolAllowed(ip), 'after the fifth wrong try')
    assert.ok(wait >= 590, `about 10 minutes to wait, got ${wait}s`)
    lan.enrolFailed(ip)
    assertBlocked(lan.enrolAllowed(ip), 'after a sixth')
  })

  test('one source’s wrong tries never hold another back', () => {
    failTimes('192.168.1.50', 5)
    assertBlocked(lan.enrolAllowed('192.168.1.50'), 'the blocked source')
    assert.deepEqual(lan.enrolAllowed('192.168.1.51'), { ok: true })
    assert.deepEqual(lan.enrolAllowed('::1'), { ok: true })
    assert.deepEqual(lan.enrolAllowed('127.0.0.1'), { ok: true })
  })

  test('several hundred sources, each blocked after its own five, while a new source is still allowed', () => {
    const n = 600
    for (let i = 0; i < n; i++) {
      failTimes(source(i), 4)
      assert.deepEqual(lan.enrolAllowed(source(i)), { ok: true }, `${source(i)} after its own four`)
      lan.enrolFailed(source(i))
    }
    for (let i = 0; i < n; i++) assertBlocked(lan.enrolAllowed(source(i)), source(i))
    assert.deepEqual(lan.enrolAllowed('192.168.9.9'), { ok: true }, 'a new source')
    assert.deepEqual(lan.enrolAllowed('fd00::9'), { ok: true }, 'a new IPv6 source')
  })

  test('an IPv4-mapped IPv6 source is the same source as its IPv4 address', () => {
    failTimes('::ffff:192.168.1.60', 3)
    failTimes('192.168.1.60', 2)
    assertBlocked(lan.enrolAllowed('192.168.1.60'), 'plain IPv4 after mixed tries')
    assertBlocked(lan.enrolAllowed('::ffff:192.168.1.60'), 'mapped after mixed tries')
    failTimes('::ffff:10.0.0.70', 5)
    assertBlocked(lan.enrolAllowed('10.0.0.70'), 'plain after mapped tries')
  })

  test('far more than 1024 failing sources: the earliest are forgotten, the latest still wait, size never past 1024', () => {
    const limiter = new PairLimiter()
    const n = 3000
    const now = Date.now()
    for (let i = 0; i < n; i++) {
      for (let k = 0; k < 5; k++) limiter.failed(source(i), now + i)
      assert.ok(limiter.size <= PAIR_MAX_SOURCES, `size ${limiter.size} after ${i + 1} sources`)
    }
    assert.equal(limiter.size, PAIR_MAX_SOURCES)
    for (let i = 0; i < 100; i++) assert.deepEqual(limiter.allowed(source(i), now + n), { ok: true }, `${source(i)} forgotten`)
    for (let i = n - PAIR_MAX_SOURCES; i < n; i++) assert.equal(limiter.allowed(source(i), now + n).ok, false, `${source(i)} still waits`)

    // and the same through the listener's own limiter
    for (let i = 0; i < n; i++) failTimes(source(i), 5)
    assert.deepEqual(lan.enrolAllowed(source(0)), { ok: true }, 'the earliest forgotten')
    assertBlocked(lan.enrolAllowed(source(n - 1)), 'the latest still waits')
  })

  test('resetPairLimits() forgets every source', () => {
    failTimes('192.168.1.50', 5)
    failTimes('fd00::50', 5)
    assertBlocked(lan.enrolAllowed('192.168.1.50'), 'before reset')
    lan.resetEnrolLimits()
    assert.deepEqual(lan.enrolAllowed('192.168.1.50'), { ok: true })
    assert.deepEqual(lan.enrolAllowed('fd00::50'), { ok: true })
  })
})

describe('§3 PairLimiter with explicit times', () => {
  const t0 = 1_800_000_000_000

  test('blocked until its fifth-latest wrong try is 10 minutes old; retryAfterSeconds counts down to that moment', () => {
    const l = new PairLimiter()
    const ip = '192.168.1.80'
    // seven wrong tries a second apart: the fifth-latest is the third, at t0 + 2 s
    for (let i = 0; i < 7; i++) l.failed(ip, t0 + i * 1000)
    const free = t0 + 2000 + PAIR_WINDOW_MS
    const at = (now: number) => l.allowed(ip, now)
    assert.deepEqual(at(t0 + 6000), { ok: false, retryAfterSeconds: 596 })
    assert.deepEqual(at(t0 + 6500), { ok: false, retryAfterSeconds: 596 }, 'rounded up')
    assert.deepEqual(at(free - 60_000), { ok: false, retryAfterSeconds: 60 })
    assert.deepEqual(at(free - 1500), { ok: false, retryAfterSeconds: 2 })
    assert.deepEqual(at(free - 1), { ok: false, retryAfterSeconds: 1 }, 'never below 1')
    assert.deepEqual(at(free), { ok: true })
    assert.deepEqual(at(free + 5 * MIN), { ok: true })
  })

  test('five wrong tries spread over more than 10 minutes never block', () => {
    const l = new PairLimiter()
    const ip = '10.0.0.80'
    for (const m of [0, 3, 6, 9]) l.failed(ip, t0 + m * MIN)
    l.failed(ip, t0 + 11 * MIN)
    assert.deepEqual(l.allowed(ip, t0 + 11 * MIN), { ok: true })
    // and a sixth at 12 min makes five within the window (3, 6, 9, 11, 12)
    l.failed(ip, t0 + 12 * MIN)
    assert.deepEqual(l.allowed(ip, t0 + 12 * MIN), { ok: false, retryAfterSeconds: 60 })
  })

  test('the fifth wrong try blocks at once, the fourth does not', () => {
    const l = new PairLimiter()
    for (let i = 0; i < 4; i++) l.failed('fd00::80', t0 + i)
    assert.deepEqual(l.allowed('fd00::80', t0 + 4), { ok: true })
    l.failed('fd00::80', t0 + 4)
    assert.deepEqual(l.allowed('fd00::80', t0 + 4), { ok: false, retryAfterSeconds: 600 })
  })

  test('reset() forgets every source', () => {
    const l = new PairLimiter()
    for (let i = 0; i < 5; i++) {
      l.failed('192.168.1.81', t0)
      l.failed('192.168.1.82', t0)
    }
    assert.equal(l.size, 2)
    l.reset()
    assert.equal(l.size, 0)
    assert.deepEqual(l.allowed('192.168.1.81', t0), { ok: true })
    assert.deepEqual(l.allowed('192.168.1.82', t0), { ok: true })
  })
})
