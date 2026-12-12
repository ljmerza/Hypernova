// Change 5: git that a session's own files can't turn into a command, and git run elsewhere for chosen folders.
import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { writeFileSync, chmodSync, readFileSync, copyFileSync, readdirSync } from 'node:fs'
import { spawn } from 'node:child_process'
import path from 'node:path'
import { openChanges, gitLineTimeout, PATCH_CAP, type ChangesHost } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo, alive, waitFor, type LogEntry } from './helpers.ts'

let sb: Sandbox | undefined
const savedTimeout = gitLineTimeout.ms
afterEach(() => {
  gitLineTimeout.ms = savedTimeout
  sb?.dispose()
  sb = undefined
})

const GLOBALS = ['--no-optional-locks', '-c', 'core.quotepath=off', '-c', 'core.fsmonitor=false']
const PART1 = [
  ['-c', 'core.hooksPath=/dev/null'],
  ['-c', 'diff.external='],
  ['-c', 'diff.ignoreSubmodules=all'],
  ['-c', 'status.submoduleSummary=false'],
]
const LOOKUP = ['config', '--includes', '-z', '--name-only', '--get-regexp', '^(filter|diff|merge)\\.']

/** The options before the subcommand, and the subcommand's own arguments. */
function split(argv: readonly string[]): { opts: string[]; sub: string[] } {
  let i = 0
  while (i < argv.length && argv[i]!.startsWith('-')) i += argv[i] === '-c' ? 2 : 1
  return { opts: argv.slice(0, i), sub: argv.slice(i) }
}
/** The `-c` settings among the leading options, in order. */
function settings(argv: readonly string[]): string[] {
  const { opts } = split(argv)
  const out: string[] = []
  for (let i = 0; i < opts.length; i++) if (opts[i] === '-c') out.push(opts[++i]!)
  return out
}
const isLookup = (e: LogEntry) => split(e.argv).sub[0] === 'config'

function checkPart1(e: LogEntry) {
  const line = e.argv.join(' ')
  assert.deepEqual(e.argv.slice(0, 5), GLOBALS, line)
  const s = settings(e.argv)
  for (const [, kv] of PART1) assert.ok(s.includes(kv!), `${kv} before the subcommand: ${line}`)
}

test('change 5: every git command line of a listing and of a diff carries the part 1 settings before its subcommand', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  await changes.changesOf(repo, [path.join(repo, 'a.txt')])
  const afterListing = sb.log()
  assert.equal(afterListing.filter(isLookup).length, 1, 'one driver lookup for the listing')
  assert.equal(afterListing.length > 5, true)
  for (const rel of ['a.txt', 'new.txt', 'gone.txt']) await changes.diffOf(repo, rel)
  const log = sb.log()
  assert.equal(log.filter(isLookup).length, 4, 'one driver lookup per listing and per diff')
  for (const e of log) checkPart1(e)
  for (const e of log.filter(isLookup)) assert.deepEqual(split(e.argv).sub, LOOKUP)
  // No drivers in the configuration: nothing else is added (diff.relative stays the diffs' own).
  for (const e of log.filter((x) => !isLookup(x))) {
    const extra = settings(e.argv).filter((s) => !['core.quotepath=off', 'core.fsmonitor=false', 'diff.relative=false'].includes(s))
    assert.deepEqual(extra, PART1.map(([, kv]) => kv), e.argv.join(' '))
  }
  // The lookup comes first.
  assert.ok(isLookup(log[0]!))
})

const DRIVER_CONFIG = [
  'filter.lfs.clean', 'filter.lfs.smudge', 'filter.lfs.process', 'filter.lfs.required',
  'diff.pdf.textconv', 'diff.Tool.Name.command', 'diff.renames', 'diff.external',
  'merge.ours.driver', 'merge.ours.name',
]
const EMPTIED = [
  'filter.lfs.clean=', 'filter.lfs.smudge=', 'filter.lfs.process=', 'filter.lfs.required=false',
  'diff.pdf.command=', 'diff.pdf.textconv=',
  'diff.Tool.Name.command=', 'diff.Tool.Name.textconv=',
  'merge.ours.driver=',
]

