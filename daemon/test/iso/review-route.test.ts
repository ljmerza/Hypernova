// Review and bring back through the real routes (docs/PROTOCOL.md, "Review and bring back"): a paired device asks for the review of an
// isolated session's copy, a file's diff, the patch of what it hasn't committed, and brings its commits back with the server's confirm first.
// The copy and the real folder are git repositories of the test's own; the session's record (where it started) is written as the server
// keeps it. No Docker and no terminal: the session isn't running, as after its end.
import { test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon, throwaway } from '../helpers/kit.ts'

const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const test = (name: string, fn: () => void | Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 60_000 }, fn)

const place = await throwaway('hn-iso-review-', { real: true, clean: true, quiet: true, ports: true, make: ['support/iso', 'home/code'] })
const git = (cwd: string, ...args: string[]): string =>
  execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.test', '-c', 'commit.gpgsign=false', ...args], { cwd, encoding: 'utf8' }).trim()
const real = place.at('home', 'code', 'real')
const copy = place.at('home', 'code', 'copy')
const SESSION = '11111111-2222-4333-8444-555555555555'
const OTHER = '22222222-2222-4333-8444-555555555555'
const PLAIN = '33333333-2222-4333-8444-555555555555'
mkdirSync(real, { recursive: true })
git(real, 'init', '-q', '-b', 'main')
git(real, 'config', 'user.name', 'Test')
git(real, 'config', 'user.email', 'test@example.test')
writeFileSync(join(real, 'a.txt'), 'one\ntwo\n')
mkdirSync(join(real, '.hypernova'))
writeFileSync(join(real, '.hypernova', 'protected'), 'locked/\n')
git(real, 'add', '-A')
git(real, 'commit', '-qm', 'start')
git(place.dir, 'clone', '-q', '--no-hardlinks', real, copy)
git(copy, 'remote', 'remove', 'origin')
const startHead = git(copy, 'rev-parse', 'HEAD')
// The record of the session, as iso/sessions.ts keeps it: the folder it ran in and where its git stood at its start.
const entry = (cwd: string, more: object = {}) => ({ cwd, network: 'internet', folders: [{ path: cwd, writable: true }], madeTime: 1, ...more })
writeFileSync(join(place.support, 'iso', 'sessions.json'), JSON.stringify({
  [SESSION]: entry(copy, { start: { head: startHead } }), [OTHER]: entry(copy), [PLAIN]: entry(place.at('home', 'code'), { start: { head: null } }),
}))
const daemon = await pairedDaemon({ token: 'iso-review-device-token-0123456789' })
const call = daemon.call
const at = (id: string, more = '') => `/api/chats/${id}/isolated-review${more}`

test('the review: what the copy has since its start, the flagged files first, no word of a credential file', async () => {
  writeFileSync(join(copy, 'a.txt'), 'ONE\ntwo\n')
  mkdirSync(join(copy, 'locked'), { recursive: true })
  writeFileSync(join(copy, 'locked', 'k.txt'), 'k\n')
  git(copy, 'add', '-A')
  git(copy, 'commit', '-qm', 'fix: one')
  writeFileSync(join(copy, 'fresh.txt'), 'f\n')
  writeFileSync(join(copy, '.env'), 'TOKEN=abc\n')
  const r = await call('GET', at(SESSION))
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(
    { isRepo: r.json.isRepo, folder: r.json.folder, branch: r.json.branch, since: r.json.since, commits: r.json.commits.map((c: any) => c.subject), notShown: r.json.notShown },
    { isRepo: true, folder: copy, branch: 'main', since: startHead.slice(0, 12), commits: ['fix: one'], notShown: 1 },
  )
  assert.deepEqual(r.json.committed.map((f: any) => f.location), ['a.txt', 'locked/k.txt'])
  assert.deepEqual(r.json.uncommitted.map((f: any) => f.location), ['fresh.txt'])
  assert.deepEqual(r.json.flagged, [{ location: 'locked/k.txt', why: 'protected' }])
  assert.equal(r.json.real, null, 'no session started it, so no folder is suggested')
  assert.ok(!JSON.stringify(r.json).includes('abc'))
})

