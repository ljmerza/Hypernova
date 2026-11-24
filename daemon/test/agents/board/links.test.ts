import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import {
  world, A1, A2, A3, RUN, T0, SEC, MIN, end, agentLink, workflowLink, launch, writeJson, metaFile, setTime,
} from './host.ts'

test('an agent launched in the background: its call left running, its notification ends it once and closes the call', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1')
    assert.equal(w.board.launchedInBackground('S1', 'toolu_1'), true)
    assert.equal(ev.status, 'running')
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.caption, 'Review the parser')
    assert.equal(a.variety, 'Explore')
    assert.equal(a.launchTime, T0)
    assert.equal(w.board.agentsRunning('S1'), 1)
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 1 }])

    w.clock.now = T0 + 5 * MIN
    w.clear()
    w.board.applyLinks('S1', [end({ taskId: A1, toolUseId: 'toolu_1', status: 'completed', summary: 'Agent "Review the parser" finished', result: 'All good', tokens: 1234, toolUses: 7, durationMs: 134000 }, w.clock.now)])
    const done = w.lastAgent(A1)!
    assert.equal(done.progress, 'finished')
    assert.equal(done.closeTime, T0 + 134000)
    assert.equal(done.units, 1234)
    assert.equal(done.callCount, 7)
    assert.equal(done.finalWords, 'All good')
    assert.equal(ev.status, 'completed')
    assert.equal(w.rec.finished.length, 1)
    assert.deepEqual(w.rec.finished[0]!.end, { status: 'completed', summary: null, durationMs: 134000 })
    assert.deepEqual(w.rec.emitted, [{ sessionId: 'S1', eventId: 'toolu_1' }])
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 0 }])

    // A second copy changes nothing.
    w.clear()
    w.clock.now += MIN
    w.board.applyLinks('S1', [end({ taskId: A1, toolUseId: 'toolu_1', status: 'completed', summary: 'Agent "Review the parser" finished', result: 'All good', tokens: 1234, toolUses: 7, durationMs: 134000 }, w.clock.now)])
    w.fire()
    assert.equal(w.rec.sent.length, 0)
    assert.equal(w.rec.emitted.length, 0)
    assert.equal(w.rec.running.length, 0)
  } finally { w.done() }
})

test('a failed agent: the notification ends it error with its summary', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [end({ taskId: A1, toolUseId: 'toolu_1', status: 'failed', summary: 'Agent "x" failed: boom' }, T0 + MIN)])
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'broke')
    assert.equal(a.finalWords, 'Agent "x" failed: boom')
    assert.equal(a.closeTime, T0 + MIN)
    assert.equal(ev.status, 'failed')
  } finally { w.done() }
})

test('a status word not understood or still going counts as stopped', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    launch(w, 'S1', A2, 'toolu_2')
    w.board.applyLinks('S1', [
      end({ taskId: A1, status: 'weird' }, T0 + MIN),
      end({ taskId: A2, status: 'running' }, T0 + MIN),
    ])
    assert.equal(w.lastAgent(A1)!.progress, 'halted')
    assert.equal(w.lastAgent(A2)!.progress, 'halted')
  } finally { w.done() }
})

test('a foreground call\'s report ends it done with its totals', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = w.toolEvent('S1', 'toolu_fg')
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 'toolu_fg', ts: T0, background: false, label: 'Look', report: { result: 'Found it', tokens: 5000, toolUses: 12, durationMs: 30000 } })])
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'finished')
    assert.equal(a.detached, false)
    assert.equal(a.closeTime, T0 + 30000)
    assert.equal(a.units, 5000)
    assert.equal(a.callCount, 12)
    assert.equal(a.finalWords, 'Found it')
    assert.equal(ev.status, 'completed')
    assert.equal(w.board.launchedInBackground('S1', 'toolu_fg'), false)
    assert.equal(w.board.agentsRunning('S1'), 0)
  } finally { w.done() }
})

