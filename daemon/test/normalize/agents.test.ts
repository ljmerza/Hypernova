import { test } from 'node:test'
import assert from 'node:assert/strict'
import { iso, json, newReader, T0 } from './fakes.ts'

const call = (uuid: string, at: number, blocks: unknown[], extra: Record<string, unknown> = {}) =>
  ({ type: 'assistant', uuid, timestamp: iso(at), message: { id: `m-${uuid}`, model: 'claude-test-1', content: blocks, usage: { output_tokens: 1 } }, ...extra })
const results = (uuid: string, at: number, blocks: unknown, toolUseResult?: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'user', uuid, timestamp: iso(at), message: { content: blocks }, toolUseResult, ...extra })
const notification = (taskId: string, status: string, more = '') =>
  `<task-notification>\n<task-id>${taskId}</task-id>\n<tool-use-id>tu-agent</tool-use-id>\n<status>${status}</status>\n<summary>Agent "Explore" ${status}</summary>${more}\n</task-notification>`

test('a background agent: launch, notification from three places counted once, usage later', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, call('a1', 10, [{ type: 'tool_use', id: 'tu-agent', name: 'Agent', input: { description: 'Explore', subagent_type: 'Explore', prompt: 'p', run_in_background: true } }]))
  r.readLine(st, results('u1', 20, [{ type: 'tool_result', tool_use_id: 'tu-agent', content: 'Launched' }], { status: 'async_launched', agentId: 'ag-1', description: 'Explore', prompt: 'p' }))
  const ev = st.byId.get('tu-agent') as any
  assert.equal(ev.status, 'running')
  assert.deepEqual(json(st.links), [{ kind: 'agent', ts: T0 + 20, toolUseId: 'tu-agent', agentId: 'ag-1', label: 'Explore', type: 'Explore', model: null, background: true, report: null }])
  st.links.length = 0

  const text = notification('a-77', 'completed')
  r.readLine(st, { type: 'queue-operation', operation: 'enqueue', timestamp: iso(30), content: text })
  r.readLine(st, { type: 'attachment', uuid: 'at1', timestamp: iso(31), attachment: { type: 'queued_command', prompt: text, commandMode: 'task-notification', origin: { kind: 'task-notification' } } })
  r.readLine(st, results('u2', 32, text, undefined))
  assert.equal(st.links.length, 1)
  assert.deepEqual(json(st.links[0]), { kind: 'end', ts: T0 + 30, taskId: 'a-77', toolUseId: 'tu-agent', status: 'completed', summary: 'Agent "Explore" completed', result: null, tokens: null, toolUses: null, durationMs: null, agentCount: null, agentsError: null, waiting: null })
  assert.deepEqual([ev.status, ev.output, ev.durationMs], ['done', null, 20])
  assert.deepEqual([...st.changed], ['tu-agent'])
  assert.equal(st.queue.length, 0) // tagged content isn't the owner's
  assert.equal(st.events.length, 1) // the notification isn't a prompt

  // the same with usage, later: counted again, once
  const withUsage = { type: 'attachment', uuid: 'at2', timestamp: iso(40), attachment: { type: 'queued_command', prompt: [{ type: 'text', text }], commandMode: 'task-notification', usage: { totalTokens: 900, toolUses: 'x', durationMs: 4000 } } }
  r.readLine(st, withUsage)
  r.readLine(st, { ...withUsage, uuid: 'at3' })
  assert.equal(st.links.length, 2)
  assert.deepEqual([(st.links[1] as any).tokens, (st.links[1] as any).toolUses, (st.links[1] as any).durationMs], [900, null, 4000])
  assert.equal(ev.durationMs, 20) // already finished
})

test('a resumed agent notifying again', () => {
  const { r } = newReader()
  const st = r.openState()
  const text = notification('ag-5', 'completed')
  r.readLine(st, results('u1', 1, text))
  r.readLine(st, results('u2', 2, text))
  assert.equal(st.links.length, 1)
  r.readLine(st, call('a1', 3, [{ type: 'tool_use', id: 'tu-send', name: 'SendMessage', input: { to: 'ag-5' } }]))
  r.readLine(st, results('u3', 4, [{ type: 'tool_result', tool_use_id: 'tu-send', content: 'resumed' }], { resumedAgentId: 'ag-5' }))
  assert.deepEqual(json(st.links[1]), { kind: 'resume', ts: T0 + 4, agentId: 'ag-5' })
  r.readLine(st, results('u5', 5, text))
  assert.equal(st.links.length, 3)
  assert.equal(st.links[2].kind, 'end')
})

