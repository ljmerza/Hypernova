import { test, describe, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync, writeFileSync, readFileSync, existsSync, mkdirSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import {
  HALTED_RETAIN_MS,
  HALTED_RECENT_MS,
  HALTED_CAP,
  OPEN_SLACK_MS,
  containerBootTime,
  stoppedEarly,
  openRestarts,
  type OpenDocument,
  type RestartHost,
} from '../../src/machine/reboot.ts'

const H = 3600_000
const MIN = 60_000

test('the constants', () => {
  assert.equal(HALTED_RETAIN_MS, 48 * 3600_000)
  assert.equal(HALTED_RECENT_MS, 48 * 3600_000)
  assert.equal(HALTED_CAP, 10)
  assert.equal(OPEN_SLACK_MS, 60_000)
})

// ---- containerStartedAt ----

describe('containerStartedAt', () => {
  const STAT =
    '1 (tini) S 0 1 1 0 -1 4194560 100 0 0 0 1 2 0 0 20 0 1 0 12345 1000 100 18446744073709551615 0 0 0 0 0 0 0 0 0 0 0 0 17 0 0 0 0 0 0'
  test('tini, host boot 1 000 000 → 1 123 450', () => {
    const asked: string[] = []
    assert.equal(
      containerBootTime(1_000_000, f => {
        asked.push(f)
        return STAT
      }),
      1_123_450,
    )
    assert.deepEqual(asked, ['/proc/1/stat'])
  })
  test('(my (odd) cmd), host boot 0 → 123 450', () => {
    assert.equal(containerBootTime(0, () => STAT.replace('(tini)', '(my (odd) cmd)')), 123_450)
  })
  test('reading throws → null', () => {
    assert.equal(
      containerBootTime(0, () => {
        throw new Error('no')
      }),
      null,
    )
  })
  test('garbage → null', () => {
    assert.equal(containerBootTime(0, () => 'garbage'), null)
  })
  test('a start time of 0 → null', () => {
    assert.equal(containerBootTime(0, () => STAT.replace(' 12345 ', ' 0 ')), null)
  })
  test('too few fields → null', () => {
    assert.equal(containerBootTime(0, () => '1 (x) S 0 1'), null)
  })
})

// ---- cutShort ----

describe('cutShort', () => {
  const boot = 1_900_000_000_000
  const ids = Array.from({ length: 13 }, (_, n) => `s${n}`)
  const act = (id: string): number | undefined => {
    const n = Number(id.slice(1))
    if (!id.startsWith('s') || !Number.isInteger(n) || n > 12) return undefined
    if (n === 12) return boot - 49 * H
    if (n === 11) return boot + MIN
    return boot - (n + 1) * H
  }
  test('written after the boot → {}', () => {
    assert.deepEqual(stoppedEarly({ at: boot + 1, open: ids, cut: {} }, boot, act), {})
  })
  test('written at the boot → {}', () => {
    assert.deepEqual(stoppedEarly({ at: boot, open: ids, cut: {} }, boot, act), {})
  })
  test('written before → exactly s0…s9, each boot', () => {
    const want = Object.fromEntries(ids.slice(0, 10).map(id => [id, boot]))
    assert.deepEqual(stoppedEarly({ at: boot - 1, open: ids, cut: {} }, boot, act), want)
  })
  test('the most recent ten whatever the order, duplicates counted once', () => {
    const shuffled = [...ids].reverse().concat(['s0', 's3'])
    const got = stoppedEarly({ at: boot - 1, open: shuffled, cut: {} }, boot, act)
    assert.deepEqual(Object.keys(got).sort(), ids.slice(0, 10).sort())
  })
  test('an id lastActivity does not know → not cut', () => {
    assert.deepEqual(stoppedEarly({ at: boot - 1, open: ['who'], cut: {} }, boot, act), {})
  })
  test('exactly 48 hours before counts; the boot itself does not', () => {
    const a = (id: string) => (id === 'edge' ? boot - HALTED_RECENT_MS : boot)
    assert.deepEqual(stoppedEarly({ at: 0, open: ['edge', 'at'], cut: {} }, boot, a), { edge: boot })
  })
})

// ---- Restarts, through a real file ----

let dir = ''
beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'restarts-'))
})
afterEach(() => {
  rmSync(dir, { recursive: true, force: true })
})

