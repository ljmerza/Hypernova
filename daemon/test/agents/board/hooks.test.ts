import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  world, A1, A2, A3, A4, A5, RUN, T0, SEC, MIN, end, agentLink, workflowLink, launch, storeJson, writeLines,
  metaFile, workerTranscript, said,
} from './host.ts'

test('hookActivity: an unknown id without a meta file is not counted and logged once; with one, counted with its label', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.hookActivity('S1', 'helper-1', 'x', 'Read', 'a')
    w.board.hookActivity('S1', 'helper-1', 'x', 'Read', 'b')
    w.board.hookActivity('S1', A1, 'Explore', 'Read', 'a')
    assert.equal(w.rec.sent.length, 0)
    assert.equal(w.board.agentsRunning('S1'), 0)
    assert.deepEqual(w.rec.logs, [
      ['agent hook not counted: no meta file for', 'helper-1', 'in', 'S1', '(a helper of Claude Code, or its file is still to come)'],
      ['agent hook not counted: no meta file for', A1, 'in', 'S1', '(a helper of Claude Code, or its file is still to come)'],
    ])
    w.board.hookActivity('S1', '../etc', 'x', 'Read', 'a')
    assert.equal(w.rec.logs.length, 2, 'not a safe id: nothing at all')
    storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Review the parser', toolUseId: 'toolu_1' }, T0)
    w.clock.now = T0 + SEC
    w.board.hookActivity('S1', A1, 'Explore', 'Read', 'parser.ts')
    const a = w.lastAgent(A1)!
    assert.equal(a.caption, 'Review the parser')
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.busyWith, 'Read: parser.ts')
    assert.equal(a.callCount, 1)
    assert.equal(a.recentTime, T0 + SEC)
    assert.equal(w.board.agentsRunning('S1'), 1)
  } finally { w.done() }
})

test('hookActivity brings an ended agent back; the summary same as the tool is just the tool', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'r' }, T0 + MIN)])
    w.clear()
    w.clock.now = T0 + 2 * MIN
    w.board.hookActivity('S1', A1, 'Explore', 'TodoWrite', 'TodoWrite')
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.closeTime, null)
    assert.equal(a.busyWith, 'TodoWrite')
    assert.equal(w.rec.sent.length, 1, 'sent at once')
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 1 }])
  } finally { w.done() }
})

test('hookToolDone: the last word tool becomes working, nothing sent nor counted', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.hookActivity('S1', A1, 'Explore', 'Bash', 'make')
    w.clear()
    w.clock.now = T0 + 11 * MIN
    w.board.hookToolDone('S1', A1)
    assert.equal(w.rec.sent.length, 0)
    assert.equal(w.rec.recounts.length, 0)
    w.board.hookToolDone('S1', 'unknown')
    // Its last hook is now: it's not quiet.
    w.clock.now = T0 + 15 * MIN
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
  } finally { w.done() }
})

test('hookLaunched and launchedInBackground', () => {
  const w = world()
  try {
    w.session('S1')
    assert.equal(w.board.launchedInBackground('S1', 'toolu_x'), false)
    w.board.hookLaunched('S1', 'toolu_x', { status: 'async_launched', agentId: A1 })
    w.board.hookLaunched('S1', 'toolu_y', { status: 'remote_launched' })
    w.board.hookLaunched('S1', 'toolu_z', { status: 'completed' })
    w.board.hookLaunched('S1', 'toolu_w', null)
    assert.equal(w.board.launchedInBackground('S1', 'toolu_x'), true)
    assert.equal(w.board.launchedInBackground('S1', 'toolu_y'), true)
    assert.equal(w.board.launchedInBackground('S1', 'toolu_z'), false)
    assert.equal(w.board.launchedInBackground('S1', 'toolu_w'), false)
    assert.equal(w.board.launchedInBackground('S2', 'toolu_x'), false)
  } finally { w.done() }
})

test('SubagentStop ends a running agent done with its last message as its report; one already ended stays as it was', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1')
    launch(w, 'S1', A2, 'toolu_2')
    w.board.applyLinks('S1', [end({ taskId: A2, status: 'failed', summary: 'broke' }, T0 + SEC)])
    w.clock.now = T0 + MIN
    w.board.hookSubagentStop('S1', A1, '  The parser is fine.  ', [])
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'finished')
    assert.equal(a.finalWords, 'The parser is fine.')
    assert.equal(a.closeTime, T0 + MIN)
    assert.equal(ev.status, 'completed')
    w.board.hookSubagentStop('S1', A2, 'whatever', [])
    assert.equal(w.lastAgent(A2)!.progress, 'broke')
    assert.equal(w.lastAgent(A2)!.finalWords, 'broke')
  } finally { w.done() }
})

