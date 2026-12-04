// W rows: throwaway(). Each place is made at the top of the file, as a test file would, and the environment it
// left is kept in a snapshot for the tests below.
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, realpathSync, symlinkSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { basename, dirname, join, sep } from 'node:path'
import { test } from 'node:test'
import { unusedPort } from '../helpers/e2e.ts'
import { throwaway, type Place } from '../helpers/kit.ts'
import { fixture, run } from './fixtures/child.ts'

const snapshot = (): NodeJS.ProcessEnv => ({ ...process.env })
const restore = (name: string, value: string | undefined): void => {
  if (value === undefined) delete process.env[name]
  else process.env[name] = value
}
const systemTmp = realpathSync(tmpdir())
const outsideTmp = process.env.TMPDIR

// A: the defaults, with some variables set "outside" the test.
Object.assign(process.env, {
  CLAUDE_OUTSIDE: 'outside',
  DISABLE_AUTOUPDATER: 'outside',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: 'outside',
  HYPERNOVA_API_PORT: 'outside-api',
  HYPERNOVA_LOCAL_PORT: 'outside-local',
  HYPERNOVA_LAN_PORT: 'outside-lan',
})
delete process.env.CODEX_HOME
const a = await throwaway('kit-world-a-', { make: ['m1/m2', 'm3'] })
const envA = snapshot()

// B: a sub-path for each of the six folders.
const b = await throwaway('kit-world-b-', { support: 's/t', logs: '', home: 'home/.x', claude: 'home/.claude', zdot: 'z', codex: 'cx' })
const envB = snapshot()

// C: `false` leaves a variable exactly as it was, set or unset, even with `clean`.
process.env.CLAUDE_CONFIG_DIR = 'outside-claude'
delete process.env.ZDOTDIR
process.env.CODEX_HOME = 'outside-codex'
const c = await throwaway('kit-world-c-', { claude: false, zdot: false, codex: false, clean: true })
const envC = snapshot()

// D: `clean`.
Object.assign(process.env, {
  CLAUDE_X: '1',
  CLAUDEISH: '1',
  ANTHROPIC_SOMETHING: '1',
  HYPERNOVA_SOMETHING: '1',
  HN_SOMETHING: '1',
  HYPERNOVA_API_PORT: 'outside-api',
  HNX: 'stays',
  MY_CLAUDE: 'stays',
  ZDOTDIR: 'outside-zdot',
})
const envBeforeD = snapshot()
const d = await throwaway('kit-world-d-', { clean: true, env: { CLAUDE_GIVEN: 'given' } })
const envD = snapshot()

// E: `quiet` and `ports`.
const e = await throwaway('kit-world-e-', { quiet: true, ports: true })
const envE = snapshot()
restore('TMPDIR', outsideTmp)

// F: `env` wins, and `ports` naming the local-network port.
const lan = await unusedPort()
const f = await throwaway('kit-world-f-', { quiet: true, ports: lan, env: { DISABLE_AUTOUPDATER: '0', HYPERNOVA_SUPPORT: 'given-support', KIT_EXTRA: 'extra' } })
const envF = snapshot()
restore('TMPDIR', outsideTmp)

// G, H: `made` replaces the list of folders made; `make` adds to it.
const g = await throwaway('kit-world-g-', { claude: 'cl', made: ['support', 'claude', 'tmp', 'x/y'], make: ['m/n'] })
const h = await throwaway('kit-world-h-', { made: [] })

// R, U: `real`, under a temporary folder reached through a link.
const base = await throwaway('kit-world-base-')
mkdirSync(base.at('target'))
symlinkSync(base.at('target'), base.at('link'))
process.env.TMPDIR = base.at('link')
const unreal = await throwaway('kit-world-u-', { real: false })
const real = await throwaway('kit-world-r-')
restore('TMPDIR', outsideTmp)

const places: Place[] = [a, b, c, d, e, f, g, h, base, unreal, real]

test('W1: a new folder under the temporary folder, named from the prefix, its real path by default', () => {
  assert.equal(dirname(a.dir), systemTmp)
  assert.ok(basename(a.dir).startsWith('kit-world-a-'))
  assert.ok(existsSync(a.dir))
  assert.equal(a.dir, realpathSync(a.dir))
  assert.ok(real.dir.startsWith(base.at('target') + sep), real.dir)
  assert.equal(real.dir, realpathSync(real.dir))
})

test('W1: with real off, the path as made (links not resolved)', () => {
  assert.ok(unreal.dir.startsWith(base.at('link') + sep), unreal.dir)
  assert.ok(basename(unreal.dir).startsWith('kit-world-u-'))
  assert.notEqual(unreal.dir, realpathSync(unreal.dir))
})