test('change 5: the drivers the configuration names are emptied on every later command line', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { config: DRIVER_CONFIG })
  const changes = openChanges(host)
  const c = await changes.changesOf(repo, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.documents.length, 8)
  await changes.diffOf(repo, 'a.txt')
  await changes.diffOf(repo, 'new.txt')
  const log = sb.log()
  const later = log.filter((e) => !isLookup(e))
  assert.ok(later.length >= 8)
  for (const e of later) {
    checkPart1(e)
    const s = settings(e.argv)
    for (const kv of EMPTIED) assert.ok(s.includes(kv), `${kv}: ${e.argv.join(' ')}`)
    // Each driver once; nothing made of a key that names no driver.
    assert.equal(s.filter((x) => EMPTIED.includes(x)).length, EMPTIED.length)
    assert.ok(!s.some((x) => x.startsWith('diff.renames.') || x.startsWith('diff.external.')))
  }
  // The lookup itself carries the fixed settings but no emptied drivers.
  for (const e of log.filter(isLookup)) {
    checkPart1(e)
    assert.ok(!settings(e.argv).some((x) => EMPTIED.includes(x)))
  }
})

test('change 5: a driver name git could not take back makes the listing or diff fail, with no git run after the lookup', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { config: ['filter.lfs.clean', 'filter.bad\nname.clean'] })
  const changes = openChanges(host)
  await assert.rejects(changes.changesOf(repo, []), { status: 500, code: 'git_broke', message: 'Could not read the changes.' })
  assert.deepEqual(sb.log().map((e) => split(e.argv).sub[0]), ['config'])

  recordedRepo(sb, { config: ['diff.a=b.command'] })
  await assert.rejects(changes.diffOf(repo, 'a.txt'), { status: 500, code: 'git_broke' })
  assert.deepEqual(sb.log().map((e) => split(e.argv).sub[0]), ['config', 'config'])

  // At most 64 drivers.
  const many = Array.from({ length: 65 }, (_, i) => `diff.d${i}.textconv`)
  recordedRepo(sb, { config: many })
  await assert.rejects(changes.changesOf(repo, []), { status: 500, code: 'git_broke' })
  assert.equal(sb.log().length, 3)
  recordedRepo(sb, { config: many.slice(0, 64) })
  const ok = await changes.changesOf(repo, [])
  assert.equal(ok.isRepo, true)
  const status = sb.log().find((e) => split(e.argv).sub[0] === 'status')!
  assert.equal(settings(status.argv).filter((s) => /^diff\.d\d+\./.test(s)).length, 128)

  // Nothing is kept between calls: without the keys, nothing is emptied.
  recordedRepo(sb, { config: [] })
  const before = sb.log().length
  await changes.diffOf(repo, 'a.txt')
  for (const e of sb.log().slice(before)) assert.ok(!settings(e.argv).some((s) => s.startsWith('diff.d')))
})

/**
 * A place: a shell script that records its arguments, drops the place's own two, and becomes the stand-in git of
 * `gitBin` with the rest (exec: the same process, so stopping it stops that git).
 * Each run writes to a log file of its own (`args.<pid>.log`), so runs started at once never mix their records.
 */
function makePlace(s: Sandbox, gitBin: string): { program: string; log: () => string[][] } {
  const program = s.path('place/run')
  s.write('place/run', '')
  const dir = s.path('place')
  writeFileSync(program,
    '#!/bin/sh\n' +
    '{\n' +
    `  for a in "$@"; do printf '%s\\0' "$a"; done\n` +
    `  printf '\\001\\0'\n` +
    `} >> ${JSON.stringify(dir)}/args.$$.log\n` +
    'shift 2\n' +
    `exec ${JSON.stringify(path.join(gitBin, 'git'))} "$@"\n`)
  chmodSync(program, 0o755)
  const log = () => {
    const runs: string[][] = []
    for (const name of readdirSync(dir)) {
      if (!/^args\.\d+\.log$/.test(name)) continue
      let cur: string[] = []
      const parts = readFileSync(path.join(dir, name), 'utf8').split('\0')
      parts.pop()
      for (const p of parts) {
        if (p === '\u0001') { runs.push(cur); cur = [] } else cur.push(p)
      }
    }
    return runs
  }
  return { program, log }
}

test('change 6: a place started many times at once keeps each run\'s arguments whole', async () => {
  sb = new Sandbox()
  // Its git: a stand-in that only exits.
  const quiet = sb.makeBin('quiet')
  writeFileSync(path.join(quiet, 'git'), '#!/bin/sh\nexit 0\n')
  chmodSync(path.join(quiet, 'git'), 0o755)
  const place = makePlace(sb, quiet)
  const runs = Array.from({ length: 30 }, (_, i) =>
    ['--box', `run${i}`, `-c`, `x.y${i}=z`, `with space ${i}`, `é${i}`,
      ...Array.from({ length: 1000 }, (_, j) => `arg-${i}-${j}`), `last-${i}`])
  const exits = await Promise.all(runs.map((argv) => new Promise<number | null>((resolve, reject) => {
    const child = spawn(place.program, argv, { cwd: sb!.root, stdio: 'ignore', env: { PATH: quiet } })
    child.on('error', reject)
    child.on('close', (code) => resolve(code))
  })))
  assert.deepEqual(exits, runs.map(() => 0))
  const got = place.log()
  assert.equal(got.length, runs.length)
  const key = (a: string[]) => JSON.stringify(a)
  assert.deepEqual(got.map(key).sort(), runs.map(key).sort(), 'every run read back whole, with exactly its own arguments')
})

