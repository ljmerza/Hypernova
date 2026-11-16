import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, setup, settle, type Step } from './support.ts'

/** Run one turn of scripted messages on session s1 (provider given) and return the host. */
async function turn(t: { after(fn: () => void): void }, msgs: unknown[], opts: { providerId?: string; steps?: Step[]; prep?: (h: ReturnType<typeof setup>['host']) => void } = {}) {
  const env = setup()
  t.after(() => env.host.cleanup())
  addSession(env.host, 's1', { providerId: opts.providerId ?? 'anthropic' })
  opts.prep?.(env.host)
  env.fq.scripts.push(opts.steps ?? msgs.map((msg) => ({ msg })))
  env.runner.sendPrompt('s1', 'go')
  await settle(env.runner.isRunning, 's1')
  return env
}
const RESULT_OK = { type: 'result', is_error: false, duration_ms: 42, num_turns: 3, total_cost_usd: 0.5 }

test('init updates model and mode, falling back to the live ones', async (t) => {
  const { host } = await turn(t, [
    { type: 'system', subtype: 'init', model: 'claude-x', permissionMode: 'plan' },
    { type: 'system', subtype: 'init' },
    RESULT_OK,
  ])
  const ups = host.of('upsertSession').filter((a) => 'model' in (a[1] as object)).map((a) => a[1])
  assert.deepEqual(ups, [{ model: 'claude-x', permissionMode: 'plan' }, { model: 'claude-x', permissionMode: 'plan' }])
})

test('api_retry activity words', async (t) => {
  const { host } = await turn(t, [
    { type: 'system', subtype: 'api_retry', attempt: 2, max_retries: 10 },
    { type: 'system', subtype: 'api_retry' },
    RESULT_OK,
  ])
  const acts = host.of('setState').map((a) => a[2])
  assert.ok(acts.includes('Retrying (2 of 10)'))
  assert.ok(acts.includes('Retrying (1 of ?)'))
})

test('streamed text builds one t: event, throttled to 120 ms, closed at the end; Writing and Thinking', async (t) => {
  let clock = 1_000_000
  t.mock.method(Date, 'now', () => clock)
  const delta = (text: string) => ({ type: 'stream_event', event: { type: 'content_block_delta', delta: { type: 'text_delta', text } } })
  const steps: Step[] = [
    { msg: { type: 'stream_event', event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'lost' } } } }, // no message yet
    { msg: { type: 'stream_event', event: { type: 'content_block_start', content_block: { type: 'thinking' } } } },
    { msg: { type: 'stream_event', event: { type: 'message_start', message: { id: 'm1' } } } },
    { msg: delta('Hel') },
    { run: () => { clock += 50 } },
    { msg: delta('lo') },
    { run: () => { clock += 70 } }, // exactly 120 since the first: not more
    { msg: delta(' wo') },
    { run: () => { clock += 1 } },
    { msg: delta('rld') },
    { msg: { type: 'stream_event', event: { type: 'content_block_start', content_block: { type: 'thinking' } } } },
    { msg: RESULT_OK },
  ]
  const { host } = await turn(t, [], { steps })
  const ev = host.parsed.get('s1')!.byId.get('t:m1')!
  assert.equal(ev.kind, 'assistant')
  assert.equal(ev.text, 'Hello world')
  assert.equal(ev.streaming, false)
  assert.equal(host.events('s1').filter((e) => e.id === 't:m1').length, 1)
  assert.ok(!host.parsed.get('s1')!.byId.has('t:null'))
  const emits = host.of('emitEvent').filter((a) => a[1] === 't:m1').length
  assert.equal(emits, 3) // first delta, the 121 ms one, and the closing
  assert.ok(!host.of('putEvent').some((a) => (a[1] as any).id === 't:m1'))
  const acts = host.of('setState').map((a) => a[2])
  // Thinking at start (step 7), no repeat for the first thinking block, Writing once, then Thinking again
  assert.deepEqual(acts.filter((a) => a === 'Writing' || a === 'Thinking'), ['Thinking', 'Writing', 'Thinking'])
})

