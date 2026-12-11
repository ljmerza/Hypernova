import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, setup, settle } from './support.ts'

const SKIPPED = '[Tool call skipped: the turn paused before this call ran. Nothing refused it and it had no effects; re-run it if still needed.]'
const RESULT_OK = { type: 'result', is_error: false, duration_ms: 42, num_turns: 3, total_cost_usd: 0.5 }

async function turn(t: { after(fn: () => void): void }, msgs: unknown[]) {
  const env = setup()
  t.after(() => env.host.cleanup())
  addSession(env.host, 's1')
  env.fq.scripts.push(msgs.map((msg) => ({ msg })))
  env.runner.sendPrompt('s1', 'go')
  await settle(env.runner.isRunning, 's1')
  return env
}

const askAndBash = (bash: Record<string, unknown> = { command: 'ls' }) => ({
  type: 'assistant',
  message: { id: 'a1', model: 'claude-x', content: [
    { type: 'tool_use', id: 'q1', name: 'AskUserQuestion', input: { questions: [{ question: 'Which?' }] } },
    { type: 'tool_use', id: 'b1', name: 'Bash', input: bash },
  ] },
})
const questionResult = { type: 'tool_result', tool_use_id: 'q1', content: 'User answered: A' }
const skippedResult = (id = 'b1', content: unknown = SKIPPED) => ({ type: 'tool_result', tool_use_id: id, is_error: true, content })

/** Asserts the skipped Bash call b1 was dropped and nothing else happened for it. */
function assertDropped(host: ReturnType<typeof setup>['host']) {
  assert.deepEqual(host.of('dropEvent'), [['s1', 'b1']])
  assert.ok(!host.of('applyToolResult').some((a) => a[0] === 'b1'))
  assert.ok(!host.of('resultLinks').some((a) => a[1] === 'b1'))
  assert.ok(!host.of('emitEvent').some((a) => a[1] === 'b1'))
  assert.ok(!host.of('applyLinks').some((a) => JSON.stringify(a[1]).includes('b1')))
  assert.ok(!host.events('s1').some((e) => e.id === 'b1'))
  assert.ok(!host.parsed.get('s1')!.byId.has('b1'))
}

function assertQuestionAnswered(host: ReturnType<typeof setup>['host']) {
  const q = host.of('applyToolResult').filter((a) => a[0] === 'q1')
  assert.equal(q.length, 1)
  assert.deepEqual(q[0]![1], questionResult)
  assert.ok(host.of('emitEvent').some((a) => a[1] === 'q1'))
  assert.deepEqual(host.of('applyLinks').filter((a) => JSON.stringify(a[1]).includes('q1')), [['s1', [{ link: 'q1', script: undefined }]]])
  assert.equal(host.parsed.get('s1')!.byId.get('q1')!.status, 'done')
}

test('change 4: a question and a Bash call; the skipped Bash call is dropped, the question takes its result', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [questionResult, skippedResult()] }, tool_use_result: 'User answered: A' },
    RESULT_OK,
  ])
  assertDropped(host)
  assertQuestionAnswered(host)
  // the question's result came before the drop, in block order
  const iq = host.calls.findIndex((c) => c.fn === 'applyToolResult' && c.args[0] === 'q1')
  const id = host.calls.findIndex((c) => c.fn === 'dropEvent')
  assert.ok(iq >= 0 && iq < id)
  // Thinking after the results, the turn ends idle with a result event, the ending leaves the dropped call alone
  assert.ok(host.calls.slice(id).some((c) => c.fn === 'setState' && c.args[1] === 'working' && c.args[2] === 'Thinking'))
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.ok(host.events('s1').some((e) => e.kind === 'result' && e.ok === true))
})

test('change 4: both results in two separate user messages', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [skippedResult()] }, tool_use_result: SKIPPED },
    { type: 'user', message: { content: [questionResult] }, tool_use_result: 'User answered: A' },
    RESULT_OK,
  ])
  assertDropped(host)
  assertQuestionAnswered(host)
})

