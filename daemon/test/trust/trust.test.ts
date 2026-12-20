// Answering Claude Code's trust question for a folder (src/trust/trust.ts), against its real screens (recorded from
// Claude Code 2.1.337 in a throwaway home: test/fixtures/trust-screens/) and a stand-in terminal: which question is
// answered and which is left alone, the keys pressed, the folders refused, and that the terminal always ends.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { TRUST_WORDS, TRUST_WORDS_2_1_337, openFolderTrust, readTrustScreen, repositoryAbove, type TrustHost } from '../../src/trust/trust.ts'

const FIXTURES = join(import.meta.dirname, '..', 'fixtures', 'trust-screens')
const fixture = (name: string): string => readFileSync(join(FIXTURES, name), 'utf8')
const lines = (text: string): string[] => text.split('\n')
/** The recorded folder's screens: the cursor on No as Claude Code draws it first, and on Yes after one Down. */
const ON_NO = fixture('folder.txt')
const ON_YES = ON_NO.replace(' ❯ No, exit', '   No, exit').replace('   Yes, I trust this folder', ' ❯ Yes, I trust this folder')
const FOLDER = '/tmp/hn-trust/proj'
const BOX = '────────\n❯ \n────────\n'
const DOWN = '\x1b[B'
const ENTER = '\r'
const CTRL_C = '\x03'

test('the recorded screens read as the question they are', () => {
  assert.deepEqual(readTrustScreen(lines(ON_NO), FOLDER), { kind: 'folder', picked: false })
  assert.deepEqual(readTrustScreen(lines(ON_YES), FOLDER), { kind: 'folder', picked: true })
  assert.deepEqual(readTrustScreen(lines(fixture('repository.txt')), '/tmp/hn-trust/proj/sub'), { kind: 'repository' })
  assert.deepEqual(readTrustScreen(lines(fixture('home.txt')), '/tmp/hn-trust/home'), { kind: 'session_only' })
  assert.deepEqual(readTrustScreen(lines(BOX), FOLDER), { kind: 'none' })
})

test('a question for another folder, even one just above or below, is not this folder’s', () => {
  for (const other of ['/tmp/hn-trust', '/tmp/hn-trust/proj/sub', '/tmp/hn-trust/pro', '/tmp/hn-trust/proj/']) {
    assert.deepEqual(readTrustScreen(lines(ON_NO), other), { kind: 'other' }, other)
  }
})

test('a long path that wraps over lines still reads as one path', () => {
  const long = '/tmp/hn-trust/' + 'a'.repeat(120) + '/proj'
  const wrapped = ON_NO.replace(` ${FOLDER}\n`, ` ${long.slice(0, 99)}\n${long.slice(99)}\n`)
  assert.deepEqual(readTrustScreen(lines(wrapped), long), { kind: 'folder', picked: false })
})

test('2.1.337’s words are Claude Code’s own, as its question drew them', () => {
  const flat = (s: string) => s.replace(/\s+/g, ' ').trim()
  for (const words of TRUST_WORDS_2_1_337) assert.ok(flat(ON_NO).includes(flat(words)), words)
})

test('a folder inside a repository whose root is above it is found, a root and a folder in none are not', () => {
  const gits = new Set(['/a/repo/.git', '/a/repo/nested/.git'])
  const exists = (p: string) => gits.has(p)
  assert.equal(repositoryAbove('/a/repo/src', exists), '/a/repo')
  assert.equal(repositoryAbove('/a/repo/src/deep', exists), '/a/repo')
  assert.equal(repositoryAbove('/a/repo', exists), null)
  assert.equal(repositoryAbove('/a/repo/nested', exists), null)
  assert.equal(repositoryAbove('/a/repo/nested/x', exists), '/a/repo/nested')
  assert.equal(repositoryAbove('/b/plain', exists), null)
})

type Seen = { started: { cwd: string; args: string[]; cols: number; rows: number }[]; keys: string[]; ended: string[]; killed: number[]; quiet: [string, boolean][] }