test('a delta onto an event that is not an assistant event replaces it with a fresh one', async (t) => {
  const { host } = await turn(t, [
    { type: 'stream_event', event: { type: 'message_start', message: { id: 'm2' } } },
    { type: 'stream_event', event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'x' } } },
    RESULT_OK,
  ], { prep: (h) => { const p = h.ensureParsed(h.sessions.get('s1')!); const e = { id: 't:m2', kind: 'odd', ts: 0 }; p.events.push(e); p.byId.set(e.id, e) } })
  assert.equal(host.parsed.get('s1')!.byId.get('t:m2')!.kind, 'assistant')
  assert.equal(host.parsed.get('s1')!.byId.get('t:m2')!.text, 'x')
})

test('tool calls start with their activity; results applied with links; a Workflow script passed on', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', model: 'claude-x', content: [
      { type: 'tool_use', id: 'tu1', name: 'Bash', input: { command: 'ls' } },
      { type: 'tool_use', id: 'tu2', name: 'Workflow', input: { script: 'export const meta = {}' } },
      { type: 'tool_use', id: 'tu3', name: 'Read' },
    ] } },
    { type: 'user', message: { content: [
      { type: 'tool_result', tool_use_id: 'tu1', content: 'files' },
      { type: 'tool_result', tool_use_id: 'tu2', content: 'wf' },
      { type: 'tool_result', tool_use_id: 'missing', content: 'x' },
    ] }, tool_use_result: { stdout: 'files' } },
    RESULT_OK,
  ])
  assert.deepEqual(host.of('startTool'), [
    ['s1', 'tu1', 'Bash', { command: 'ls' }],
    ['s1', 'tu2', 'Workflow', { script: 'export const meta = {}' }],
    ['s1', 'tu3', 'Read', {}],
  ])
  const acts = host.of('setState').map((a) => a[2])
  assert.ok(acts.includes('Bash: sum(Bash)') && acts.includes('Workflow: sum(Workflow)'))
  assert.deepEqual(host.of('applyToolResult').map((a) => [a[0], a[2]]), [['tu1', { stdout: 'files' }], ['tu2', { stdout: 'files' }]])
  const links = host.of('resultLinks')
  assert.equal(links[0]![1], 'tu1')
  assert.equal(links[0]![4], undefined)
  assert.equal(links[0]![5], 'files')
  assert.equal(links[1]![4], 'export const meta = {}')
  assert.deepEqual(host.of('applyLinks')[1], ['s1', [{ link: 'tu2', script: 'export const meta = {}' }]])
  assert.ok(host.of('emitEvent').some((a) => a[1] === 'tu1'))
  // after the results: Thinking
  const i = host.calls.findIndex((c) => c.fn === 'applyLinks')
  assert.ok(host.calls.slice(i).some((c) => c.fn === 'setState' && c.args[2] === 'Thinking'))
})

