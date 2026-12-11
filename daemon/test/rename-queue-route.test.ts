// Fork: the session menu's Rename while Claude waits on the owner, through the real routes (http.ts, held.ts,
// http/sessions-term.ts) with `claude agents` jobs and a stand-in claude whose `claude attach` writes down every
// line typed into it (see held-route.test.ts). An approval or a question open, or a menu in the terminal instead
// of the input box: the rename is taken at once as pending (200 `pending`, the session's `pendingHeading`), nothing
// is typed while it waits, a later rename replaces it, and once the ask is answered `/rename` is typed once, with
// the newest name, after any message held before it. docs/PROTOCOL.md, "Session menu".
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { endRecorded, pairedDaemon, standInClaude, throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-rename-route-', { real: false, ports: true, made: ['home', 'zdot', 'fake', 'claude/sessions'] })
const scratch = place.dir
process.env.FAKE_AGENTS_DIR = place.at('fake')
const registry = place.at('claude', 'sessions')
// Its terminal: a menu for jobs named menu*, else the input box; either way, every line typed goes to typed-<job>.
standInClaude(place, {
  name: 'fake-claude',
  script: `#!/bin/sh
case "$1" in
  --version) echo "9.9.9 (Claude Code)" ;;
  attach)
    case "$2" in
      menu*) printf '\\n Do you want to proceed?\\n ❯ 1. Yes\\n   2. No\\n' ;;
      *) printf '\\n────────────────────\\n❯ \\n────────────────────\\n' ;;
    esac
    stty raw -echo
    exec cat >> "$FAKE_AGENTS_DIR/typed-$2"
    ;;
  *) exec sleep 30 ;;
esac
`,
})

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { heldOf, removeHeld } = await import('../src/held.ts')
const TOKEN = 'rename-route-device-token-0123456789'
const { call } = await pairedDaemon({ token: TOKEN, phone: { name: 'Phone', model: 'Pixel' } })
settings.claudeAgents = true

/** Each test's limit: a test that waits forever fails instead (the menu's takes about 23 s alone). */
const LIMIT = { timeout: 120_000 }
const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
const procs: ChildProcess[] = []
// The menu's rename is still pending at the end. Its holder killed below, the held line would attach a new one
// (`claude attach` for the job) once the chat changed, after this hook, and the server's connection to that holder
// would keep this file running for good. So nothing may attach any more, and nothing may wait, before any is killed.
after(async () => {
  settings.claudeAgents = false
  for (const a of hub.pendingPermits()) hub.settleChatPermits(a.chatRef)
  await until(nothingHeld, 20_000)
  // A holder still starting has no record to be found by yet: it reads its spec, then writes its record.
  await until(() => !existsSync(terms) || !readdirSync(terms).some((f) => f.endsWith('.spec')), 10_000)
  for (const p of procs) p.kill('SIGKILL')
  endRecorded([terms, registry])
  await sleep(500)
  endRecorded([terms])
})
/** Takes back every held prompt and rename; false while one is being typed (it can't be taken back, so it ends first). */
function nothingHeld(): boolean {
  let left = 0
  for (const { sessionId } of listed) for (const e of [...heldOf(sessionId)]) if (removeHeld(sessionId, e.id) === 'sending') left++
  return left === 0
}

const listed: { id: string; sessionId: string; cwd: string; state: string }[] = []
function job(id: string, jobId: string, status = 'idle'): void {
  const p = spawn('sleep', ['60'], { stdio: 'ignore' })
  procs.push(p)
  writeFileSync(join(registry, `${p.pid}.json`), JSON.stringify({ pid: p.pid, sessionId: id, cwd: scratch, kind: 'bg', jobId, status, updatedAt: Date.now() }))
  if (!listed.some((j) => j.sessionId === id)) listed.push({ id: jobId, sessionId: id, cwd: scratch, state: 'working' })
  hub.applyAgentList([...listed])
  hub.scanRegistry()
}
const ask = (sessionId: string, category: 'call' | 'inquiry' = 'call') =>
  hub.requestPermit(
    category === 'call'
      ? { chatRef: sessionId, category, function: 'Bash', gist: 'Bash: ls', toolArgs: { command: 'ls' }, cause: null, canRemember: false, inquiries: null, proposal: null }
      : { chatRef: sessionId, category, function: 'AskUserQuestion', gist: 'Which one?', toolArgs: {}, cause: null, canRemember: false, inquiries: [{ question: 'Which one?', header: 'Pick', multiSelect: false, options: [{ label: 'A', description: '' }] }], proposal: null },
    null,
  ) as Promise<unknown>
const settle = (sessionId: string) => {
  for (const a of hub.pendingPermits().filter((x) => x.chatRef === sessionId)) hub.settlePermit(a.ref, { verdict: 'refuse' }, 'phone')
}
/** Every key the terminal got, as it got them (raw: no echo, nothing held back for a line's end). */
const typed = (jobId: string) => (existsSync(join(place.at('fake'), `typed-${jobId}`)) ? readFileSync(join(place.at('fake'), `typed-${jobId}`), 'utf8') : '')
/** What was typed and sent with Enter, line by line, a paste's brackets and other key codes taken out. */
// eslint-disable-next-line no-control-regex
const typedLines = (jobId: string) => typed(jobId).replace(/\x1b\[[0-9;]*[~A-Za-z]/g, '').split(/[\r\n]+/).map((l) => l.replace(/[\x00-\x1f]/g, '')).filter(Boolean)
const rename = (id: string, handle: string) => call('POST', `/api/chats/${id}/retitle`, { handle })
const overview = async (id: string) => ((await call('GET', '/api/overview')).json?.chats ?? []).find((c: any) => c.ref === id)
async function until(f: () => boolean, ms = 20_000): Promise<boolean> {
  const t0 = Date.now()
  while (!f()) {
    if (Date.now() - t0 > ms) return false
    await new Promise((r) => setTimeout(r, 100))
  }
  return true
}
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))

