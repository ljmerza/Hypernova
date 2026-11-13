import { test } from 'node:test'
import assert from 'node:assert/strict'
import { world, A1, A2, RUN, T0, SEC, MIN, workflowLink, launch, writeJson, writeLines, metaFile, agentFile, said, answered, subagentStopLine } from './host.ts'

test('task_started: an agent (with its parent); a workflow or shell type ignored; an unsafe id ignored', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.sdkTask('S1', { type: 'system', subtype: 'task_started', task_id: A1, tool_use_id: 'toolu_01AB', description: 'Review the parser', subagent_type: 'Explore', task_type: 'local_agent', is_backgrounded: true })
    let a = w.lastAgent(A1)!
    assert.equal(a.status, 'running')
    assert.equal(a.label, 'Review the parser')
    assert.equal(a.type, 'Explore')
    assert.equal(a.toolUseId, 'toolu_01AB')
    assert.equal(a.background, true)
    assert.equal(a.startedAt, T0)
    w.board.sdkTask('S1', { subtype: 'task_started', task_id: 'sdk_child_1', description: 'Child', parent_task_id: A1, is_backgrounded: false })
    const child = w.lastAgent('sdk_child_1')!
    assert.equal(child.parentAgentId, A1)
    assert.equal(child.background, false)
    w.board.sdkTask('S1', { subtype: 'task_started', task_id: 'w123', task_type: 'local_workflow' })
    w.board.sdkTask('S1', { subtype: 'task_started', task_id: 'b123', task_type: 'local_bash' })
    w.board.sdkTask('S1', { subtype: 'task_started', task_id: '../x' })
    w.board.sdkTask('S1', null)
    assert.equal(w.board.agentOnBoard('S1', 'w123'), null)
    assert.equal(w.board.agentOnBoard('S1', 'b123'), null)
    assert.equal(w.board.agentsRunning('S1'), 2)
    void a
    a = w.lastAgent(A1)!
  } finally { w.done() }
})

test('task_progress: tokens, tool count, activity held back 1.5 s after a hook', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.sdkTask('S1', { subtype: 'task_started', task_id: A1, description: 'x' })
    w.clock.now = T0 + 5 * SEC
    w.board.sdkTask('S1', { subtype: 'task_progress', task_id: A1, usage: { total_tokens: 20100, tool_uses: 3, duration_ms: 4000 }, summary: 'Reading parser.ts', last_tool_name: 'Read' })
    w.fire()
    let a = w.lastAgent(A1)!
    assert.equal(a.tokens, 20100)
    assert.equal(a.toolUses, 3)
    assert.equal(a.activity, 'Reading parser.ts')
    assert.equal(a.lastActivityAt, T0 + 5 * SEC)
    writeJson(metaFile(w, 'S1', A1), { description: 'x' }, T0)
    w.clock.now = T0 + 10 * SEC
    w.board.hookActivity('S1', A1, 'Explore', 'Bash', 'make')
    w.clock.now = T0 + 11 * SEC
    w.board.sdkTask('S1', { subtype: 'task_progress', task_id: A1, usage: { total_tokens: 30000, tool_uses: 'x' }, last_tool_name: 'Grep' })
    w.fire()
    a = w.lastAgent(A1)!
    assert.equal(a.activity, 'Bash: make')
    assert.equal(a.tokens, 30000)
    w.clock.now = T0 + 12 * SEC
    w.board.sdkTask('S1', { subtype: 'task_progress', task_id: A1, last_tool_name: 'Grep' })
    w.fire()
    assert.equal(w.lastAgent(A1)!.activity, 'Grep')
  } finally { w.done() }
})

test('task_updated: an agent, a workflow, a command; done while waiting not ending it', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1' }),
      { kind: 'shell', ts: T0, taskId: 'b1', toolUseId: 'tb', monitor: false, command: 'sleep 1', description: null, until: 0, output: null },
    ])
    w.board.sdkTask('S1', { subtype: 'task_updated', task_id: A1, patch: { status: 'running' } })
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
    w.board.sdkTask('S1', { subtype: 'task_updated', task_id: A1, patch: { status: 'failed', end_time: T0 + 30 * SEC } })
    assert.equal(w.lastAgent(A1)!.status, 'error')
    assert.equal(w.lastAgent(A1)!.endedAt, T0 + 30 * SEC)
    assert.equal(ev.status, 'failed')
    w.board.sdkTask('S1', { subtype: 'task_updated', task_id: 'w1', patch: { status: 'completed' } })
    assert.equal(w.lastWorkflow(RUN)!.status, 'done')
    w.board.sdkTask('S1', { subtype: 'task_updated', task_id: 'b1', patch: { status: 'killed', end_time: T0 + 40 * SEC } })
    assert.equal(w.host.shells.list('S1')[0]!.status, 'stopped')

    // done while it waits on its own command: not ended.
    launch(w, 'S1', A2, 'toolu_2')
    writeLines(agentFile(w, 'S1', A2), [
      said({ ts: T0, tools: [{ id: 'c', name: 'Bash', input: { command: 'sleep 99', run_in_background: true } }] }),
      answered({ ts: T0 + 100, toolUseId: 'c', result: { backgroundTaskId: 'b2' } }),
      said({ ts: T0 + SEC, text: 'Waiting.', stop: 'end_turn' }),
      subagentStopLine(T0 + SEC),
    ])
    w.clock.now = T0 + MIN
    w.board.sdkTask('S1', { subtype: 'task_updated', task_id: A2, patch: { status: 'completed' } })
    w.fire()
    assert.equal(w.lastAgent(A2)!.status, 'running')
    assert.equal(w.lastAgent(A2)!.activity, 'Waiting for its background command')
  } finally { w.done() }
})

test('task_notification: an agent ended with its usage; a waiting summary believed', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_01AB')
    w.clock.now = T0 + 3 * MIN
    w.board.sdkTask('S1', { subtype: 'task_notification', task_id: A1, tool_use_id: 'toolu_01AB', status: 'completed', summary: 'Agent "Review the parser" finished', usage: { total_tokens: 171000, tool_uses: 44, duration_ms: 134000 } })
    const a = w.lastAgent(A1)!
    assert.equal(a.status, 'done')
    assert.equal(a.tokens, 171000)
    assert.equal(a.toolUses, 44)
    assert.equal(a.endedAt, T0 + 134000)
    assert.equal(a.result, 'Agent "Review the parser" finished')
    assert.equal(ev.status, 'completed')
    w.board.sdkTask('S1', { subtype: 'task_notification', task_id: A2, status: 'completed', summary: 'Agent "Fix" is waiting on its own background work' })
    assert.equal(w.lastAgent(A2)!.status, 'running')
    assert.equal(w.lastAgent(A2)!.startedAt, T0 + 3 * MIN)
  } finally { w.done() }
})
