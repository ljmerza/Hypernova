import { test, afterEach, mock } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync } from 'node:fs'
import path from 'node:path'
import { openChanges, gitLineTimeout } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo, HEAD, alive, waitFor } from './helpers.ts'

let sb: Sandbox | undefined
const savedTimeout = gitLineTimeout.ms
afterEach(() => {
  mock.timers.reset()
  gitLineTimeout.ms = savedTimeout
  sb?.dispose()
  sb = undefined
})

const forEachRefRuns = (s: Sandbox) => s.log().filter((e) => e.argv.includes('for-each-ref')).length

test('upstream ahead 2, behind 1', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 2, behind 1]\n' } })
  const c = await openChanges(host).changesOf(repo, [])
  assert.deepEqual([c.upstream, c.ahead, c.trailing], ['origin/main', 2, 1])
  const run = sb.log().find((e) => e.argv.includes('for-each-ref'))!
  assert.deepEqual(run.argv.slice(-3), ['for-each-ref', '--format=%(upstream:short)%00%(upstream:track)', 'refs/heads/main'])
})

test('only ahead, only behind', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 3]\n', dev: 'origin/dev\u0000[behind 4]\n' } })
  const changes = openChanges(host)
  const c = await changes.changesOf(repo, [])
  assert.deepEqual([c.upstream, c.ahead, c.trailing], ['origin/main', 3, 0])
  recordedRepo(sb, { branch: 'dev', refs: { dev: 'origin/dev\u0000[behind 4]\n' } })
  const d = await changes.changesOf(repo, [])
  assert.equal(d.headName, 'dev')
  assert.deepEqual([d.upstream, d.ahead, d.trailing], ['origin/dev', 0, 4])
})

test('no upstream: all null', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { branch: 'solo', refs: { solo: '\u0000\n' } })
  const c = await openChanges(host).changesOf(repo, [])
  assert.equal(c.headName, 'solo')
  assert.deepEqual([c.upstream, c.ahead, c.trailing], [null, null, null])
})

test('a gone upstream: its name, counts null', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { branch: 'topic', refs: { topic: 'origin/topic\u0000[gone]\n' } })
  const c = await openChanges(host).changesOf(repo, [])
  assert.deepEqual([c.upstream, c.ahead, c.trailing], ['origin/topic', null, null])
})

test('a detached HEAD: no branch, no for-each-ref', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { branch: null })
  const c = await openChanges(host).changesOf(repo, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.headName, null)
  assert.deepEqual([c.upstream, c.ahead, c.trailing], [null, null, null])
  assert.equal(forEachRefRuns(sb), 0)
  assert.equal(c.documents.length, 8, 'the changes still come')
})

test('a linked worktree: its name, from its top and from a subfolder', async () => {
  sb = new Sandbox()
  recordedRepo(sb)
  const repo = sb.path('repo')
  const wt = sb.path('wt')
  mkdirSync(path.join(repo, '.git/worktrees/wt'), { recursive: true })
  sb.write('wt/.git', `gitdir: ${path.join(repo, '.git/worktrees/wt')}\n`)
  sb.write('wt/sub/x.txt', 'x\n')
  sb.scenario({
    top: wt, head: HEAD, branch: 'sheet-info', status: [['??', 'sub/x.txt']],
    gitDir: path.join(repo, '.git/worktrees/wt'), commonDir: path.join(repo, '.git'),
    refs: { 'sheet-info': '\u0000\n' },
  })
  const changes = openChanges(host)
  const c = await changes.changesOf(wt, [])
  assert.equal(c.worktree, 'wt')
  assert.equal(c.headName, 'sheet-info')
  const s = await changes.changesOf(path.join(wt, 'sub'), [])
  assert.equal(s.worktree, 'wt')
  assert.deepEqual(s.documents.map((f) => f.location), ['x.txt'])
})

