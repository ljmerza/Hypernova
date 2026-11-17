import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, statSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fakeCodexBin } from '../fake-codex/server.ts'

function scratch(): string {
  return mkdtempSync(join(tmpdir(), 'fake-codex-bin-'))
}

test('fakeCodexBin writes an executable sh script and returns its path', (t) => {
  const dir = scratch()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = join(dir, 'codex')
  assert.equal(fakeCodexBin(path), path)
  assert.equal(statSync(path).mode & 0o777, 0o755)
  assert.ok(readFileSync(path, 'utf8').startsWith('#!/bin/sh\n'))
})

test('--version prints the default version', (t) => {
  const dir = scratch()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = fakeCodexBin(join(dir, 'codex'))
  assert.equal(execFileSync(path, ['--version'], { encoding: 'utf8' }), 'codex-cli 0.163.0\n')
})

test('--version prints a given version, quoted safely', (t) => {
  const dir = scratch()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = fakeCodexBin(join(dir, 'codex'), '1.2.3-beta')
  assert.equal(execFileSync(path, ['--version'], { encoding: 'utf8' }), 'codex-cli 1.2.3-beta\n')
  const odd = fakeCodexBin(join(dir, 'codex2'), "9'$x`y`")
  assert.equal(execFileSync(odd, ['--version'], { encoding: 'utf8' }), "codex-cli 9'$x`y`\n")
})

test('any other run prints nothing and exits 0', (t) => {
  const dir = scratch()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = fakeCodexBin(join(dir, 'codex'))
  for (const args of [[], ['app-server'], ['app-server', '--listen', 'x'], ['help', '--version']]) {
    // execFileSync throws on a non-zero exit, so returning at all proves exit 0.
    const out = execFileSync(path, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
    assert.equal(out, '', `args ${JSON.stringify(args)}`)
  }
})