test('an approval open: the rename is pending, nothing is typed, a later one replaces it, and after the answer /rename goes once with the newest name', LIMIT, async () => {
  job('rq-ask-1', 'rqask001')
  void ask('rq-ask-1')
  const a = await rename('rq-ask-1', 'First name')
  assert.equal(a.status, 200, JSON.stringify(a.json))
  assert.equal(a.json.pending, true)
  assert.equal(a.json.chat.pendingHeading, 'First name')
  const b = await rename('rq-ask-1', 'Newest name')
  assert.equal(b.status, 200, JSON.stringify(b.json))
  assert.equal(b.json.pending, true)
  assert.equal(b.json.chat.pendingHeading, 'Newest name')
  assert.equal((await overview('rq-ask-1'))?.pendingHeading, 'Newest name', 'every client sees it')
  assert.equal((await overview('rq-ask-1'))?.parked, undefined, 'not a held message')
  await sleep(1500)
  assert.equal(typed('rqask001'), '', 'nothing typed while the approval is open')
  settle('rq-ask-1')
  assert.ok(await until(() => typed('rqask001').includes('/rename')), 'typed once the approval was answered')
  await sleep(1500)
  assert.deepEqual(typedLines('rqask001').filter((l) => l.includes('/rename')), ['/rename Newest name'], JSON.stringify(typed('rqask001')))
  assert.ok(await until(() => heldOf('rq-ask-1').length === 0))
  assert.equal((await overview('rq-ask-1'))?.pendingHeading, undefined)
})

test('a question open: pending too, and typed after the answer', LIMIT, async () => {
  job('rq-q-1', 'rqque001')
  void ask('rq-q-1', 'inquiry')
  const r = await rename('rq-q-1', 'After the question')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.pending, true)
  await sleep(1000)
  assert.equal(typed('rqque001'), '')
  settle('rq-q-1')
  assert.ok(await until(() => typed('rqque001').includes('/rename After the question')))
})

test('a menu in the terminal instead of the input box: pending, never typed into the menu', LIMIT, async () => {
  job('rq-menu-1', 'menu0001')
  const r = await rename('rq-menu-1', 'Not into the menu')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.pending, true)
  assert.equal(r.json.chat.pendingHeading, 'Not into the menu')
  await sleep(4000)
  assert.equal(typed('menu0001'), '', 'nothing typed into the menu')
  assert.equal(heldOf('rq-menu-1').length, 1, 'still waiting')
})

test('a held message and a rename go in the order they were asked for: the message first, then /rename, never inside it', LIMIT, async () => {
  job('rq-order-1', 'rqord001')
  void ask('rq-order-1')
  const m = await call('POST', '/api/chats/rq-order-1/say', { content: 'the message first', sendRef: 'rq-send-1', park: true })
  assert.equal(m.json?.wasParked, true, JSON.stringify(m.json))
  const r = await rename('rq-order-1', 'Then the name')
  assert.equal(r.json.pending, true)
  const later = await call('POST', '/api/chats/rq-order-1/say', { content: 'and a message after', sendRef: 'rq-send-2', park: true })
  assert.equal(later.json?.wasParked, true, 'a message after a pending rename waits behind it')
  settle('rq-order-1')
  assert.ok(await until(() => typed('rqord001').includes('and a message after'), 30_000), typed('rqord001'))
  // The stand-in never shows what's typed, so the holder doesn't press Enter: the three follow each other unbroken.
  const all = typedLines('rqord001').join('')
  const at = ['the message first', '/rename Then the name', 'and a message after'].map((w) => [all.indexOf(w), all.lastIndexOf(w)])
  assert.ok(at.every(([a, b]) => a >= 0 && a === b), `each typed once: ${JSON.stringify(typed('rqord001'))}`)
  assert.ok(at[0]![0]! + 'the message first'.length <= at[1]![0]! && at[1]![0]! + '/rename Then the name'.length <= at[2]![0]!, `in the order asked, none inside another: ${JSON.stringify(all)}`)
})

test('a session at its prompt is renamed at once, as before: no pending', LIMIT, async () => {
  job('rq-now-1', 'rqnow001')
  const r = await rename('rq-now-1', 'Right away')
  // The stand-in's box never empties on Enter, so the route answers as it always has for that: 409 `unnoticed`.
  assert.equal(r.json?.pending, undefined, JSON.stringify(r.json))
  assert.equal(r.json?.refusal?.cause, 'unnoticed', JSON.stringify(r.json))
  assert.ok(typed('rqnow001').includes('/rename Right away'), 'typed at once')
  assert.equal(heldOf('rq-now-1').length, 0, 'nothing waits')
})
