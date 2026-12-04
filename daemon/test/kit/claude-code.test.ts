// C rows (the stand-in `claude` program) and P rows (Claude Code's folder). The only programs run here are the
// stand-ins this file wrote, and Node programs of its own.
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { test } from 'node:test'
import { standInClaude, throwaway, trustFolders, useProvider } from '../helpers/kit.ts'
import { childEnv, run } from './fixtures/child.ts'

const place = await throwaway('kit-claude-', { clean: true, quiet: true })
const runScript = (file: string, args: string[], env = childEnv()) => run(file, args, { node: false, cwd: place.dir, env })
const modeOf = (file: string): number => statSync(file).mode & 0o777

// A Node program for `runs`: says what it got.
const echo = place.at('programs', 'echo.mjs')
mkdirSync(place.at('programs'))
writeFileSync(echo, 'console.log(JSON.stringify({ args: process.argv.slice(2), node: process.execPath, pid: process.pid, cwd: process.cwd() }))\n')

test('C1, C4, C5: by default a shell script at claude-bin that prints the version line, whatever its arguments', async () => {
  delete process.env.CLAUDE_BIN
  const file = standInClaude(place)
  assert.equal(file, place.at('claude-bin'))
  assert.equal(process.env.CLAUDE_BIN, file)
  assert.ok(readFileSync(file, 'utf8').startsWith('#!/bin/sh\n'))
  assert.equal(modeOf(file), 0o755)
  for (const args of [[], ['--version'], ['-p', 'say hi', '--output-format', 'json'], ["it's", '$(nothing)']]) {
    const ran = await runScript(file, args)
    assert.deepEqual([ran.code, ran.stdout, ran.stderr], [0, '9.9.9 (Claude Code)\n', ''], args.join(' '))
  }
})

test('C1: the version is the one given, quoted safely', async () => {
  const file = standInClaude(place, { version: "2.0.1 it's $HOME `x`", bin: false })
  const ran = await runScript(file, ['anything'])
  assert.equal(ran.stdout, "2.0.1 it's $HOME `x` (Claude Code)\n")
})

test('C2: script is the file’s whole text, exactly', async () => {
  const text = '#!/bin/sh\necho "from my script: $1"\nexit 7\n'
  const file = standInClaude(place, { script: text, name: 'mine/claude' })
  assert.equal(readFileSync(file, 'utf8'), text)
  const ran = await runScript(file, ['one'])
  assert.deepEqual([ran.code, ran.stdout], [7, 'from my script: one\n'])
})

test('C3: runs: --version prints the version line; anything else is the program on this Node, arguments unchanged', async () => {
  const file = standInClaude(place, { runs: echo, version: '1.2.3', name: 'runs/claude' })
  const version = await runScript(file, ['--version', 'extra'])
  assert.deepEqual([version.code, version.stdout], [0, '1.2.3 (Claude Code)\n'])

  const args = ['-p', 'two words', '--version', "it's", '$HOME', '"quoted"', '', 'ü✓']
  // PATH names a folder with no Node in it: the Node is found by its absolute path.
  const ran = await runScript(file, args, childEnv({ PATH: place.at('programs') }))
  assert.equal(ran.code, 0, ran.stderr)
  const said = JSON.parse(ran.stdout)
  assert.deepEqual(said.args, args)
  assert.equal(said.node, process.execPath)
  assert.equal(said.cwd, place.dir)
})

test('C3: the script replaces itself with the program (same process)', async () => {
  const file = standInClaude(place, { runs: echo, name: 'runs/claude' })
  const child = spawn(file, ['x'], { cwd: place.dir, env: childEnv(), stdio: ['ignore', 'pipe', 'inherit'] })
  let out = ''
  child.stdout.setEncoding('utf8').on('data', (part: string) => (out += part))
  const code = await new Promise((done) => child.on('close', done))
  assert.equal(code, 0)
  assert.equal(JSON.parse(out).pid, child.pid)
})

