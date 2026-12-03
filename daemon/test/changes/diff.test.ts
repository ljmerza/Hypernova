import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { symlinkSync, rmSync } from 'node:fs'
import path from 'node:path'
import { openChanges, EditsError, PATCH_CAP } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo, HEAD, SECRET_TEXT, OUTSIDE_TEXT, A_DIFF } from './helpers.ts'

let sb: Sandbox | undefined
afterEach(() => { sb?.dispose(); sb = undefined })

async function refusal(p: Promise<unknown>): Promise<EditsError> {
  try { await p } catch (e) {
    assert.ok(e instanceof EditsError, `expected a ChangeError, got ${String(e)}`)
    return e
  }
  assert.fail('expected a refusal')
}

test('diffs: modified, staged, new, deleted, binary', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const { diffOf } = openChanges(host)

  const a = await diffOf(repo, 'a.txt')
  assert.equal(a.location, 'a.txt')
  assert.equal(a.patch, A_DIFF)
  assert.match(a.patch, /^\+TWO$/m)
  assert.match(a.patch, /^-two$/m)
  assert.deepEqual([a.cutShort, a.nonText], [false, false])

  const n = await diffOf(repo, 'new.txt')
  assert.match(n.patch, /^\+n2$/m)
  assert.match(n.patch, /^--- \/dev\/null$/m)
  assert.deepEqual([n.cutShort, n.nonText], [false, false])

  const g = await diffOf(repo, 'gone.txt')
  assert.match(g.patch, /^-bye$/m)

  const s = await diffOf(repo, 'staged.txt')
  assert.match(s.patch, /^\+staged$/m)

  const b = await diffOf(repo, 'pic.bin')
  assert.equal(b.nonText, true)
  assert.match(b.patch, /^Binary files \/dev\/null and b\/pic.bin differ$/m)

  // From a subfolder, the path is relative to it.
  const sub = await diffOf(path.join(repo, 'sub'), 'b.txt')
  assert.equal(sub.location, 'b.txt')
  const run = sb.log().filter((e) => e.argv.includes('diff')).at(-1)!
  assert.equal(run.cwd, path.join(repo, 'sub'))
  assert.equal(run.argv.at(-1), 'b.txt')
  assert.equal(run.argv[run.argv.indexOf('diff') + 1], HEAD, 'against the base')
})

test('a GIT binary patch line marks a binary diff', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.scenario({
    top: repo, head: HEAD, branch: 'main', status: [[' M', 'img.png']],
    diffs: { 'img.png': 'diff --git a/img.png b/img.png\nindex 1..2 100644\nGIT binary patch\nliteral 3\nKcmZ?\n\n' },
  })
  sb.write('repo/img.png', 'x')
  const d = await openChanges(host).diffOf(repo, 'img.png')
  assert.equal(d.nonText, true)
})

test('an untracked link inside the folder is shown as a link, never read through', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync('.env-not-secret-name', path.join(repo, 'pointer'))
  sb.write('repo/.env-not-secret-name', 'LINKED-CONTENTS\n')
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status: [['??', 'pointer'], ['??', '.env-not-secret-name']] })
  const d = await openChanges(host).diffOf(repo, 'pointer')
  assert.match(d.patch, /^new file mode 120000$/m)
  assert.match(d.patch, /^\+\.env-not-secret-name$/m)
  assert.ok(!d.patch.includes('LINKED-CONTENTS'))
  assert.ok(!sb.log().some((e) => e.argv.includes('--no-index')), 'git was not asked to read it')
})

test('every refusal, in order, with its status, code and exact message', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync('../outside.txt', path.join(repo, 'lnk.txt'))
  symlinkSync(sb.root, path.join(repo, 'outdir'))
  symlinkSync('.env', path.join(repo, 'cfg'))
  sb.write('plain/x.txt', 'x\n')
  const { diffOf } = openChanges(host)
  const expect = async (cwd: string, rel: string, status: number, code: string, message: string) => {
    const e = await refusal(diffOf(cwd, rel))
    assert.deepEqual([e.status, e.code, e.message], [status, code, message], `${cwd} ${rel}`)
  }
  const OUT = 'That file is outside the session’s folder.'
  assert.ok(OUT.includes('’'))

  await expect(sb.path('gone-folder'), 'a.txt', 404, 'folder_missing', 'That folder is gone.')
  await expect(sb.path('gone-folder'), '/etc/passwd', 404, 'folder_missing', 'That folder is gone.')
  for (const bad of ['', 'a\0b', '/etc/passwd', path.join(repo, 'a.txt')]) {
    await expect(repo, bad, 400, 'location_wrong', 'That is not a file of this session.')
  }
  await expect(repo, '../outside.txt', 403, 'beyond_reach', OUT)
  await expect(repo, 'sub/../../outside.txt', 403, 'beyond_reach', OUT)
  await expect(repo, 'lnk.txt', 403, 'beyond_reach', OUT)
  await expect(repo, 'outdir/outside.txt', 403, 'beyond_reach', OUT)
  await expect(repo, 'outdir/no-such-file', 403, 'beyond_reach', OUT, )
  await expect(path.join(repo, 'sub'), '../a.txt', 403, 'beyond_reach', OUT)
  await expect(repo, '.', 403, 'beyond_reach', OUT)
  await expect(repo, '.env', 403, 'private_file', 'That file holds credentials; it stays on the server.')
  await expect(repo, 'cfg', 403, 'private_file', 'That file holds credentials; it stays on the server.')
  await expect(repo, 'sub/../.env', 403, 'private_file', 'That file holds credentials; it stays on the server.')
  await expect(sb.path('plain'), 'x.txt', 404, 'not_a_repo', 'This folder is not a git repository.')
  await expect(repo, 'sub/c.txt', 404, 'nothing_changed', 'That file has no changes.')
  await expect(repo, 'sub/b.txt/../../.git/config', 404, 'nothing_changed', 'That file has no changes.')
  await expect(repo, 'nested', 404, 'nothing_changed', 'That file has no changes.')
  await expect(repo, 'nested/inner.txt', 404, 'nothing_changed', 'That file has no changes.')
  await expect(repo, 'no-such.txt', 404, 'nothing_changed', 'That file has no changes.')

  // The secret check comes before git: with no git at all, still 403.
  sb.noGit()
  await expect(repo, '.env', 403, 'private_file', 'That file holds credentials; it stays on the server.')
  await expect(repo, 'a.txt', 500, 'git_broke', 'Could not read the changes.')

  // Nothing was ever diffed for a refusal.
  assert.ok(!sb.log().some((e) => e.argv.includes('diff')))
})

