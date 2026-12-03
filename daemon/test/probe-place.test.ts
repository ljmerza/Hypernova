// probe-place.ts: where the probes' folders go, and how they're made. Scratch folders only; no program runs.
// The real Claude Code's side of it is probe-place-e2e.test.ts.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, lstatSync, mkdirSync, rmSync, symlinkSync } from 'node:fs'
import { join, sep } from 'node:path'
import { scratchDir } from './helpers/e2e.ts'

const scratch = scratchDir('hn-probe-place-unit-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.HOME = join(scratch, 'home')
process.env.TMPDIR = join(scratch, 'tmp')
for (const d of ['home', 'tmp']) mkdirSync(join(scratch, d), { recursive: true })

const { PROBES_ROOT, probeRoot, projectAbove, readyProbeFolder } = await import('../src/probe-place.ts')
const { CONCEAL_FILE: HIDDEN_MARK, concealedCwd: isHiddenCwd } = await import('../src/term/hidden.ts')
const { STATUS_PROBE_HOME: STATUS_DIR } = await import('../src/claude-status.ts')
const { PROBE_HOME: PROBE_DIR } = await import('../src/usage-probe.ts')

after(() => rmSync(scratch, { recursive: true, force: true }))

const made = (...parts: string[]) => {
  const p = join(scratch, ...parts)
  mkdirSync(p, { recursive: true })
  return p
}

test('the server\'s probes run in two folders of one root under the temporary folder, outside the home', () => {
  assert.equal(PROBES_ROOT.startsWith(join(scratch, 'tmp') + sep), true, PROBES_ROOT)
  assert.equal(STATUS_DIR, join(PROBES_ROOT, 'status-probe'))
  assert.equal(PROBE_DIR, join(PROBES_ROOT, 'usage-probe'))
  assert.equal(STATUS_DIR.startsWith(process.env.HOME! + sep), false)
  assert.equal(STATUS_DIR.startsWith(process.env.HYPERNOVA_SUPPORT! + sep), false)
})

test('projectAbove finds a git work tree or a .claude folder in the folder or any above it', () => {
  const tree = made('tree')
  made('tree', '.git')
  assert.equal(projectAbove(made('tree', 'a', 'b')), join(tree, '.git'))
  made('dotclaude', '.claude')
  assert.equal(projectAbove(made('dotclaude', 'x')), join(scratch, 'dotclaude', '.claude'))
  assert.equal(projectAbove(made('plain', 'x')), null)
})

test('probeRoot passes over a candidate in the home, one under a work tree and one that is missing', () => {
  const home = made('h')
  const inHome = made('h', 'tmp')
  made('repo', '.git')
  const inRepo = made('repo', 'tmp')
  const clean = made('clean-tmp')
  const root = probeRoot({ candidates: [join(scratch, 'missing'), inHome, inRepo, clean], home, support: '/x/support', uid: 1234 })
  assert.match(root, /hypernova-probes-1234-[0-9a-f]{12}$/)
  assert.equal(root.startsWith(clean + sep), true, root)
})

test('probeRoot: one root per support folder, the same each time', () => {
  const clean = made('clean-tmp')
  const a = probeRoot({ candidates: [clean], home: '/nowhere', support: '/srv/a', uid: 1 })
  assert.equal(probeRoot({ candidates: [clean], home: '/nowhere', support: '/srv/a', uid: 1 }), a)
  assert.notEqual(probeRoot({ candidates: [clean], home: '/nowhere', support: '/srv/b', uid: 1 }), a)
  assert.notEqual(probeRoot({ candidates: [clean], home: '/nowhere', support: '/srv/a', uid: 2 }), a)
})

test('probeRoot with no clean candidate uses the first that exists', () => {
  const home = made('h2')
  const inHome = made('h2', 'tmp')
  assert.equal(probeRoot({ candidates: [join(scratch, 'missing'), inHome], home, support: '/s', uid: 1 }).startsWith(inHome + sep), true)
})

test('readyProbeFolder makes the root private and the folder hidden', () => {
  const dir = join(scratch, 'ready', 'hypernova-test', 'status-probe')
  assert.equal(readyProbeFolder(dir), dir)
  const root = lstatSync(join(scratch, 'ready', 'hypernova-test'))
  assert.equal(root.mode & 0o777, 0o700)
  assert.equal(lstatSync(dir).mode & 0o777, 0o700)
  assert.ok(existsSync(join(dir, HIDDEN_MARK)))
  assert.ok(isHiddenCwd(dir))
  // Again: nothing changes, nothing throws.
  assert.equal(readyProbeFolder(dir), dir)
})

test('readyProbeFolder tightens a root left open', () => {
  const root = made('open', 'hypernova-test')
  chmodSync(root, 0o755)
  readyProbeFolder(join(root, 'usage-probe'))
  assert.equal(lstatSync(root).mode & 0o777, 0o700)
})

test('readyProbeFolder refuses a root that is a link, and makes nothing through it', () => {
  const target = made('elsewhere')
  made('linked')
  symlinkSync(target, join(scratch, 'linked', 'hypernova-test'))
  assert.throws(() => readyProbeFolder(join(scratch, 'linked', 'hypernova-test', 'status-probe')), /isn't a folder/)
  assert.equal(existsSync(join(target, 'status-probe')), false)
})