type Fixture = { host: RestartHost; logs: unknown[][]; file: string }

function fixture(over: Partial<RestartHost> & { boot?: number } = {}): Fixture {
  const logs: unknown[][] = []
  const file = join(dir, 'state', 'open-sessions.json')
  mkdirSync(join(dir, 'state'), { recursive: true })
  const boot = over.boot ?? 1_900_000_000_000
  const host: RestartHost = {
    file,
    writeJson: (p, v) => writeFileSync(p, JSON.stringify(v)),
    log: (...p) => void logs.push(p),
    hostBootedAt: () => boot,
    bootedAtOverride: undefined,
    inContainer: () => false,
    readText: () => {
      throw new Error('not in a container')
    },
    ...over,
  }
  return { host, logs, file }
}
const readFile = (f: string): OpenDocument => JSON.parse(readFileSync(f, 'utf8'))
const put = (f: string, v: unknown) => writeFileSync(f, typeof v === 'string' ? v : JSON.stringify(v))

describe('bootedAt and fromBeforeBoot', () => {
  test('the host’s boot by default, worked out once', () => {
    let calls = 0
    const { host } = fixture({ hostBootedAt: () => (++calls, 5_000_000) })
    const r = openRestarts(host)
    assert.equal(r.bootedAt(), 5_000_000)
    assert.equal(r.bootedAt(), 5_000_000)
    assert.equal(calls, 1)
  })
  test('the override when it is a number and not 0', () => {
    assert.equal(openRestarts(fixture({ bootedAtOverride: '1234567' }).host).bootedAt(), 1_234_567)
    assert.equal(openRestarts(fixture({ bootedAtOverride: '0', boot: 77 }).host).bootedAt(), 77)
    assert.equal(openRestarts(fixture({ bootedAtOverride: 'soon', boot: 77 }).host).bootedAt(), 77)
    assert.equal(openRestarts(fixture({ bootedAtOverride: '', boot: 77 }).host).bootedAt(), 77)
  })
  test('in a container: when its first process started', () => {
    const stat =
      '1 (node server) S 0 1 1 0 -1 4194560 100 0 0 0 1 2 0 0 20 0 1 0 500 1000 100 18446744073709551615 0'
    const { host } = fixture({ boot: 1_000_000, inContainer: () => true, readText: () => stat })
    assert.equal(openRestarts(host).bootedAt(), 1_005_000)
  })
  test('in a container, /proc/1/stat unreadable: the host’s boot', () => {
    const { host } = fixture({ boot: 1_000_000, inContainer: () => true })
    assert.equal(openRestarts(host).bootedAt(), 1_000_000)
  })
  test('fromBeforeBoot: −11 000, −9 000, 0, "x"', () => {
    const { fromBeforeBoot, bootedAt } = openRestarts(fixture().host)
    assert.equal(fromBeforeBoot(bootedAt() - 11_000), true)
    assert.equal(fromBeforeBoot(bootedAt() - 9_000), false)
    assert.equal(fromBeforeBoot(0), false)
    assert.equal(fromBeforeBoot('x'), false)
    assert.equal(fromBeforeBoot(-5), false)
    assert.equal(fromBeforeBoot(undefined), false)
    assert.equal(fromBeforeBoot(bootedAt() + 1_000), false)
  })
})

