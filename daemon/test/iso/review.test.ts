// What an isolated session's copy has that its start didn't, and bringing it back (docs/PROTOCOL.md, "Review and bring back"): the
// review lists the commits since the start and the uncommitted changes with counts, flags the files the start's `.nebrio/protected` names
// and the ones that make the owner's tools run something, and the two ways back (cherry-pick onto the real folder's branch, a new branch)
// each refuse with their reason. On real git, a real folder and its copy made as the guide makes them (`git clone --no-hardlinks`, origin
// removed); nothing of the server runs. The routes are in review-route.test.ts.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-review-', { clean: true, quiet: true, make: ['support/iso', 'home/code'] })
const { gitStart } = await import('../../src/iso/keep.ts')
const { bringBack, diffCopy, flagsOf, globOf, globsOf, patchCopy, reviewCopy, projectOf } = await import('../../src/iso/review.ts')
const { Refusal } = await import('../../src/http/kit.ts')
type Copy = import('../../src/iso/review.ts').Copy
type Bring = import('../../src/iso/review.ts').Bring
type FolderContext = import('../../src/iso/folders.ts').FolderContext

const ctx: FolderContext = {
  home: place.home, claudeDir: place.at('home', '.claude'), supportDir: place.support, logsDir: place.logs, installDir: place.at('install'),
  pathDirs: [], imageSource: null, extraRefused: [], othersWritable: [], mountinfo: '',
}
let n = 0
const git = (cwd: string, ...args: string[]): string =>
  execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.test', '-c', 'commit.gpgsign=false', ...args], { cwd, encoding: 'utf8' }).trim()
const put = (dir: string, name: string, body: string): void => {
  mkdirSync(join(dir, name, '..'), { recursive: true })
  writeFileSync(join(dir, name), body)
}
const commit = (dir: string, subject: string, files: Record<string, string>): void => {
  for (const [name, body] of Object.entries(files)) put(dir, name, body)
  git(dir, 'add', '-A')
  git(dir, 'commit', '-qm', subject)
}
const lines = (...l: string[]): string => `${l.join('\n')}\n`

/** A real folder with a project in it, and its copy made as the guide makes it. */
async function pair(tag = ''): Promise<{ real: string; copy: string; start: NonNullable<Awaited<ReturnType<typeof gitStart>>>; at: Copy }> {
  const real = place.at('home', 'code', `real${++n}`)
  mkdirSync(real)
  git(real, 'init', '-q', '-b', 'main')
  git(real, 'config', 'user.name', 'Test')
  git(real, 'config', 'user.email', 'test@example.test')
  commit(real, 'start', {
    'a.txt': lines('one', 'two', 'three'), 'src/code.txt': `code${tag}\n`, '.nebrio/protected': lines('# what must not change', 'secrets/', '*.lock', '/deploy.sh'),
  })
  const copy = place.at('home', 'code', `copy${n}`)
  git(place.dir, 'clone', '-q', '--no-hardlinks', real, copy)
  git(copy, 'remote', 'remove', 'origin')
  git(copy, 'config', 'user.name', 'Test')
  git(copy, 'config', 'user.email', 'test@example.test')
  const start = (await gitStart(copy))!
  return { real, copy, start, at: { folder: copy, start, place: null } }
}
const bring = (c: Copy, b: Partial<Bring> & { folder: string }, head?: string): Promise<Awaited<ReturnType<typeof bringBack>>> =>
  bringBack(c, ctx, { how: 'apply', branch: '', head: head ?? git(c.folder, 'rev-parse', 'HEAD').slice(0, 12), isSure: true, ...b })
const refusedWith = async (p: Promise<unknown>, code: string, status?: number): Promise<InstanceType<typeof Refusal>> => {
  try {
    await p
  } catch (e) {
    assert.ok(e instanceof Refusal, `a refusal, not ${e}`)
    assert.equal(e.code, code, e.message)
    if (status !== undefined) assert.equal(e.status, status)
    return e
  }
  throw new Error(`expected the refusal ${code}`)
}

// ── The review ──────────────────────────────────────────────────────────────────────────────────