/**
 * A stand-in terminal that shows [screens] in turn: the next one after each key in [advanceOn]. [saves] is whether
 * Enter on Yes makes the folder trusted. [parentTrusted]: a folder above it is trusted but it has no entry of its own.
 */
function fakeHost(o: { screens?: string[]; advanceOn?: string[]; trusted?: boolean; parentTrusted?: boolean; saves?: boolean; refusedWhy?: string | null; gits?: string[]; exitsOnCtrlC?: boolean } = {}) {
  const seen: Seen = { started: [], keys: [], ended: [], killed: [], quiet: [] }
  const screens = o.screens ?? [ON_NO, ON_YES, BOX]
  let at = 0
  let trusted = o.trusted ?? false
  let alive = false
  const gits = new Set(o.gits ?? [])
  const host: TrustHost = {
    findClaude: () => '/x/claude',
    refusedWhy: () => o.refusedWhy ?? null,
    trustedHere: async () => trusted,
    trusted: async () => trusted || (o.parentTrusted ?? false),
    exists: (p) => gits.has(p),
    guardFlags: () => ['--settings', '{"disableAllHooks":true,"apiKeyHelper":""}', '--strict-mcp-config'],
    env: () => ({}),
    machine: 'server',
    newTerminalId: () => 't1',
    startTerminal: (s) => {
      seen.started.push({ cwd: s.cwd, args: s.args, cols: s.cols, rows: s.rows })
      alive = true
      return 42
    },
    linkTerminal: () => {},
    terminalScreen: async () => (alive ? { text: screens[Math.min(at, screens.length - 1)]! } : null),
    terminalAlive: () => alive,
    pressKeys: (_id, keys) => {
      seen.keys.push(keys)
      if (keys === ENTER && (screens[at] ?? '').includes('❯ Yes, I trust this folder') && (o.saves ?? true)) trusted = true
      if ((o.advanceOn ?? [DOWN, ENTER]).includes(keys)) at++
      if (keys === CTRL_C && (o.exitsOnCtrlC ?? true) && seen.keys.filter((k) => k === CTRL_C).length === 2) alive = false
    },
    endTerminal: async (id) => {
      seen.ended.push(id)
      alive = false
      return true
    },
    killProcess: (pid) => void seen.killed.push(pid),
    inputBox: (l) => (l.some((x) => x.trim() === '❯') ? {} : null),
    quiet: (id, on) => void seen.quiet.push([id, on]),
    log: () => {},
  }
  return { host, seen }
}

function fakeClock() {
  let now = 0
  return { now: () => now, sleep: async (ms: number) => void (now += ms) }
}

const refusedAs = async (p: Promise<unknown>, code: string, status = 409): Promise<string> => {
  try {
    await p
  } catch (e: any) {
    assert.equal(e.code, code, e.message)
    assert.equal(e.status, status)
    return e.message as string
  }
  assert.fail(`expected ${code}`)
}

test('Yes is reached with Down, taken with Enter, and Claude Code is left with Ctrl+C twice: nothing else is pressed', async () => {
  const { host, seen } = fakeHost()
  await openFolderTrust(host, fakeClock()).trust(FOLDER)
  assert.deepEqual(seen.keys, [DOWN, ENTER, CTRL_C, CTRL_C])
  assert.equal(seen.started.length, 1)
  assert.equal(seen.started[0]!.cwd, FOLDER)
  const args = seen.started[0]!.args
  assert.deepEqual(args.slice(0, 3), ['--settings', '{"disableAllHooks":true,"apiKeyHelper":""}', '--strict-mcp-config'])
  assert.equal(args[3], '--session-id')
  // Its session is passed over while it runs, and only then.
  assert.deepEqual(seen.quiet, [[args[4], true], [args[4], false]])
  assert.deepEqual(seen.ended, [], 'it ended by itself on Ctrl+C')
})

test('Yes already under the cursor is taken without a move', async () => {
  const { host, seen } = fakeHost({ screens: [ON_YES, BOX] })
  await openFolderTrust(host, fakeClock()).trust(FOLDER)
  assert.deepEqual(seen.keys, [ENTER, CTRL_C, CTRL_C])
})

