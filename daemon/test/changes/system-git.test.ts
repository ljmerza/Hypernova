// CHANGE-1: a machine may have a real, working git on its PATH. A test that wants "no git at all" must
// make that so itself, and no test may ever reach the system's git.
import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import path from 'node:path'
import { openChanges } from '../../src/changes/changes.ts'
import { Sandbox, host, recordedRepo } from './helpers.ts'

let sb: Sandbox | undefined
let sys: Sandbox | undefined
afterEach(() => {
  // Inner first: it puts back the PATH with the "system" git on it, then the outer puts back the real one.
  sb?.dispose(); sb = undefined
  sys?.dispose(); sys = undefined
})

test('"git cannot run at all" holds even with a working git after the test’s own folders on PATH', async () => {
  // A second stand-in named git, as a real git answers outside a repository: exit 128, nothing on
  // standard output (an empty scenario has no repository at all). It sits on the PATH the test
  // starts with, the way a system git would.
  sys = new Sandbox()
  const systemBin = sys.bin
  process.env.PATH = [systemBin, process.env.PATH ?? ''].join(path.delimiter)

  sb = new Sandbox()
  const repo = recordedRepo(sb)
  sb.write('plain/x.txt', 'x\n')
  const { diffOf, changesOf } = openChanges(host)

  // The test's own stand-in answers first.
  assert.equal((await changesOf(repo, [])).isRepo, true)

  sb.noGit()
  assert.ok(!(process.env.PATH ?? '').split(path.delimiter).includes(systemBin), 'the system git is not on PATH')
  await assert.rejects(diffOf(repo, 'a.txt'), { status: 500, code: 'git_broke', message: 'Could not read the changes.' })
  await assert.rejects(diffOf(sb.path('plain'), 'x.txt'), { status: 500, code: 'git_broke' })
  assert.equal((await changesOf(repo, [])).isRepo, false)

  // The system's git was never reached, by anything.
  assert.deepEqual(sys.log(), [])
})

test('the sandbox never puts the PATH it started with on PATH', async () => {
  sys = new Sandbox()
  process.env.PATH = [sys.bin, process.env.PATH ?? ''].join(path.delimiter)
  sb = new Sandbox()
  const other = sb.makeBin('other-bin')
  for (const p of [process.env.PATH, (sb.usePath(other), process.env.PATH)]) {
    assert.ok(!(p ?? '').split(path.delimiter).includes(sys.bin), `system git reachable through ${p}`)
  }
})