test('change 4: a skipped Workflow call is dropped and its script forgotten', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', model: 'claude-x', content: [
      { type: 'tool_use', id: 'q1', name: 'AskUserQuestion', input: {} },
      { type: 'tool_use', id: 'w1', name: 'Workflow', input: { script: 'export const meta = {}' } },
    ] } },
    { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 'w1', is_error: true, content: [{ type: 'text', text: '  ' + SKIPPED }] }] } },
    RESULT_OK,
  ])
  assert.deepEqual(host.of('dropEvent'), [['s1', 'w1']])
  assert.equal(host.of('resultLinks').length, 0)
  assert.ok(!host.parsed.get('s1')!.byId.has('w1'))
})

test('change 4: content as text blocks, joined, with leading whitespace, is a skipped call', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [skippedResult('b1', [{ type: 'image' }, { type: 'text', text: '\n  [Tool call skipped:' }, { type: 'text', text: ' the turn paused.' }])] } },
    RESULT_OK,
  ])
  assertDropped(host)
})

test('change 4: a failed call with other words is taken as today', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [skippedResult('b1', 'Exit code 1: no such file')] }, tool_use_result: 'Error' },
    RESULT_OK,
  ])
  assert.equal(host.of('dropEvent').length, 0)
  assert.deepEqual(host.of('applyToolResult').filter((a) => a[0] === 'b1').map((a) => a[2]), ['Error'])
  assert.ok(host.of('emitEvent').some((a) => a[1] === 'b1'))
  assert.ok(host.of('resultLinks').some((a) => a[1] === 'b1'))
  assert.ok(host.parsed.get('s1')!.byId.has('b1'))
})

test('change 4: the skipped words in a result that is not an error are taken as today', async (t) => {
  for (const isError of [undefined, false, 'true', 1]) {
    const { host } = await turn(t, [
      askAndBash(),
      { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 'b1', is_error: isError, content: SKIPPED }] } },
      RESULT_OK,
    ])
    assert.equal(host.of('dropEvent').length, 0, String(isError))
    assert.equal(host.of('applyToolResult').filter((a) => a[0] === 'b1').length, 1)
    assert.ok(host.of('emitEvent').some((a) => a[1] === 'b1'))
    assert.ok(host.of('resultLinks').some((a) => a[1] === 'b1'))
  }
})

test('change 4: the skipped words further in are taken as today', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [
      skippedResult('b1', 'Error: ' + SKIPPED),
    ] } },
    RESULT_OK,
  ])
  assert.equal(host.of('dropEvent').length, 0)
  assert.equal(host.of('applyToolResult').filter((a) => a[0] === 'b1').length, 1)
  assert.ok(host.of('resultLinks').some((a) => a[1] === 'b1'))
  // and in a later text block of an array content
  const again = await turn(t, [
    askAndBash(),
    { type: 'user', message: { content: [skippedResult('b1', [{ type: 'text', text: 'Oops' }, { type: 'text', text: SKIPPED }])] } },
    RESULT_OK,
  ])
  assert.equal(again.host.of('dropEvent').length, 0)
  assert.equal(again.host.of('applyToolResult').filter((a) => a[0] === 'b1').length, 1)
})

test('change 4: a skipped result whose id has no event, or whose event is not a tool, does nothing', async (t) => {
  const { host } = await turn(t, [
    askAndBash(),
    { type: 'assistant', message: { id: 'a2', model: 'claude-x', content: [{ type: 'text', text: 'hi' }] } },
    { type: 'user', message: { content: [skippedResult('nope'), skippedResult('t:a2')] } },
    RESULT_OK,
  ])
  assert.equal(host.parsed.get('s1')!.byId.get('t:a2')!.kind, 'assistant')
  assert.equal(host.of('dropEvent').length, 0)
  assert.equal(host.of('applyToolResult').length, 0)
  assert.equal(host.of('resultLinks').length, 0)
  assert.ok(!host.of('emitEvent').some((a) => a[1] === 'nope'))
  // b1 never got a result, so the ending closes it as before
  assert.equal(host.parsed.get('s1')!.byId.get('b1')!.status, 'done')
  assert.ok(host.calls.some((c) => c.fn === 'setState' && c.args[2] === 'Thinking'))
})