test('C4: name may be a nested sub-path or an absolute path; parents are made; the mode is 755', () => {
  const nested = standInClaude(place, { name: 'deep/er/still/claude', bin: false })
  assert.equal(nested, place.at('deep', 'er', 'still', 'claude'))
  assert.equal(modeOf(nested), 0o755)
  const absolute = place.at('abs', 'where', 'claude')
  assert.equal(standInClaude(place, { name: absolute, bin: false }), absolute)
  assert.ok(existsSync(absolute))
  assert.equal(modeOf(absolute), 0o755)
})

test('C4: writing over an existing file replaces it', async () => {
  const file = place.at('over', 'claude')
  mkdirSync(place.at('over'))
  writeFileSync(file, 'old text that is longer than the new script will be, by quite a lot of characters indeed\n'.repeat(5))
  chmodSync(file, 0o600)
  standInClaude(place, { name: 'over/claude', script: '#!/bin/sh\necho new\n', bin: false })
  assert.equal(readFileSync(file, 'utf8'), '#!/bin/sh\necho new\n')
  assert.equal(modeOf(file), 0o755)
  assert.equal((await runScript(file, [])).stdout, 'new\n')
})

test('C5: CLAUDE_BIN is set to the file unless bin is false', () => {
  const first = standInClaude(place, { name: 'bin-a' })
  assert.equal(process.env.CLAUDE_BIN, first)
  standInClaude(place, { name: 'bin-b', bin: false })
  assert.equal(process.env.CLAUDE_BIN, first)
})

test('P1: trustFolders writes .claude.json: onboarding done, each folder trusted and onboarded', () => {
  const claude = place.at('p1', 'made', 'here')
  const folders = [place.at('work one'), '/somewhere/else']
  trustFolders(claude, folders)
  assert.deepEqual(JSON.parse(readFileSync(join(claude, '.claude.json'), 'utf8')), {
    hasCompletedOnboarding: true,
    projects: {
      [folders[0]]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true },
      '/somewhere/else': { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true },
    },
  })
})

test('P1: onboarded false leaves the folders’ own onboarding out; no folders leaves projects out; the file is replaced', () => {
  const claude = place.claude!
  writeFileSync(join(claude, '.claude.json'), JSON.stringify({ old: true, projects: { '/old': {} } }))
  trustFolders(claude, ['/a'], { onboarded: false })
  assert.deepEqual(JSON.parse(readFileSync(join(claude, '.claude.json'), 'utf8')), {
    hasCompletedOnboarding: true,
    projects: { '/a': { hasTrustDialogAccepted: true } },
  })
  trustFolders(claude, [])
  assert.deepEqual(JSON.parse(readFileSync(join(claude, '.claude.json'), 'utf8')), { hasCompletedOnboarding: true })
})

test('P2: useProvider writes settings.json with the scripted provider, then every key of more', () => {
  const claude = place.at('p2', 'claude')
  useProvider(claude, 'http://127.0.0.1:1234/scripted')
  assert.deepEqual(JSON.parse(readFileSync(join(claude, 'settings.json'), 'utf8')), {
    env: { ANTHROPIC_BASE_URL: 'http://127.0.0.1:1234/scripted', ANTHROPIC_AUTH_TOKEN: 'sk-fake' },
  })
  useProvider(claude, 'http://127.0.0.1:5678', { model: 'some-model', permissions: { allow: ['Bash(ls)'] }, n: 3 })
  assert.deepEqual(JSON.parse(readFileSync(join(claude, 'settings.json'), 'utf8')), {
    env: { ANTHROPIC_BASE_URL: 'http://127.0.0.1:5678', ANTHROPIC_AUTH_TOKEN: 'sk-fake' },
    model: 'some-model',
    permissions: { allow: ['Bash(ls)'] },
    n: 3,
  })
})