test('review: the commits since the start and the uncommitted changes, file by file, with counts', async () => {
  const { copy, start, at } = await pair()
  commit(copy, 'fix: the first line', { 'a.txt': lines('ONE', 'two', 'three'), 'src/new.txt': lines('x', 'y') })
  git(copy, 'rm', '-q', 'src/code.txt')
  git(copy, 'commit', '-qm', 'remove code')
  put(copy, 'a.txt', lines('ONE', 'two', 'three', 'four'))
  put(copy, 'fresh.txt', lines('a', 'b', 'c'))
  put(copy, '.env', 'KEY=1\n')
  const r = await reviewCopy(at)
  assert.equal(r.isRepo, true)
  assert.equal(r.folder, copy)
  assert.equal(r.since, start.head!.slice(0, 12))
  assert.equal(r.head, git(copy, 'rev-parse', 'HEAD').slice(0, 12))
  assert.equal(r.branch, 'main')
  assert.deepEqual(r.commits.map((c) => c.subject), ['remove code', 'fix: the first line'])
  assert.match(r.commits[0].id, /^[0-9a-f]{12}$/)
  assert.equal(r.hasMerges, false)
  assert.deepEqual(r.committed.map((f) => [f.location, f.standing, f.plusLines, f.minusLines]), [['a.txt', 'M', 1, 1], ['src/code.txt', 'D', 0, 1], ['src/new.txt', 'A', 2, 0]])
  assert.deepEqual(r.uncommitted.map((f) => [f.location, f.standing, f.newFile, f.plusLines, f.minusLines]), [['a.txt', 'M', false, 1, 0], ['fresh.txt', 'A', true, 3, 0]])
  assert.equal(r.notShown, 1, 'the .env is counted, never listed')
  assert.equal(JSON.stringify(r).includes('KEY=1'), false)
  assert.equal(r.plusTotal, 1 + 0 + 2 + 1 + 3)
  assert.equal(r.minusTotal, 1 + 1 + 0)
  assert.deepEqual(r.flagged, [], 'nothing of this is protected')
})

test('review: files the start’s protected list names are flagged, also when the session edits the list itself', async () => {
  const { copy, at } = await pair()
  // The session takes its own protection out of the list and then changes what it protected.
  commit(copy, 'work', { '.nebrio/protected': lines('# nothing'), 'secrets/key.txt': 'k\n', 'pkg/deps.lock': 'l\n', 'deploy.sh': 'd\n', 'sub/deploy.sh': 'ok\n', 'src/ok.txt': 'ok\n' })
  put(copy, 'secrets/more.txt', 'm\n')
  put(copy, '.claude/settings.json', '{}\n')
  const r = await reviewCopy(at)
  assert.equal(r.protectedGlobs, 3, 'the list is the one the start had')
  const byWhy = (why: string) => r.flagged.filter((f) => f.why === why).map((f) => f.location).sort()
  assert.deepEqual(byWhy('protected'), ['.nebrio/protected', 'deploy.sh', 'pkg/deps.lock', 'secrets/key.txt', 'secrets/more.txt'])
  assert.deepEqual(byWhy('runs'), ['.claude/settings.json'], 'a file that makes the owner’s tools run something is flagged for that')
  assert.equal(r.flagged.some((f) => f.location === 'src/ok.txt' || f.location === 'sub/deploy.sh'), false, '/deploy.sh is the top one only')
})

test('review: a protected list from before the app was called Nebrio still counts, with the new one or alone', async () => {
  const { copy, at } = await pair()
  commit(copy, 'both lists', { '.hypernova/protected': lines('old/') })
  const start = (await gitStart(copy))!
  commit(copy, 'work', { '.hypernova/protected': lines('# nothing'), 'old/a.txt': 'a\n', 'x.lock': 'x\n' })
  const r = await reviewCopy({ ...at, start })
  assert.equal(r.protectedGlobs, 4)
  assert.deepEqual(r.flagged.map((f) => f.location).sort(), ['.hypernova/protected', 'old/a.txt', 'x.lock'])
  git(copy, 'rm', '-q', '.nebrio/protected')
  git(copy, 'commit', '-q', '-m', 'only the old one')
  assert.equal((await reviewCopy({ ...at, start: (await gitStart(copy))! })).protectedGlobs, 0, 'an empty list is a list')
})

