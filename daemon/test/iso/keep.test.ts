// What `keepFolder` (iso/keep.ts) makes of a folder at a run's end: its uncommitted changes as a patch that `git apply` takes, its commits
// since a start, what it names instead of putting in the patch, and what it can't read. On real git and folders of the test's own: nothing
// of the server runs here. The end of a run, its words and its record are in command-keep.test.ts.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { gitStart, keepFolder, keptDetails, keptSummary } from '../../src/iso/keep.ts'

const root = mkdtempSync(join(tmpdir(), 'hn-keep-'))
after(() => rmSync(root, { recursive: true, force: true }))
let n = 0
const folder = (): string => {
  const dir = join(root, `f${++n}`)
  mkdirSync(dir)
  return dir
}
const git = (cwd: string, ...args: string[]): string =>
  execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.test', ...args], { cwd, encoding: 'utf8' }).trim()
const repo = (): string => {
  const dir = folder()
  git(dir, 'init', '-q', '-b', 'main')
  writeFileSync(join(dir, 'a.txt'), 'one\n')
  git(dir, 'add', '-A')
  git(dir, 'commit', '-qm', 'start')
  return dir
}
const out = (): string => join(folder(), 'kept')
const files = (patch: string): string[] => [...readFileSync(patch, 'utf8').matchAll(/^diff --git a\/(\S+) /gm)].map((m) => m[1]).sort()

test('a patch of everything uncommitted that git can put in one, and the rest named', async () => {
  const dir = repo()
  const start = await gitStart(dir)
  assert.match(start!.head!, /^[0-9a-f]{40}$/)
  writeFileSync(join(dir, '.gitignore'), 'ign\n')
  writeFileSync(join(dir, 'bin.dat'), Buffer.from([1, 0, 2]))
  git(dir, 'add', '-A')
  git(dir, 'commit', '-qm', 'second')
  // Changed, removed, a binary changed, a staged new file, new ones of several kinds, an ignored one.
  writeFileSync(join(dir, 'a.txt'), 'one\ntwo')
  writeFileSync(join(dir, 'bin.dat'), Buffer.from([9, 0, 9]))
  writeFileSync(join(dir, 'staged.txt'), 's\n')
  git(dir, 'add', 'staged.txt')
  writeFileSync(join(dir, 'new.txt'), 'n\n')
  writeFileSync(join(dir, '-dash.txt'), 'd\n')
  writeFileSync(join(dir, 'empty.txt'), '')
  writeFileSync(join(dir, 'new.bin'), Buffer.from([0, 1, 2]))
  writeFileSync(join(dir, 'big.txt'), 'x'.repeat(1024 * 1024 + 1))
  writeFileSync(join(dir, 'ign'), 'ignored\n')
  symlinkSync('a.txt', join(dir, 'lnk'))
  mkdirSync(join(dir, 'sub'))
  writeFileSync(join(dir, 'sub', 'f.txt'), 's\n')
  mkdirSync(join(dir, 'inner'))
  git(join(dir, 'inner'), 'init', '-q')
  writeFileSync(join(dir, 'inner', 'g'), 'g')
  // A fifo: git doesn't list it, and nothing here may wait for it.
  spawnSync('mkfifo', [join(dir, 'pipe')])
  const where = out()
  const before = git(dir, 'status', '--short', '--ignored')
  const k = await keepFolder(dir, start!, where, 'uncommitted.patch')
  assert.equal(k.cannot, undefined)
  assert.equal(k.patch, join(where, 'uncommitted.patch'))
  assert.deepEqual(files(k.patch!), ['-dash.txt', 'a.txt', 'empty.txt', 'lnk', 'new.txt', 'staged.txt', 'sub/f.txt'])
  assert.deepEqual(k.notInPatch.sort(), ['big.txt', 'bin.dat', 'inner/', 'new.bin'])
  assert.equal(k.uncommitted, 3 + 8, 'a.txt, bin.dat and staged.txt, and the eight new files git lists (not the ignored one, nor the fifo)')
  assert.deepEqual(k.commits!.map((c) => c.subject), ['second'])
  assert.equal(readFileSync(k.patch!, 'latin1').includes('Binary files'), false, 'git apply takes none of a patch that has one')
  // It applies to a copy of the folder as it is at its last commit, and makes it what the session had.
  const clone = join(root, `clone${n}`)
  git(root, 'clone', '-q', dir, clone)
  git(clone, 'apply', '--check', k.patch!)
  git(clone, 'apply', k.patch!)
  assert.equal(readFileSync(join(clone, 'a.txt'), 'utf8'), 'one\ntwo')
  assert.equal(readFileSync(join(clone, 'sub', 'f.txt'), 'utf8'), 's\n')
  assert.equal(readFileSync(join(clone, 'lnk'), 'utf8'), 'one\ntwo')
  // The folder is as it was.
  assert.equal(git(dir, 'status', '--short', '--ignored'), before)
  assert.match(keptSummary([k]), new RegExp(`^11 files uncommitted, kept as ${where.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/uncommitted\\.patch; 1 commit since its start$`))
  assert.deepEqual(keptDetails(k).map((l) => l.replace(/^[0-9a-f]{7} /, '<id> ')), ['<id> second', 'not in the patch: big.txt, bin.dat, inner/, new.bin'])
})