describe('startAfterBoot and the marks', () => {
  const boot = 1_900_000_000_000
  const now = boot + 10 * MIN
  const ended: Record<string, number> = {
    o1: boot - 2 * H,
    o2: boot - 1 * H,
    term: boot - 30 * MIN,
    stale: boot - 72 * H,
  }
  const lastActivity = (id: string) => ended[id]

  function restarted() {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - 5 * MIN, open: ['o1', 'o2', 'stale', 'term', 'sdk'], cut: {} })
    return fx
  }

  test('o1, o2, term cut short; the file says so; logged', () => {
    const { host, file, logs } = restarted()
    const r = openRestarts(host)
    const got = r.startAfterBoot(lastActivity, undefined, now)
    assert.deepEqual([...got].sort(), ['o1', 'o2', 'term'])
    const f = readFile(file)
    assert.deepEqual(f, { at: now, open: [], cut: { o1: boot, o2: boot, term: boot } })
    assert.equal(logs.length, 1)
    assert.equal(logs[0]![0], 'the Mac restarted: 3 conversation(s) it cut short stay on Home')
    assert.deepEqual(String(logs[0]![1]).split(' ').sort(), ['o1', 'o2', 'term'])
    // Opened again: the marks are still there.
    const again = openRestarts(host)
    assert.equal(again.cutByRestart('term', now), true)
    assert.equal(again.cutByRestart('sdk', now), false)
  })

  test('the log has the first 8 characters of each id', () => {
    const fx = fixture({ boot })
    const id = '0123456789abcdef'
    put(fx.file, { at: boot - 1, open: [id], cut: {} })
    openRestarts(fx.host).startAfterBoot(i => (i === id ? boot - H : undefined), undefined, now)
    assert.deepEqual(fx.logs, [['the Mac restarted: 1 conversation(s) it cut short stay on Home', '01234567']])
  })

  test('nothing cut short: nothing logged', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - 1, open: ['sdk'], cut: {} })
    assert.deepEqual(openRestarts(fx.host).startAfterBoot(lastActivity, undefined, now), [])
    assert.deepEqual(fx.logs, [])
  })

  test('the open list: in for a minute after it was last seen', () => {
    const { host, file } = restarted()
    const r = openRestarts(host)
    r.startAfterBoot(lastActivity, undefined, now)
    const t = now + MIN
    r.noteOpen(['q1'], t)
    assert.deepEqual(readFile(file).open, ['q1'])
    r.noteOpen([], t + 30_000)
    assert.deepEqual(readFile(file).open, ['q1'])
    r.noteOpen([], t + 61_000)
    assert.deepEqual(readFile(file).open, [])
    assert.equal(readFile(file).at, t + 61_000)
  })

  test('the open list is written sorted, and only when it changed', () => {
    const writes: unknown[] = []
    const fx = fixture({ boot, writeJson: (p, v) => (writes.push(v), writeFileSync(p, JSON.stringify(v))) })
    put(fx.file, { at: boot - 1, open: [], cut: {} })
    const r = openRestarts(fx.host)
    r.startAfterBoot(lastActivity, undefined, now)
    assert.equal(writes.length, 1)
    r.noteOpen(['b', 'a', 'c'], now + 1)
    assert.equal(writes.length, 2)
    assert.deepEqual(readFile(fx.file).open, ['a', 'b', 'c'])
    r.noteOpen(['c', 'a', 'b'], now + 2)
    r.noteOpen(['a'], now + 3)
    assert.equal(writes.length, 2, 'the same list: not rewritten')
  })

  test('cutByRestart at 47 h; noteOpen at 48 h runs them out', () => {
    const { host, file } = restarted()
    const r = openRestarts(host)
    r.startAfterBoot(lastActivity, undefined, now)
    assert.equal(r.cutByRestart('term', boot + 47 * H), true)
    assert.equal(r.cutByRestart('term', boot + 48 * H), false)
    assert.deepEqual(r.noteOpen([], boot + 47 * H), [])
    // All three were marked at the boot: term, and the others still marked, run out together.
    const out = r.noteOpen([], boot + 48 * H)
    assert.deepEqual([...out].sort(), ['o1', 'o2', 'term'])
    assert.equal(r.cutByRestart('term'), false)
    assert.equal(r.cutByRestart('term', boot + 48 * H - 1), false, 'the mark is gone, not just old')
    assert.deepEqual(readFile(file).cut, {})
    assert.deepEqual(openRestarts(host).cutByRestart('term', boot + H), false)
  })

  test('noteOpen at 48 h returns just [term] when the others ran again', () => {
    const { host, file } = restarted()
    const r = openRestarts(host)
    r.startAfterBoot(lastActivity, undefined, now)
    r.noteOpen(['o1'], now + MIN)
    r.runsAgain('o2')
    assert.deepEqual(r.noteOpen([], boot + 48 * H), ['term'])
    assert.equal(r.cutByRestart('term'), false)
    assert.deepEqual(readFile(file).cut, {})
  })

  test('noteOpen([o1]) after the restart: o1’s mark gone', () => {
    const { host, file } = restarted()
    const { startAfterBoot, noteOpen, cutByRestart } = openRestarts(host)
    startAfterBoot(lastActivity, undefined, now)
    assert.equal(cutByRestart('o1', now), true)
    assert.deepEqual(noteOpen(['o1'], now + MIN), [])
    assert.equal(cutByRestart('o1', now + MIN), false)
    const f = readFile(file)
    assert.deepEqual(f.cut, { o2: boot, term: boot })
    assert.deepEqual(f.open, ['o1'])
    assert.equal(openRestarts(host).cutByRestart('o1', now + MIN), false)
  })

  test('runsAgain: the mark goes and the file is rewritten; without a mark, nothing written', () => {
    const writes: unknown[] = []
    const fx = fixture({ boot, writeJson: (p, v) => (writes.push(v), writeFileSync(p, JSON.stringify(v))) })
    put(fx.file, { at: boot - 5 * MIN, open: ['o1', 'o2', 'term'], cut: {} })
    const { startAfterBoot, runsAgain, cutByRestart } = openRestarts(fx.host)
    startAfterBoot(lastActivity, undefined, now)
    assert.equal(writes.length, 1)
    runsAgain('nobody')
    assert.equal(writes.length, 1)
    runsAgain('term')
    assert.equal(writes.length, 2)
    assert.equal(cutByRestart('term', now), false)
    assert.deepEqual(readFile(fx.file).cut, { o1: boot, o2: boot })
  })

  test('a first start (no file): the phone’s sessions active in the 48 h before the boot', () => {
    const fx = fixture({ boot })
    assert.equal(existsSync(fx.file), false)
    const act: Record<string, number> = { p1: boot - 3 * H, p2: boot - 50 * H }
    let asked = 0
    const got = openRestarts(fx.host).startAfterBoot(
      id => act[id],
      () => (asked++, ['p1', 'p2']),
      now,
    )
    assert.deepEqual(got, ['p1'])
    assert.equal(asked, 1)
    assert.deepEqual(readFile(fx.file), { at: now, open: [], cut: { p1: boot } })
  })

  test('a file that exists: the phone’s sessions are not asked for', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - 1, open: [], cut: {} })
    const got = openRestarts(fx.host).startAfterBoot(
      () => boot - H,
      () => assert.fail('not asked'),
      now,
    )
    assert.deepEqual(got, [])
  })

  test('the file written after the boot: nothing cut; its open list kept and seen open now', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot + MIN, open: ['a', 'b'], cut: {} })
    const r = openRestarts(fx.host)
    assert.deepEqual(r.startAfterBoot(() => boot - H, undefined, now), [])
    assert.deepEqual(fx.logs, [])
    assert.deepEqual(readFile(fx.file), { at: now, open: ['a', 'b'], cut: {} })
    r.noteOpen(['a'], now + 59_000)
    r.noteOpen(['a'], now + 61_000)
    assert.deepEqual(readFile(fx.file).open, ['a'], 'b had its minute to show up again')
  })

  test('a mark from an earlier start: 30 h old kept, 49 h old gone', () => {
    const fx = fixture({ boot })
    put(fx.file, {
      at: boot + MIN,
      open: [],
      cut: { young: now - 30 * H, old: now - 49 * H, unknown: now - H },
    })
    const r = openRestarts(fx.host)
    r.startAfterBoot(id => (id === 'unknown' ? undefined : boot - 60 * H), undefined, now)
    assert.equal(r.cutByRestart('young', now), true)
    assert.equal(r.cutByRestart('old', now), false)
    assert.equal(r.cutByRestart('unknown', now), false, 'a session lastActivity does not know')
    assert.deepEqual(readFile(fx.file).cut, { young: now - 30 * H })
  })

  test('a new mark wins over an earlier one for the same session', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - MIN, open: ['x'], cut: { x: boot - 20 * H } })
    const r = openRestarts(fx.host)
    assert.deepEqual(r.startAfterBoot(() => boot - H, undefined, now), ['x'])
    assert.deepEqual(readFile(fx.file).cut, { x: boot })
  })

  test('the marks read at open answer before startAfterBoot', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - MIN, open: [], cut: { x: now - H } })
    assert.equal(openRestarts(fx.host).cutByRestart('x', now), true)
  })
})

