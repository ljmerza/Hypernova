// Every Claude Code program here is a fake shell script in the test's own temporary folder. A child's CLAUDE_BIN
// always points into that folder, its HOME is a fresh folder whose .bash_profile sets PATH to the test's own bin
// folder, and a test that would fall through to the system-wide places skips when one of them holds a claude.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync, symlinkSync, unlinkSync, utimesSync } from 'node:fs'
import { join } from 'node:path'
import { withSandbox, systemClaudePresent } from './helpers.ts'

const present = systemClaudePresent()
const needsNoSystemClaude = present ? `a claude exists at ${present}; this test must not fall through to it` : false
const LATER = `const realNow = Date.now; const later = (ms) => { Date.now = () => realNow() + ms }`

test('findClaude: CLAUDE_BIN when that file exists', () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, '2.1.300 (Claude Code)')
    s.fakeClaude(join(s.home, '.local', 'bin', 'claude'), 'candidate')
    assert.equal(s.run(`return u.locateClaude()`), s.fake)
    assert.equal(s.runs(), 0, 'finding runs nothing')
  }))

test('findClaude: a missing CLAUDE_BIN falls through to the candidates', () =>
  withSandbox((s) => {
    const candidate = s.fakeClaude(join(s.home, '.local', 'bin', 'claude'), 'candidate')
    s.fakeClaude(join(s.bin, 'claude'), 'on PATH')
    assert.equal(s.run(`return u.locateClaude()`), candidate)
    assert.equal(s.run(`return u.locateClaude()`, { env: { CLAUDE_BIN: undefined } }), candidate, 'unset too')
    assert.equal(s.run(`return u.locateClaude()`, { env: { CLAUDE_BIN: '' } }), candidate, 'empty too')
  }))

test('findClaude: a candidate from the nvm folders of the home', { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    const nvm = s.fakeClaude(join(s.home, '.nvm', 'versions', 'node', 'v24.1.0', 'bin', 'claude'), 'nvm')
    assert.equal(s.run(`return u.locateClaude()`), nvm)
  }))

test("findClaude: the login shell's answer when no candidate exists", { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    const onPath = s.fakeClaude(join(s.bin, 'claude'), 'on PATH')
    assert.equal(s.run(`return u.locateClaude()`), onPath)
    assert.equal(s.runs(), 0)
  }))

test('findClaude: null when nothing is found', { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    assert.equal(s.run(`return u.locateClaude()`), null)
  }))

test("claudeCached: doesn't look again within a minute; forgetClaudeVersion and a minute later do", { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, '2.1.300 (Claude Code)')
    const r = s.run<unknown[]>(`
      ${LATER}
      const out = [u.knownClaude()]
      fs.rmSync(process.env.CLAUDE_BIN)
      out.push(u.knownClaude())
      later(59_000); out.push(u.knownClaude())
      u.forgetClaudeVersion()
      out.push(u.knownClaude())
      // a null answer is kept for the minute too
      fs.writeFileSync(process.env.CLAUDE_BIN, '#!/bin/sh\\necho 9.9.9\\n', { mode: 0o755 })
      out.push(u.knownClaude())
      later(59_000 + 59_000); out.push(u.knownClaude())
      later(59_000 + 59_000 + 61_000); out.push(u.knownClaude())
      return out
    `)
    assert.deepEqual(r, [s.fake, s.fake, s.fake, null, null, null, s.fake])
    assert.equal(s.runs(), 0)
  }))

test('claudeCached: looks again when the last look was more than 60 seconds ago', { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, '2.1.300 (Claude Code)')
    const r = s.run<unknown[]>(`
      ${LATER}
      const out = [u.knownClaude()]
      fs.rmSync(process.env.CLAUDE_BIN)
      later(61_000)
      out.push(u.knownClaude())
      return out
    `)
    assert.deepEqual(r, [s.fake, null])
  }))

test('claudeVersion: the first word of the output, run once, again after forgetClaudeVersion', () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, '  2.1.300 (Claude Code)  ')
    const r = s.run<unknown[]>(`
      const out = [u.claudeRelease(), u.claudeRelease(), u.claudeRelease()]
      out.push(fs.readFileSync(${JSON.stringify(s.counter)}, 'utf8').trim().split('\\n').length)
      u.forgetClaudeVersion()
      out.push(u.claudeRelease())
      return out
    `)
    assert.deepEqual(r, ['2.1.300', '2.1.300', '2.1.300', 1, '2.1.300'])
    assert.equal(s.runs(), 2)
  }))

test('claudeVersion: null with no program', { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    assert.equal(s.run(`return u.claudeRelease()`), null)
    assert.equal(s.runs(), 0)
  }))

test('claudeVersion: a failed run gives null and is tried again on the next call', () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, '2.1.300 (Claude Code)', { exitCode: 3 })
    const ok = JSON.stringify(`#!/bin/sh\necho run >> '${s.counter}'\necho '2.1.301 (Claude Code)'\n`)
    const r = s.run<unknown[]>(`
      const out = [u.claudeRelease(), u.claudeRelease()]
      fs.writeFileSync(process.env.CLAUDE_BIN, ${ok}, { mode: 0o755 })
      out.push(u.claudeRelease(), u.claudeRelease())
      return out
    `)
    assert.deepEqual(r, [null, null, '2.1.301', '2.1.301'])
    assert.equal(s.runs(), 3)
  }))