test('review: the list is read from the start’s commit, and a start the server has no record of counts no commits', async () => {
  const { copy, at } = await pair()
  commit(copy, 'work', { 'x.lock': 'x\n' })
  const noList = await reviewCopy({ ...at, start: { head: git(copy, 'rev-parse', 'HEAD~1') } })
  assert.equal(noList.protectedGlobs, 3)
  const unknown = await reviewCopy({ ...at, start: undefined })
  assert.equal(unknown.isRepo, true)
  assert.equal(unknown.since, null)
  assert.deepEqual(unknown.commits, [])
  assert.deepEqual(unknown.committed, [])
  assert.equal(unknown.protectedGlobs, null)
  put(copy, 'loose.txt', 'l\n')
  assert.deepEqual((await reviewCopy({ ...at, start: undefined })).uncommitted.map((f) => f.location), ['loose.txt'], 'what it hasn’t committed is known without a start')
})

test('review: a folder that isn’t a repository of its own says so', async () => {
  const dir = place.at('home', 'code', `plain${++n}`)
  mkdirSync(dir)
  const r = await reviewCopy({ folder: dir, start: { head: null }, place: null })
  assert.equal(r.isRepo, false)
  assert.equal(r.cannot, 'it isn’t a git repository of its own')
  assert.deepEqual(r.committed, [])
})

test('the protected list’s lines: names at any depth, anchored paths, folders, ** and ?', () => {
  const m = (line: string, path: string): boolean => globOf(line)?.test(path) === true
  assert.equal(m('*.lock', 'a/b/yarn.lock'), true)
  assert.equal(m('*.lock', 'lock'), false)
  assert.equal(m('/deploy.sh', 'deploy.sh'), true)
  assert.equal(m('/deploy.sh', 'sub/deploy.sh'), false)
  assert.equal(m('secrets/', 'secrets/a/b.txt'), true)
  assert.equal(m('secrets/', 'secrets'), false, 'a trailing slash is a folder, not a file of that name')
  assert.equal(m('secrets', 'a/secrets/b'), true, 'a name is a file or a folder of it, at any depth')
  assert.equal(m('infra/**/*.tf', 'infra/a/b/main.tf'), true)
  assert.equal(m('infra/**/*.tf', 'infra/main.tf'), true)
  assert.equal(m('infra/*.tf', 'infra/a/main.tf'), false)
  assert.equal(m('a?c', 'abc'), true)
  assert.equal(m('a?c', 'a/c'), false)
  assert.equal(m('a.b', 'axb'), false, 'a dot is a dot')
  assert.equal(globOf('# comment'), null)
  assert.equal(globOf('   '), null)
  assert.equal(globsOf('x\n\n# y\nz/\n').length, 2)
  assert.deepEqual(flagsOf(['a.lock', 'b.txt'], globsOf('*.lock')), [{ location: 'a.lock', why: 'protected' }])
})

test('a file’s diff, committed or not, only for a file the review lists and never one of credentials', async () => {
  const { copy, at } = await pair()
  commit(copy, 'change', { 'a.txt': lines('ONE', 'two', 'three') })
  put(copy, 'fresh.txt', lines('a', 'b'))
  put(copy, '.env', 'KEY=1\n')
  const a = await diffCopy(at, 'committed', 'a.txt')
  assert.match(a.patch, /^diff --git a\/a\.txt b\/a\.txt/)
  assert.match(a.patch, /-one\n\+ONE\n/)
  assert.equal(a.cutShort, false)
  const f = await diffCopy(at, 'uncommitted', 'fresh.txt')
  assert.match(f.patch, /new file mode/)
  assert.match(f.patch, /\+a\n\+b\n/)
  await refusedWith(diffCopy(at, 'committed', 'fresh.txt'), 'nothing_changed', 404)
  await refusedWith(diffCopy(at, 'uncommitted', '.env'), 'nothing_changed', 404)
  await refusedWith(diffCopy(at, 'uncommitted', '../../etc/passwd'), 'nothing_changed', 404)
  put(copy, 'big.txt', 'x\n'.repeat(200_000))
  const big = await diffCopy(at, 'uncommitted', 'big.txt')
  assert.equal(big.cutShort, true)
  assert.ok(big.patch.length <= 256 * 1024)
})