test('the main checkout, and a subfolder of it (relative common dir): no worktree', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  assert.equal((await changes.changesOf(repo, [])).worktree, null)
  assert.equal((await changes.changesOf(path.join(repo, 'sub'), [])).worktree, null)
  const sub = sb.log().filter((e) => e.argv.includes('--git-common-dir')).at(-1)!
  assert.equal(sub.cwd, path.join(repo, 'sub'))
})

test('kept 5 s per folder and branch; the changes are never kept', async () => {
  mock.timers.enable({ apis: ['Date'], now: 1_000_000 })
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  const first = await changes.changesOf(repo, [])
  assert.deepEqual([first.upstream, first.ahead, first.trailing], ['origin/main', 0, 0])
  assert.equal(forEachRefRuns(sb), 1)

  // Git would now say something else; within 5 s the kept line is used, the changes are fresh.
  recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 2, behind 1]\n' }, status: [[' M', 'a.txt']] })
  mock.timers.tick(4000)
  const second = await changes.changesOf(repo, [])
  assert.equal(forEachRefRuns(sb), 1)
  assert.deepEqual([second.upstream, second.ahead, second.trailing], ['origin/main', 0, 0])
  assert.deepEqual(second.documents.map((f) => f.location), ['a.txt'])
  assert.equal(sb.log().filter((e) => e.argv.includes('status')).length, 2)

  // Another folder isn't served from the kept line.
  await changes.changesOf(path.join(repo, 'sub'), [])
  assert.equal(forEachRefRuns(sb), 2)

  // Another branch in the same folder isn't either.
  recordedRepo(sb, { branch: 'topic', refs: { topic: 'origin/topic\u0000[gone]\n' } })
  const topic = await changes.changesOf(repo, [])
  assert.equal(forEachRefRuns(sb), 3)
  assert.deepEqual([topic.upstream, topic.ahead], ['origin/topic', null])

  // After 5 s, asked again.
  recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 2, behind 1]\n' } })
  mock.timers.tick(1001)
  const third = await changes.changesOf(repo, [])
  assert.equal(forEachRefRuns(sb), 4)
  assert.deepEqual([third.ahead, third.trailing], [2, 1])
})

test('a hanging for-each-ref: the changes come at once, the line null, the git stopped', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 2, behind 1]\n' }, hang: ['for-each-ref'] })
  gitLineTimeout.ms = 400
  const started = performance.now()
  const c = await openChanges(host).changesOf(repo, [])
  const took = performance.now() - started
  assert.ok(took < gitLineTimeout.ms + 1000, `took ${took} ms`)
  assert.ok(took >= gitLineTimeout.ms - 50, `took ${took} ms`)
  assert.deepEqual([c.upstream, c.ahead, c.trailing], [null, null, null])
  assert.equal(c.documents.length, 8)
  assert.equal(c.worktree, null)
  const pid = sb.pidFile('hang.pid')
  assert.ok(pid !== null, 'the stand-in did hang')
  assert.ok(await waitFor(() => !alive(pid)), 'the hanging git was stopped')
})

test('gitLineTimeout.ms is read at each call', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { hang: ['for-each-ref'] })
  gitLineTimeout.ms = 150
  const changes = openChanges(host)
  let t = performance.now()
  await changes.changesOf(repo, [])
  const short = performance.now() - t
  gitLineTimeout.ms = 900
  t = performance.now()
  await changes.changesOf(path.join(repo, 'sub'), []) // another folder: not kept
  const long = performance.now() - t
  assert.ok(long >= 850, `${long}`)
  assert.ok(short < long - 300, `${short} vs ${long}`)
})

test('a failing rev-parse --git-dir leaves only the worktree null', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { refs: { main: 'origin/main\u0000[ahead 1]\n' }, hang: ['--git-common-dir'] })
  gitLineTimeout.ms = 200
  const c = await openChanges(host).changesOf(repo, [])
  assert.deepEqual([c.upstream, c.ahead, c.trailing, c.worktree], ['origin/main', 1, 0, null])
  const pid = sb.pidFile('hang.pid')!
  assert.ok(await waitFor(() => !alive(pid)))
})