test('W2, W3: support, logs, home, claude and zdot inside the scratch folder; CODEX_HOME only when asked', () => {
  assert.equal(envA.HYPERNOVA_SUPPORT, join(a.dir, 'support'))
  assert.equal(envA.HYPERNOVA_LOGS, join(a.dir, 'logs'))
  assert.equal(envA.HOME, join(a.dir, 'home'))
  assert.equal(envA.CLAUDE_CONFIG_DIR, join(a.dir, 'claude'))
  assert.equal(envA.ZDOTDIR, join(a.dir, 'zdot'))
  assert.equal(envA.CODEX_HOME, undefined)
  assert.equal(envB.CODEX_HOME, join(b.dir, 'cx'))
})

test('W4: each folder can have its own sub-path; the empty one is the scratch folder', () => {
  assert.equal(envB.HYPERNOVA_SUPPORT, join(b.dir, 's', 't'))
  assert.equal(envB.HYPERNOVA_LOGS, b.dir)
  assert.equal(envB.HOME, join(b.dir, 'home', '.x'))
  assert.equal(envB.CLAUDE_CONFIG_DIR, join(b.dir, 'home', '.claude'))
  assert.equal(envB.ZDOTDIR, join(b.dir, 'z'))
})

test('W4: false leaves CLAUDE_CONFIG_DIR, ZDOTDIR and CODEX_HOME exactly as they were', () => {
  assert.equal(envC.CLAUDE_CONFIG_DIR, 'outside-claude')
  assert.equal('ZDOTDIR' in envC, false)
  assert.equal(envC.CODEX_HOME, 'outside-codex')
  assert.equal(c.claude, undefined)
  assert.equal(c.zdot, undefined)
  assert.equal(c.codex, undefined)
  assert.equal(existsSync(c.at('claude')), false)
  assert.equal(existsSync(c.at('zdot')), false)
  assert.equal(envC.HOME, c.home)
})

test('W5: clean deletes every CLAUDE*, ANTHROPIC*, HYPERNOVA* and HN_* variable first', () => {
  for (const gone of ['CLAUDE_X', 'CLAUDEISH', 'ANTHROPIC_SOMETHING', 'HYPERNOVA_SOMETHING', 'HN_SOMETHING', 'HYPERNOVA_API_PORT']) {
    assert.notEqual(envBeforeD[gone], undefined, `${gone} was set before`)
    assert.equal(gone in envD, false, gone)
  }
  assert.equal(envD.HNX, 'stays')
  assert.equal(envD.MY_CLAUDE, 'stays')
  assert.equal(envD.ZDOTDIR, d.zdot)
  // What the kit sets comes after the cleaning.
  assert.equal(envD.CLAUDE_CONFIG_DIR, d.claude)
  assert.equal(envD.HYPERNOVA_SUPPORT, d.support)
  assert.equal(envD.CLAUDE_GIVEN, 'given')
})

test('W5: without clean, variables set outside stay', () => {
  assert.equal(envA.CLAUDE_OUTSIDE, 'outside')
})

test('W6: quiet sets TMPDIR to tmp and turns updates and other traffic off', () => {
  assert.equal(envE.TMPDIR, join(e.dir, 'tmp'))
  assert.equal(e.tmp, join(e.dir, 'tmp'))
  assert.equal(envE.DISABLE_AUTOUPDATER, '1')
  assert.equal(envE.CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC, '1')
})

test('W6: without quiet, none of those are touched', () => {
  assert.equal(envA.TMPDIR, outsideTmp)
  assert.equal(a.tmp, undefined)
  assert.equal(existsSync(a.at('tmp')), false)
  assert.equal(envA.DISABLE_AUTOUPDATER, 'outside')
  assert.equal(envA.CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC, 'outside')
})

test('W7: env is set last, exactly as given', () => {
  assert.equal(envF.DISABLE_AUTOUPDATER, '0')
  assert.equal(envF.HYPERNOVA_SUPPORT, 'given-support')
  assert.equal(envF.KIT_EXTRA, 'extra')
  assert.equal(envF.CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC, '1')
})

test('W8: by default HOME, CLAUDE_CONFIG_DIR and ZDOTDIR are made, the server’s own folders are not; make adds more', () => {
  for (const made of [a.home, a.claude!, a.zdot!, a.at('m1', 'm2'), a.at('m3')]) assert.ok(existsSync(made), made)
  for (const not of [a.support, a.logs]) assert.equal(existsSync(not), false, not)
  for (const made of [b.home, b.claude!, b.zdot!, b.codex!]) assert.ok(existsSync(made), made)
  assert.equal(existsSync(b.support), false)
})

