// The default model stays where the owner set it when Hypernova switches a session's model (keep-default.ts;
// docs/DECISIONS.md, "A switch from Hypernova keeps the default model"). Claude Code's interactive `/model` saves the
// pick as the user settings' `model`; the daemon puts back what was there, only for its own switches, and never over a
// change made in between. The rules first, on a stand-in file; then the real writer on scratch files.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-keep-default-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.CLAUDE_CONFIG_DIR, { recursive: true })
test.after(() => rmSync(scratch, { recursive: true, force: true }))

const { verdict, pickOf, mayHaveSaved, makeKeeper, fileDeps } = await import('../src/keep-default.ts')
type Saved = string | null

test('the pick a typed command makes: the value, Default as no key, anything else none', () => {
  assert.equal(pickOf('/model opus'), 'opus')
  assert.equal(pickOf('/model claude-opus-5-5[1m]'), 'claude-opus-5-5[1m]')
  assert.equal(pickOf('/model default'), null)
  assert.equal(pickOf('/model'), undefined)
  assert.equal(pickOf('/effort low'), undefined)
  assert.equal(pickOf('/model a b'), undefined)
})

test('what may have been saved: nothing when it wasn’t typed or the answer was No, otherwise maybe', () => {
  assert.equal(mayHaveSaved({ typed: { ok: false }, asked: null } as any), false)
  assert.equal(mayHaveSaved({ typed: { ok: true }, asked: { title: 'Switch model?' }, answered: 'no' } as any), false)
  assert.equal(mayHaveSaved({ typed: { ok: true }, asked: null } as any), true)
  assert.equal(mayHaveSaved({ typed: { ok: true }, asked: { title: 'Switch model?' }, answered: 'yes' } as any), true)
  // Someone at the computer answered first: either way, it may have saved.
  assert.equal(mayHaveSaved({ typed: { ok: true }, asked: { title: 'Switch model?' }, answered: null } as any), true)
})

test('the verdict: the noted value is waiting, a pick in flight is put back, anything else is left', () => {
  assert.equal(verdict('sonnet', 'sonnet', ['opus']), 'wait')
  assert.equal(verdict('opus', 'sonnet', ['opus']), 'restore')
  assert.equal(verdict('Opus', 'sonnet', ['opus']), 'restore', 'Claude Code writes an alias in lower case')
  assert.equal(verdict('haiku', 'sonnet', ['opus']), 'leave')
  // Absent is a value of its own.
  assert.equal(verdict(null, null, ['opus']), 'wait')
  assert.equal(verdict('opus', null, ['opus']), 'restore')
  assert.equal(verdict(null, 'sonnet', [null]), 'restore', '/model default takes the key out')
  assert.equal(verdict(null, 'sonnet', ['opus']), 'leave')
  // Two in flight.
  assert.equal(verdict('haiku', 'sonnet', ['opus', 'haiku']), 'restore')
})

/** A settings file in memory, with Claude Code's writes and the Settings screen's as the test says. */
function standIn(start: Saved) {
  const s = { model: start as Saved | { odd: true }, version: 0, last: null as { key: string; wrote: string } | null, writes: [] as Saved[], logs: [] as string[], fail: null as string | null, readable: true }
  let time = 0
  const deps = {
    look: () => {
      if (!s.readable) return { ok: false as const, why: 'file_unreadable' }
      if (s.model !== null && typeof s.model !== 'string') return { ok: false as const, why: 'unusual_value' }
      return { ok: true as const, model: s.model, hash: `v${s.version}` }
    },
    restore: (to: Saved, hash: string | null) => {
      if (hash !== `v${s.version}`) return 'changed' as const
      if (s.fail) return s.fail
      s.model = to
      s.version++
      s.writes.push(to)
      return 'ok' as const
    },
    lastWrite: () => s.last,
    sleep: async (ms: number) => {
      time += ms
      await new Promise((r) => setImmediate(r))
    },
    now: () => time,
    log: (...parts: unknown[]) => void s.logs.push(parts.join(' ')),
  }
  /** Claude Code saving [to] as it does after `/model`. */
  const ccSaves = (to: Saved) => {
    s.model = to
    s.version++
  }
  /** The Settings screen's writer: the file and its last-change record. */
  const settingsSets = (to: Saved) => {
    s.model = to
    s.version++
    s.last = { key: 'model', wrote: `h${s.version}` }
  }
  return { s, deps, ccSaves, settingsSets }
}
const typedYes = { typed: { ok: true }, asked: null } as any

