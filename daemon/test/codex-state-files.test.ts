// The state files the earlier Codex code left on people's disks, read by what replaced it through the daemon's own
// wiring (codex-link.ts, switch-book.ts): codex-threads.json, switches.json and codex-state.json, shapes as
// docs/PROTOCOL.md and CLAUDE.md name them, with a field neither knows, which has to survive a save.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-cxs-'))
const support = join(scratch, 'support')
process.env.HOME = join(scratch, 'home')
process.env.HYPERNOVA_SUPPORT = support
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'home', '.claude')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.HYPERNOVA_CODEX = join(scratch, 'no-codex-here')
mkdirSync(support, { recursive: true })
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d!, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const threadsFile = join(support, 'codex-threads.json')
writeFileSync(threadsFile, JSON.stringify([
  { id: 'thread-terminal', cwd: '/p/old', title: 'From a terminal', model: 'gpt-x', effort: 'high', mode: 'workspace-write', chosen: true, createdAt: 1000, lastActivityAt: 2000, origin: 'terminal', started: true, fromALaterVersion: { kept: true } },
  { id: 'thread-never', cwd: '/p/old', title: 'Never written down', model: null, effort: null, mode: 'read-only', createdAt: 3000, lastActivityAt: 3000, origin: 'hypernova', started: false },
  { id: 'thread-full', cwd: '/p/old', title: 'Its own full access', model: 'gpt-x', effort: null, mode: 'danger-full-access', createdAt: 4000, lastActivityAt: 4000, origin: 'terminal', started: true },
]))
writeFileSync(join(support, 'switches.json'), JSON.stringify({ a: { to: 'b' }, b: { from: 'a', to: 'c' }, c: { from: 'b' } }))
writeFileSync(join(support, 'codex-state.json'), JSON.stringify({ ok: true, socket: '/x/s.sock', binary: '/x/codex', version: '0.163.0' }))

const { codexKnows: isCodex, codexRecordOf: getThread, reviveCodex: restoreCodex, setCodexSandbox: setCodexMode, beginCodex: startCodex } = await import('../src/codex-link.ts')
const { hopOf: linkOf, hopsBefore: chainBefore } = await import('../src/switch-book.ts')
const { getChat: getSession } = await import('../src/hub.ts')
const saved = () => JSON.parse(readFileSync(threadsFile, 'utf8')) as any[]

test('codex-threads.json from before: every record loads, as sessions at rest', () => {
  assert.equal(isCodex('thread-terminal'), true)
  assert.equal(isCodex('thread-never'), true)
  assert.equal(getThread('thread-terminal')!.mode, 'workspace-write')
  assert.equal(getThread('thread-terminal')!.chosen, true)
  restoreCodex()
  const r = getSession('thread-terminal')!
  assert.equal(r.condition, 'over')
  assert.equal(r.engine, 'codex')
  assert.equal(r.heading, 'From a terminal')
  assert.equal(r.askMode, 'workspace-write')
  assert.equal(r.recentTime, 2000, 'restoring isn’t activity')
  assert.equal(getSession('thread-never')!.startedIn, 'this_app')
  assert.equal(getSession('thread-full')!.askMode, 'danger-full-access', 'shown as Codex reported it')
})

test('a save keeps what a later version wrote, and the file stays an array of records', () => {
  setCodexMode('thread-terminal', 'read-only')
  const t = saved().find((x) => x.id === 'thread-terminal')
  assert.deepEqual(t.fromALaterVersion, { kept: true })
  assert.equal(t.mode, 'read-only')
  assert.equal(t.chosen, true)
  assert.equal(t.lastActivityAt, 2000)
  assert.equal(saved().length, 3)
})

test('switches.json from before: the links, and the chain back', () => {
  assert.deepEqual(linkOf('b'), { from: 'a', to: 'c' })
  assert.deepEqual(chainBefore('c'), ['b', 'a'])
})

test('codex-state.json: with Codex off it says so, in the shape hn reads', () => {
  startCodex()
  const s = JSON.parse(readFileSync(join(support, 'codex-state.json'), 'utf8'))
  assert.deepEqual(s, { ok: false, socket: null, binary: null, version: null })
})
