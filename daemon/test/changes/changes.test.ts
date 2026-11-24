import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { symlinkSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { openChanges, type ChangedFile } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo, HEAD } from './helpers.ts'

let sb: Sandbox | undefined
afterEach(() => { sb?.dispose(); sb = undefined })

const byPath = (files: ChangedFile[]) => Object.fromEntries(files.map((f) => [f.location, f]))

test('the recorded scenario: statuses, counts, credentials hidden, nested repository skipped, real names', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const c = await openChanges(host).changesOf(repo, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.headName, 'main')
  assert.equal(c.reach, 'whole_folder')
  assert.equal(c.elsewhereCount, 0)
  assert.equal(c.notShown, 1)
  assert.equal(c.beyondShown, false)
  const f = byPath(c.documents)
  assert.deepEqual(Object.keys(f).sort(), ['a.txt', 'café.txt', 'gone.txt', 'new.txt', 'pic.bin', 'sp ace.txt', 'staged.txt', 'sub/b.txt'].sort())
  assert.deepEqual(f['a.txt'], { location: 'a.txt', standing: 'M', newFile: false, plusLines: 2, minusLines: 1, nonText: false, editedHere: false })
  assert.deepEqual(f['gone.txt'], { location: 'gone.txt', standing: 'D', newFile: false, plusLines: 0, minusLines: 1, nonText: false, editedHere: false })
  assert.deepEqual(f['new.txt'], { location: 'new.txt', standing: 'A', newFile: true, plusLines: 2, minusLines: 0, nonText: false, editedHere: false })
  assert.deepEqual(f['pic.bin'], { location: 'pic.bin', standing: 'A', newFile: true, plusLines: null, minusLines: null, nonText: true, editedHere: false })
  assert.deepEqual(f['staged.txt'], { location: 'staged.txt', standing: 'A', newFile: false, plusLines: 1, minusLines: 0, nonText: false, editedHere: false })
  assert.equal(f['sub/b.txt']!.standing, 'M')
  assert.equal(f['sp ace.txt']!.plusLines, 1)
  assert.equal(f['café.txt']!.plusLines, 2, 'a last line without a newline counts')
  assert.ok(!c.documents.some((x) => x.location.includes('.env')))
  assert.ok(!c.documents.some((x) => x.location.startsWith('nested')))
  // Sorted by path.
  assert.deepEqual(c.documents.map((x) => x.location), [...c.documents.map((x) => x.location)].sort((a, b) => a.localeCompare(b)))
  assert.equal(c.plusTotal, 2 + 0 + 2 + 1 + 1 + 1 + 2)
  assert.equal(c.minusTotal, 1 + 1)
  assert.equal(c.uncommitted, 9)
  assert.equal(c.upstream, 'origin/main')
  assert.equal(c.ahead, 0)
  assert.equal(c.trailing, 0)
  assert.equal(c.worktree, null)
})

test('touched files make a session list; all gives the tree with touched first', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  const s = await changes.changesOf(repo, [path.join(repo, 'a.txt')])
  assert.equal(s.reach, 'chat')
  assert.deepEqual(s.documents.map((f) => f.location), ['a.txt'])
  assert.equal(s.documents[0]!.editedHere, true)
  assert.ok(s.elsewhereCount >= 3)
  assert.equal(s.elsewhereCount, 7)
  assert.equal(s.uncommitted, 9)
  assert.equal(s.plusTotal, 2)
  assert.equal(s.minusTotal, 1)

  const t = await changes.changesOf(repo, [path.join(repo, 'a.txt')], true)
  assert.equal(t.reach, 'whole_folder')
  assert.equal(t.elsewhereCount, 0)
  assert.equal(t.documents[0]!.location, 'a.txt')
  assert.equal(t.documents.length, 8)
  assert.deepEqual(t.documents.filter((f) => f.editedHere).map((f) => f.location), ['a.txt'])
})

test('touched paths that are not changed, or are outside, leave the tree scope', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  const c = await changes.changesOf(repo, [path.join(repo, 'sub/c.txt'), sb.path('outside.txt')])
  assert.equal(c.reach, 'whole_folder')
  assert.equal(c.documents.length, 8)
  assert.ok(c.documents.every((f) => !f.editedHere))
})

test('a touched path is judged by its real path', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync(repo, sb.path('alias'))
  const c = await openChanges(host).changesOf(sb.path('alias'), [path.join(sb.path('alias'), 'new.txt'), path.join(repo, 'gone.txt')])
  assert.equal(c.reach, 'chat')
  assert.deepEqual(c.documents.map((f) => f.location), ['gone.txt', 'new.txt'])
})

test('a session in sub sees only b.txt, relative to sub', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const c = await openChanges(host).changesOf(path.join(repo, 'sub'), [])
  assert.equal(c.isRepo, true)
  assert.deepEqual(c.documents.map((f) => f.location), ['b.txt'])
  assert.equal(c.documents[0]!.plusLines, 1)
  assert.equal(c.uncommitted, 1)
  assert.equal(c.notShown, 0)
  assert.equal(c.worktree, null, 'sub of the main checkout is no worktree')
})

