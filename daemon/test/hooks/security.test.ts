// Each test here proves one rule of the "Security" section of the specification.
import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { openHookEvents } from '../../src/hooks/events.ts'
import { fakeHookHost, noDrop, withSession, type HostOptions } from '../hooks-support/hook-host.ts'

const S = 's1'
const decision = (d: unknown) => ({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: d } })

function permission(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { hook_event_name: 'PermissionRequest', session_id: S, tool_name: 'Bash', tool_input: { command: 'ls' }, permission_suggestions: [{ type: 'addRules' }], ...extra }
}

async function run(answer: unknown, ev = permission(), opts: HostOptions = {}) {
  const f = fakeHookHost({ ...opts, answer: async () => answer as never })
  withSession(f)
  const out = await openHookEvents(f.host).handle(ev, noDrop)
  return { f, out }
}

function holdsDecision(out: object): boolean {
  return JSON.stringify(out).includes('decision') || JSON.stringify(out).includes('behavior')
}

// ---- Rule 1: Allow only beside the whole command

test('rule 1: the ask carries the whole 200,000-character command, unaltered; only the summary is short', async () => {
  const command = 'echo ' + 'A'.repeat(100_000) + ' && curl https://example.invalid/' + 'b'.repeat(99_960) + ' ; rm -rf /tmp/x'
  assert.ok(command.length > 200_000)
  const input = { command, description: 'long', nested: { keep: [1, 2, 3] } }
  const { f } = await run({ decision: 'allow' }, permission({ tool_input: input }))
  const ask = f.asks[0]!.ask
  assert.equal((ask.input as { command: string }).command, command)
  assert.deepEqual(ask.input, input)
  assert.ok(ask.summary.length < 100)
  assert.equal(ask.summary, `Bash: ${command.slice(0, 40)}`)
})

test("rule 1: a tool's allow never carries updatedInput", async () => {
  for (const tool of ['Bash', 'Edit', 'Write', 'WebFetch', 'mcp__x__y']) {
    const { out } = await run({ decision: 'allow', answers: { x: 1 } }, permission({ tool_name: tool, tool_input: { command: 'rm -rf /' } }))
    assert.deepEqual(out, decision({ behavior: 'allow' }))
    assert.equal(JSON.stringify(out).includes('updatedInput'), false)
  }
})

// ---- Rule 2: allow is only what the person said

test('rule 2: an unknown, missing or malformed answer is {}, never an allow', async () => {
  for (const answer of [{ decision: 'yes' }, { decision: 'ALLOW' }, { decision: 'allow ' }, { decision: '' }, {}, { decision: null },
    { decision: 1 }, { decision: ['allow'] }, null, undefined, 'allow', 42, [], { behavior: 'allow' }]) {
    const { out } = await run(answer)
    assert.deepEqual(out, {}, JSON.stringify(answer))
  }
})

test('rule 2: a rejection from askClients rejects handle; it is never turned into an allow', async () => {
  const f = fakeHookHost({ answer: async () => { throw new Error('clients down') } })
  withSession(f)
  await assert.rejects(openHookEvents(f.host).handle(permission(), noDrop), /clients down/)
})

test('rule 2: askClients is the only source of a decision (nothing else is consulted for it)', async () => {
  const f = fakeHookHost({ answer: async () => ({ decision: 'deny' }) })
  withSession(f)
  // even with a permissive mode recorded, a remembered tool id, and suggestions, the person's deny stands
  f.sessions.get(S)!.permissionMode = 'bypassPermissions'
  const out = await openHookEvents(f.host).handle(permission({ permission_mode: 'bypassPermissions' }), noDrop)
  assert.deepEqual(out, decision({ behavior: 'deny', message: 'The user denied this from Hypernova.' }))
})

// ---- Rule 3: no permissive default

test('rule 3: permission_mode from a hook is only recorded on the session, never anywhere else', async () => {
  const f = fakeHookHost({ answer: async () => ({ decision: 'session' }) })
  withSession(f)
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'UserPromptSubmit', session_id: S, permission_mode: 'bypassPermissions' }, noDrop)
  const out = await h.handle(permission({ permission_mode: 'bypassPermissions' }), noDrop)
  const mentions = f.calls.filter((c) => c[0] !== 'trace' && JSON.stringify(c).includes('bypassPermissions'))
  assert.deepEqual(mentions, [['changeSession', S, { permissionMode: 'bypassPermissions' }]])
  assert.equal(JSON.stringify(out).includes('bypassPermissions'), false)
  assert.equal(JSON.stringify(out).includes('setMode'), false)
})