test('waiting agents and background commands end without finishing a launcher', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, call('a1', 10, [{ type: 'tool_use', id: 'tu-agent', name: 'Task', input: {} }]))
  r.readLine(st, results('u1', 20, [{ type: 'tool_result', tool_use_id: 'tu-agent', content: 'Launched' }], { status: 'async_launched', agentId: 'a-1' }))
  r.readLine(st, results('u2', 30, notification('a-1', 'completed', '<note>It is waiting on its own background work.</note>')))
  assert.equal((st.links.at(-1) as any).waiting, true)
  assert.equal(st.byId.get('tu-agent')!.kind === 'tool' && (st.byId.get('tu-agent') as any).status, 'running')
  r.readLine(st, results('u3', 40, notification('b-1', 'failed')))
  assert.equal((st.byId.get('tu-agent') as any).status, 'running')
  r.readLine(st, results('u4', 50, notification('a-1', 'failed')))
  assert.deepEqual([(st.byId.get('tu-agent') as any).status, (st.byId.get('tu-agent') as any).output], ['error', 'Agent "Explore" failed'])
})

test('a foreground agent with a report, and a failing one', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, call('a1', 0, [{ type: 'tool_use', id: 't1', name: 'Agent', input: { description: 'Look' } }]))
  r.readLine(st, results('u1', 5000, [{ type: 'tool_result', tool_use_id: 't1', content: [{ type: 'text', text: 'raw' }] }],
    { status: 'completed', agentId: 'ag', content: [{ type: 'text', text: 'Report' }], totalDurationMs: 1234, totalTokens: 50, totalToolUseCount: 3 }))
  const ev = st.byId.get('t1') as any
  assert.deepEqual([ev.output, ev.durationMs, ev.status], ['Report', 1234, 'done'])
  assert.deepEqual(json((st.links[0] as any).report), { result: 'Report', tokens: 50, toolUses: 3, durationMs: 1234 })
  r.readLine(st, call('a2', 6000, [{ type: 'tool_use', id: 't2', name: 'Agent', input: {} }]))
  r.readLine(st, results('u2', 7000, [{ type: 'tool_result', tool_use_id: 't2', content: 'bad', is_error: true }], 'Error'))
  assert.deepEqual(json(st.links[1]), { kind: 'failed', ts: T0 + 7000, toolUseId: 't2' })
})

test('workflows: kept scripts, phases, several results in one line', () => {
  const { r } = newReader()
  const st = r.openState()
  const script = 'export const meta = { name: "Ship", phases: [{ title: "Build", detail: "compile" }, { title: "Test" }] }'
  r.readLine(st, call('a1', 0, [
    { type: 'tool_use', id: 'w1', name: 'Workflow', input: { script } },
    { type: 'tool_use', id: 'r1', name: 'Read', input: { file_path: '/x/y' } },
    { type: 'tool_use', id: 'b1', name: 'Bash', input: { command: 'sleep 100', run_in_background: true } },
  ]))
  assert.equal((st.byId.get('w1') as any).summary, 'Ship')
  r.readLine(st, results('u1', 10, [
    { type: 'tool_result', tool_use_id: 'w1', content: 'started' },
    { type: 'tool_result', tool_use_id: 'r1', content: 'a\nb' },
    { type: 'tool_result', tool_use_id: 'b1', content: 'Command running in background with ID: bg1' },
  ], { status: 'async_launched', runId: 'run-1', taskId: 'w-9', workflowName: 'Ship it' }))
  // only the launcher's links: Read and Bash aren't looked at with several results
  assert.equal(JSON.stringify(st.links), JSON.stringify([
    { kind: 'workflow', ts: T0 + 10, toolUseId: 'w1', runId: 'run-1', taskId: 'w-9', name: 'Ship it', summary: null, phases: [{ title: 'Build', detail: 'compile' }, { title: 'Test', detail: null }] },
  ]))
  assert.equal((st.byId.get('w1') as any).summary, 'Ship it')
  assert.equal((st.byId.get('r1') as any).output, '2 lines')
  // the script was dropped: a second result has no phases
  r.readLine(st, results('u2', 20, [{ type: 'tool_result', tool_use_id: 'w1', content: 'again' }], { status: 'async_launched', runId: 'run-1' }))
  assert.deepEqual((st.links[1] as any).phases, [])
  // the workflow's notification finishes it
  r.readLine(st, results('u3', 30, '<task-notification><task-id>w-9</task-id><tool-use-id>w1</tool-use-id><status>killed</status></task-notification>'))
  assert.deepEqual([(st.byId.get('w1') as any).status, (st.byId.get('w1') as any).output], ['done', 'Stopped'])
  assert.ok(st.changed.has('w1'))
})

