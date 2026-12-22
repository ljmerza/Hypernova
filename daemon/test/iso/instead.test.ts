// "Always use isolated agents" (iso/instead.ts; docs/PROTOCOL.md, "Sub-agents sent to isolated sessions"): while it's chosen,
// the server answers Claude Code's PreToolUse on its own sub-agent tool with a deny that says to start an isolated session.
// Everything else goes on as if the server said nothing. With a stand-in for Docker and Claude Code (command-kit.ts).
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, asAdmin, clearWorld, isolatedWorld } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-instead-')
const { place, proj } = w
const { settings, hookKey } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { sentBack, SENT_BACK } = await import('../../src/iso/instead.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-instead-test-device-token-012345678' })
const admin = asAdmin(w)
const S = settings as Record<string, unknown>

before(async () => {
  if (!LINUX_ONLY) await daemon.open()
})
after(async () => {
  await iso.endAll('test_over')
  await clearWorld(w)
})
const always = () => Object.assign(S, { isolated: true, isolatedCommand: true, isolatedNote: true, isolatedNoteMode: 'always' })
afterEach(() => {
  for (const k of ['isolated', 'isolatedCommand', 'isolatedNote', 'isolatedNoteMode', 'isolatedCommandLimit']) delete S[k]
})

let made = 0
const newId = () => `0f0f0f0f-0000-4000-8000-${`${++made}`.padStart(12, '0')}`
const AGENT = { description: 'tidy', prompt: 'Tidy the parser', subagent_type: 'general-purpose' }
/** PreToolUse as Claude Code posts it to the server's hook route. */
async function pre(more: Record<string, unknown> = {}): Promise<any> {
  const id = typeof more.session_id === 'string' ? more.session_id : newId()
  const ev = {
    session_id: id, transcript_path: join(place.claude!, 'projects', 'p', `${id}.jsonl`), cwd: proj, hook_event_name: 'PreToolUse',
    tool_name: 'Agent', tool_input: AGENT, tool_use_id: `toolu_${++made}`, permission_mode: 'default', ...more,
  }
  const r = await fetch(`http://127.0.0.1:${place.local}/hooks/${hookKey}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(ev) })
  assert.equal(r.status, 200)
  return r.json()
}
const denied = (r: any): string => {
  assert.deepEqual(Object.keys(r), ['hookSpecificOutput'], JSON.stringify(r))
  assert.equal(r.hookSpecificOutput.hookEventName, 'PreToolUse')
  assert.equal(r.hookSpecificOutput.permissionDecision, 'deny')
  return r.hookSpecificOutput.permissionDecisionReason
}

test('the sub-agent tool, by either name, is sent back with where to go instead', async () => {
  always()
  for (const tool_name of ['Agent', 'Task']) {
    const why = denied(await pre({ tool_name }))
    for (const says of [/isolated session/, /`hypernova isolated guide`/, /never the real folder/, /refused/, /same/]) assert.match(why, says)
  }
  assert.ok(SENT_BACK.split(/\s+/).length <= 90)
  denied(await pre({ tool_input: { prompt: 'No type given' } }))
})

test('in the other two choices it does nothing at all', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  assert.deepEqual(await pre(), {})
  S.isolatedNote = true
  assert.deepEqual(await pre(), {})
  Object.assign(S, { isolatedNote: false, isolatedNoteMode: 'always' })
  assert.deepEqual(await pre(), {}, 'a mode left behind with the switch off')
})

test('never any other tool, nor any other event', async () => {
  always()
  for (const tool_name of ['Bash', 'Read', 'Edit', 'Write', 'Skill', 'TaskOutput', 'TaskStop', 'TaskCreate', 'SendMessage', 'Workflow', 'mcp__x__Agent', 'agent', '']) {
    assert.deepEqual(await pre({ tool_name }), {}, tool_name)
  }
  for (const hook_event_name of ['PostToolUse', 'PostToolUseFailure', 'PermissionDenied', 'Stop']) assert.deepEqual(await pre({ hook_event_name }), {}, hook_event_name)
})

test('a sub-agent type that only reads goes on', async () => {
  always()
  for (const subagent_type of ['Explore', 'Plan', 'claude-code-guide']) assert.deepEqual(await pre({ tool_input: { ...AGENT, subagent_type } }), {}, subagent_type)
})

test('the same request again goes through, once it was sent back in that session; another session or request is sent back', async () => {
  always()
  const session_id = newId()
  denied(await pre({ session_id }))
  assert.deepEqual(await pre({ session_id }), {})
  assert.deepEqual(await pre({ session_id, tool_input: { ...AGENT, description: 'said otherwise' } }), {}, 'the same work')
  denied(await pre({ session_id, tool_input: { ...AGENT, prompt: 'Something else' } }))
  denied(await pre())
})

test('a session that is itself isolated, a Codex one, and one nobody reads go on', async () => {
  always()
  w.scenario([{ says: 'Done.' }])
  const r = await admin('POST', '/api/isolated/runs', { folder: proj, task: '[Hypernova test] tidy' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  S.isolatedCommandLimit = 'unlimited'
  assert.deepEqual(await pre({ session_id: r.json.ref }), {}, 'isolated')
  await iso.endAll('ended')
  assert.deepEqual(await pre({ session_id: r.json.ref }), {}, 'and once it ended')
  const codex = newId()
  hub.upsertChat(codex, { workFolder: proj, engine: 'codex' } as never)
  assert.deepEqual(await pre({ session_id: codex }), {}, 'Codex')
  const quiet = newId()
  hub.quietChat(quiet, true)
  assert.deepEqual(await pre({ session_id: quiet }), {}, 'the server’s own run')
  hub.quietChat(quiet, false)
  const registry = join(place.claude!, 'sessions')
  mkdirSync(registry, { recursive: true })
  const headless = newId()
  writeFileSync(join(registry, '999992.json'), JSON.stringify({ pid: process.pid, sessionId: headless, cwd: proj, entrypoint: 'sdk-cli' }))
  assert.deepEqual(await pre({ session_id: headless }), {}, 'a claude -p')
  rmSync(join(registry, '999992.json'))
})

test('while a start would be refused it goes on: off, starting from the server off, no image, no token, the limit', async () => {
  for (const off of ['isolated', 'isolatedCommand']) {
    always()
    S[off] = false
    assert.deepEqual(await pre(), {}, off)
  }
  always()
  for (const f of ['token', 'image.json']) {
    const at = join(place.support, 'iso', f)
    renameSync(at, `${at}.away`)
    try {
      assert.deepEqual(await pre(), {}, `no ${f}`)
    } finally {
      renameSync(`${at}.away`, at)
    }
  }
  denied(await pre())
  w.scenario([{ says: 'Done.' }])
  const r = await admin('POST', '/api/isolated/runs', { folder: proj, task: '[Hypernova test] tidy' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(await pre(), {}, 'the limit of 1 is reached')
  await iso.endAll('ended')
})

test('a check that fails or takes too long lets it through', async () => {
  always()
  const host = { isIsolated: () => false, isNobodys: () => false, isCodex: () => false, canStart: () => true, log: () => {} }
  const ev = () => ({ session_id: newId(), hook_event_name: 'PreToolUse', tool_name: 'Agent', tool_input: AGENT })
  assert.ok(sentBack(host, ev()))
  const fail = () => { throw new Error('no') }
  for (const k of ['isIsolated', 'isNobodys', 'isCodex', 'canStart', 'log']) assert.equal(sentBack({ ...host, [k]: fail }, ev()), null, k)
  let t = 0
  assert.equal(sentBack({ ...host, now: () => (t += 600) }, ev()), null, 'slow')
  for (const bad of [{ session_id: 5 }, { session_id: 'x' }, { tool_input: 'words' }, { tool_input: null }]) assert.equal(sentBack(host, { ...ev(), ...bad }), null, JSON.stringify(bad))
})