test('the repository’s question and the home folder’s are never answered: refused, nothing pressed but Ctrl+C', async () => {
  for (const [screen, folder] of [[fixture('repository.txt'), '/tmp/hn-trust/proj/sub'], [fixture('home.txt'), '/tmp/hn-trust/home']] as const) {
    const { host, seen } = fakeHost({ screens: [screen] })
    await refusedAs(openFolderTrust(host, fakeClock()).trust(folder), 'trust_refused')
    assert.deepEqual(seen.keys, [CTRL_C, CTRL_C], folder)
  }
})

test('a question whose words differ from the ones the client showed is never answered', async () => {
  // A later Claude Code that says something else about this folder: the person said Yes to other words.
  const reworded = (s: string) => s.replace('read, edit, and execute files here', 'read, edit, execute and upload files here')
  assert.deepEqual(readTrustScreen(lines(reworded(ON_NO)), FOLDER), { kind: 'other' })
  const { host, seen } = fakeHost({ screens: [reworded(ON_NO), reworded(ON_YES), BOX] })
  await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_refused')
  assert.deepEqual(seen.keys, [CTRL_C, CTRL_C])
})

test('a question for another folder is never answered', async () => {
  const { host, seen } = fakeHost()
  await refusedAs(openFolderTrust(host, fakeClock()).trust('/tmp/hn-trust/other'), 'trust_refused')
  assert.deepEqual(seen.keys, [CTRL_C, CTRL_C])
})

test('a folder inside a repository whose root is above it is refused before anything starts', async () => {
  const { host, seen } = fakeHost({ gits: ['/tmp/hn-trust/.git'] })
  const words = await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_refused')
  assert.match(words, /part of the repository at \/tmp\/hn-trust\b/)
  assert.equal(seen.started.length, 0)
})

test('a folder Hypernova won’t trust is refused before anything starts', async () => {
  const { host, seen } = fakeHost({ refusedWhy: 'it holds keys or passwords.' })
  const words = await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_refused')
  assert.match(words, /it holds keys or passwords\. Run claude in \/tmp\/hn-trust\/proj on the server once/)
  assert.equal(seen.started.length, 0)
})

test('a folder already trusted starts nothing', async () => {
  const { host, seen } = fakeHost({ trusted: true })
  await openFolderTrust(host, fakeClock()).trust(FOLDER)
  assert.equal(seen.started.length, 0)
})

// 2026-12-20, the owner's phone: `claude --bg` 2.1.353 doesn't count a trusted parent, and plain `claude` asks anyway.
// Counting the parent made the one-off that answers the question never run, so Yes asked the same question for ever.
test('a folder whose parent is trusted but not itself gets the one-off: its question is answered', async () => {
  const { host, seen } = fakeHost({ parentTrusted: true })
  await openFolderTrust(host, fakeClock()).trust(FOLDER)
  assert.equal(seen.started.length, 1)
  assert.deepEqual(seen.keys, [DOWN, ENTER, CTRL_C, CTRL_C])
})

test('an input box with only a parent trusted is not "already trusted": the question is still waited for', async () => {
  const { host, seen } = fakeHost({ parentTrusted: true, screens: [BOX] })
  await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_failed')
  assert.equal(seen.started.length, 1)
  assert.deepEqual(seen.keys, [CTRL_C, CTRL_C])
})

test('an answer Claude Code didn’t save is a failure, and the terminal still ends', async () => {
  const { host, seen } = fakeHost({ saves: false })
  await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_failed')
  assert.deepEqual(seen.keys, [DOWN, ENTER, CTRL_C, CTRL_C])
})

test('no question in time is a failure; a Claude Code that ignores Ctrl+C is ended', async () => {
  const { host, seen } = fakeHost({ screens: ['Loading…'], exitsOnCtrlC: false })
  await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_failed')
  assert.deepEqual(seen.keys, [CTRL_C, CTRL_C])
  assert.deepEqual(seen.ended, ['t1'])
})

