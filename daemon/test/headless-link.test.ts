// `claude -p` and Agent SDK runs the server didn't start (Claude Code's `entrypoint` sdk-cli, sdk-ts or sdk-py) on the
// daemon's real path: the registry poll, the hooks and History's reading of transcripts at start. They get no card, no
// History row, no chat.changed and no ask on the phone, and their hooks are answered `{}` at once. The server's own SDK
// sessions, a person's terminal and an older Claude Code's entry with no entrypoint stay listed. The registry entry is
// the one Claude Code 2.1.340 wrote for `claude -p --no-session-persistence` (fixtures/headless), with its ids faked.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-headless-link-', { real: false, make: ['proj'] })
const claudeDir = place.claude!
const proj = place.at('proj')

const hub = await import('../src/hub.ts')
const store = await import('../src/store.ts')
const { onHookCall } = await import('../src/hooks.ts')

const FIXTURE = JSON.parse(readFileSync(join(import.meta.dirname, 'fixtures', 'headless', 'registry-sdk-cli.json'), 'utf8'))
const sent: string[] = []
hub.tapFanOut((msg) => sent.push(JSON.stringify(msg)))
// A phone is paired, so an ask that reached the hub would wait for it.
store.storePhone({ id: 'headless-phone', name: 'Phone', model: 'Pixel', createdAt: Date.now(), lastSeenAt: Date.now() }, 'headless-link-device-token-0123456789abcdef')

let n = 0
const newId = (tag: string) => `${tag}-${++n}-0000-4000-8000-000000000000`
const sessionsDir = join(claudeDir, 'sessions')
/** Claude Code's registry entry for [id], as 2.1.340 writes it, in a file of its own; this process stands in for its pid. */
function register(id: string, entrypoint: string | undefined, file = `${id}.json`): string {
  mkdirSync(sessionsDir, { recursive: true })
  const now = Date.now()
  const entry: Record<string, unknown> = { ...FIXTURE, pid: process.pid, sessionId: id, cwd: proj, startedAt: now, updatedAt: now, statusUpdatedAt: now }
  if (entrypoint === undefined) delete entry.entrypoint
  else entry.entrypoint = entrypoint
  const path = join(sessionsDir, file)
  writeFileSync(path, JSON.stringify(entry))
  return path
}
/** A transcript for [id] in Claude Code's projects folder, its lines saying [entrypoint] (none when undefined). */
function transcript(id: string, entrypoint: string | undefined, cwd = proj): string {
  const path = hub.transcriptFile(cwd, id)
  mkdirSync(dirname(path), { recursive: true })
  const line = (o: object) => JSON.stringify({ parentUuid: null, isSidechain: false, cwd, sessionId: id, version: '2.1.340', ...(entrypoint ? { entrypoint } : {}), timestamp: new Date().toISOString(), ...o })
  writeFileSync(path, [
    JSON.stringify({ type: 'api-request-route', provider: 'customEndpoint', credential: 'token', sessionId: id }),
    line({ type: 'user', uuid: `${id}-u`, message: { role: 'user', content: '[Hypernova test] headless' } }),
    line({ type: 'assistant', uuid: `${id}-a`, parentUuid: `${id}-u`, message: { role: 'assistant', model: 'claude-opus-5-5', content: [{ type: 'text', text: 'Done.' }], stop_reason: 'end_turn' } }),
  ].join('\n') + '\n')
  return path
}

const listed = (id: string) => hub.listChats().some((s) => s.ref === id)
const mentioned = (id: string) => sent.filter((m) => m.includes(id))
const asked = (id: string) => hub.pendingPermits().filter((a) => a.chatRef === id)

const open: EventEmitter[] = []
after(() => {
  // An ask that reached the hub (before the fix) is let go, so nothing waits on the phone.
  for (const res of open) res.emit('close')
})
/** One hook call for [id], as Claude Code 2.1.340 sends it from `claude -p` (measured: no SessionStart). */
function hook(id: string, event: string, more: Record<string, unknown> = {}): Promise<object> {
  const res = Object.assign(new EventEmitter(), { writableEnded: false })
  open.push(res)
  const body = { session_id: id, transcript_path: hub.transcriptFile(proj, id), cwd: proj, prompt_id: 'p-1', permission_mode: 'default', hook_event_name: event, ...more }
  return onHookCall(body, {} as never, res as never)
}
const within = <T>(p: Promise<T>, ms = 1000): Promise<T | 'still waiting'> =>
  Promise.race([p, new Promise<'still waiting'>((done) => setTimeout(() => done('still waiting'), ms))])
const BASH = { tool_name: 'Bash', tool_input: { command: 'touch made-by-test.txt', description: 'make a file' } }