test('text and thinking blocks are fed and emitted; lastText; sessionHealthy with askedAt; contextPct from the host', async (t) => {
  let clock = 5_000
  t.mock.method(Date, 'now', () => clock)
  const { host } = await turn(t, [], { steps: [
    { run: () => { clock = 6_000 } },
    { msg: { type: 'assistant', message: { id: 'a1', model: 'claude-x', content: [
      { type: 'thinking', thinking: 'hmm' },
      { type: 'text', text: '  Answer here  ' },
      { type: 'text', text: '   ' },
    ], usage: { input_tokens: 1000, cache_read_input_tokens: 9000 } } } },
    { run: () => { clock = 7_000 } },
    { msg: { type: 'user', message: { content: [] } } },
    { msg: { type: 'assistant', message: { id: 'a2', model: 'claude-x', content: [{ type: 'text', text: 'more' }], usage: { input_tokens: 150000, cache_creation_input_tokens: 100000 } } } },
    { msg: { type: 'assistant', message: { id: 'a3', model: '<synthetic>', content: [{ type: 'text', text: 'synthetic' }], usage: {} } } },
    { msg: { type: 'assistant', message: { id: 'a4', model: 'claude-x', content: [] } } },
    { msg: RESULT_OK },
  ], prep: (h) => { h.context.answer = (_id, _model, used) => (used === 10000 ? 7 : 100) } })
  assert.deepEqual(host.of('feedAssistantBlock').map((a) => [a[0], (a[1] as any).type]), [
    ['a1', 'thinking'], ['a1', 'text'], ['a1', 'text'], ['a2', 'text'], ['a3', 'text'],
  ])
  const emits = host.of('emitEvent').map((a) => a[1])
  assert.deepEqual(emits.slice(0, 3), ['th:a1', 't:a1', 't:a1'])
  const last = host.of('upsertSession').filter((a) => 'lastText' in (a[1] as object)).map((a) => (a[1] as any).lastText)
  assert.deepEqual(last, ['Answer here', 'more', 'synthetic'])
  assert.deepEqual(host.of('sessionHealthy'), [['s1', 5_000, 'claude-x'], ['s1', 7_000, 'claude-x']])
  const pct = host.of('upsertSession').filter((a) => 'contextPct' in (a[1] as object)).map((a) => (a[1] as any).contextPct)
  assert.deepEqual(pct, [7, 100]) // the host's answers, used as they are
  assert.deepEqual(host.of('contextPct'), [['s1', 'claude-x', 10000], ['s1', 'claude-x', 250000]])
})

test('contextPct: the host is asked with the session, the model and used; its answer is used exactly', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', model: 'claude-m', content: [], usage: { input_tokens: 100000, cache_read_input_tokens: 200000 } } },
    RESULT_OK,
  ], { prep: (h) => { h.context.answer = 30 } })
  assert.deepEqual(host.of('contextPct'), [['s1', 'claude-m', 300000]])
  const pct = host.of('upsertSession').filter((a) => 'contextPct' in (a[1] as object)).map((a) => (a[1] as any).contextPct)
  assert.deepEqual(pct, [30])
  assert.equal(host.sessions.get('s1')!.contextPct, 30)
})

test('contextPct: a missing or non-string model is passed as null', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', content: [], usage: { cache_creation_input_tokens: 5 } } },
    { type: 'assistant', message: { id: 'a2', model: 42, content: [], usage: { input_tokens: 6 } } },
    RESULT_OK,
  ], { prep: (h) => { h.context.answer = 1 } })
  assert.deepEqual(host.of('contextPct'), [['s1', null, 5], ['s1', null, 6]])
})

test('contextPct: no usage, or used of 0, never asks the host and sets nothing', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', model: 'claude-m', content: [{ type: 'text', text: 'hi' }] } },
    { type: 'assistant', message: { id: 'a2', model: 'claude-m', content: [], usage: {} } },
    { type: 'assistant', message: { id: 'a3', model: 'claude-m', content: [], usage: { input_tokens: 0, cache_read_input_tokens: 0 } } },
    RESULT_OK,
  ], { prep: (h) => { h.context.answer = 50 } })
  assert.equal(host.of('contextPct').length, 0)
  assert.ok(!host.of('upsertSession').some((a) => 'contextPct' in (a[1] as object)))
})

test('contextPct: a throwing host leaves contextPct as it was; the message and the stream go on', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', message: { id: 'a1', model: 'claude-m', content: [{ type: 'text', text: 'first' }], usage: { input_tokens: 10 } } },
    { type: 'assistant', message: { id: 'a2', model: 'claude-m', content: [{ type: 'text', text: 'second' }], usage: { input_tokens: 20 } } },
    RESULT_OK,
  ], { prep: (h) => { h.sessions.get('s1')!.contextPct = 12; h.context.throws = true } })
  assert.equal(host.of('contextPct').length, 2)
  assert.ok(!host.of('upsertSession').some((a) => 'contextPct' in (a[1] as object)))
  assert.equal(host.sessions.get('s1')!.contextPct, 12)
  assert.deepEqual(host.of('feedAssistantBlock').map((a) => a[0]), ['a1', 'a2'])
  assert.equal(host.sessions.get('s1')!.lastText, 'second')
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.equal(host.events('s1').filter((e) => e.kind === 'result').length, 1)
})