test('a lone Bash result gives a shell link; TaskStop gives a stop link', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, call('a1', 0, [{ type: 'tool_use', id: 'b1', name: 'Bash', input: { command: 'npm run dev', description: 'Dev server', run_in_background: true } }]))
  r.readLine(st, results('u1', 10, [{ type: 'tool_result', tool_use_id: 'b1', content: 'Command running in background with ID: bg1. Output is being written to: /t/tasks/bg1.output' }],
    { stdout: '', stderr: '', backgroundTaskId: 'bg1' }))
  assert.equal(JSON.stringify(st.links), JSON.stringify([{ kind: 'shell', ts: T0 + 10, taskId: 'bg1', toolUseId: 'b1', monitor: false, command: 'npm run dev', description: 'Dev server', until: 0, output: '/t/tasks/bg1.output' }]))
  assert.equal((st.byId.get('b1') as any).output, 'Command running in background with ID: bg1. Output is being written to: /t/tasks/bg1.output')
  r.readLine(st, call('a2', 20, [{ type: 'tool_use', id: 's1', name: 'TaskStop', input: { task_id: 'bg1' } }, { type: 'tool_use', id: 'g1', name: 'Glob', input: { pattern: '*' } }]))
  r.readLine(st, results('u2', 30, [{ type: 'tool_result', tool_use_id: 's1', content: 'stopped' }, { type: 'tool_result', tool_use_id: 'g1', content: 'x' }], { message: 'ok' }))
  assert.deepEqual(json(st.links[1]), { kind: 'stop', ts: T0 + 30, taskId: 'bg1' })
  assert.equal(st.links.length, 2)
  // a result for an unknown call, alone in its line
  r.readLine(st, results('u3', 40, [{ type: 'tool_result', tool_use_id: 'zz', content: 'x' }], { agentId: 'ag', status: 'completed', prompt: 'p' }))
  assert.equal(st.links[2].kind, 'agent')
})

test('sub-agent lines are ignored except in an agent file', () => {
  const { r } = newReader()
  const main = r.openState()
  const side = { isSidechain: true }
  const lines = [
    call('a1', 0, [{ type: 'tool_use', id: 't1', name: 'Read', input: { file_path: '/a' } }, { type: 'text', text: 'side words' }], side),
    results('u1', 1, [{ type: 'tool_result', tool_use_id: 't1', content: 'x' }], undefined, side),
    { type: 'system', subtype: 'informational', level: 'warning', content: 'side warning', timestamp: iso(2), uuid: 's1', ...side },
    { type: 'user', uuid: 'u2', timestamp: iso(3), message: { content: notification('a-9', 'completed') }, ...side },
  ]
  for (const l of lines) r.readLine(main, l)
  assert.deepEqual(main.events, [])
  assert.deepEqual(main.links, [])
  assert.equal(main.model, null)
  const agent = r.openState(true)
  for (const l of lines) r.readLine(agent, l)
  assert.deepEqual(agent.events.map((e) => e.id), ['t1', 't:m-a1', 's1'])
  assert.equal(agent.links.length, 1)
})
