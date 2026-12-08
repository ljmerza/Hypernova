import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import path from 'node:path'
import { openChanges, PATCH_CAP } from '../../src/changes/changes.ts'
import { runGit } from '../../src/changes/git.ts'
import { Sandbox, host, recordedRepo, HEAD, alive, waitFor, type LogEntry } from './helpers.ts'

let sb: Sandbox | undefined
afterEach(() => { sb?.dispose(); sb = undefined })

const GLOBALS = ['--no-optional-locks', '-c', 'core.quotepath=off', '-c', 'core.fsmonitor=false']
const READ_ONLY = new Set(['rev-parse', 'symbolic-ref', 'status', 'diff', 'for-each-ref', 'config'])

function subcommand(e: LogEntry): string {
  let i = 0
  while (i < e.argv.length && e.argv[i]!.startsWith('-')) i += e.argv[i] === '-c' ? 2 : 1
  return e.argv[i]!
}

test('every git run: the global options, the environment, closed input, read-only commands', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const changes = openChanges(host)
  await changes.changesOf(repo, [path.join(repo, 'a.txt')])
  await changes.changesOf(path.join(repo, 'sub'), [])
  for (const rel of ['a.txt', 'new.txt', 'gone.txt', 'pic.bin']) await changes.diffOf(repo, rel)
  const log = sb.log()
  assert.ok(log.length >= 20, `${log.length} runs`)
  for (const e of log) {
    assert.deepEqual(e.argv.slice(0, 5), GLOBALS, e.argv.join(' '))
    assert.equal(e.env.GIT_TERMINAL_PROMPT, '0')
    assert.equal(e.env.GIT_PAGER, 'cat')
    assert.equal(e.env.PAGER, 'cat')
    assert.equal(e.env.GIT_EXTERNAL_DIFF, '')
    assert.equal(e.env.LC_ALL, 'C')
    assert.equal(e.env.GIT_OPTIONAL_LOCKS, '0')
    assert.ok(e.stdin === '/dev/null' || e.stdin === 'closed', e.stdin)
    assert.ok(READ_ONLY.has(subcommand(e)), subcommand(e))
    // Change 5: `config` only as the driver lookup, which reads names and writes nothing.
    if (subcommand(e) === 'config') assert.deepEqual(e.argv.slice(-6), ['config', '--includes', '-z', '--name-only', '--get-regexp', '^(filter|diff|merge)\\.'])
  }
  for (const e of log.filter((x) => subcommand(x) === 'diff')) {
    for (const f of ['--no-color', '--no-ext-diff', '--no-textconv']) assert.ok(e.argv.includes(f), `${f}: ${e.argv.join(' ')}`)
  }
  const tracked = log.filter((x) => subcommand(x) === 'diff' && !x.argv.includes('--numstat') && !x.argv.includes('--no-index'))
  assert.equal(tracked.length, 2) // a.txt, gone.txt
  for (const e of tracked) {
    assert.equal(e.env.GIT_LITERAL_PATHSPECS, '1', 'a file name is never a pattern')
    assert.ok(e.argv.includes('-U3'))
    assert.ok(e.argv.includes(HEAD))
  }
  const status = log.filter((x) => subcommand(x) === 'status')
  for (const e of status) assert.deepEqual(e.argv.slice(-7), ['status', '--porcelain=v1', '-z', '-uall', '--no-renames', '--', '.'])
})

test('PATH is read at each call', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const other = sb.makeBin('other-bin')
  sb.scenario({ top: repo, head: HEAD, branch: 'elsewhere', status: [['??', 'new.txt']] }, other)
  const changes = openChanges(host)

  const a = await changes.changesOf(repo, [])
  assert.equal(a.headName, 'main')
  sb.usePath(other)
  const b = await changes.changesOf(repo, [])
  assert.equal(b.headName, 'elsewhere')
  assert.deepEqual(b.documents.map((f) => f.location), ['new.txt'])
  for (const e of sb.log(other)) assert.ok(e.env.PATH!.startsWith(other))

  // No git at all: it said nothing and failed.
  sb.noGit()
  const none = await changes.changesOf(repo, [])
  assert.equal(none.isRepo, false)
  await assert.rejects(changes.diffOf(repo, 'a.txt'), { status: 500, code: 'git_broke', message: 'Could not read the changes.' })
})

test('a diff past its limit stops git and is cut', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { flood: '-- a.txt' })
  const started = performance.now()
  const d = await openChanges(host).diffOf(repo, 'a.txt')
  assert.ok(performance.now() - started < 5000)
  assert.equal(d.cutShort, true)
  assert.ok(Buffer.byteLength(d.patch) <= PATCH_CAP)
  assert.ok(d.patch.endsWith('\n'))
  const pid = sb.pidFile('flood.pid')
  assert.ok(pid !== null)
  assert.ok(await waitFor(() => !alive(pid)), 'the flooding git was stopped')
})

test('status past 8 MB stops git; the list says there is more', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { flood: 'status' })
  const c = await openChanges(host).changesOf(repo, [])
  assert.equal(c.isRepo, true)
  assert.equal(c.beyondShown, true)
  const pid = sb.pidFile('flood.pid')!
  assert.ok(await waitFor(() => !alive(pid)))
})

test('the runner: output limit, time limit, a git that cannot start', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb, { flood: 'diff', hang: ['for-each-ref'] })
  const limited = await runGit(repo, ['diff', HEAD, '--', 'a.txt'], { timeoutMs: 5000, maxBytes: 1000 })
  assert.deepEqual([limited.started, limited.limited, limited.timedOut, limited.out.length], [true, true, false, 1000])
  assert.ok(await waitFor(() => !alive(sb!.pidFile('flood.pid')!)))

  const hung = await runGit(repo, ['for-each-ref'], { timeoutMs: 100, maxBytes: 1000 })
  assert.deepEqual([hung.started, hung.timedOut, hung.code], [true, true, null])
  assert.ok(await waitFor(() => !alive(sb!.pidFile('hang.pid')!)))

  sb.noGit()
  const none = await runGit(repo, ['status'], { timeoutMs: 1000, maxBytes: 1000 })
  assert.deepEqual([none.started, none.code, none.out.length], [false, null, 0])
})
