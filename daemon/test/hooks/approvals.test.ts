import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openHookEvents } from '../../src/hooks/events.ts'
import { fakeHookHost, noDrop, withSession, type HostOptions } from '../hooks-support/hook-host.ts'
import type { ApprovalAnswer } from '../../src/hooks/contract.ts'

const S = 's1'
const SUGGESTIONS = [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test:*' }], behavior: 'allow', destination: 'localSettings' }]

function permission(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { hook_event_name: 'PermissionRequest', session_id: S, tool_name: 'Bash', tool_input: { command: 'npm test' }, permission_suggestions: SUGGESTIONS, ...extra }
}

async function answerWith(answer: ApprovalAnswer | unknown, ev = permission(), opts: HostOptions = {}) {
  const f = fakeHookHost({ ...opts, answer: async () => answer as ApprovalAnswer })
  withSession(f)
  const out = await openHookEvents(f.host).handle(ev, noDrop)
  return { f, out }
}

const decision = (d: unknown) => ({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: d } })

test('the ask a tool sends to clients', async () => {
  const { f } = await answerWith({ decision: 'allow' }, permission({ agent_id: 'ag1' }))
  assert.equal(f.asks.length, 1)
  assert.deepEqual(f.asks[0]!.ask, {
    sessionId: S, kind: 'tool', toolName: 'Bash', summary: 'Bash: npm test', input: { command: 'npm test' }, reason: null,
    canAlways: true, alwaysRules: ['Bash(npm test:*)'], alwaysScope: 'localSettings', why: { rule: 'none' },
    questions: null, plan: null, agentId: 'ag1', agentLabel: 'Agent ag1',
  })
  assert.deepEqual(f.callsOf('whyAsked'), [['whyAsked', S, 'Bash', { command: 'npm test' }, SUGGESTIONS]])
  assert.deepEqual(f.callsOf('rulesInSuggestions'), [['rulesInSuggestions', SUGGESTIONS]])
})

test('canAlways only with a non-empty suggestions array', async () => {
  for (const [s, can] of [[[], false], [undefined, false], ['x', false], [{ a: 1 }, false], [[1], true]] as const) {
    const { f } = await answerWith({ decision: 'terminal' }, permission({ permission_suggestions: s }))
    assert.equal(f.asks[0]!.ask.canAlways, can)
  }
})

test('the ask for a question and for a plan', async () => {
  const qs = [{ question: 'Which?', options: [] }]
  const { f } = await answerWith({ decision: 'terminal' }, permission({ tool_name: 'AskUserQuestion', tool_input: { questions: qs } }))
  const q = f.asks[0]!.ask
  assert.equal(q.kind, 'question')
  assert.equal(q.summary, 'words for AskUserQuestion')
  assert.deepEqual(q.questions, qs)
  assert.equal(q.why, null)
  assert.equal(q.plan, null)
  assert.deepEqual(f.callsOf('whyAsked'), [])
  const { f: g } = await answerWith({ decision: 'terminal' }, permission({ tool_name: 'ExitPlanMode', tool_input: { plan: '# Plan' } }))
  const p = g.asks[0]!.ask
  assert.equal(p.kind, 'plan')
  assert.equal(p.plan, '# Plan')
  assert.equal(p.questions, null)
  assert.equal(p.summary, 'words for ExitPlanMode')
  const { f: h } = await answerWith({ decision: 'terminal' }, permission({ tool_name: 'ExitPlanMode', tool_input: 'nope' }))
  assert.equal(h.asks[0]!.ask.plan, '')
  assert.deepEqual(h.asks[0]!.ask.input, {})
  const { f: k } = await answerWith({ decision: 'terminal' }, permission({ tool_name: 'AskUserQuestion', tool_input: {} }))
  assert.equal(k.asks[0]!.ask.questions, null)
})