test('usage windows offered: fractions and percentages; missing parts null', async (t) => {
  const { host } = await turn(t, [
    { type: 'rate_limit_event', rate_limit_info: { status: 'allowed', unifiedWindows: {
      five_hour: { utilization: 0.25, resetsAt: 1000 }, seven_day: { utilization: 40, resetsAt: 2000 } } } },
    { type: 'rate_limit_event', rate_limit_info: { status: 'allowed', unifiedWindows: {
      five_hour: { utilization: null, resetsAt: 1000 }, seven_day: { utilization: 0.5, resetsAt: 0 } } } },
    { type: 'rate_limit_event', rate_limit_info: { status: 'allowed_warning' } },
    RESULT_OK,
  ])
  const offers = host.of('offerUsage').map((a) => [a[0], a[1]])
  assert.deepEqual(offers, [[{ pct: 25, resetsAt: 1_000_000 }, { pct: 40, resetsAt: 2_000_000 }], [null, null], [null, null]])
  assert.equal(host.of('blockSession').length, 0)
})

test('a refused limit on the subscription warns (kind null); the next error message stops it with the refused info', async (t) => {
  const info = { status: 'rejected', rateLimitType: 'five_hour', unifiedWindows: { five_hour: { utilization: 1, resetsAt: 99 } } }
  const { host } = await turn(t, [
    { type: 'rate_limit_event', rate_limit_info: info },
    { type: 'assistant', error: 'rate_limit', message: { id: 'a1', model: '<synthetic>', content: [{ type: 'text', text: 'Limit reached' }, { type: 'text', text: 'resets 5pm' }] } },
    { type: 'result', is_error: true, total_cost_usd: 0.25, result: 'Limit reached' },
  ])
  const blocks = host.of('blockSession')
  assert.equal(blocks.length, 2)
  assert.equal((blocks[0]![1] as any).kind, null)
  assert.equal((blocks[0]![1] as any).text, 'blocked: rate_limit')
  assert.deepEqual((blocks[0]![1] as any).facts.rateLimitInfo, info)
  assert.equal((blocks[1]![1] as any).kind, 'k:rate_limit')
  const facts = host.of('classifyApiError')[1]![0] as any
  assert.deepEqual({ ...facts, at: 0 }, { error: 'rate_limit', text: 'Limit reached\nresets 5pm', rateLimitInfo: info, builtIn: true, at: 0 })
  const notices = host.events('s1').filter((e) => e.kind === 'notice')
  assert.equal(notices.length, 1)
  assert.equal(notices[0]!.text, 'Limit reached\nresets 5pm')
  assert.equal(notices[0]!.tone, 'error')
  assert.equal(notices[0]!.blocker, 'k:rate_limit')
  assert.match(notices[0]!.id, /^e:/)
  assert.ok(!host.events('s1').some((e) => e.kind === 'assistant'))
  assert.ok(!host.events('s1').some((e) => e.kind === 'result'))
  assert.equal(host.sessions.get('s1')!.costUsd, 0.25)
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.equal(host.of('sessionHealthy').length, 0)
})

test('the same refused limit on another provider does not warn', async (t) => {
  const { host } = await turn(t, [
    { type: 'rate_limit_event', rate_limit_info: { status: 'rejected' } },
    { type: 'assistant', error: 'rate_limit', message: { content: [{ type: 'text', text: 'nope' }] } },
    { type: 'result', is_error: true },
  ], { providerId: 'or' })
  const blocks = host.of('blockSession')
  assert.equal(blocks.length, 1)
  const facts = host.of('classifyApiError')[0]![0] as any
  assert.equal(facts.builtIn, false)
  assert.equal(facts.rateLimitInfo, null)
})