test('the machine word comes from the host', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const e = await refusal(openChanges({ ...host, machine: 'Mac' }).diffOf(repo, '.env'))
  assert.equal(e.message, 'That file holds credentials; it stays on the Mac.')
})

test('no refusal message holds the file contents', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  symlinkSync('../outside.txt', path.join(repo, 'lnk.txt'))
  const { diffOf } = openChanges(host)
  const tries: [string, string][] = [
    [repo, '.env'], [repo, '../outside.txt'], [repo, 'lnk.txt'], [repo, 'sub/c.txt'], [repo, '/etc/hostname'],
    [sb.path('outside.txt'), 'x'], [sb.path('nope'), '.env'],
  ]
  for (const [cwd, rel] of tries) {
    const e = await refusal(diffOf(cwd, rel))
    for (const secret of [SECRET_TEXT, OUTSIDE_TEXT, 'committed and unchanged']) {
      assert.ok(!e.message.includes(secret), `${rel}: ${e.message}`)
      assert.ok(!String(e.stack).includes(secret))
      assert.ok(!JSON.stringify(e).includes(secret))
    }
  }
})

test('a diff over MAX_DIFF is cut at a whole line and truncated', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  const head = 'diff --git a/huge.txt b/huge.txt\n--- a/huge.txt\n+++ b/huge.txt\n@@ -1 +1,9000 @@\n'
  const line = '+' + 'é'.repeat(20) + 'abc\n' // multibyte, 45 bytes: never a cut inside a character
  sb.scenario({
    top: repo, head: HEAD, branch: 'main', status: [[' M', 'huge.txt'], [' M', 'fits.txt']],
    diffs: {
      'huge.txt': { head, line, repeat: 9000 },
      'fits.txt': 'x'.repeat(PATCH_CAP - 1) + '\n',
    },
  })
  sb.write('repo/huge.txt', 'x\n')
  sb.write('repo/fits.txt', 'x\n')
  const { diffOf } = openChanges(host)
  const d = await diffOf(repo, 'huge.txt')
  assert.equal(d.cutShort, true)
  const bytes = Buffer.byteLength(d.patch)
  assert.ok(bytes <= PATCH_CAP, `${bytes}`)
  assert.ok(bytes > PATCH_CAP - Buffer.byteLength(line))
  assert.ok(d.patch.endsWith('\n'))
  assert.ok(d.patch.startsWith(head))
  assert.equal((d.patch.length - head.length) % line.length, 0, 'only whole lines')
  assert.ok(!d.patch.includes('�'))

  const f = await diffOf(repo, 'fits.txt')
  assert.equal(f.cutShort, false)
  assert.equal(Buffer.byteLength(f.patch), PATCH_CAP)
})

test('an untracked file over the limit is cut as well', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.write('repo/long.txt', 'line of text\n'.repeat(30000))
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status: [['??', 'long.txt']] })
  const d = await openChanges(host).diffOf(repo, 'long.txt')
  assert.equal(d.cutShort, true)
  assert.ok(Buffer.byteLength(d.patch) <= PATCH_CAP)
  assert.ok(d.patch.endsWith('+line of text\n'))
})

test('a deleted file inside a deleted folder is judged by the nearest real folder', async () => {
  sb = new Sandbox()
  const repo = recordedRepo(sb)
  rmSync(path.join(repo, 'sub'), { recursive: true })
  sb.scenario({ top: repo, head: HEAD, branch: 'main', status: [[' D', 'sub/b.txt']], diffs: { 'sub/b.txt': '-b\n' } })
  const d = await openChanges(host).diffOf(repo, 'sub/b.txt')
  assert.equal(d.patch, '-b\n')
})