test('SendMessage wakes an ended agent and the next notification ends it again', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'first' }, T0 + MIN)])
    assert.equal(w.lastAgent(A1)!.progress, 'finished')
    w.clear()
    w.board.applyLinks('S1', [{ kind: 'resume', ts: T0 + 2 * MIN, agentId: A1 }])
    const back = w.lastAgent(A1)!
    assert.equal(back.progress, 'in_flight')
    assert.equal(back.closeTime, null)
    assert.equal(back.finalWords, null)
    assert.equal(back.recentTime, T0 + 2 * MIN)
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 1 }])
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'second' }, T0 + 3 * MIN)])
    const again = w.lastAgent(A1)!
    assert.equal(again.progress, 'finished')
    assert.equal(again.closeTime, T0 + 3 * MIN)
    assert.equal(again.finalWords, 'second')
  } finally { w.done() }
})

test('a workflow linked to its run: its phases, task id and name; its notification ends it with its totals', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = w.toolEvent('S1', 'toolu_wf')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_wf', ts: T0, taskId: 'w1a2b3c4d', name: 'parser-survey', summary: 'Survey it', phases: [{ title: 'Survey', detail: 'Read' }] })])
    const wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'in_flight')
    assert.equal(wf.handle, 'parser-survey')
    assert.equal(wf.gist, 'Survey it')
    assert.equal(wf.backgroundRef, 'w1a2b3c4d')
    assert.equal(wf.callRef, 'toolu_wf')
    assert.deepEqual(wf.stages, [{ heading: 'Survey', subline: 'Read' }])
    assert.equal(w.board.launchedInBackground('S1', 'toolu_wf'), true)
    assert.equal(w.board.agentsRunning('S1'), 1, 'a running workflow keeps the session busy')
    assert.equal(w.board.backgroundRunning('S1'), true)

    w.board.applyLinks('S1', [end({ taskId: 'w1a2b3c4d', status: 'completed', tokens: 9000, toolUses: 40, agentCount: 3, durationMs: 60000 }, T0 + 5 * MIN)])
    const done = w.lastWorkflow(RUN)!
    assert.equal(done.progress, 'finished')
    assert.equal(done.closeTime, T0 + 60000)
    assert.equal(done.units, 9000)
    assert.equal(done.callCount, 40)
    assert.equal(done.workerCount, 3)
    assert.equal(ev.status, 'completed')
    assert.equal(w.board.agentsRunning('S1'), 0)
  } finally { w.done() }
})

test('a workflow link with a run id that is not one is ignored, and an unnamed one is "workflow"', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: '../wf_1', toolUseId: 't', ts: T0 }), workflowLink({ runId: null, toolUseId: 't2', ts: T0 })])
    assert.equal(w.rec.sent.length, 0)
    w.board.applyLinks('S1', [workflowLink({ runId: 'wf_1', toolUseId: 't3', ts: T0 })])
    assert.equal(w.lastWorkflow('wf_1')!.handle, 'workflow')
  } finally { w.done() }
})

test('TaskStop on a workflow, an agent and a command', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      workflowLink({ runId: RUN, toolUseId: 'toolu_wf', ts: T0, taskId: 'w1' }),
      agentLink({ agentId: A1, toolUseId: 'toolu_a', ts: T0 }),
      { kind: 'shell', ts: T0, taskId: 'b1', toolUseId: 'toolu_b', monitor: false, command: 'sleep 9', description: 'Sleep', until: 0, output: null },
    ])
    assert.equal(w.host.shells.list('S1')[0]!.progress, 'in_flight')
    w.board.applyLinks('S1', [
      { kind: 'stop', ts: T0 + MIN, taskId: 'w1' },
      { kind: 'stop', ts: T0 + MIN, taskId: A1 },
      { kind: 'stop', ts: T0 + MIN, taskId: 'b1' },
    ])
    assert.equal(w.lastWorkflow(RUN)!.progress, 'halted')
    assert.equal(w.lastWorkflow(RUN)!.closeTime, T0 + MIN)
    assert.equal(w.lastAgent(A1)!.progress, 'halted')
    assert.equal(w.lastAgent(A1)!.closeTime, T0 + MIN)
    const sh = w.host.shells.list('S1')[0]!
    assert.equal(sh.progress, 'halted')
    assert.equal(w.host.shells.running('S1'), 0)
    // Claude Code's word stands: a later notification may still say how it ended.
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'r' }, T0 + 2 * MIN)])
    assert.equal(w.lastAgent(A1)!.progress, 'finished')
    assert.equal(w.lastAgent(A1)!.closeTime, T0 + MIN, 'its earlier end time stays')
  } finally { w.done() }
})