test('paths git reports outside the folder are skipped, even when git says so', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  // A misbehaving status that also reports a file of the parent folder.
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status: [[' M', 'sub/b.txt'], [' M', 'sub/../a.txt']] })
  const c = await openChanges(host).changesOf(path.join(repo, 'sub'), [])
  assert.deepEqual(c.documents.map((f) => f.location), ['b.txt'])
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
  assert.deepEqual(c.documents.map((f) => f.location), ['inner-lnk', 'new.txt'])
  assert.equal(c.notShown, 1)
  assert.equal(c.uncommitted, 3)
  const link = c.documents[0]!
  assert.deepEqual([link.plusLines, link.minusLines, link.nonText], [null, null, false], 'a link is never read')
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
  const f = byPath((await openChanges(host).changesOf(repo, [])).documents)
  assert.deepEqual([f['big.txt']!.plusLines, f['big.txt']!.minusLines, f['big.txt']!.nonText], [null, null, false])
  assert.deepEqual([f['exact.txt']!.plusLines, f['exact.txt']!.minusLines], [1, 0])
  assert.deepEqual([f['late-nul.txt']!.plusLines, f['late-nul.txt']!.nonText], [5001, false])
  assert.deepEqual([f['empty.txt']!.plusLines, f['empty.txt']!.minusLines], [0, 0])
  assert.deepEqual([f['vanished.txt']!.plusLines, f['vanished.txt']!.nonText], [null, false])
})

test('statuses: deleted and added on either side, binary and uncounted tracked files', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.scenario({
    top: repo, head: HEAD, branch: 'main',
    status: [['D ', 'd1'], ['AD', 'd2'], ['AM', 'a1'], ['MM', 'm1'], ['UU', 'm2'], ['T ', 'm3'], ['A ', 'img.png']],
    numstat: [['-', '-', 'img.png'], ['3', '4', 'm1']],
  })
  const f = byPath((await openChanges(host).changesOf(repo, [])).documents)
  assert.equal(f['d1']!.standing, 'D')
  assert.equal(f['d2']!.standing, 'D')
  assert.equal(f['a1']!.standing, 'A')
  assert.equal(f['m1']!.standing, 'M')
  assert.equal(f['m2']!.standing, 'M')
  assert.equal(f['m3']!.standing, 'M')
  assert.deepEqual([f['img.png']!.plusLines, f['img.png']!.minusLines, f['img.png']!.nonText], [null, null, true])
  assert.deepEqual([f['m3']!.plusLines, f['m3']!.minusLines, f['m3']!.nonText], [null, null, false])
  assert.deepEqual([f['m1']!.plusLines, f['m1']!.minusLines], [3, 4])
})

test('at most 300 listed, more set, dirty counts them all', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const status: [string, string][] = []
  for (let i = 0; i < 305; i++) status.push(['??', `f${String(i).padStart(3, '0')}.txt`])
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status })
  const c = await openChanges(host).changesOf(repo, [path.join(repo, 'f304.txt')], true)
  assert.equal(c.documents.length, 300)
  assert.equal(c.beyondShown, true)
  assert.equal(c.uncommitted, 305)
  assert.equal(c.documents[0]!.location, 'f304.txt', 'touched first')
  assert.equal(c.documents[1]!.location, 'f000.txt')
})

test('before a first commit: compared with the empty tree', async () => {
  sb = new Sandbox()
  const fresh = sb.path('fresh')
  sb.write('fresh/f.txt', 'one\n')
  sb.scenario({ top: fresh, head: null, branch: 'main', status: [['??', 'f.txt']] })
  const c = await openChanges(host).changesOf(fresh, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.headName, 'main')
  assert.deepEqual(c.documents.map((f) => [f.location, f.standing, f.newFile, f.plusLines]), [['f.txt', 'A', true, 1]])
  const numstat = sb.log().find((e) => e.argv.includes('--numstat'))!
  assert.ok(numstat.argv.includes('4b825dc642cb6eb9a060e54bf8d69288fbee4904'))
})

test('not a git folder, or a folder that is gone: the empty answer', async () => {
  sb = new Sandbox()
  recordedRepo(sb)
  sb.write('plain/x.txt', 'x\n')
  const empty = {
    isRepo: false, headName: null, reach: 'whole_folder', documents: [], elsewhereCount: 0, notShown: 0, beyondShown: false,
    plusTotal: 0, minusTotal: 0, upstream: null, ahead: null, trailing: null, worktree: null, uncommitted: 0,
  }
  const changes = openChanges(host)
  assert.deepEqual(await changes.changesOf(sb.path('plain'), [path.join(sb.path('plain'), 'x.txt')]), empty)
  assert.deepEqual(await changes.changesOf(sb.path('no-such-folder'), []), empty)
  writeFileSync(sb.path('a-file'), 'x')
  assert.deepEqual(await changes.changesOf(sb.path('a-file'), []), empty)
})