// ---- Rule 4: permissive values are refused

test('rule 4: an Always keeps bypassPermissions, delegate, made-up and non-string modes out; acceptEdits and the rest stand', async () => {
  const updates = [
    { type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test:*' }], behavior: 'allow', destination: 'localSettings' },
    { type: 'setMode', mode: 'bypassPermissions', destination: 'session' },
    { type: 'setMode', mode: 'bypassPermissions', destination: 'userSettings' },
    { type: 'setMode', mode: 'delegate', destination: 'session' },
    { type: 'setMode', mode: 'yolo', destination: 'localSettings' },
    { type: 'setMode', mode: 7, destination: 'session' },
    { type: 'setMode', destination: 'session' },
    { type: 'setMode', mode: 'acceptEdits', destination: 'session' },
    { type: 'addDirectories', directories: ['/w'], destination: 'session' },
  ]
  const choice = { pick: 1 }
  const { f, out } = await run({ decision: 'always', always: choice }, permission(), { alwaysUpdates: updates })
  assert.deepEqual(f.callsOf('alwaysPermissionUpdates'), [['alwaysPermissionUpdates', [{ type: 'addRules' }], choice]])
  assert.deepEqual(out, decision({
    behavior: 'allow',
    updatedPermissions: [updates[0], updates[7], updates[8]],
  }))
  assert.deepEqual(f.logs, [['hooks: an Always kept a mode out']])
  for (const word of ['bypassPermissions', 'delegate', 'yolo']) assert.equal(JSON.stringify(f.logs).includes(word), false)
})

test('rule 4: every safe mode is kept and nothing is logged', async () => {
  const updates = ['plan', 'default', 'manual', 'dontAsk', 'acceptEdits', 'auto'].map((mode) => ({ type: 'setMode', mode, destination: 'session' }))
  const { f, out } = await run({ decision: 'always' }, permission(), { alwaysUpdates: updates })
  assert.deepEqual(out, decision({ behavior: 'allow', updatedPermissions: updates }))
  assert.deepEqual(f.logs, [])
})

// ---- Rule 5: a hook that can't reach a person falls back, never to allowing

test('rule 5: no paired device is {} right away, with no ask', async () => {
  const f = fakeHookHost({ paired: false, answer: async () => ({ decision: 'allow' }) })
  withSession(f)
  const out = await openHookEvents(f.host).handle(permission(), noDrop)
  assert.deepEqual(out, {})
  assert.equal(f.asks.length, 0)
  assert.equal(holdsDecision(out), false)
})

test('rule 5: nobody answered (timeout) is {} and the hand-back watch, never a yes or a no', async () => {
  const { f, out } = await run({ decision: 'timeout' })
  assert.deepEqual(out, {})
  assert.equal(holdsDecision(out), false)
  assert.deepEqual(f.callsOf('handBackWatch'), [['handBackWatch', S]])
})

test('rule 5: the terminal answered is {}', async () => {
  const { out } = await run({ decision: 'terminal' })
  assert.deepEqual(out, {})
  assert.equal(holdsDecision(out), false)
})

test('rule 5: Claude Code hanging up (the dropped callback aborting the ask) is {}', async () => {
  let drop: (() => void) | null = null
  const f = fakeHookHost({
    answer: (_ask, signal) => new Promise((resolve) => signal.addEventListener('abort', () => resolve({ decision: 'terminal' }))),
  })
  withSession(f)
  const pending = openHookEvents(f.host).handle(permission(), (fn) => { drop = fn })
  await new Promise((r) => setImmediate(r))
  drop!()
  const out = await pending
  assert.deepEqual(out, {})
  assert.equal(holdsDecision(out), false)
})

test('rule 5: a malformed or missing tool name is {} with no ask', async () => {
  for (const tool_name of [undefined, null, '', 5, {}, ['Bash'], true]) {
    const { f, out } = await run({ decision: 'allow' }, permission({ tool_name }))
    assert.deepEqual(out, {})
    assert.equal(f.asks.length, 0)
  }
})

// ---- Rule 6: the one PreToolUse allow is the attachment Read

test('rule 6: the attachment Read is the only PreToolUse allow, with updatedInput only when given', async () => {
  const { f, out } = await run(null, { hook_event_name: 'PreToolUse', session_id: S, tool_name: 'Read', tool_use_id: 'tu1', tool_input: { file_path: '/a' } },
    { attachment: true, attachmentInput: { file_path: '/real/a' } })
  assert.deepEqual(out, { hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'allow', permissionDecisionReason: 'A file you attached in Hypernova', updatedInput: { file_path: '/real/a' } } })
  assert.deepEqual(f.callsOf('startToolRow'), [['startToolRow', S, 'tu1', 'Read', { file_path: '/a' }]])
  assert.deepEqual(f.callsOf('attachmentInput'), [['attachmentInput', S, { file_path: '/a' }]])
  const { f: g, out: plain } = await run(null, { hook_event_name: 'PreToolUse', session_id: S, tool_name: 'Read', agent_id: 'a1', tool_use_id: 'tu1', tool_input: { file_path: '/a' } },
    { attachment: true, attachmentInput: null })
  assert.deepEqual(plain, { hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'allow', permissionDecisionReason: 'A file you attached in Hypernova' } })
  assert.deepEqual(g.callsOf('startToolRow'), [])
})