test('a failed or interrupted call stops its running agent, and one whose meta file is read later', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [{ kind: 'failed', ts: T0 + MIN, toolUseId: 'toolu_1' }])
    assert.equal(w.lastAgent(A1)!.progress, 'halted')
    assert.equal(ev.status, 'stopped')

    // The meta file of an agent whose call failed is only read later.
    w.board.applyLinks('S1', [{ kind: 'failed', ts: T0 + MIN, toolUseId: 'toolu_2' }])
    writeJson(metaFile(w, 'S1', A2), { agentType: 'Explore', description: 'Late', toolUseId: 'toolu_2' }, T0 + 30 * SEC)
    setTime(w.sub('S1'), T0 + 30 * SEC)
    w.board.pollAgents()
    const late = w.lastAgent(A2)!
    assert.equal(late.progress, 'halted')
    assert.equal(late.closeTime, T0 + 30 * SEC)
    assert.equal(w.board.agentsRunning('S1'), 0)
  } finally { w.done() }
})

test('a quiet applyLinks sends nothing and logs nothing, but the running count is still published', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = w.toolEvent('S1', 'toolu_1')
    let quietInside = false
    const realRecount = w.host.shells.recount
    w.host.shells.recount = id => { quietInside ||= w.board.quiet(); realRecount(id) }
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 'toolu_1', ts: T0 }), agentLink({ agentId: A2, toolUseId: 'toolu_2', ts: T0 })], true)
    assert.equal(w.rec.sent.length, 0)
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 2 }])
    assert.equal(quietInside, true)
    assert.equal(w.board.quiet(), false)
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed' }, T0 + MIN)], true)
    assert.equal(ev.status, 'completed', 'its call still ends')
    assert.equal(w.rec.emitted.length, 0, 'but no event is emitted while quiet')
    w.fire()
    assert.equal(w.rec.sent.length, 0, 'nothing kept to go out later')
    assert.equal(w.rec.logs.length, 0)
    assert.deepEqual(w.rec.running.at(-1), { sessionId: 'S1', n: 1 })
  } finally { w.done() }
})

test('a run started again: under its new call, the old call stopped, the old task\'s late end only closes the old call', () => {
  const w = world()
  try {
    w.session('S1')
    const old = w.toolEvent('S1', 'toolu_old')
    const neu = w.toolEvent('S1', 'toolu_new')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_old', ts: T0, taskId: 'wold', name: 'n' })])
    w.board.applyLinks('S1', [end({ taskId: 'wold', toolUseId: 'toolu_old', status: 'completed', tokens: 10, toolUses: 2, agentCount: 1 }, T0 + MIN)])
    assert.equal(w.lastWorkflow(RUN)!.progress, 'finished')
    assert.equal(w.lastWorkflow(RUN)!.units, 10)
    // Started again; the old call already ended.
    const old2 = w.toolEvent('S1', 'toolu_old2')
    void old2
    w.clear()
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_new', ts: T0 + 2 * MIN, taskId: 'wnew' })])
    let wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'in_flight')
    assert.equal(wf.callRef, 'toolu_new')
    assert.equal(wf.backgroundRef, 'wnew')
    assert.equal(wf.launchTime, T0 + 2 * MIN)
    assert.equal(wf.closeTime, null)
    assert.equal(wf.units, null, 'the reported totals forgotten')
    assert.equal(old.status, 'completed')
    assert.equal(neu.status, 'running')
    // The old task's late notification or Stop mustn't end it.
    w.board.applyLinks('S1', [end({ taskId: 'wold', toolUseId: 'toolu_old', status: 'completed' }, T0 + 3 * MIN)])
    w.board.applyLinks('S1', [{ kind: 'stop', ts: T0 + 3 * MIN, taskId: 'wold' }])
    wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'in_flight')
    // A transcript read again replays the older call: not started again.
    w.board.applyLinks('S1', [
      workflowLink({ runId: RUN, toolUseId: 'toolu_old', ts: T0, taskId: 'wold', name: 'n' }),
      workflowLink({ runId: RUN, toolUseId: 'toolu_new', ts: T0 + 2 * MIN, taskId: 'wnew' }),
    ], true)
    assert.equal(w.board.listAgents('S1').pipelines[0]!.callRef, 'toolu_new')
    assert.equal(w.board.listAgents('S1').pipelines[0]!.launchTime, T0 + 2 * MIN)
    assert.equal(w.board.listAgents('S1').pipelines[0]!.progress, 'in_flight')
    w.board.applyLinks('S1', [end({ taskId: 'wnew', toolUseId: 'toolu_new', status: 'completed' }, T0 + 4 * MIN)])
    assert.equal(w.lastWorkflow(RUN)!.progress, 'finished')
    assert.equal(neu.status, 'completed')
  } finally { w.done() }
})