test('change 5: a folder with a place runs every git through it, the place arguments first; others run git directly', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { config: ['diff.pdf.textconv'] })
  // Git run directly comes from `direct` (alone on PATH); through the place, from the sandbox's own bin.
  const direct = sb.makeBin('direct')
  copyFileSync(path.join(sb.bin, 'scenario.json'), path.join(direct, 'scenario.json'))
  sb.usePath(direct)
  const place = makePlace(sb, sb.bin)
  const asked: string[] = []
  const placed: ChangesHost = {
    ...host,
    gitPlace: (folder: string) => {
      asked.push(folder)
      return folder === repo ? { program: place.program, args: ['--box', 'one'] } : null
    },
  }
  const changes = openChanges(placed)
  const c = await changes.changesOf(repo, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.upstream, 'origin/main')
  await changes.diffOf(repo, 'a.txt')
  await changes.diffOf(repo, 'new.txt')
  assert.ok(asked.includes(repo))

  const through = place.log()
  const ran = sb.log()
  assert.ok(through.length >= 8, `${through.length} runs through the place`)
  assert.equal(ran.length, through.length, 'every run of the folder came through the place')
  assert.deepEqual(sb.log(direct), [], 'no git run directly for that folder')
  for (const t of through) assert.deepEqual(t.slice(0, 2), ['--box', 'one'])
  // The rest is exactly what git would have been given; the module adds nothing of its own.
  // (Runs go in parallel, so the two logs are compared as sets of command lines.)
  const key = (a: string[]) => JSON.stringify(a)
  assert.deepEqual(through.map((t) => key(t.slice(2))).sort(), ran.map((e) => key(e.argv)).sort())
  for (const e of ran) {
    checkPart1(e)
    assert.equal(e.cwd, repo)
    assert.equal(e.env.GIT_TERMINAL_PROMPT, '0')
    assert.equal(e.env.LC_ALL, 'C')
  }
  assert.ok(isLookup(ran[0]!), 'the driver lookup goes through the place too')
  for (const e of ran.filter((x) => !isLookup(x))) assert.ok(settings(e.argv).includes('diff.pdf.textconv='))

  // A folder the host answers nothing for: git, directly, as before.
  const sub = path.join(repo, 'sub')
  const s = await changes.changesOf(sub, [])
  assert.deepEqual(s.documents.map((f) => f.location), ['b.txt'])
  assert.equal(place.log().length, through.length)
  assert.ok(sb.log(direct).length >= 5)
  for (const e of sb.log(direct)) { checkPart1(e); assert.equal(e.cwd, sub) }

  // A place whose program can't be started: as git not being found.
  const nowhere = openChanges({ ...host, gitPlace: () => ({ program: sb!.path('place/missing'), args: [] }) })
  const none = await nowhere.changesOf(repo, [])
  assert.equal(none.isRepo, false)
  await assert.rejects(nowhere.diffOf(repo, 'a.txt'), { status: 500, code: 'git_broke' })
})

test('change 5: the time limit and the output limit stop a run through a place', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { hang: ['for-each-ref'], flood: '-- a.txt' })
  sb.noGit()
  const place = makePlace(sb, sb.bin)
  const changes = openChanges({ ...host, gitPlace: () => ({ program: place.program, args: ['--box', 'one'] }) })

  gitLineTimeout.ms = 400
  const started = performance.now()
  const c = await changes.changesOf(repo, [])
  const took = performance.now() - started
  assert.ok(took < gitLineTimeout.ms + 1000, `${Math.round(took)} ms`)
  assert.equal(c.documents.length, 8, 'the changes still come')
  assert.deepEqual([c.upstream, c.ahead, c.trailing], [null, null, null])
  const hung = sb.pidFile('hang.pid')
  assert.ok(hung !== null)
  assert.ok(await waitFor(() => !alive(hung)), 'the hanging run was stopped')

  const d = await changes.diffOf(repo, 'a.txt')
  assert.equal(d.cutShort, true)
  assert.ok(Buffer.byteLength(d.patch) <= PATCH_CAP)
  assert.ok(d.patch.endsWith('\n'))
  const flood = sb.pidFile('flood.pid')
  assert.ok(flood !== null)
  assert.ok(await waitFor(() => !alive(flood)), 'the flooding run was stopped')
  assert.ok(place.log().every((a) => a[0] === '--box' && a[1] === 'one'))
})