test('W8: CODEX_HOME and TMPDIR are made when the kit set them', () => {
  assert.ok(existsSync(b.at('cx')))
  assert.ok(existsSync(e.tmp!))
  assert.ok(existsSync(f.tmp!))
})

test('W8: made replaces the default list; names are the place’s folders, anything else a sub-path', () => {
  for (const made of [g.support, g.at('cl'), g.at('tmp'), g.at('x', 'y'), g.at('m', 'n')]) assert.ok(existsSync(made), made)
  for (const not of [g.home, g.logs, g.zdot!, g.at('claude')]) assert.equal(existsSync(not), false, not)
  for (const not of [h.home, h.claude!, h.zdot!]) assert.equal(existsSync(not), false, not)
})

test('W9: ports picks two free loopback ports and turns the local-network listener off', async () => {
  assert.equal(typeof e.api, 'number')
  assert.equal(typeof e.local, 'number')
  assert.notEqual(e.api, e.local)
  assert.equal(envE.HYPERNOVA_API_PORT, `${e.api}`)
  assert.equal(envE.HYPERNOVA_LOCAL_PORT, `${e.local}`)
  assert.equal(envE.HYPERNOVA_LAN_PORT, '0')
  for (const port of [e.api!, e.local!]) {
    assert.ok(![47321, 47322, 47323].includes(port))
    await new Promise<void>((done, fail) => {
      const probe = createServer().once('error', fail)
      probe.listen({ port, host: '127.0.0.1' }, () => probe.close(() => done()))
    })
  }
})

test('W9: a number names the local-network port', () => {
  assert.equal(envF.HYPERNOVA_LAN_PORT, `${lan}`)
  assert.equal(envF.HYPERNOVA_API_PORT, `${f.api}`)
  assert.equal(envF.HYPERNOVA_LOCAL_PORT, `${f.local}`)
  assert.notEqual(f.api, f.local)
})

test('W9: without ports, the port variables are not touched', () => {
  assert.equal(envA.HYPERNOVA_API_PORT, 'outside-api')
  assert.equal(envA.HYPERNOVA_LOCAL_PORT, 'outside-local')
  assert.equal(envA.HYPERNOVA_LAN_PORT, 'outside-lan')
  assert.equal(a.api, undefined)
  assert.equal(a.local, undefined)
})

test('W10: the place names its folders and joins paths onto the scratch folder', () => {
  assert.equal(a.support, join(a.dir, 'support'))
  assert.equal(a.logs, join(a.dir, 'logs'))
  assert.equal(a.home, join(a.dir, 'home'))
  assert.equal(a.claude, join(a.dir, 'claude'))
  assert.equal(a.zdot, join(a.dir, 'zdot'))
  assert.equal(a.codex, undefined)
  assert.equal(b.codex, join(b.dir, 'cx'))
  assert.equal(b.logs, b.dir)
  assert.equal(b.home, join(b.dir, 'home', '.x'))
  assert.equal(a.at(), a.dir)
  assert.equal(a.at('one', 'two/three'), join(a.dir, 'one', 'two', 'three'))
})

test('W12: every call makes a place of its own', () => {
  assert.equal(new Set(places.map((p) => p.dir)).size, places.length)
})

test('W11, W12: both places are removed when the process exits, after the file’s own after hooks', async () => {
  const ran = await run(fixture('exit-child.ts'), [], { cwd: a.dir })
  assert.equal(ran.code, 0, ran.stdout + ran.stderr)
  const lines = ran.stdout.split('\n').filter((line) => line.startsWith('KIT ')).map((line) => JSON.parse(line.slice(4)))
  const [{ one, two }, seen] = lines
  assert.notEqual(one, two)
  assert.ok(one.startsWith(systemTmp + sep) && two.startsWith(systemTmp + sep))
  assert.deepEqual(seen, { early: true, late: true })
  assert.equal(existsSync(one), false)
  assert.equal(existsSync(two), false)
})

test('W11: a place already gone at exit is not an error', async () => {
  const ran = await run(fixture('exit-child.ts'), ['gone'], { cwd: a.dir })
  assert.equal(ran.code, 0, ran.stdout + ran.stderr)
  assert.equal(ran.stderr, '')
  const [{ one, two }] = ran.stdout.split('\n').filter((line) => line.startsWith('KIT ')).map((line) => JSON.parse(line.slice(4)))
  assert.equal(existsSync(one), false)
  assert.equal(existsSync(two), false)
})
