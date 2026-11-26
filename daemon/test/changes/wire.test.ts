// Change 2: the answers this piece builds have exactly the wire's new keys and words (wire/after fixtures,
// copied into test/fixtures so nothing outside work/ is read).
import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, mkdirSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { openChanges, ChangeError } from '../../src/changes/changes.ts'
import { Sandbox, host, HEAD, recordedRepo } from './helpers.ts'

const here = path.dirname(fileURLToPath(import.meta.url))
const fixture = (name: string) => JSON.parse(readFileSync(path.join(here, 'fixtures', name), 'utf8'))

let sb: Sandbox | undefined
afterEach(() => { sb?.dispose(); sb = undefined })

const OLD_KEYS = ['git', 'branch', 'scope', 'files', 'others', 'hidden', 'more', 'totalAdd', 'totalDel', 'behind', 'dirty',
  'path', 'status', 'untracked', 'add', 'del', 'binary', 'touched', 'diff', 'truncated']

/** The fixture's situation: worktree app-parser-fix on parser-fix, 2 ahead 1 behind, parser.ts edited here, 2 others. */
function fixtureRepo(s: Sandbox, patch: string): string {
  const repo = s.path('app')
  const wt = s.path('app-parser-fix')
  mkdirSync(path.join(repo, '.git/worktrees/app-parser-fix'), { recursive: true })
  s.write('app-parser-fix/.git', `gitdir: ${path.join(repo, '.git/worktrees/app-parser-fix')}\n`)
  s.write('app-parser-fix/parser.ts', 'export const parse = (s: string) => s.trim()\n')
  s.write('app-parser-fix/lexer.ts', 'export const lex = 1\n')
  s.write('app-parser-fix/notes.md', 'notes\n')
  s.scenario({
    top: wt, head: HEAD, branch: 'parser-fix',
    gitDir: path.join(repo, '.git/worktrees/app-parser-fix'), commonDir: path.join(repo, '.git'),
    status: [[' M', 'parser.ts'], [' M', 'lexer.ts'], ['??', 'notes.md']],
    numstat: [['1', '1', 'parser.ts'], ['1', '0', 'lexer.ts']],
    diffs: { 'parser.ts': patch },
    refs: { 'parser-fix': 'origin/main\u0000[ahead 2, behind 1]\n' },
  })
  return wt
}

test('change 2: a changes answer and a diff answer have exactly the new keys and words of wire/after', async () => {
  sb = new Sandbox()
  const want = fixture('rest-changes.json')
  const wantDiff = fixture('rest-changes-diff.json')
  const wt = fixtureRepo(sb, wantDiff.patch)
  const { changesOf, diffOf } = openChanges(host)

  const c = await changesOf(wt, [path.join(wt, 'parser.ts')])
  // Same keys, same order, same values as the fixture (the route wraps it under gitStatus).
  assert.equal(JSON.stringify({ gitStatus: c }, null, 2), JSON.stringify(want, null, 2))
  assert.deepEqual({ gitStatus: c }, want)

  const d = await diffOf(wt, 'parser.ts')
  assert.equal(JSON.stringify(d, null, 2), JSON.stringify(wantDiff, null, 2))

  // The other reach word, and no old key anywhere.
  const all = await changesOf(wt, [path.join(wt, 'parser.ts')], true)
  assert.equal(all.reach, 'whole_folder')
  assert.deepEqual(Object.keys(all), Object.keys(want.gitStatus))
  for (const f of all.documents) assert.deepEqual(Object.keys(f), Object.keys(want.gitStatus.documents[0]))
  for (const o of [c, all, ...all.documents, d]) for (const k of OLD_KEYS) assert.ok(!(k in o), `old key ${k}`)

  // The empty answer, too.
  const none = await changesOf(sb.path('nowhere-in-particular'), [])
  assert.deepEqual(Object.keys(none), Object.keys(want.gitStatus))
  assert.equal(none.reach, 'whole_folder')
})

test('change 2: refusals carry the new error codes', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const { diffOf } = openChanges(host)
  const codeOf = async (cwd: string, rel: string) => {
    try { await diffOf(cwd, rel) } catch (e) { assert.ok(e instanceof ChangeError); return [e.status, e.code] }
    assert.fail('expected a refusal')
  }
  assert.deepEqual(await codeOf(sb.path('gone'), 'a.txt'), [404, 'folder_missing'])
  assert.deepEqual(await codeOf(repo, '/etc/passwd'), [400, 'location_wrong'])
  assert.deepEqual(await codeOf(repo, '../outside.txt'), [403, 'beyond_reach'])
  assert.deepEqual(await codeOf(repo, '.env'), [403, 'private_file'])
  assert.deepEqual(await codeOf(repo, 'sub/c.txt'), [404, 'nothing_changed'])
  sb.scenario({})
  assert.deepEqual(await codeOf(repo, 'a.txt'), [404, 'not_a_repo'])
  sb.noGit()
  assert.deepEqual(await codeOf(repo, 'a.txt'), [500, 'git_broke'])
})

test('change 3: each of the three refusals comes with its new code, status and sentence unchanged', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const { diffOf } = openChanges(host)
  const refusalOf = async (cwd: string, rel: string) => {
    try { await diffOf(cwd, rel) } catch (e) { assert.ok(e instanceof ChangeError); return [e.status, e.code, e.message] }
    assert.fail('expected a refusal')
  }
  assert.deepEqual(await refusalOf(repo, '.env'),
    [403, 'private_file', 'That file holds credentials; it stays on the server.'])
  assert.deepEqual(await refusalOf(repo, 'sub/c.txt'), [404, 'nothing_changed', 'That file has no changes.'])
  assert.deepEqual(await refusalOf(repo, 'no-such.txt'), [404, 'nothing_changed', 'That file has no changes.'])
  sb.scenario({})
  assert.deepEqual(await refusalOf(repo, 'a.txt'), [404, 'not_a_repo', 'This folder is not a git repository.'])
})