test('an assistant error becomes a notice with its blocker; empty text falls back to the blocker text; ends idle, no result', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', error: 'server_error', message: { id: 'a1', content: [] } },
    { type: 'result', is_error: true, result: 'x' },
  ], { steps: [
    { msg: { type: 'assistant', error: 'server_error', message: { id: 'a1', content: [] } } },
    { throw: new Error('Claude Code process exited with code 1') },
  ] })
  const n = host.events('s1').find((e) => e.kind === 'notice')!
  assert.equal(n.text, 'blocked: server_error')
  assert.equal(n.blocker, 'k:server_error')
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.ok(!host.events('s1').some((e) => e.kind === 'result'))
  assert.ok(!host.of('notice').some((a) => String(a[1]).startsWith('Claude Code stopped')))
  assert.deepEqual(host.traces[0]!.ends, [0])
})

test('a blocker without a kind warns but does not stop the turn', async (t) => {
  const env = setup()
  t.after(() => env.host.cleanup())
  addSession(env.host, 's1')
  env.host.classifyApiError = (f) => ({ kind: null, tone: 'warn', text: 'warn ' + f.error })
  env.fq.scripts.push([{ msg: { type: 'assistant', error: 'overloaded', message: { content: [{ type: 'text', text: 'busy' }] } } }, { msg: RESULT_OK }])
  env.runner.sendPrompt('s1', 'go')
  await settle(env.runner.isRunning, 's1')
  const n = env.host.events('s1').find((e) => e.kind === 'notice')!
  assert.ok(!('blocker' in n))
  assert.equal(n.tone, 'warn')
  assert.ok(env.host.events('s1').some((e) => e.kind === 'result'))
})

test('auth_status with an error stops the session', async (t) => {
  const { host } = await turn(t, [
    { type: 'auth_status', error: '' },
    { type: 'auth_status', error: 'Invalid API key' },
    { type: 'result', is_error: true, result: 'Invalid API key' },
  ])
  const facts = host.of('classifyApiError').map((a) => a[0] as any)
  assert.equal(facts.length, 1)
  assert.equal(facts[0].error, 'authentication_failed')
  assert.equal(facts[0].text, 'Invalid API key')
  const n = host.events('s1').find((e) => e.kind === 'notice')!
  assert.equal(n.text, 'Invalid API key')
  assert.equal(n.blocker, 'k:authentication_failed')
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

for (const [status, kind] of [[401, 'authentication_failed'], [402, 'unknown'], [403, 'authentication_failed'], [429, 'rate_limit']] as const) {
  test(`a result with status ${status} and no error message before stops by ${kind}; cost still added`, async (t) => {
    const { host } = await turn(t, [
      { type: 'result', is_error: true, api_error_status: status, result: 'API Error ' + status, total_cost_usd: 0.1 },
    ], { prep: (h) => { h.sessions.get('s1')!.costUsd = 1 } })
    const facts = host.of('classifyApiError')[0]![0] as any
    assert.deepEqual({ ...facts, at: 0 }, { error: kind, status, text: 'API Error ' + status, rateLimitInfo: null, builtIn: true, at: 0 })
    const n = host.events('s1').find((e) => e.kind === 'notice')!
    assert.equal(n.text, 'API Error ' + status)
    assert.equal(n.blocker, 'k:' + kind)
    assert.equal(host.sessions.get('s1')!.costUsd, 1.1)
    assert.ok(!host.events('s1').some((e) => e.kind === 'result'))
    assert.equal(host.sessions.get('s1')!.state, 'idle')
  })
}

test('blocking_limit without a status: rate_limit, text from errors', async (t) => {
  const { host } = await turn(t, [
    { type: 'result', is_error: true, terminal_reason: 'blocking_limit', errors: ['too much', 'context'] },
  ])
  const facts = host.of('classifyApiError')[0]![0] as any
  assert.equal(facts.error, 'rate_limit')
  assert.equal(facts.status, null)
  assert.equal(facts.text, 'too much\ncontext')
})

test('a limit status after an error message does not stop twice; a 500 is a plain failed result', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant', error: 'rate_limit', message: { content: [{ type: 'text', text: 'limit' }] } },
    { type: 'result', is_error: true, api_error_status: 429 },
  ])
  assert.equal(host.of('classifyApiError').length, 1)
  const two = await turn(t, [{ type: 'result', is_error: true, api_error_status: 500, subtype: 'error_during_execution' }])
  assert.equal(two.host.of('classifyApiError').length, 0)
  const r = two.host.events('s1').find((e) => e.kind === 'result')!
  assert.equal(r.error, 'error_during_execution')
  assert.equal(two.host.sessions.get('s1')!.state, 'error')
})

