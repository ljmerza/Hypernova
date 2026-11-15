import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { symlinkSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { openChanges, type ChangedFile } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo, HEAD } from './helpers.ts'

let sb: Sandbox | undefined
afterEach(() => { sb?.dispose(); sb = undefined })

const byPath = (files: ChangedFile[]) => Object.fromEntries(files.map((f) => [f.path, f]))

test('the recorded scenario: statuses, counts, credentials hidden, nested repository skipped, real names', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const c = await openChanges(host).changesOf(repo, [])
  assert.equal(c.git, true)
  assert.equal(c.branch, 'main')
  assert.equal(c.scope, 'tree')
  assert.equal(c.others, 0)
  assert.equal(c.hidden, 1)
  assert.equal(c.more, false)
  const f = byPath(c.files)
  assert.deepEqual(Object.keys(f).sort(), ['a.txt', 'café.txt', 'gone.txt', 'new.txt', 'pic.bin', 'sp ace.txt', 'staged.txt', 'sub/b.txt'].sort())
  assert.deepEqual(f['a.txt'], { path: 'a.txt', status: 'M', untracked: false, add: 2, del: 1, binary: false, touched: false })
  assert.deepEqual(f['gone.txt'], { path: 'gone.txt', status: 'D', untracked: false, add: 0, del: 1, binary: false, touched: false })
  assert.deepEqual(f['new.txt'], { path: 'new.txt', status: 'A', untracked: true, add: 2, del: 0, binary: false, touched: false })
  assert.deepEqual(f['pic.bin'], { path: 'pic.bin', status: 'A', untracked: true, add: null, del: null, binary: true, touched: false })
  assert.deepEqual(f['staged.txt'], { path: 'staged.txt', status: 'A', untracked: false, add: 1, del: 0, binary: false, touched: false })
  assert.equal(f['sub/b.txt']!.status, 'M')
  assert.equal(f['sp ace.txt']!.add, 1)
  assert.equal(f['café.txt']!.add, 2, 'a last line without a newline counts')
  assert.ok(!c.files.some((x) => x.path.includes('.env')))
  assert.ok(!c.files.some((x) => x.path.startsWith('nested')))
  // Sorted by path.
  assert.deepEqual(c.files.map((x) => x.path), [...c.files.map((x) => x.path)].sort((a, b) => a.localeCompare(b)))
  assert.equal(c.totalAdd, 2 + 0 + 2 + 1 + 1 + 1 + 2)
  assert.equal(c.totalDel, 1 + 1)
  assert.equal(c.dirty, 9)
  assert.equal(c.upstream, 'origin/main')
  assert.equal(c.ahead, 0)
  assert.equal(c.behind, 0)
  assert.equal(c.worktree, null)
})

test('touched files make a session list; all gives the tree with touched first', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  const s = await changes.changesOf(repo, [path.join(repo, 'a.txt')])
  assert.equal(s.scope, 'session')
  assert.deepEqual(s.files.map((f) => f.path), ['a.txt'])
  assert.equal(s.files[0]!.touched, true)
  assert.ok(s.others >= 3)
  assert.equal(s.others, 7)
  assert.equal(s.dirty, 9)
  assert.equal(s.totalAdd, 2)
  assert.equal(s.totalDel, 1)

  const t = await changes.changesOf(repo, [path.join(repo, 'a.txt')], true)
  assert.equal(t.scope, 'tree')
  assert.equal(t.others, 0)
  assert.equal(t.files[0]!.path, 'a.txt')
  assert.equal(t.files.length, 8)
  assert.deepEqual(t.files.filter((f) => f.touched).map((f) => f.path), ['a.txt'])
})

test('touched paths that are not changed, or are outside, leave the tree scope', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  const c = await changes.changesOf(repo, [path.join(repo, 'sub/c.txt'), sb.path('outside.txt')])
  assert.equal(c.scope, 'tree')
  assert.equal(c.files.length, 8)
  assert.ok(c.files.every((f) => !f.touched))
})

test('a touched path is judged by its real path', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync(repo, sb.path('alias'))
  const c = await openChanges(host).changesOf(sb.path('alias'), [path.join(sb.path('alias'), 'new.txt'), path.join(repo, 'gone.txt')])
  assert.equal(c.scope, 'session')
  assert.deepEqual(c.files.map((f) => f.path), ['gone.txt', 'new.txt'])
})

test('a session in sub sees only b.txt, relative to sub', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const c = await openChanges(host).changesOf(path.join(repo, 'sub'), [])
  assert.equal(c.git, true)
  assert.deepEqual(c.files.map((f) => f.path), ['b.txt'])
  assert.equal(c.files[0]!.add, 1)
  assert.equal(c.dirty, 1)
  assert.equal(c.hidden, 0)
  assert.equal(c.worktree, null, 'sub of the main checkout is no worktree')
})

test('paths git reports outside the folder are skipped, even when git says so', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  // A misbehaving status that also reports a file of the parent folder.
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status: [[' M', 'sub/b.txt'], [' M', 'sub/../a.txt']] })
  const c = await openChanges(host).changesOf(path.join(repo, 'sub'), [])
  assert.deepEqual(c.files.map((f) => f.path), ['b.txt'])
})

