// `hypernova isolated token --setup` (daemon/src/iso/token-setup.ts; docs/LINUX.md, "The commands"): `claude
// setup-token` in a pseudo-terminal of the command's own, relayed both ways, the token read off its screen and stored
// 0600 as `hypernova isolated token` stores it, with the relayed screen showing it cut short. The `claude` here is a
// stand-in (fixtures/fake-claude-setup-token.mjs): the opening screen is Claude Code 2.1.340's, recorded with no
// network; the token screen is built from the binary's strings, since seeing the real one takes a real sign-in.
// The command needs a real terminal, so it runs in one here (node-pty, as in hn-cli.test.ts).
import { test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { chmodSync, existsSync, mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import pty from 'node-pty'
import { throwaway } from '../helpers/kit.ts'

// Isolated sessions run on a Linux server only (iso/here.ts, iso/here.test.ts): elsewhere these are skipped.
const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const test = (name: string, fn: () => void | Promise<void>) => anyTest(name, { skip: LINUX_ONLY }, fn)

const place = await throwaway('iso-token-setup-', { real: false, quiet: true, made: ['home', 'tmp', 'support', 'logs', 'given'] })
const CLI = join(import.meta.dirname, '..', '..', 'src', 'cli', 'hypernova.ts')
const HN = join(import.meta.dirname, '..', '..', 'src', 'termkeep', 'hn.ts')
const FAKE = join(import.meta.dirname, '..', 'fixtures', 'fake-claude-setup-token.mjs')
const TOKEN_FILE = join(place.support, 'iso', 'token')
const SHOWN = 17

// The stand-in `claude`: a script that runs the fake with this Node. Kept with the token it prints outside the folders
// the leak checks read, since it is the stand-in's own copy and not the command's.
const bin = place.at('given', 'claude')
writeFileSync(bin, `#!/bin/sh\nexec '${process.execPath}' '${FAKE}' "$@"\n`)
chmodSync(bin, 0o755)

/** A token of the shape Claude Code's own secret rule gives its OAuth tokens: `sk-ant-oat01-` and 95 more. */
function freshToken(): string {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'
  const tail = [...randomBytes(93)].map((b) => chars[b % 64]).join('')
  return `sk-ant-oat01-${tail}AA`
}

function env(mode: string, tokenFile: string): Record<string, string> {
  return {
    PATH: process.env.PATH!,
    HOME: place.home,
    HYPERNOVA_SUPPORT: place.support,
    HYPERNOVA_LOGS: place.logs,
    TMPDIR: place.tmp!,
    CLAUDE_BIN: bin,
    FAKE_SETUP: mode,
    FAKE_TOKEN_FILE: tokenFile,
    TERM: 'xterm-256color',
    LANG: 'en_US.UTF-8',
  }
}

/** The command in a terminal [cols] wide: everything it draws, what to type, and its exit. */
function run(mode: string, tokenFile: string, cols = 100, cmd: string[] = [CLI, 'isolated', 'token', '--setup']) {
  const p = pty.spawn(process.execPath, cmd, { name: 'xterm-256color', cols, rows: 30, cwd: place.home, env: env(mode, tokenFile) })
  let screen = ''
  let exit: number | null = null
  p.onData((d) => (screen += d))
  p.onExit(({ exitCode }) => (exit = exitCode))
  return { p, screen: () => screen, exit: () => exit }
}

async function until(what: string, cond: () => boolean, ms = 15_000): Promise<void> {
  const t0 = Date.now()
  while (!cond()) {
    if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}`)
    await new Promise((r) => setTimeout(r, 20))
  }
}

/** Every file under [dir] holding [secret]. */
function filesHolding(dir: string, secret: string): string[] {
  const found: string[] = []
  if (!existsSync(dir)) return found
  for (const e of readdirSync(dir, { withFileTypes: true, recursive: true })) {
    if (!e.isFile()) continue
    const f = join(e.parentPath, e.name)
    if (readFileSync(f).includes(secret)) found.push(f)
  }
  return found
}

/** Every process of this user whose arguments or environment hold [secret]. */
function processesHolding(secret: string): string[] {
  const found: string[] = []
  for (const pid of readdirSync('/proc').filter((n) => /^\d+$/.test(n))) {
    for (const part of ['cmdline', 'environ']) {
      try {
        if (readFileSync(`/proc/${pid}/${part}`).includes(secret)) found.push(`${pid}/${part}`)
      } catch {}
    }
  }
  return found
}

/** No 8 characters in a row of the token's hidden part anywhere in [text]. */
function noneOfTheHiddenPart(text: string, token: string): void {
  for (let i = SHOWN; i + 8 <= token.length; i++) assert.ok(!text.includes(token.slice(i, i + 8)), `the screen shows ${i}..${i + 8} of the token`)
}

const freshFile = (token: string): string => {
  const f = place.at('given', `token-${randomBytes(4).toString('hex')}`)
  writeFileSync(f, token)
  return f
}

const forget = () => {
  try {
    readdirSync(join(place.support, 'iso')).forEach((n) => n === 'token' && writeFileSync(TOKEN_FILE, ''))
  } catch {}
}

for (const cols of [100, 60]) {
  test(`--setup relays setup-token, stores the token 0600 and shows it cut short (${cols} columns)`, async () => {
    forget()
    const token = freshToken()
    const r = run('ok', freshFile(token), cols)
    await until('the code prompt', () => r.screen().includes('Paste'))
    r.p.write('a-code#a-state\r')
    await until('the token screen', () => r.screen().includes('Store'))
    // While the stand-in still shows it: no process's arguments or environment hold it.
    assert.deepEqual(processesHolding(token), [])
    await until('the end', () => r.exit() !== null)
    assert.equal(r.exit(), 0, r.screen())
    assert.ok(r.screen().includes('Stored. Isolated sessions will use it.'))
    assert.ok(!r.screen().includes(token), 'the whole token reached the screen')
    noneOfTheHiddenPart(r.screen(), token)
    assert.ok(r.screen().includes(`${token.slice(0, SHOWN)}…`), 'the token is shown cut short')
    assert.equal(statSync(TOKEN_FILE).mode & 0o777, 0o600)
    assert.deepEqual(JSON.parse(readFileSync(TOKEN_FILE, 'utf8')), { name: 'CLAUDE_CODE_OAUTH_TOKEN', value: token })
    for (const dir of [place.support, place.logs, place.home, place.tmp!]) {
      assert.deepEqual(filesHolding(dir, token), dir === place.support ? [TOKEN_FILE] : [], `files under ${dir}`)
    }
  })
}

for (const [name, mode, keys] of [
  ['cancelled at the code prompt', 'ok', ['\x03', '\x03']],
  ['a sign-in that failed, then cancelled', 'fail', ['a-code#a-state\r', '\x03', '\x03']],
  ['a screen it does not recognise', 'odd', ['a-code#a-state\r']],
] as const) {
  test(`--setup stores nothing and says the two-step way: ${name}`, async () => {
    forget()
    const before = existsSync(TOKEN_FILE) ? readFileSync(TOKEN_FILE, 'utf8') : null
    const token = freshToken()
    const r = run(mode, freshFile(token))
    await until('the code prompt', () => r.screen().includes('Paste'))
    for (const k of keys) {
      r.p.write(k)
      await new Promise((res) => setTimeout(res, mode === 'fail' && k.endsWith('\r') ? 600 : 150))
    }
    await until('the end', () => r.exit() !== null)
    assert.notEqual(r.exit(), 0, r.screen())
    assert.equal(existsSync(TOKEN_FILE) ? readFileSync(TOKEN_FILE, 'utf8') : null, before, 'nothing was stored')
    assert.ok(!r.screen().includes('Stored.'))
    assert.ok(r.screen().includes('claude setup-token') && r.screen().includes('hypernova isolated token'), r.screen())
    if (mode === 'fail') assert.ok(r.screen().includes('OAuth error'), 'the failure was relayed')
    for (const dir of [place.support, place.logs, place.home, place.tmp!]) assert.deepEqual(filesHolding(dir, token.slice(13)), [])
  })
}

test('--setup without a terminal stores nothing and says the two-step way', async () => {
  const r = await new Promise<{ code: number; out: string; err: string }>((resolve) => {
    execFile(process.execPath, [CLI, 'isolated', 'token', '--setup'], { env: env('ok', '/nonexistent'), timeout: 20_000 }, (e, out, err) =>
      resolve({ code: e ? ((e as any).code ?? 1) : 0, out, err }))
  })
  assert.equal(r.code, 2)
  assert.ok(r.err.includes('claude setup-token') && r.err.includes('hypernova isolated token'), r.err)
})

test('hn isolated token --setup does the same', async () => {
  forget()
  const token = freshToken()
  const r = run('ok', freshFile(token), 100, [HN, 'isolated', 'token', '--setup'])
  await until('the code prompt', () => r.screen().includes('Paste'))
  r.p.write('a-code#a-state\r')
  await until('the end', () => r.exit() !== null)
  assert.equal(r.exit(), 0, r.screen())
  assert.ok(r.screen().includes('Stored. Isolated sessions will use it.'))
  noneOfTheHiddenPart(r.screen(), token)
  assert.deepEqual(JSON.parse(readFileSync(TOKEN_FILE, 'utf8')), { name: 'CLAUDE_CODE_OAUTH_TOKEN', value: token })
})

// The reader and the mask on their own, over the screens as rows.
const { readSetupToken, maskRows } = await import('../../src/iso/token-setup.ts')
const screens = join(import.meta.dirname, '..', 'fixtures', 'setup-token-screens')

test('the recorded 2.1.340 screens hold no token', () => {
  for (const f of readdirSync(screens).filter((n) => n.endsWith('.txt'))) {
    assert.equal(readSetupToken(readFileSync(join(screens, f), 'utf8').split('\n')), null, f)
  }
})

test('the reader takes the token between its headings, on one row or cut into several, and nothing else', () => {
  const t = freshToken()
  const head = ['', ' ✓ Long-lived authentication token created', '', ' Your OAuth token (valid for 1 year):', '']
  const tail = ['', " Store this token securely. You won't be able to see it again."]
  assert.equal(readSetupToken([...head, ` ${t}`, ...tail]), t)
  assert.equal(readSetupToken([...head, ` ${t.slice(0, 59)}`, ` ${t.slice(59)}`, ...tail]), t)
  assert.equal(readSetupToken([' Your OAuth token (valid for 1 year): ' + t, ...tail]), t)
  // Not Claude Code's OAuth token, a gap inside it, words beside it, a heading missing: none is read.
  assert.equal(readSetupToken([...head, ` ${t.replace('oat01', 'api03')}`, ...tail]), null)
  assert.equal(readSetupToken([...head, ` ${t.slice(0, 59)}`, '', ` ${t.slice(59)}`, ...tail]), null)
  assert.equal(readSetupToken([...head, ` ${t} (copied)`, ...tail]), null)
  assert.equal(readSetupToken([...head, ` ${t}`]), null)
  assert.equal(readSetupToken([` ${t}`, ...tail]), null)
  assert.equal(readSetupToken([...head, ' sk-ant-oat01-short', ...tail]), null)
})

test('the mask keeps the first 17 characters and blanks the rest, row for row', () => {
  const t = freshToken()
  const rows = [' Your OAuth token (valid for 1 year):', '', ` ${t.slice(0, 59)}`, ` ${t.slice(59)}`, '', ' Store this token securely.']
  const masked = maskRows(rows)
  assert.equal(masked.length, rows.length)
  for (let i = 0; i < rows.length; i++) assert.equal(masked[i].length, rows[i].length, `row ${i} keeps its width`)
  assert.equal(masked[2], ` ${t.slice(0, SHOWN)}…`.padEnd(rows[2].length))
  assert.equal(masked[3].trim(), '')
  assert.equal(masked[5], rows[5])
  noneOfTheHiddenPart(masked.join('\n'), t)
})