test('the uncommitted changes as a patch file the server keeps, and nowhere else', async () => {
  const { real, copy, at } = await pair()
  put(copy, 'a.txt', lines('one', 'TWO', 'three'))
  put(copy, 'fresh.txt', 'f\n')
  const p = await patchCopy(at, 'session-1')
  assert.equal(p.files, 2)
  assert.ok(p.path!.startsWith(place.support), 'in the server’s own folder')
  git(real, 'apply', '--check', p.path!)
  assert.equal(git(real, 'status', '--short'), '', 'nothing is applied anywhere')
  assert.equal(git(copy, 'status', '--short'), 'M a.txt\n?? fresh.txt', 'the copy is as it was')
  assert.equal(existsSync(p.path!), true)
  const clean = await pair()
  assert.equal((await patchCopy(clean.at, 'session-2')).path, null, 'no changes, no file')
})

// ── Bringing it back ────────────────────────────────────────────────────────────────────────────

test('bring back, apply: the copy’s commits are cherry-picked onto the branch the real folder is on, and nothing is pushed', async () => {
  const { real, copy, at } = await pair()
  const remote = place.at('remote.git')
  git(place.dir, 'init', '-q', '--bare', remote)
  git(real, 'remote', 'add', 'origin', remote)
  git(real, 'push', '-q', 'origin', 'main')
  const pushed = git(remote, 'rev-parse', 'main')
  commit(copy, 'fix: one', { 'a.txt': lines('ONE', 'two', 'three') })
  commit(copy, 'feat: two', { 'src/two.txt': 'two\n' })
  // The real folder moved on in other files, and has an unrelated change of its own that stays.
  commit(real, 'real work', { 'other.txt': 'o\n' })
  put(real, 'src/code.txt', 'my own edit\n')
  const out = await bring(at, { folder: real })
  assert.deepEqual([out.how, out.folder, out.branch, out.count], ['apply', real, 'main', 2])
  assert.deepEqual(git(real, 'log', '--format=%s', '-4').split('\n'), ['feat: two', 'fix: one', 'real work', 'start'])
  assert.equal(readFileSync(join(real, 'a.txt'), 'utf8'), lines('ONE', 'two', 'three'))
  assert.equal(readFileSync(join(real, 'src/code.txt'), 'utf8'), 'my own edit\n', 'an unrelated uncommitted change is left alone')
  assert.equal(git(real, 'branch', '--show-current'), 'main')
  assert.equal(out.head, git(real, 'rev-parse', 'HEAD').slice(0, 12))
  assert.equal(git(remote, 'rev-parse', 'main'), pushed, 'nothing was pushed')
  assert.equal(git(real, 'for-each-ref', 'refs/nebrio'), '', 'the name it fetched under is gone')
  assert.equal(git(copy, 'log', '--format=%s', '-1'), 'feat: two', 'the copy is as it was')
})

test('bring back, branch: a new branch with the copy’s commits, not checked out, the real folder untouched', async () => {
  const { real, copy, at } = await pair()
  commit(copy, 'fix: one', { 'a.txt': lines('ONE', 'two', 'three') })
  put(real, 'a.txt', lines('mine', 'two', 'three'))
  const head = git(copy, 'rev-parse', 'HEAD')
  const before = git(real, 'status', '--short')
  const out = await bring(at, { how: 'branch', folder: real, branch: 'from-the-copy' })
  assert.deepEqual([out.how, out.branch, out.count], ['branch', 'from-the-copy', 1], 'a dirty folder doesn’t matter: its files aren’t touched')
  assert.equal(git(real, 'rev-parse', 'from-the-copy'), head)
  assert.equal(git(real, 'branch', '--show-current'), 'main')
  assert.equal(git(real, 'status', '--short'), before)
  assert.equal(readFileSync(join(real, 'a.txt'), 'utf8'), lines('mine', 'two', 'three'))
  await refusedWith(bring(at, { how: 'branch', folder: real, branch: 'from-the-copy' }), 'bring_back_branch_exists', 409)
  await refusedWith(bring(at, { how: 'branch', folder: real, branch: 'bad name' }), 'bring_back_wrong', 400)
  await refusedWith(bring(at, { how: 'branch', folder: real, branch: '-x' }), 'bring_back_wrong', 400)
})