test('installedClaudeVersion: from a real file named 2.1.312 behind a symbolic link, nothing run', () =>
  withSandbox((s) => {
    const real = s.fakeClaude(join(s.root, 'share', 'claude', 'versions', '2.1.312'), 'claude 9.9.9')
    mkdirSync(join(s.root, 'fake'), { recursive: true })
    symlinkSync(real, s.fake)
    assert.deepEqual(s.run(`return [u.installedClaudeVersion(), u.installedClaudeVersion()]`), ['2.1.312', '2.1.312'])
    assert.equal(s.runs(), 0)
  }))

test('installedClaudeVersion: from --version otherwise, once per install; a new time or real path works it out again', () =>
  withSandbox((s) => {
    const a = s.fakeClaude(join(s.root, 'installs', 'a', 'claude.js'), 'claude 2.1.400 x')
    const b = s.fakeClaude(join(s.root, 'installs', 'b', 'claude.js'), 'Claude Code v2.2.0-beta (build 7.8.9)')
    mkdirSync(join(s.root, 'fake'), { recursive: true })
    symlinkSync(a, s.fake)
    const r = s.run<unknown[]>(`
      const counter = () => fs.readFileSync(${JSON.stringify(s.counter)}, 'utf8').trim().split('\\n').length
      const out = [u.installedClaudeVersion(), u.installedClaudeVersion(), counter()]
      const later = new Date(Date.now() + 3_600_000)
      fs.utimesSync(${JSON.stringify(a)}, later, later) // a new modification time: an update in place
      out.push(u.installedClaudeVersion(), counter(), u.installedClaudeVersion(), counter())
      fs.unlinkSync(process.env.CLAUDE_BIN); fs.symlinkSync(${JSON.stringify(b)}, process.env.CLAUDE_BIN) // a new real path
      out.push(u.installedClaudeVersion(), counter(), u.installedClaudeVersion(), counter())
      return out
    `)
    assert.deepEqual(r, ['2.1.400', '2.1.400', 1, '2.1.400', 2, '2.1.400', 2, '2.2.0', 3, '2.2.0', 3])
  }))

test('installedClaudeVersion: null for output with no version (kept), a failed run, and no program', { skip: needsNoSystemClaude }, () =>
  withSandbox((s) => {
    s.fakeClaude(s.fake, 'no version here 2.1')
    assert.deepEqual(s.run(`return [u.installedClaudeVersion(), u.installedClaudeVersion()]`), [null, null])
    assert.equal(s.runs(), 1, 'a null is kept like any answer')
    s.fakeClaude(s.fake, '2.1.500', { exitCode: 1 })
    utimesSync(s.fake, new Date(), new Date(Date.now() + 7_200_000))
    assert.equal(s.run(`return u.installedClaudeVersion()`), null, 'a failed run')
    unlinkSync(s.fake)
    assert.equal(s.run(`return u.installedClaudeVersion()`), null, 'no program')
  }))

test('installedClaudeVersion: a plain file named like a version is the answer too', () =>
  withSandbox((s) => {
    rmSync(join(s.root, 'fake'), { recursive: true, force: true })
    const plain = s.fakeClaude(join(s.root, 'v', '10.20.30'), 'claude 1.1.1')
    assert.equal(s.run(`return u.installedClaudeVersion()`, { env: { CLAUDE_BIN: plain } }), '10.20.30')
    assert.equal(s.runs(), 0)
  }))

test('outdatedClaude: older by patch, minor, major; equal; newer; unparsable; non-string runs; null installed; trimmed', () =>
  withSandbox((s) => {
    const r = s.run<unknown[]>(`return [
      u.outdatedClaude('2.1.311', '2.1.312'),
      u.outdatedClaude('2.0.999', '2.1.0'),
      u.outdatedClaude('1.99.99', '2.0.0'),
      u.outdatedClaude('2.1.312', '2.1.312'),
      u.outdatedClaude('2.1.313', '2.1.312'),
      u.outdatedClaude('3.0.0', '2.9.9'),
      u.outdatedClaude('2.1', '2.1.312'),
      u.outdatedClaude('v2.1.0', '2.1.312'),
      u.outdatedClaude('2.1.0', 'latest'),
      u.outdatedClaude(2.1, '2.1.312'),
      u.outdatedClaude(undefined, '2.1.312'),
      u.outdatedClaude({ v: '1.0.0' }, '2.1.312'),
      u.outdatedClaude('2.1.0', null),
      u.outdatedClaude('  2.1.9-beta  ', '2.1.10'),
      u.outdatedClaude('2.1.9', '2.1.10 (Claude Code)'),
      u.outdatedClaude('2.1.10-beta', '2.1.10'),
    ]`)
    assert.deepEqual(r, [
      { runs: '2.1.311', installed: '2.1.312' },
      { runs: '2.0.999', installed: '2.1.0' },
      { runs: '1.99.99', installed: '2.0.0' },
      null, // undefined, through JSON
      null,
      null,
      null,
      null,
      null,
      null,
      null,
      null,
      null,
      { runs: '2.1.9-beta', installed: '2.1.10' },
      { runs: '2.1.9', installed: '2.1.10 (Claude Code)' },
      null,
    ])
    const undef = s.run<boolean[]>(`return [u.outdatedClaude('2.1.312', '2.1.312') === undefined, u.outdatedClaude(1, '1.0.0') === undefined, u.outdatedClaude('1.0.0', null) === undefined]`)
    assert.deepEqual(undef, [true, true, true])
  }))