/** A headless run's whole life as 2.1.340 lives it: hooks while its entry is there, SessionEnd after it's gone. */
async function headlessLife(id: string, entrypoint: string): Promise<void> {
  const entry = register(id, entrypoint)
  assert.deepEqual(await within(hook(id, 'UserPromptSubmit', { prompt: '[Hypernova test] headless' })), {})
  assert.deepEqual(await within(hook(id, 'PreToolUse', { ...BASH, tool_use_id: 'toolu_1' })), {})
  const ask = hook(id, 'PermissionRequest', { ...BASH, permission_suggestions: [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'touch *' }], behavior: 'allow', destination: 'localSettings' }] })
  assert.equal(asked(id).length, 0, 'no ask on the phone')
  assert.deepEqual(await within(ask), {}, 'answered at once, as if Hypernova weren’t there')
  hub.scanRegistry()
  hub.scanRegistry()
  assert.equal(listed(id), false, 'no card while it runs')
  assert.deepEqual(await within(hook(id, 'Notification', { notification_type: 'idle_prompt', message: 'waiting' })), {})
  assert.deepEqual(await within(hook(id, 'Stop', { stop_hook_active: false, last_assistant_message: 'Done.' })), {})
  rmSync(entry)
  assert.deepEqual(await within(hook(id, 'SessionEnd', { reason: 'other' })), {})
  hub.scanRegistry()
  assert.equal(listed(id), false, 'no History row once it ended')
  assert.deepEqual(mentioned(id), [], 'nothing about it reached a client')
}

for (const entrypoint of ['sdk-cli', 'sdk-ts', 'sdk-py']) {
  test(`a run Hypernova didn't start, entrypoint ${entrypoint}: its hooks are ignored and it is listed nowhere`, async () => {
    await headlessLife(newId(entrypoint), entrypoint)
  })
}

test('a claude -p run the registry poll sees first: no card, no History row, no chat.changed', () => {
  const id = newId('poll-first')
  const entry = register(id, 'sdk-cli')
  hub.scanRegistry()
  hub.scanRegistry()
  assert.equal(listed(id), false)
  rmSync(entry)
  hub.scanRegistry()
  assert.equal(listed(id), false)
  assert.deepEqual(mentioned(id), [])
})

test('a hook from a persisted claude -p run whose entry is already gone: its transcript says sdk-cli, so it is ignored', async () => {
  const id = newId('transcript-only')
  transcript(id, 'sdk-cli')
  assert.deepEqual(await within(hook(id, 'SessionEnd', { reason: 'other' })), {})
  assert.equal(listed(id), false)
  assert.deepEqual(mentioned(id), [])
})

test('the same hooks from a person’s claude (entrypoint cli) still make its card: the harness can see one', async () => {
  const id = newId('cli')
  register(id, 'cli')
  assert.deepEqual(await within(hook(id, 'UserPromptSubmit', { prompt: '[Hypernova test] typed' })), {})
  assert.equal(listed(id), true)
  hub.scanRegistry()
  assert.equal(listed(id), true)
})

test('an older Claude Code’s entry with no entrypoint is listed, as before', async () => {
  const id = newId('older')
  register(id, undefined)
  hub.scanRegistry()
  assert.equal(listed(id), true)
  assert.deepEqual(await within(hook(id, 'Stop', { last_assistant_message: 'Done.' })), {})
  assert.equal(listed(id), true)
})

test('a claude -p session resumed in a person’s terminal (same id, entrypoint cli now) is listed again', async () => {
  const id = newId('resumed')
  const first = register(id, 'sdk-cli', `${id}-p.json`)
  hub.scanRegistry()
  assert.deepEqual(await within(hook(id, 'Stop', {})), {})
  assert.equal(listed(id), false)
  rmSync(first)
  register(id, 'cli', `${id}-tty.json`)
  hub.scanRegistry()
  assert.equal(listed(id), true)
})

test('a session Hypernova started through the SDK (its own record) stays listed, its entry and transcript saying sdk-ts', () => {
  const id = newId('own-sdk')
  store.storeManaged({ id, cwd: proj, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'sdk' })
  transcript(id, 'sdk-ts')
  register(id, 'sdk-ts')
  hub.discover()
  assert.equal(listed(id), true)
  assert.equal(hub.getChat(id)?.latestWords, 'Done.', 'its transcript was read in at start, as before')
  hub.scanRegistry()
  hub.scanRegistry()
  assert.equal(listed(id), true)
})

test('History at start: a recent claude -p or SDK transcript Hypernova didn’t start isn’t read in; a person’s, an older one’s and its own are', () => {
  const foreign = ['sdk-cli', 'sdk-ts', 'sdk-py'].map((e) => {
    const id = newId(`history-${e}`)
    transcript(id, e)
    return id
  })
  const person = newId('history-cli')
  transcript(person, 'cli')
  const older = newId('history-none')
  transcript(older, undefined)
  hub.discover()
  for (const id of foreign) assert.equal(listed(id), false, id)
  assert.equal(listed(person), true)
  assert.equal(listed(older), true)
  for (const id of foreign) assert.deepEqual(mentioned(id), [], id)
})