test('a file’s diff by its part; a file that isn’t listed, a part that isn’t one, a credential file and a stranger are refused', async () => {
  const d = await call('GET', at(SESSION, '/diff?part=committed&location=a.txt'))
  assert.equal(d.status, 200, JSON.stringify(d.json))
  assert.match(d.json.patch, /\+ONE/)
  assert.equal(d.json.location, 'a.txt')
  assert.match((await call('GET', at(SESSION, '/diff?part=uncommitted&location=fresh.txt'))).json.patch, /\+f/)
  assert.equal((await call('GET', at(SESSION, '/diff?part=uncommitted&location=.env'))).status, 404)
  assert.equal((await call('GET', at(SESSION, '/diff?part=uncommitted&location=a.txt'))).status, 404, 'a.txt is committed, not uncommitted')
  assert.equal((await call('GET', at(SESSION, '/diff?part=both&location=a.txt'))).status, 400)
  assert.equal((await call('GET', at(SESSION, '/diff?part=committed'))).status, 400)
  assert.equal((await call('GET', at('44444444-2222-4333-8444-555555555555'))).status, 404, 'not an isolated session')
  assert.equal((await call('GET', at(PLAIN))).json.isRepo, false, 'a folder that is no repository says so')
  assert.equal((await daemon.callAs(null, 'GET', at(SESSION))).status, 401)
  assert.equal((await daemon.callAs('not-a-device-token-0123456789', 'GET', at(SESSION))).status, 401)
  assert.equal((await daemon.callAs(null, 'POST', at(SESSION, '/bring'), { how: 'branch', folder: real, branch: 'x', head: 'a', sure: true })).status, 401)
})

test('the uncommitted changes as a patch file: where it is, never applied', async () => {
  const r = await call('POST', at(SESSION, '/patch'), {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.files, 2, 'fresh.txt and .env: the patch is the server’s own file, as at the end of a run')
  assert.ok(r.json.path.startsWith(join(place.support, 'iso', 'kept')))
  assert.ok(existsSync(r.json.path))
  assert.equal(git(real, 'status', '--short'), '')
})

test('bring back through the route: refused with the reason, asked first, then done; each of the two ways', async () => {
  const head = git(copy, 'rev-parse', 'HEAD').slice(0, 12)
  const body = { how: 'apply', folder: real, head }
  // A paired device may ask, and is told what it would do.
  const ask = await call('POST', at(SESSION, '/bring'), body)
  assert.equal(ask.status, 403, JSON.stringify(ask.json))
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, new RegExp(`1 commit onto main in ${real.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`))
  assert.deepEqual([ask.json.refusal.commits, ask.json.refusal.branch, ask.json.refusal.folder], [1, 'main', real])
  assert.equal(git(real, 'log', '--format=%s').split('\n').length, 1, 'asking changed nothing')
  // sure must be exactly true.
  assert.equal((await call('POST', at(SESSION, '/bring'), { ...body, sure: 'yes' })).status, 403)
  // Refused: the real folder has a change of its own in a file the work changes.
  writeFileSync(join(real, 'a.txt'), 'mine\ntwo\n')
  const dirty = await call('POST', at(SESSION, '/bring'), { ...body, sure: true })
  assert.equal(dirty.status, 409)
  assert.equal(dirty.json.refusal.cause, 'bring_back_dirty')
  assert.deepEqual(dirty.json.refusal.files, ['a.txt'])
  git(real, 'checkout', '-q', '--', 'a.txt')
  // A session whose start isn't on record can't be brought back.
  assert.equal((await call('POST', at(OTHER, '/bring'), { ...body, sure: true })).json.refusal.cause, 'bring_back_unknown_start')
  // As a new branch first, then onto the branch.
  const made = await call('POST', at(SESSION, '/bring'), { how: 'branch', folder: real, branch: 'review-copy', head, sure: true })
  assert.equal(made.status, 200, JSON.stringify(made.json))
  assert.deepEqual([made.json.how, made.json.branch, made.json.count], ['branch', 'review-copy', 1])
  assert.equal(git(real, 'branch', '--show-current'), 'main')
  const done = await call('POST', at(SESSION, '/bring'), { ...body, sure: true })
  assert.equal(done.status, 200, JSON.stringify(done.json))
  assert.deepEqual([done.json.how, done.json.folder, done.json.branch, done.json.count], ['apply', real, 'main', 1])
  assert.equal(git(real, 'log', '--format=%s', '-1'), 'fix: one')
  assert.equal(git(real, 'remote'), '', 'no remote, nothing pushed')
})