test('a switch Claude Code saves is put back at once, and the log says so by code only', async () => {
  const { s, deps, ccSaves } = standIn('sonnet')
  const k = makeKeeper(deps)
  const out = await k.around('/model opus', async () => {
    ccSaves('opus')
    return typedYes
  })
  assert.equal(out, typedYes, 'the switch’s own answer goes through')
  assert.equal(s.model, 'sonnet')
  assert.deepEqual(s.writes, ['sonnet'])
  assert.deepEqual(s.logs, ['model default kept after switch'])
  assert.ok(!s.logs.join(' ').includes('opus') && !s.logs.join(' ').includes('sonnet'), 'no model names in the log')
})

test('absent is restored as absent, and Default’s missing key as the value that was there', async () => {
  const a = standIn(null)
  await makeKeeper(a.deps).around('/model opus', async () => (a.ccSaves('opus'), typedYes))
  assert.equal(a.s.model, null)
  const b = standIn('sonnet')
  await makeKeeper(b.deps).around('/model default', async () => (b.ccSaves(null), typedYes))
  assert.equal(b.s.model, 'sonnet')
})

test('a save that comes after the switch answered is waited for, and put back then', async () => {
  const { s, deps, ccSaves } = standIn('sonnet')
  const k = makeKeeper(deps)
  await k.around('/model opus', async () => typedYes)
  assert.equal(s.model, 'sonnet')
  ccSaves('opus')
  await k.idle()
  assert.equal(s.model, 'sonnet')
  assert.deepEqual(s.writes, ['sonnet'])
})

test('nothing is waited for or written when nothing was saved: a No, a refusal to type, the same pick', async () => {
  for (const [command, result] of [
    ['/model opus', { typed: { ok: true }, asked: { title: 'Switch model?' }, answered: 'no' }],
    ['/model opus', { typed: { ok: false }, asked: null }],
    ['/model sonnet', typedYes],
  ] as const) {
    const { s, deps } = standIn('sonnet')
    const k = makeKeeper(deps)
    await k.around(command, async () => result as any)
    await k.idle()
    assert.deepEqual(s.writes, [], command)
    assert.deepEqual(s.logs, [], command)
  }
})

test('a save that never comes (Claude Code refused the model) is given up after the wait, writing nothing', async () => {
  const { s, deps } = standIn('sonnet')
  const k = makeKeeper(deps, { waitMs: 1000, pollMs: 100 })
  await k.around('/model opus', async () => typedYes)
  await k.idle()
  assert.deepEqual(s.writes, [])
  // A later change of the owner's own is his.
  s.model = 'opus'
  await new Promise((r) => setImmediate(r))
  assert.equal(s.model, 'opus')
})

test('a change made in Settings in between is left: another value, and even the same value as the pick', async () => {
  const other = standIn('sonnet')
  await makeKeeper(other.deps).around('/model opus', async () => {
    other.settingsSets('haiku')
    return typedYes
  })
  assert.equal(other.s.model, 'haiku')
  assert.deepEqual(other.s.logs, ['model default left as changed'])

  // The owner set the very model the switch picks: the file looks like Claude Code's save, but Settings wrote it.
  const same = standIn('sonnet')
  await makeKeeper(same.deps).around('/model opus', async () => {
    same.settingsSets('opus')
    same.ccSaves('opus')
    return typedYes
  })
  assert.equal(same.s.model, 'opus')
  assert.deepEqual(same.s.writes, [])
  assert.deepEqual(same.s.logs, ['model default left as changed'])
})

test('a /model typed at the computer while one of ours waits, to a model of its own, is left', async () => {
  const { s, deps } = standIn('sonnet')
  const k = makeKeeper(deps)
  await k.around('/model opus', async () => typedYes)
  s.model = 'haiku'
  s.version++
  await k.idle()
  assert.equal(s.model, 'haiku')
  assert.deepEqual(s.writes, [])
})

test('two switches in quick succession keep the first noted value, whichever order the saves land in', async () => {
  for (const order of ['in order', 'second first', 'both before']) {
    const { s, deps, ccSaves } = standIn('sonnet')
    const k = makeKeeper(deps)
    let releaseFirst!: () => void
    const firstDone = new Promise<void>((r) => (releaseFirst = r))
    const first = k.around('/model opus', async () => {
      if (order === 'in order') ccSaves('opus')
      await firstDone
      return typedYes
    })
    // The second starts while the first is still typing: the file may already say opus, which isn't the owner's.
    const second = k.around('/model haiku', async () => {
      if (order === 'second first') ccSaves('haiku')
      if (order === 'both before') {
        ccSaves('opus')
        ccSaves('haiku')
      }
      return typedYes
    })
    await second
    if (order === 'second first') ccSaves('opus')
    releaseFirst()
    await first
    await k.idle()
    assert.equal(s.model, 'sonnet', order)
    // Then a third, later, notes afresh.
    await k.around('/model opus', async () => (ccSaves('opus'), typedYes))
    assert.equal(s.model, 'sonnet', `${order}: a later switch`)
  }
})