test('the main Stop: an agent it no longer names ends (done with its report, stopped without), logged once', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    launch(w, 'S1', A2, 'toolu_2')
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0 + SEC, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'Report one' } }] })], T0 + 2 * SEC)
    writeLines(workerTranscript(w, 'S1', A2), [said({ ts: T0 + SEC, tools: [{ id: 'c', name: 'Bash', input: { command: 'x' } }] })], T0 + 3 * SEC)
    w.clock.now = T0 + MIN
    w.board.hookStop('S1', [])
    const a1 = w.lastAgent(A1)!
    assert.equal(a1.progress, 'finished')
    assert.equal(a1.finalWords, 'Report one')
    assert.equal(a1.closeTime, T0 + 2 * SEC, 'at its file\'s time')
    const a2 = w.lastAgent(A2)!
    assert.equal(a2.progress, 'halted')
    assert.equal(a2.closeTime, T0 + 3 * SEC)
    assert.deepEqual(w.rec.logs, [
      ["agent ended: the main turn's Stop no longer lists", A1, 'in', 'S1'],
      ["agent ended: the main turn's Stop no longer lists", A2, 'in', 'S1'],
    ])
    w.board.applyLinks('S1', [{ kind: 'resume', ts: T0 + 2 * MIN, agentId: A2 }])
    w.clock.now = T0 + 3 * MIN
    w.board.hookStop('S1', [])
    assert.equal(w.lastAgent(A2)!.progress, 'halted')
    assert.equal(w.rec.logs.length, 2, 'logged once per session and agent')
  } finally { w.done() }
})

test('the main Stop does not end: one it names, a workflow\'s, one with a parent, a foreground one, one just started, a waiting one', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't1', ts: T0 }),
      agentLink({ agentId: A2, toolUseId: 't2', ts: T0, background: false }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 }),
    ])
    storeJson(metaFile(w, 'S1', A3, RUN), { agentType: 'workflow-subagent', description: 'wf' }, T0)
    storeJson(metaFile(w, 'S1', A4), { agentType: 'general-purpose', description: 'child', parentAgentId: A1 }, T0)
    w.board.pollAgents()
    // A waiting one.
    storeJson(metaFile(w, 'S1', 'a5555555555555555'), { description: 'waits' }, T0)
    w.board.applyLinks('S1', [agentLink({ agentId: 'a5555555555555555', toolUseId: 't5', ts: T0 })])
    writeLines(workerTranscript(w, 'S1', 'a5555555555555555'), [
      said({ ts: T0, tools: [{ id: 'b', name: 'Bash', input: { command: 'sleep 99', run_in_background: true } }] }),
      { type: 'user', timestamp: new Date(T0 + SEC).toISOString(), message: { content: [{ type: 'tool_result', tool_use_id: 'b', content: 'bg' }] }, toolUseResult: { backgroundTaskId: 'bwait1' } },
      said({ ts: T0 + 2 * SEC, text: 'Waiting.', stop: 'end_turn' }),
      { type: 'attachment', timestamp: new Date(T0 + 2 * SEC).toISOString(), attachment: { type: 'hook_success', hookEvent: 'SubagentStop' } },
    ])
    w.clock.now = T0 + MIN
    // Just started: 1 s ago.
    w.board.applyLinks('S1', [agentLink({ agentId: A5, toolUseId: 't6', ts: T0 + MIN - SEC })])
    w.board.hookStop('S1', [
      { id: A1, type: 'local_agent', status: 'running', description: 'Named' },
      { id: 'bwait1', type: 'shell', status: 'running' },
    ])
    for (const id of [A1, A2, A3, A4, A5, 'a5555555555555555']) {
      assert.equal(w.board.agentOnBoard('S1', id)!.status, 'running', id)
    }
    assert.equal(w.rec.logs.length, 0)
    // The waiting one is waiting, even after its command is no longer listed... until it ends.
    w.fire()
    assert.equal(w.lastAgent('a5555555555555555')!.busyWith, 'Waiting for its background command')
  } finally { w.done() }
})

test('the main Stop\'s list: an agent the board never saw is added, a named ended status ends a known one, a workflow ended by its entry; no list does nothing', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1a2b3c4d' })])
    w.clock.now = T0 + MIN
    w.clear()
    w.board.hookStop('S1', 'not a list')
    w.board.hookStop('S1', undefined)
    assert.equal(w.rec.sent.length + w.rec.recounts.length + w.rec.counts.length, 0)
    w.board.hookStop('S1', [
      { id: A2, type: 'subagent', status: 'running', description: 'New one', agent_type: 'Explore' },
      { id: A3, type: 'subagent', status: 'completed', description: 'Never knew it' },
      { id: A1, type: 'subagent', status: 'killed' },
      { id: 'w1a2b3c4d', type: 'workflow', status: 'failed' },
      { id: 'bztk0kz3p', type: 'shell', status: 'running', description: 'Long sleeper', command: 'sleep 900' },
    ])
    const a2 = w.lastAgent(A2)!
    assert.equal(a2.progress, 'in_flight')
    assert.equal(a2.caption, 'New one')
    assert.equal(a2.variety, 'Explore')
    assert.equal(a2.launchTime, T0 + MIN)
    assert.equal(w.board.agentOnBoard('S1', A3), null)
    assert.equal(w.lastAgent(A1)!.progress, 'halted')
    assert.equal(w.lastWorkflow(RUN)!.progress, 'broke')
    assert.equal(w.host.shells.list('S1')[0]!.ref, 'bztk0kz3p')
    assert.equal(w.board.agentsRunning('S1'), 1)
  } finally { w.done() }
})