test('allow for a tool: behavior allow and nothing else', async () => {
  const { out } = await answerWith({ decision: 'allow', answers: { q: 'a' } })
  assert.deepEqual(out, decision({ behavior: 'allow' }))
})

test("allow for a question with answers: the answers added to the question's input", async () => {
  const input = { questions: [{ question: 'Q?' }], other: 1 }
  const { out } = await answerWith({ decision: 'allow', answers: { 'Q?': 'yes' } }, permission({ tool_name: 'AskUserQuestion', tool_input: input }))
  assert.deepEqual(out, decision({ behavior: 'allow', updatedInput: { ...input, answers: { 'Q?': 'yes' } } }))
  const { out: none } = await answerWith({ decision: 'allow' }, permission({ tool_name: 'AskUserQuestion', tool_input: input }))
  assert.deepEqual(none, decision({ behavior: 'allow' }))
})

test("allow for a plan: the plan's input handed back as it came", async () => {
  const input = { plan: 'do things', extra: [1] }
  const { out } = await answerWith({ decision: 'allow' }, permission({ tool_name: 'ExitPlanMode', tool_input: input }))
  assert.deepEqual(out, decision({ behavior: 'allow', updatedInput: input }))
})

test("deny: its own message, or the default words for a tool and for a plan", async () => {
  assert.deepEqual((await answerWith({ decision: 'deny', message: 'not that' })).out, decision({ behavior: 'deny', message: 'not that' }))
  assert.deepEqual((await answerWith({ decision: 'deny' })).out, decision({ behavior: 'deny', message: 'The user denied this from Hypernova.' }))
  assert.deepEqual((await answerWith({ decision: 'deny', message: '' })).out, decision({ behavior: 'deny', message: 'The user denied this from Hypernova.' }))
  assert.deepEqual((await answerWith({ decision: 'deny', message: null }, permission({ tool_name: 'ExitPlanMode', tool_input: { plan: 'p' } }))).out,
    decision({ behavior: 'deny', message: 'The user wants to keep planning. Ask what to change.' }))
})

test('always: allow with the updates from alwaysPermissionUpdates(suggestions, the choice)', async () => {
  const choice = { rule: 'Bash(npm test:*)', destination: 'projectSettings' }
  const updates = [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'projectSettings' }]
  const { f, out } = await answerWith({ decision: 'always', always: choice }, permission(), { alwaysUpdates: updates })
  assert.deepEqual(out, decision({ behavior: 'allow', updatedPermissions: updates }))
  assert.deepEqual(f.callsOf('alwaysPermissionUpdates'), [['alwaysPermissionUpdates', SUGGESTIONS, choice]])
})

test('session: allow with sessionUpdates(tool)', async () => {
  const { f, out } = await answerWith({ decision: 'session' })
  assert.deepEqual(out, decision({ behavior: 'allow', updatedPermissions: [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'session' }] }))
  assert.deepEqual(f.callsOf('sessionUpdates'), [['sessionUpdates', 'Bash']])
})

test('terminal: {}', async () => {
  assert.deepEqual((await answerWith({ decision: 'terminal' })).out, {})
})

test('timeout: {} and the hand-back watch, whose rejection is ignored', async () => {
  const { f, out } = await answerWith({ decision: 'timeout' }, permission(), { handBack: () => Promise.reject(new Error('x')) })
  assert.deepEqual(out, {})
  assert.deepEqual(f.callsOf('handBackWatch'), [['handBackWatch', S]])
  const { out: out2 } = await answerWith({ decision: 'timeout' }, permission(), { handBack: () => { throw new Error('sync') } })
  assert.deepEqual(out2, {})
  await new Promise((r) => setTimeout(r, 10)) // an unhandled rejection would fail the run here
})

