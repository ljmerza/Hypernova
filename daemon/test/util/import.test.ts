import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, copyFileSync, mkdirSync, writeFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { withSandbox, NODE_DIR, WORK } from './helpers.ts'

const CONSTS = `return { HOME: u.HOME, SUPPORT: u.STATE_DIR, LOGS: u.JOURNAL_DIR, CLAUDE_DIR: u.CLAUDE_DIR, API_PORT: u.LOOPBACK_PORT,
  LOCAL_PORT: u.CLI_PORT, PROTOCOL: u.MCP_REVISION, LOG_MAX_BYTES: u.LOG_CAP_BYTES, VERSION: u.APP_RELEASE, PATH: process.env.PATH }`

const mode = (p: string): number => statSync(p).mode & 0o777

test('import: constants with defaults, folders 0700 and log file 0600', () =>
  withSandbox((s) => {
    const r = s.run<Record<string, unknown>>(CONSTS, { env: { CLAUDE_CONFIG_DIR: undefined } })
    assert.equal(r.HOME, s.home)
    assert.equal(r.SUPPORT, s.support)
    assert.equal(r.LOGS, s.logs)
    assert.equal(r.CLAUDE_DIR, join(s.home, '.claude'))
    assert.equal(r.API_PORT, 47321)
    assert.equal(r.LOCAL_PORT, 47322)
    assert.equal(r.PROTOCOL, 1)
    assert.equal(r.LOG_MAX_BYTES, 5 * 1024 * 1024)
    assert.equal(mode(s.support), 0o700)
    assert.equal(mode(s.logs), 0o700)
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
    assert.equal(statSync(join(s.logs, 'daemon.log')).size, 0)
  }))

test('import: CLAUDE_CONFIG_DIR and the port variables win', () =>
  withSandbox((s) => {
    const r = s.run<Record<string, unknown>>(CONSTS, { env: { HYPERNOVA_API_PORT: '5001', HYPERNOVA_LOCAL_PORT: '5002' } })
    assert.equal(r.CLAUDE_DIR, s.claudeDir)
    assert.equal(r.API_PORT, 5001)
    assert.equal(r.LOCAL_PORT, 5002)
  }))

test('import: SUPPORT and LOGS follow XDG when the HYPERNOVA variables are absent (Linux)', { skip: process.platform === 'darwin' }, () =>
  withSandbox((s) => {
    const r = s.run<Record<string, unknown>>(CONSTS, { env: { HYPERNOVA_SUPPORT: undefined, HYPERNOVA_LOGS: undefined } })
    assert.equal(r.SUPPORT, join(s.home, '.local', 'share', 'hypernova'))
    assert.equal(r.LOGS, join(s.home, '.local', 'state', 'hypernova', 'logs'))
    assert.equal(mode(join(s.home, '.local', 'state', 'hypernova', 'logs')), 0o700)
  }))

test('import: a log folder and log file that existed with looser modes are tightened', () =>
  withSandbox((s) => {
    mkdirSync(s.logs, { recursive: true })
    chmodSync(s.logs, 0o755)
    writeFileSync(join(s.logs, 'daemon.log'), 'old line\n')
    chmodSync(join(s.logs, 'daemon.log'), 0o644)
    mkdirSync(s.support, { recursive: true })
    chmodSync(s.support, 0o755)
    s.run('return null')
    assert.equal(mode(s.logs), 0o700)
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
    assert.equal(mode(s.support), 0o755, 'an existing support folder keeps its mode')
  }))

test('import: a log folder that existed with a looser mode gets a 0600 log file', () =>
  withSandbox((s) => {
    mkdirSync(s.logs, { recursive: true })
    chmodSync(s.logs, 0o777)
    s.run('return null')
    assert.equal(mode(s.logs), 0o700)
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
  }))

test('import: folders are 0700 even under a permissive umask', () =>
  withSandbox((s) => {
    // The child sets its umask to 0 before importing, so only the module's own modes apply.
    s.run('return null', { pre: 'process.umask(0)' })
    assert.equal(mode(s.support), 0o700)
    assert.equal(mode(s.logs), 0o700)
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
  }))

test('program path: the node folder is added at the end when missing', () =>
  withSandbox((s) => {
    const r = s.run<Record<string, string>>(CONSTS, { env: { PATH: `${s.bin}::/nowhere` } })
    const parts = r.PATH!.split(':')
    assert.equal(parts.at(-1), NODE_DIR)
    assert.deepEqual(
      parts.filter((p) => p !== ''),
      [s.bin, '/nowhere', NODE_DIR],
    )
  }))

test('program path: PATH unchanged when the node folder is already on it', () =>
  withSandbox((s) => {
    const path = `${NODE_DIR}:${s.bin}::/nowhere`
    const r = s.run<Record<string, string>>(CONSTS, { env: { PATH: path } })
    assert.equal(r.PATH, path)
  }))

/** Copies util.ts and platform.ts into <tmp>/src/ so the package file above it is the test's own. */
const copied = (root: string): string => {
  mkdirSync(join(root, 'src'), { recursive: true })
  copyFileSync(join(WORK, 'util.ts'), join(root, 'src', 'util.ts'))
  copyFileSync(join(WORK, 'platform.ts'), join(root, 'src', 'platform.ts'))
  // Node reads the nearest package.json to load a module; this one keeps a broken <root>/package.json out of
  // module loading, while util.ts still reads <root>/package.json (the folder above its own) for VERSION.
  writeFileSync(join(root, 'src', 'package.json'), '{"type":"module"}\n')
  return join(root, 'src', 'util.ts')
}

test('VERSION: from the package file above the module folder', () =>
  withSandbox((s) => {
    const util = copied(s.root)
    writeFileSync(join(s.root, 'package.json'), JSON.stringify({ name: 'x', version: '3.4.5-rc.1' }))
    assert.equal(s.run('return u.APP_RELEASE', { util }), '3.4.5-rc.1')
  }))

test("VERSION: '0.0.0' when the package file is missing, not JSON, or its version is absent, empty or not a string", () =>
  withSandbox((s) => {
    const util = copied(s.root)
    const pkg = join(s.root, 'package.json')
    assert.equal(s.run('return u.APP_RELEASE', { util }), '0.0.0', 'missing')
    for (const [what, content] of [
      ['not JSON', '{ nope'],
      ['no version', '{"name":"x"}'],
      ['empty version', '{"version":""}'],
      ['number version', '{"version":3}'],
      ['null JSON', 'null'],
    ] as const) {
      writeFileSync(pkg, content)
      assert.equal(s.run('return u.APP_RELEASE', { util }), '0.0.0', what)
    }
  }))