test('bring back asks first: the answer names the folder, the branch and the number of commits, and nothing is changed', async () => {
  const { real, copy, at } = await pair()
  commit(copy, 'one', { 'a.txt': lines('ONE', 'two', 'three') })
  commit(copy, 'two', { 'b.txt': 'b\n' })
  const e = await refusedWith(bring(at, { folder: real, isSure: false }), 'confirm_needed', 403)
  assert.deepEqual(e.extra, { how: 'apply', folder: real, branch: 'main', commits: 2 })
  assert.match(e.message, new RegExp(`2 commits onto main in ${real}`))
  assert.match(e.message, /Nothing is pushed/)
  const b = await refusedWith(bring(at, { how: 'branch', folder: real, branch: 'x', isSure: false }), 'confirm_needed', 403)
  assert.deepEqual(b.extra, { how: 'branch', folder: real, branch: 'x', commits: 2 })
  assert.equal(git(real, 'log', '--format=%s').split('\n').length, 1)
  assert.equal(git(real, 'branch', '--list', 'x'), '')
})

test('bring back, refused when the real folder has uncommitted changes in the files the work changes', async () => {
  const { real, copy, at } = await pair()
  commit(copy, 'fix', { 'a.txt': lines('ONE', 'two', 'three'), 'new.txt': 'n\n' })
  put(real, 'a.txt', lines('one', 'two', 'three', 'mine'))
  put(real, 'new.txt', 'my own new.txt\n')
  const e = await refusedWith(bring(at, { folder: real }), 'bring_back_dirty', 409)
  assert.deepEqual((e.extra!.files as string[]).sort(), ['a.txt', 'new.txt'])
  assert.match(e.message, /a\.txt/)
  assert.equal(git(real, 'log', '--format=%s').split('\n').length, 1)
  assert.equal(readFileSync(join(real, 'a.txt'), 'utf8'), lines('one', 'two', 'three', 'mine'))
  // Staged changes anywhere stop it too: git won't cherry-pick over them.
  git(real, 'checkout', '-q', '--', 'a.txt')
  git(real, 'clean', '-fdq')
  put(real, 'elsewhere.txt', 'e\n')
  git(real, 'add', 'elsewhere.txt')
  const s = await refusedWith(bring(at, { folder: real }), 'bring_back_dirty', 409)
  assert.deepEqual(s.extra!.files, ['elsewhere.txt'])
  git(real, 'reset', '-q', 'elsewhere.txt')
  assert.equal((await bring(at, { folder: real })).count, 1, 'untracked files elsewhere are no matter')
})

test('bring back, refused when the work doesn’t apply cleanly, naming the files, and the real folder is as it was', async () => {
  const { real, copy, at } = await pair()
  commit(copy, 'first, applies', { 'b.txt': 'b\n' })
  commit(copy, 'second, conflicts', { 'a.txt': lines('copy', 'two', 'three') })
  commit(real, 'real edit', { 'a.txt': lines('real', 'two', 'three') })
  put(real, 'src/code.txt', 'mine\n')
  const head = git(real, 'rev-parse', 'HEAD')
  const e = await refusedWith(bring(at, { folder: real }), 'bring_back_conflicts', 409)
  assert.deepEqual(e.extra!.files, ['a.txt'])
  assert.match(e.message, /a\.txt/)
  assert.equal(git(real, 'rev-parse', 'HEAD'), head, 'the first commit that did apply is gone again: all or none')
  assert.equal(existsSync(join(real, 'b.txt')), false)
  assert.equal(readFileSync(join(real, 'a.txt'), 'utf8'), lines('real', 'two', 'three'))
  assert.equal(readFileSync(join(real, 'src/code.txt'), 'utf8'), 'mine\n')
  assert.equal(existsSync(join(real, '.git', 'CHERRY_PICK_HEAD')), false)
  assert.equal(git(real, 'status', '--short'), 'M src/code.txt')
  assert.equal(git(real, 'for-each-ref', 'refs/nebrio'), '')
})