test('why thrown is null and the ask continues', async () => {
  const { f, out } = await answerWith({ decision: 'allow' }, permission(), { whyAsked: () => { throw new Error('boom') } })
  assert.equal(f.asks.length, 1)
  assert.equal(f.asks[0]!.ask.why, null)
  assert.deepEqual(out, decision({ behavior: 'allow' }))
  assert.deepEqual(f.logs, [['why it asked: unavailable', 'Error']])
})

test('askClients gets the tool id of the last PreToolUse with the same key, or null without one', async () => {
  const f = fakeHookHost({ answer: async () => ({ decision: 'terminal' }) })
  withSession(f)
  const h = openHookEvents(f.host)
  const pre = (id: string, input: unknown, tool = 'Bash') =>
    h.handle({ hook_event_name: 'PreToolUse', session_id: S, tool_name: tool, tool_use_id: id, tool_input: input }, noDrop)
  await pre('tu1', { command: 'a' })
  await pre('tu2', { command: 'a' })
  await pre('tu3', { command: 'b' })
  await h.handle(permission({ tool_input: { command: 'a' } }), noDrop)
  await h.handle(permission({ tool_input: { command: 'b' } }), noDrop)
  await h.handle(permission({ tool_input: { command: 'b' } }), noDrop) // reading doesn't remove
  await h.handle(permission({ tool_input: { command: 'c' } }), noDrop)
  await h.handle(permission({ session_id: 's2', cwd: '/x', tool_input: { command: 'a' } }), noDrop)
  await h.handle(permission({ tool_name: 'Edit', tool_input: { command: 'a' } }), noDrop)
  assert.deepEqual(f.asks.map((a) => a.toolUseId), ['tu2', 'tu3', 'tu3', null, null, null])
})

test('the pairing map is bounded to 500 and drops the oldest', async () => {
  const f = fakeHookHost({ answer: async () => ({ decision: 'terminal' }) })
  withSession(f)
  const h = openHookEvents(f.host)
  for (let i = 0; i < 501; i++) {
    await h.handle({ hook_event_name: 'PreToolUse', session_id: S, tool_name: 'Bash', tool_use_id: `tu${i}`, tool_input: { n: i } }, noDrop)
  }
  await h.handle(permission({ tool_input: { n: 0 } }), noDrop)
  await h.handle(permission({ tool_input: { n: 1 } }), noDrop)
  await h.handle(permission({ tool_input: { n: 500 } }), noDrop)
  assert.deepEqual(f.asks.map((a) => a.toolUseId), [null, 'tu1', 'tu500'])
})

test('dropped is registered once for a real ask, and an abort reaches the signal', async () => {
  let drop: (() => void) | null = null
  let registered = 0
  const f = fakeHookHost({
    answer: (_ask, signal) => new Promise((resolve) => {
      signal.addEventListener('abort', () => resolve({ decision: 'terminal' }))
    }),
  })
  withSession(f)
  const pending = openHookEvents(f.host).handle(permission(), (fn) => { registered++; drop = fn })
  await new Promise((r) => setImmediate(r))
  assert.equal(registered, 1)
  assert.equal(f.asks[0]!.signal.aborted, false)
  drop!()
  assert.equal(f.asks[0]!.signal.aborted, true)
  assert.deepEqual(await pending, {})
})

test('dropped is not called with no paired device, for a bad tool name, or for an unrelated event', async () => {
  let registered = 0
  const count = () => { registered++ }
  const f = fakeHookHost({ paired: false })
  withSession(f)
  await openHookEvents(f.host).handle(permission(), count)
  const g = fakeHookHost()
  withSession(g)
  const h = openHookEvents(g.host)
  await h.handle(permission({ tool_name: '' }), count)
  for (const name of ['PreToolUse', 'PostToolUse', 'Stop', 'SessionStart', 'UserPromptSubmit', 'Notification', 'StopFailure', 'Other']) {
    await h.handle({ hook_event_name: name, session_id: S, tool_name: 'Bash', tool_use_id: 't', tool_input: {} }, count)
  }
  assert.equal(registered, 0)
})