describe('the file read as empty', () => {
  const boot = 1_900_000_000_000
  const now = boot + MIN

  for (const [name, text] of [
    ['not JSON', '{{{ garbage'],
    ['JSON null', 'null'],
    ['an array', '[1,2]'],
    ['fields of the wrong type', JSON.stringify({ at: 'yesterday', open: 'o1', cut: [1] })],
  ] as const) {
    test(`${name}: not a first start, nothing cut`, () => {
      const fx = fixture({ boot })
      put(fx.file, text)
      const r = openRestarts(fx.host)
      const got = r.startAfterBoot(
        () => boot - H,
        () => assert.fail('the file existed: not a first start'),
        now,
      )
      assert.deepEqual(got, [])
      assert.deepEqual(readFile(fx.file), { at: now, open: [], cut: {} })
    })
  }

  test('open keeps only its strings; cut its numbers', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: boot - 1, open: ['a', 3, null, 'b'], cut: { k: now - H, bad: 'x' } })
    const r = openRestarts(fx.host)
    const got = r.startAfterBoot(() => boot - H, undefined, now)
    assert.deepEqual([...got].sort(), ['a', 'b'])
    assert.deepEqual(readFile(fx.file).cut, { k: now - H, a: boot, b: boot })
  })

  test('a wrong-typed at reads as 0: written before the boot', () => {
    const fx = fixture({ boot })
    put(fx.file, { at: '2026', open: ['a'], cut: {} })
    assert.deepEqual(openRestarts(fx.host).startAfterBoot(() => boot - H, undefined, now), ['a'])
  })

  test('odd ids such as __proto__ are plain ids', () => {
    const fx = fixture({ boot })
    put(fx.file, '{"at":1,"open":["__proto__","constructor"],"cut":{"__proto__":' + (now - H) + '}}')
    const r = openRestarts(fx.host)
    assert.deepEqual([...r.startAfterBoot(() => boot - H, undefined, now)].sort(), ['__proto__', 'constructor'])
    assert.equal(r.cutByRestart('__proto__', now), true)
    assert.equal(r.cutByRestart('toString', now), false)
    assert.deepEqual(Object.keys(readFile(fx.file).cut).sort(), ['__proto__', 'constructor'])
  })
})

describe('a write that throws', () => {
  test('logged as open sessions not saved, never thrown', () => {
    const boot = 1_900_000_000_000
    const now = boot + MIN
    const err = new Error('disk full')
    const fx = fixture({
      boot,
      writeJson: () => {
        throw err
      },
    })
    put(fx.file, { at: boot - MIN, open: ['a'], cut: {} })
    const r = openRestarts(fx.host)
    assert.deepEqual(r.startAfterBoot(() => boot - H, undefined, now), ['a'])
    r.noteOpen(['q'], now + 1)
    r.runsAgain('a')
    const notSaved = fx.logs.filter(l => l[0] === 'open sessions not saved')
    assert.equal(notSaved.length, 3)
    assert.equal(notSaved[0]![1], err)
    // Still working in memory.
    assert.equal(r.cutByRestart('a', now), false)
    // The file as it was.
    assert.deepEqual(readFile(fx.file), { at: boot - MIN, open: ['a'], cut: {} })
  })
})