test('a normal result event, ok', async (t) => {
  const { host } = await turn(t, [RESULT_OK], { prep: (h) => { h.sessions.get('s1')!.costUsd = 2 } })
  const r = host.events('s1').find((e) => e.kind === 'result')!
  assert.match(r.id, /^r:[0-9a-f-]{36}$/)
  assert.deepEqual({ ...r, id: 'x', ts: 0 }, { id: 'x', kind: 'result', ts: 0, ok: true, durationMs: 42, costUsd: 0.5, turns: 3, error: null })
  assert.equal(host.sessions.get('s1')!.costUsd, 2.5)
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

test('a failed result event: error text from errors, else result, else subtype, else Error; defaults', async (t) => {
  let clock = 100
  t.mock.method(Date, 'now', () => clock)
  const cases: Array<[unknown, string]> = [
    [{ type: 'result', is_error: true, errors: ['a', 'b'], result: 'r', subtype: 's' }, 'a\nb'],
    [{ type: 'result', is_error: true, errors: [], result: 'r', subtype: 's' }, 'r'],
    [{ type: 'result', is_error: true, subtype: 's' }, 's'],
    [{ type: 'result', is_error: true }, 'Error'],
  ]
  for (const [msg, error] of cases) {
    const { host } = await turn(t, [], { steps: [{ run: () => { clock += 30 } }, { msg }] })
    const r = host.events('s1').find((e) => e.kind === 'result')!
    assert.equal(r.ok, false)
    assert.equal(r.error, error)
    assert.equal(r.costUsd, null)
    assert.equal(r.turns, 0)
    assert.equal(r.durationMs, 30)
    assert.equal(host.sessions.get('s1')!.state, 'error')
  }
})

test("an agent's own messages are skipped; task_ messages go to sdkTask", async (t) => {
  const task = { type: 'system', subtype: 'task_progress', parent_tool_use_id: 'tu9', text: 'agent working' }
  const { host } = await turn(t, [
    task,
    { type: 'assistant', parent_tool_use_id: 'tu9', message: { id: 'sub', model: 'm', content: [{ type: 'text', text: 'sub text' }] } },
    { type: 'user', parent_tool_use_id: 'tu9', message: { content: [] } },
    { type: 'system', subtype: 'init', parent_tool_use_id: 'tu9', model: 'sub-model' },
    'not an object', null, 42, { type: 'unknown_thing' },
    RESULT_OK,
  ])
  assert.deepEqual(host.of('sdkTask'), [['s1', task]])
  assert.equal(host.of('feedAssistantBlock').length, 0)
  assert.equal(host.of('sessionHealthy').length, 0)
  assert.ok(!host.of('upsertSession').some((a) => (a[1] as any).model === 'sub-model'))
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

test('malformed messages are tolerated', async (t) => {
  const { host } = await turn(t, [
    { type: 'assistant' },
    { type: 'assistant', message: { content: 'str', usage: 'x' } },
    { type: 'assistant', message: { content: [null, 1, { type: 'tool_use' }] } },
    { type: 'user' },
    { type: 'user', message: { content: [{ type: 'tool_result' }] } },
    { type: 'stream_event' },
    { type: 'stream_event', event: { type: 'message_start' } },
    { type: 'stream_event', event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'x' } } },
    { type: 'rate_limit_event' },
    { type: 'result', is_error: false, duration_ms: 'x', num_turns: null, total_cost_usd: '1' },
  ])
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  const r = host.events('s1').find((e) => e.kind === 'result')!
  assert.equal(r.costUsd, null)
  assert.equal(r.turns, 0)
})