test('two asks for one folder at once run Claude Code once', async () => {
  const { host, seen } = fakeHost()
  const trust = openFolderTrust(host, fakeClock())
  await Promise.all([trust.trust(FOLDER), trust.trust(FOLDER)])
  assert.equal(seen.started.length, 1)
})

test('what `claude --bg` says of an untrusted folder becomes the question; anything else is no refusal of this kind', () => {
  const { host } = fakeHost()
  const trust = openFolderTrust(host, fakeClock())
  const said = '\nWorkspace not trusted. Run `claude` in /tmp/hn-trust/proj once and accept the trust prompt, then retry.\n'
  const r = trust.refusalOf(said, FOLDER, '/tmp/link/proj')!
  assert.equal(r.status, 409)
  assert.equal(r.code, 'folder_untrusted')
  assert.deepEqual(r.extra, { directory: '/tmp/link/proj', caution: [...TRUST_WORDS] })
  assert.equal(trust.refusalOf('backgrounded · 1234abcd\n', FOLDER), null)
  const { host: inRepo } = fakeHost({ gits: ['/tmp/hn-trust/.git'] })
  assert.equal(openFolderTrust(inRepo, fakeClock()).refusalOf(said, FOLDER)!.code, 'trust_refused')
})

// ─── Claude Code 2.1.353's question (test/fixtures/trust-screens/*-2.1.353.txt, recorded 2026-12-20) ───
// "Trust this folder?", the folder, one warning and a docs link; the menu starts on No. A folder inside a repository,
// and one under a home folder that is a repository, are asked about the repository instead.

const NEW_NO = fixture('folder-2.1.353.txt')
const NEW_YES = NEW_NO.replace(' ❯ No, exit', '   No, exit').replace('   Yes, I trust this folder', ' ❯ Yes, I trust this folder')

test('2.1.353: the recorded screens read as the question they are', () => {
  assert.deepEqual(readTrustScreen(lines(NEW_NO), FOLDER), { kind: 'folder', picked: false })
  assert.deepEqual(readTrustScreen(lines(NEW_YES), FOLDER), { kind: 'folder', picked: true })
  assert.deepEqual(readTrustScreen(lines(fixture('repository-2.1.353.txt')), '/tmp/hn-trust/proj/sub'), { kind: 'repository' })
  assert.deepEqual(readTrustScreen(lines(fixture('home-2.1.353.txt')), '/tmp/hn-trust/home/proj'), { kind: 'repository' })
})

test('2.1.353: a question for another folder, or that reads differently, is not this folder’s', () => {
  for (const other of ['/tmp/hn-trust', '/tmp/hn-trust/proj/sub', '/tmp/hn-trust/pro']) {
    assert.deepEqual(readTrustScreen(lines(NEW_NO), other), { kind: 'other' }, other)
  }
  const reworded = NEW_NO.replace('Files here can run code without asking.', 'Files here can run code and upload anything.')
  assert.deepEqual(readTrustScreen(lines(reworded), FOLDER), { kind: 'other' })
})

test('2.1.353: the words the client shows are on its question', () => {
  const flat = (s: string) => s.replace(/\s+/g, ' ')
  for (const words of TRUST_WORDS) assert.ok(flat(NEW_NO).includes(flat(words)), words)
})

test('2.1.353: Yes is reached with Down from No, taken with Enter, and Claude Code is left with Ctrl+C twice', async () => {
  const { host, seen } = fakeHost({ screens: [NEW_NO, NEW_YES, BOX] })
  await openFolderTrust(host, fakeClock()).trust(FOLDER)
  assert.deepEqual(seen.keys, [DOWN, ENTER, CTRL_C, CTRL_C])
})

test('2.1.353: the repository’s question and the home folder’s are never answered', async () => {
  for (const name of ['repository-2.1.353.txt', 'home-2.1.353.txt']) {
    const { host, seen } = fakeHost({ screens: [fixture(name)] })
    await refusedAs(openFolderTrust(host, fakeClock()).trust(FOLDER), 'trust_refused')
    assert.deepEqual(seen.keys, [CTRL_C, CTRL_C], name)
  }
})
