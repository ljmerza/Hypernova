// Typing into a `claude attach` holder whose screen was drawn for another client's size (terms.ts, redrawAttach): the
// daemon makes Claude Code draw it for its own, then types. A stand-in for `claude attach` (fixtures/fake-claude-attach.mjs)
// shows what the real one does (fixtures/suggestion-screens, Claude Code 2.1.322). The owner, 2026-11-10: a rename was
// refused as "Claude is showing something in the terminal" while the terminal showed an idle box with a suggestion.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-redraw-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
// Named as Claude Code is, so a holder's args read as `claude attach <job>`.
const claude = join(scratch, 'claude-bin')
writeFileSync(claude, `#!/bin/sh\nexec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-attach.mjs')}"\n`)
chmodSync(claude, 0o755)

const { spawnHolder } = await import('../src/term-link.ts')
const { endTtyAndWait: endTermAndWait, ensureTty: ensureTerm, changeTtyMode: switchTermMode, ttyScreen: termScreen, enterText: typeInto } = await import('../src/terms.ts')

const started: string[] = []
after(async () => {
  for (const id of started) await endTermAndWait(id, 3000)
  // The daemon's side notices each end a moment later, and makes its folder again if it's gone by then.
  await new Promise((r) => setTimeout(r, 1000))
  rmSync(scratch, { recursive: true, force: true })
})

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))
let n = 0
/** A holder running the stand-in, connected and showing its first screen. */
async function holder(mode: string, args = ['attach', 'job0']): Promise<{ id: string; dir: string }> {
  const id = `a77ac4${String(++n).padStart(4, '0')}`
  const dir = join(scratch, id)
  mkdirSync(dir)
  spawnHolder({
    id,
    cwd: scratch,
    file: claude,
    args,
    env: { PATH: '/usr/bin:/bin', TERM: 'xterm-256color', LANG: 'en_US.UTF-8', FAKE_ATTACH_DIR: dir, FAKE_ATTACH_MODE: mode },
    cols: 100,
    rows: 34,
    origin: 'terminal',
    sessionId: null,
    terminal: { app: null },
    waitForTty: false,
    autoTrust: false,
  })
  started.push(id)
  for (let i = 0; i < 100; i++) {
    ensureTerm(id)
    if ((await termScreen(id))?.text.includes('Line 0 of a long reply')) return { id, dir }
    await sleep(50)
  }
  throw new Error('the stand-in never drew')
}
const said = (r: { ok: boolean; reason?: string }) => ({ ok: r.ok, reason: r.reason })
const read = (dir: string, f: string) => (existsSync(join(dir, f)) ? readFileSync(join(dir, f), 'utf8') : '')

test('a command and a prompt go into a job drawn for another size: it is drawn for its own first, at the size it had', async () => {
  const { id, dir } = await holder('box')
  const r = await typeInto(id, '/rename suggested')
  assert.deepEqual(said(r), { ok: true, reason: undefined })
  assert.equal(read(dir, 'typed'), '/rename suggested\n')
  // One row less and back: the size it ends at is the one it had.
  assert.deepEqual(read(dir, 'resized').trim().split('\n'), ['100x33', '100x34'])
  assert.ok((await termScreen(id))!.text.includes('check if the tests pass now'), 'the suggestion is back, and stays a suggestion')
  // Drawn for it now: the next one needs nothing more.
  assert.equal((await typeInto(id, '[Hypernova test] carry on')).ok, true)
  assert.equal(read(dir, 'typed'), '/rename suggested\n[Hypernova test] carry on\n')
  assert.equal(read(dir, 'resized').trim().split('\n').length, 2)
})

test('a menu drawn for its own size still refuses, after one redraw', async () => {
  const { id, dir } = await holder('menu')
  assert.deepEqual(said(await typeInto(id, '/rename x')), { ok: false, reason: 'no_input' })
  assert.equal(read(dir, 'typed'), '')
  assert.equal(read(dir, 'resized').trim().split('\n').length, 2)
})

test('unsent words in the box still say so once it is drawn', async () => {
  const { id, dir } = await holder('draft')
  const r = await typeInto(id, '/rename x')
  assert.equal(r.ok, false)
  assert.equal(r.reason, 'busy_input')
  assert.equal(r.text, 'half a thought')
  assert.equal(read(dir, 'typed'), '')
})

test('a mode change in a job drawn for another size gets its box', async () => {
  const { id, dir } = await holder('box')
  // The stand-in has no modes to cycle: the box showing is what's checked, not the mode reached.
  const r = await switchTermMode(id, 'plan')
  assert.notEqual(r.reason, 'no_input', JSON.stringify(r))
  assert.equal(read(dir, 'resized').trim().split('\n')[0], '100x33')
})

test('a plain claude is never resized for it: only `claude attach` shares a job with other clients', async () => {
  const { id, dir } = await holder('box', ['--resume', 'job0'])
  assert.deepEqual(said(await typeInto(id, '/rename x')), { ok: false, reason: 'no_input' })
  assert.equal(read(dir, 'resized'), '')
})