test('a write that fails is logged by its code and left; a file that can’t be read isn’t noted', async () => {
  const f = standIn('sonnet')
  f.s.fail = 'file_read_only'
  await makeKeeper(f.deps).around('/model opus', async () => (f.ccSaves('opus'), typedYes))
  assert.equal(f.s.model, 'opus')
  assert.deepEqual(f.s.logs, ['model default not kept file_read_only'])

  const u = standIn('sonnet')
  u.s.readable = false
  const k = makeKeeper(u.deps)
  await k.around('/model opus', async () => (u.ccSaves('opus'), typedYes))
  await k.idle()
  assert.deepEqual(u.s.writes, [])
  assert.deepEqual(u.s.logs, ['model default not noted file_unreadable'])
})

test('the switch throwing still lets the next one note afresh', async () => {
  const { s, deps, ccSaves } = standIn('sonnet')
  const k = makeKeeper(deps, { waitMs: 500 })
  await assert.rejects(k.around('/model opus', async () => {
    throw new Error('terminal went')
  }))
  await k.idle()
  s.model = 'haiku'
  s.version++
  await k.around('/model opus', async () => (ccSaves('opus'), typedYes))
  assert.equal(s.model, 'haiku')
})

// ── The real writer, on scratch files ─────────────────────────────────────

const CLAUDE = process.env.CLAUDE_CONFIG_DIR!
const FILE = join(CLAUDE, 'settings.json')

test('the real file: only the model’s bytes change, the rest of the file as it was; absent comes back absent', async () => {
  const deps = fileDeps(FILE)
  const before = '{\n    "env": {\n        "A": "1"\n    },\n    "model": "sonnet",\n    "hooks": {}\n}\n'
  writeFileSync(FILE, before)
  let k = makeKeeper(deps)
  await k.around('/model opus', async () => {
    // Claude Code writes its own way.
    writeFileSync(FILE, JSON.stringify({ env: { A: '1' }, model: 'opus', hooks: {} }, null, 2) + '\n')
    return typedYes
  })
  assert.equal(readFileSync(FILE, 'utf8'), JSON.stringify({ env: { A: '1' }, model: 'sonnet', hooks: {} }, null, 2) + '\n')

  writeFileSync(FILE, '{\n  "env": {}\n}\n')
  k = makeKeeper(deps)
  await k.around('/model opus', async () => {
    writeFileSync(FILE, '{\n  "env": {},\n  "model": "opus"\n}\n')
    return typedYes
  })
  assert.equal(readFileSync(FILE, 'utf8'), '{\n  "env": {}\n}\n')
  assert.ok(!existsSync(join(process.env.HYPERNOVA_SUPPORT!, 'settings-backups', 'last-claude.json')), 'no Undo record of its own')
})

test('the real file: a link, a read-only file and an odd value are left alone', async () => {
  const deps = fileDeps(FILE)
  // A link is never written through.
  const target = join(scratch, 'elsewhere.json')
  writeFileSync(target, '{"model":"sonnet"}')
  rmSync(FILE, { force: true })
  symlinkSync(target, FILE)
  await makeKeeper(deps).around('/model opus', async () => (writeFileSync(target, '{"model":"opus"}'), typedYes))
  assert.equal(readFileSync(target, 'utf8'), '{"model":"opus"}')
  rmSync(FILE)

  writeFileSync(FILE, '{"model":"sonnet"}')
  let k = makeKeeper(deps)
  await k.around('/model opus', async () => {
    writeFileSync(FILE, '{"model":"opus"}')
    chmodSync(FILE, 0o444)
    return typedYes
  })
  assert.equal(readFileSync(FILE, 'utf8'), '{"model":"opus"}')
  chmodSync(FILE, 0o644)

  writeFileSync(FILE, '{"model":{"odd":true}}')
  k = makeKeeper(deps)
  await k.around('/model opus', async () => (writeFileSync(FILE, '{"model":"opus"}'), typedYes))
  await k.idle()
  assert.equal(readFileSync(FILE, 'utf8'), '{"model":"opus"}')
})