test('nothing uncommitted: no patch, and it says so', async () => {
  const dir = repo()
  const start = await gitStart(dir)
  writeFileSync(join(dir, '.gitignore'), 'ign\n')
  git(dir, 'add', '-A')
  git(dir, 'commit', '-qm', 'ignore it')
  writeFileSync(join(dir, 'ign'), 'ignored\n')
  const where = out()
  const k = await keepFolder(dir, start!, where, 'uncommitted.patch')
  assert.deepEqual([k.uncommitted, k.patch, k.notInPatch, k.commits!.map((c) => c.subject)], [0, null, [], ['ignore it']])
  assert.ok(!existsSync(where))
  assert.equal(keptSummary([k]), 'nothing uncommitted; 1 commit since its start')
  const again = await keepFolder(dir, await gitStart(dir) ?? undefined, where, 'uncommitted.patch')
  assert.equal(keptSummary([again]), 'nothing uncommitted; no commits since its start')
})

test('commits since the start: its commits, newest first, and more of them than are listed', async () => {
  const dir = repo()
  const start = await gitStart(dir)
  for (let i = 1; i <= 103; i++) {
    writeFileSync(join(dir, 'a.txt'), `${i}\n`)
    git(dir, 'commit', '-qam', `step ${i}`)
  }
  const k = await keepFolder(dir, start!, out(), 'uncommitted.patch')
  assert.equal(k.commits!.length, 100)
  assert.equal(k.commits![0].subject, 'step 103')
  assert.equal(k.moreCommits, 3)
  assert.match(keptSummary([k]), /103 commits since its start/)
  assert.equal(keptDetails(k).at(-1), 'and 93 more commits')
  // No record of the start: the commits aren't known, and nothing is said of them.
  const unknown = await keepFolder(dir, undefined, out(), 'uncommitted.patch')
  assert.equal(unknown.commits, null)
  assert.equal(keptSummary([unknown]), 'nothing uncommitted')
})

test('a repository with no commit at the start: all its commits since are its own', async () => {
  const dir = folder()
  git(dir, 'init', '-q', '-b', 'main')
  const start = await gitStart(dir)
  assert.deepEqual(start, { head: null })
  writeFileSync(join(dir, 'f'), 'hi\n')
  git(dir, 'add', 'f')
  const first = await keepFolder(dir, start!, out(), 'uncommitted.patch')
  assert.deepEqual([first.uncommitted, first.commits, files(first.patch!)], [1, [], ['f']])
  git(dir, 'commit', '-qm', 'first')
  writeFileSync(join(dir, 'g'), 'g\n')
  const second = await keepFolder(dir, start!, out(), 'uncommitted.patch')
  assert.deepEqual([second.uncommitted, second.commits!.map((c) => c.subject), files(second.patch!)], [1, ['first'], ['g']])
})

test('a folder git can’t read says why, and leaves no patch', async () => {
  const plain = folder()
  writeFileSync(join(plain, 'f'), 'x\n')
  assert.deepEqual(await gitStart(plain), { head: null })
  const k = await keepFolder(plain, undefined, out(), 'uncommitted.patch')
  assert.deepEqual([k.cannot, k.uncommitted, k.patch, k.commits], ['it isn’t a git repository of its own', 0, null, null])
  assert.equal(keptSummary([k]), 'can’t tell what it left uncommitted: it isn’t a git repository of its own')
  // Inside another repository, not its own.
  const outer = repo()
  mkdirSync(join(outer, 'in'))
  assert.equal((await keepFolder(join(outer, 'in'), undefined, out(), 'uncommitted.patch')).cannot, 'it isn’t a git repository of its own')
  // Gone altogether.
  assert.match((await keepFolder(join(root, 'nowhere'), undefined, out(), 'uncommitted.patch')).cannot!, /git/)
})

test('git is run with the folder’s own filters, diff programs and file monitor switched off', async () => {
  const dir = repo()
  const marks = folder()
  const start = await gitStart(dir)
  // What a session could leave in its copy's settings: named for every file, each would write a mark if it ran.
  writeFileSync(join(dir, '.gitattributes'), '* filter=evil diff=evil\n')
  git(dir, 'config', 'filter.evil.clean', `touch ${marks}/filter; cat`)
  git(dir, 'config', 'diff.evil.textconv', `touch ${marks}/textconv; cat`)
  git(dir, 'config', 'diff.evil.command', `touch ${marks}/diff`)
  git(dir, 'config', 'core.fsmonitor', `touch ${marks}/fsmonitor; echo`)
  writeFileSync(join(dir, 'a.txt'), 'changed\n')
  writeFileSync(join(dir, 'new.txt'), 'new\n')
  const k = await keepFolder(dir, start!, out(), 'uncommitted.patch')
  assert.deepEqual(readdirSync(marks), [], 'nothing ran')
  assert.deepEqual(files(k.patch!), ['.gitattributes', 'a.txt', 'new.txt'])
})