test('a run started again while its old call still runs: the old call stopped with no duration; its late end closes only it', () => {
  const w = world()
  try {
    w.session('S1')
    const old = w.toolEvent('S1', 'toolu_old')
    w.toolEvent('S1', 'toolu_new')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_old', ts: T0, taskId: 'wold' })])
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_new', ts: T0 + MIN, taskId: 'wnew' })])
    assert.equal(old.status, 'stopped')
    assert.deepEqual(w.rec.finished[0]!.end, { status: 'stopped', summary: null, durationMs: null })
    // A late notification naming the old call (and an unknown task) only ends that call.
    const old3 = w.toolEvent('S1', 'toolu_old3')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_new', ts: T0 + MIN })])
    w.board.applyLinks('S1', [end({ taskId: 'wnew', toolUseId: 'toolu_old3', status: 'completed' }, T0 + 2 * MIN)])
    assert.equal(old3.status, 'completed')
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
  } finally { w.done() }
})

test('the run\'s folder is read afresh after a start-again, so its new agents are found', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_old', ts: T0, taskId: 'wold' })])
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeJson(path.join(runDir, `agent-${A1}.meta.json`), { agentType: 'workflow-subagent', description: 'survey:a' }, T0)
    setTime(runDir, T0)
    setTime(path.join(w.sub('S1'), 'workflows'), T0)
    w.board.pollAgents()
    assert.equal(w.lastAgent(A1)!.pipelineRef, RUN)
    w.board.applyLinks('S1', [end({ taskId: 'wold', status: 'completed' }, T0 + MIN)])
    assert.equal(w.lastAgent(A1)!.progress, 'finished')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'toolu_new', ts: T0 + 2 * MIN })])
    // A new agent's meta appears; the folder time is unchanged here, but it counts as unread.
    writeJson(path.join(runDir, `agent-${A2}.meta.json`), { agentType: 'workflow-subagent', description: 'survey:b' }, T0)
    setTime(runDir, T0)
    w.board.pollAgents()
    assert.equal(w.lastAgent(A2)!.pipelineRef, RUN)
    assert.equal(w.lastAgent(A2)!.progress, 'in_flight')
  } finally { w.done() }
})

test('an agent link earlier than its startedAt moves it back; an agent id that is not one is ignored', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed' }, T0 + MIN)])
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't', ts: T0 })])
    assert.equal(w.board.agentOnBoard('S1', A1)!.startedAt, T0)
    w.board.applyLinks('S1', [agentLink({ agentId: 'a123', toolUseId: 't2', ts: T0 }), end({ taskId: 'zzz', status: 'completed' }, T0)])
    assert.equal(w.board.agentOnBoard('S1', 'a123'), null)
    assert.equal(w.board.listAgents('S1').workers.length, 1)
    void A3
  } finally { w.done() }
})