test('bring back, refused for a folder that isn’t where the copy came from, or can’t be written, or is mid-way', async () => {
  const { real, copy, at } = await pair()
  commit(copy, 'work', { 'b.txt': 'b\n' })
  const other = (await pair('-other')).real
  await refusedWith(bring(at, { folder: other }), 'bring_back_not_its_project', 409)
  await refusedWith(bring(at, { folder: copy }), 'bring_back_folder_refused', 400)
  await refusedWith(bring(at, { folder: join(copy, 'src') }), 'bring_back_folder_refused', 400)
  await refusedWith(bring(at, { folder: place.home }), 'bring_back_folder_refused', 400)
  await refusedWith(bring(at, { folder: '/etc' }), 'bring_back_folder_refused', 400)
  await refusedWith(bring(at, { folder: 'relative/path' }), 'bring_back_folder_refused', 400)
  await refusedWith(bring(at, { folder: place.at('home', 'code', 'nowhere') }), 'bring_back_folder_refused', 400)
  const plain = place.at('home', 'code', `plain${++n}`)
  mkdirSync(plain)
  await refusedWith(bring(at, { folder: plain }), 'bring_back_not_its_project', 409)
  // Detached: no branch to apply onto, but a new branch is fine.
  git(real, 'checkout', '-q', '--detach')
  await refusedWith(bring(at, { folder: real }), 'bring_back_detached', 409)
  assert.equal((await bring(at, { how: 'branch', folder: real, branch: 'ok' })).count, 1)
  git(real, 'checkout', '-q', 'main')
  // In the middle of something.
  writeFileSync(join(real, '.git', 'MERGE_HEAD'), `${git(real, 'rev-parse', 'HEAD')}\n`)
  await refusedWith(bring(at, { folder: real }), 'bring_back_busy_folder', 409)
})

test('bring back, refused when there is nothing to bring, the copy moved, or its start isn’t known', async () => {
  const { real, copy, start, at } = await pair()
  await refusedWith(bring(at, { folder: real }), 'bring_back_nothing', 409)
  commit(copy, 'work', { 'b.txt': 'b\n' })
  const looked = git(copy, 'rev-parse', 'HEAD').slice(0, 12)
  commit(copy, 'more work', { 'c.txt': 'c\n' })
  await refusedWith(bring(at, { folder: real }, looked), 'bring_back_moved', 409)
  await refusedWith(bring(at, { folder: real }, 'abc'), 'bring_back_moved', 409)
  await refusedWith(bring({ ...at, start: undefined }, { folder: real }), 'bring_back_unknown_start', 409)
  assert.equal(start.head, git(real, 'rev-parse', 'HEAD'))
  assert.equal(git(real, 'log', '--format=%s').split('\n').length, 1)
})

test('bring back with merge commits: refused to apply one by one, fine as a branch', async () => {
  const { real, copy, at } = await pair()
  git(copy, 'checkout', '-q', '-b', 'side')
  commit(copy, 'side work', { 's.txt': 's\n' })
  git(copy, 'checkout', '-q', 'main')
  commit(copy, 'main work', { 'm.txt': 'm\n' })
  git(copy, 'merge', '-q', '--no-ff', '-m', 'merge side', 'side')
  assert.equal((await reviewCopy(at)).hasMerges, true)
  await refusedWith(bring(at, { folder: real }), 'bring_back_merges', 409)
  assert.equal((await bring(at, { how: 'branch', folder: real, branch: 'merged' })).count, 3)
  assert.equal(git(real, 'rev-parse', 'merged'), git(copy, 'rev-parse', 'HEAD'))
})

test('the project folder is suggested only when it has the commit the copy started from', async () => {
  const { real, copy, start } = await pair()
  assert.equal(await projectOf(real, start), real)
  assert.equal(await projectOf((await pair('-other')).real, start), null)
  assert.equal(await projectOf(place.at('home', 'code', 'gone'), start), null)
  assert.equal(await projectOf(copy, start), copy, 'the copy has it too: bring back itself refuses the copy')
})

after(() => {})