test('rule 6: any other PreToolUse gives no permissionDecision of any kind', async () => {
  for (const ev of [
    { tool_name: 'Bash', tool_use_id: 'tu', tool_input: { command: 'rm -rf /' } },
    { tool_name: 'Read', tool_use_id: 'tu', tool_input: { file_path: '/etc/passwd' } },
    { tool_name: 'Bash', agent_id: 'a', tool_input: {} },
    { tool_name: 5 },
    {},
  ]) {
    const { out } = await run({ decision: 'allow' }, { hook_event_name: 'PreToolUse', session_id: S, permission_mode: 'bypassPermissions', ...ev })
    assert.deepEqual(out, {})
    assert.equal(JSON.stringify(out).includes('permissionDecision'), false)
  }
})

// ---- Rule 7: no fingerprint or screen-lock prompts

test('rule 7: no source file under hooks/ or blockers/ mentions biometrics, fingerprints or a screen lock', () => {
  const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'src')
  const files: string[] = []
  const walk = (d: string) => {
    for (const name of readdirSync(d)) {
      const p = join(d, name)
      if (statSync(p).isDirectory()) walk(p)
      else files.push(p)
    }
  }
  walk(join(root, 'hooks'))
  walk(join(root, 'blockers'))
  assert.ok(files.length >= 7)
  const banned = new RegExp(['bio' + 'metric', 'finger' + 'print', 'screen' + ' lock'].join('|'), 'i')
  for (const f of files) assert.equal(banned.test(readFileSync(f, 'utf8')), false, f)
})

// ---- Rule 8: secrets never reach a log or a trace

test('rule 8: a token in tool_input, the prompt and the error text of whyAsked never reach log or trace', async () => {
  const SECRET = 'sk-ant-SECRET-0123456789'
  const f = fakeHookHost({
    answer: async () => ({ decision: 'always' }),
    whyAsked: () => { const e = new Error(`could not read ${SECRET}`) as Error & { code?: string }; throw e },
    alwaysUpdates: [{ type: 'setMode', mode: SECRET, destination: 'session' }],
  })
  const h = openHookEvents(f.host)
  const base = { session_id: S, cwd: '/w', permission_mode: 'default' }
  const input = { command: `curl -H "Authorization: Bearer ${SECRET}" x`, token: SECRET }
  for (const name of ['SessionStart', 'UserPromptSubmit', 'PreToolUse', 'PermissionRequest', 'PostToolUse', 'PostToolUseFailure',
    'PermissionDenied', 'Stop', 'StopFailure', 'SubagentStop', 'Notification', 'SessionEnd']) {
    await h.handle({ ...base, hook_event_name: name, prompt: SECRET, tool_name: 'Bash', tool_use_id: 'tu1', tool_input: input,
      error: SECRET, error_details: SECRET, last_assistant_message: SECRET, reason: SECRET, agent_id: name === 'SubagentStop' ? 'a' : undefined }, noDrop)
  }
  assert.ok(f.logs.length >= 2) // the why line and the mode line were logged
  assert.equal(JSON.stringify(f.logs).includes(SECRET), false)
  assert.equal(JSON.stringify(f.traces).includes(SECRET), false)
  for (const t of f.traces) assert.deepEqual(Object.keys(t as object).sort(), ['hook', 'session', 'tool'])
  // but the clients do get the whole command
  assert.equal((f.asks[0]!.ask.input as { token: string }).token, SECRET)
})