test('a link inside the folder to a file outside is never listed; one to a credentials file is hidden', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync('../outside.txt', path.join(repo, 'lnk.txt'))
  symlinkSync(sb.path('outside.txt'), path.join(repo, 'abs-lnk.txt'))
  symlinkSync('.env', path.join(repo, 'cfg'))
  symlinkSync('new.txt', path.join(repo, 'inner-lnk'))
  symlinkSync(sb.root, path.join(repo, 'outdir'))
  sb.scenario({
    top: repo, head: HEAD, branch: 'main',
    status: [['??', 'lnk.txt'], ['??', 'abs-lnk.txt'], ['??', 'cfg'], ['??', 'inner-lnk'], ['??', 'outdir'], ['??', 'outdir/outside.txt'], ['??', 'new.txt'], ['!!', 'ignored.txt']],
  })
  const c = await openChanges(host).changesOf(repo, [])
  assert.deepEqual(c.files.map((f) => f.path), ['inner-lnk', 'new.txt'])
  assert.equal(c.hidden, 1)
  assert.equal(c.dirty, 3)
  const link = c.files[0]!
  assert.deepEqual([link.add, link.del, link.binary], [null, null, false], 'a link is never read')
})

test('untracked files: over 1 MB uncounted, NUL past 8 KB still text, empty file 0 lines', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.write('repo/big.txt', 'x\n'.repeat(600 * 1024))
  sb.write('repo/exact.txt', Buffer.alloc(1024 * 1024, 0x61))
  sb.write('repo/late-nul.txt', Buffer.concat([Buffer.from('a\n'.repeat(5000)), Buffer.from([0])]))
  sb.write('repo/empty.txt', '')
  sb.scenario({
    top: repo, head: HEAD, branch: 'main',
    status: [['??', 'big.txt'], ['??', 'exact.txt'], ['??', 'late-nul.txt'], ['??', 'empty.txt'], ['??', 'vanished.txt']],
  })
  const f = byPath((await openChanges(host).changesOf(repo, [])).files)
  assert.deepEqual([f['big.txt']!.add, f['big.txt']!.del, f['big.txt']!.binary], [null, null, false])
  assert.deepEqual([f['exact.txt']!.add, f['exact.txt']!.del], [1, 0])
  assert.deepEqual([f['late-nul.txt']!.add, f['late-nul.txt']!.binary], [5001, false])
  assert.deepEqual([f['empty.txt']!.add, f['empty.txt']!.del], [0, 0])
  assert.deepEqual([f['vanished.txt']!.add, f['vanished.txt']!.binary], [null, false])
})

test('statuses: deleted and added on either side, binary and uncounted tracked files', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.scenario({
    top: repo, head: HEAD, branch: 'main',
    status: [['D ', 'd1'], ['AD', 'd2'], ['AM', 'a1'], ['MM', 'm1'], ['UU', 'm2'], ['T ', 'm3'], ['A ', 'img.png']],
    numstat: [['-', '-', 'img.png'], ['3', '4', 'm1']],
  })
  const f = byPath((await openChanges(host).changesOf(repo, [])).files)
  assert.equal(f['d1']!.status, 'D')
  assert.equal(f['d2']!.status, 'D')
  assert.equal(f['a1']!.status, 'A')
  assert.equal(f['m1']!.status, 'M')
  assert.equal(f['m2']!.status, 'M')
  assert.equal(f['m3']!.status, 'M')
  assert.deepEqual([f['img.png']!.add, f['img.png']!.del, f['img.png']!.binary], [null, null, true])
  assert.deepEqual([f['m3']!.add, f['m3']!.del, f['m3']!.binary], [null, null, false])
  assert.deepEqual([f['m1']!.add, f['m1']!.del], [3, 4])
})

test('at most 300 listed, more set, dirty counts them all', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const status: [string, string][] = []
  for (let i = 0; i < 305; i++) status.push(['??', `f${String(i).padStart(3, '0')}.txt`])
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status })
  const c = await openChanges(host).changesOf(repo, [path.join(repo, 'f304.txt')], true)
  assert.equal(c.files.length, 300)
  assert.equal(c.more, true)
  assert.equal(c.dirty, 305)
  assert.equal(c.files[0]!.path, 'f304.txt', 'touched first')
  assert.equal(c.files[1]!.path, 'f000.txt')
})

test('before a first commit: compared with the empty tree', async () => {
  sb = new Sandbox()
  const fresh = sb.path('fresh')
  sb.write('fresh/f.txt', 'one\n')
  sb.scenario({ top: fresh, head: null, branch: 'main', status: [['??', 'f.txt']] })
  const c = await openChanges(host).changesOf(fresh, [])
  assert.equal(c.git, true)
  assert.equal(c.branch, 'main')
  assert.deepEqual(c.files.map((f) => [f.path, f.status, f.untracked, f.add]), [['f.txt', 'A', true, 1]])
  const numstat = sb.log().find((e) => e.argv.includes('--numstat'))!
  assert.ok(numstat.argv.includes('4b825dc642cb6eb9a060e54bf8d69288fbee4904'))
})

test('not a git folder, or a folder that is gone: the empty answer', async () => {
  sb = new Sandbox()
  recordedRepo(sb)
  sb.write('plain/x.txt', 'x\n')
  const empty = {
    git: false, branch: null, scope: 'tree', files: [], others: 0, hidden: 0, more: false,
    totalAdd: 0, totalDel: 0, upstream: null, ahead: null, behind: null, dirty: 0, worktree: null,
  }
  const changes = openChanges(host)
  assert.deepEqual(await changes.changesOf(sb.path('plain'), [path.join(sb.path('plain'), 'x.txt')]), empty)
  assert.deepEqual(await changes.changesOf(sb.path('no-such-folder'), []), empty)
  writeFileSync(sb.path('a-file'), 'x')
  assert.deepEqual(await changes.changesOf(sb.path('a-file'), []), empty)
})
