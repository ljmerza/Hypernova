// Change 2: the names clients see. Every input stays; only what goes out to the phones is renamed.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { world, A1, A2, A3, A4, RUN, T0, SEC, MIN, end, agentLink, workflowLink, writeJson, writeLines, appendLines, setTime } from './host.ts'

function fixture(name: string): any {
  return JSON.parse(fs.readFileSync(new URL(`../../../../protocol/fixtures/${name}`, import.meta.url), 'utf8'))
}

const WS_AGENT = fixture('ws-agent.json')
const WS_WORKFLOW = fixture('ws-workflow.json')
const REST = fixture('rest-agents.json')

test('an agent and a workflow have exactly the keys of the fixtures, in their order', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't', ts: T0 }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, phases: [{ title: 'Survey', detail: 'Read the code' }] }),
    ])
    const a = w.lastAgent(A1)!
    const wf = w.lastWorkflow(RUN)!
    assert.deepEqual(Object.keys(a), Object.keys(WS_AGENT.worker))
    assert.deepEqual(Object.keys(a), Object.keys(REST.workers[0]))
    assert.deepEqual(Object.keys(wf), Object.keys(WS_WORKFLOW.pipeline))
    assert.deepEqual(Object.keys(wf), Object.keys(REST.pipelines[0]))
    assert.deepEqual(Object.keys(wf.stages[0]!), Object.keys(WS_WORKFLOW.pipeline.stages[0]))
    assert.deepEqual(wf.stages, [{ heading: 'Survey', subline: 'Read the code' }])
    // The same shapes from listAgents.
    const list = w.board.listAgents('S1')
    assert.deepEqual(Object.keys(list.workers[0]!), Object.keys(REST.workers[0]))
    assert.deepEqual(Object.keys(list.pipelines[0]!), Object.keys(REST.pipelines[0]))
  } finally { w.done() }
})

test('an outdated agent: the fixture\'s keys, then outdated: true after finalWords', () => {
  const w = world()
  try {
    w.session('S1')
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeLines(path.join(runDir, 'journal.jsonl'), [
      { type: 'started', agentId: A2, key: 'fix:0', label: 'fix:parser', phase: 'Implement' },
    ], T0 + 10 * SEC)
    setTime(runDir, T0)
    setTime(path.join(w.sub('S1'), 'workflows'), T0)
    w.clock.now = T0 + 20 * SEC
    w.board.pollAgents()
    assert.ok(!('outdated' in w.lastAgent(A2)!))
    appendLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A3, key: 'fix:0', label: 'fix:parser', phase: 'Implement' }], T0 + 30 * SEC)
    w.board.pollAgents()
    const old = w.lastAgent(A2)!
    assert.deepEqual(Object.keys(old), [...Object.keys(WS_AGENT.worker), 'outdated'])
    assert.equal(old.outdated, true)
    assert.equal(old.progress, 'halted')
    assert.ok(!('superseded' in old))
  } finally { w.done() }
})

test('each status word goes out as the new word, for agents and workflows; agentOnBoard keeps today\'s words', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't1', ts: T0 }),
      agentLink({ agentId: A2, toolUseId: 't2', ts: T0 }),
      agentLink({ agentId: A3, toolUseId: 't3', ts: T0 }),
      agentLink({ agentId: A4, toolUseId: 't4', ts: T0 }),
      workflowLink({ runId: 'wf_1', toolUseId: 'tw1', ts: T0, taskId: 'w1' }),
      workflowLink({ runId: 'wf_2', toolUseId: 'tw2', ts: T0, taskId: 'w2' }),
      workflowLink({ runId: 'wf_3', toolUseId: 'tw3', ts: T0, taskId: 'w3' }),
      workflowLink({ runId: 'wf_4', toolUseId: 'tw4', ts: T0, taskId: 'w4' }),
    ])
    w.board.applyLinks('S1', [
      end({ taskId: A2, status: 'completed', result: 'ok' }, T0 + MIN),
      end({ taskId: A3, status: 'failed' }, T0 + MIN),
      end({ taskId: A4, status: 'killed' }, T0 + MIN),
      end({ taskId: 'w2', status: 'completed' }, T0 + MIN),
      end({ taskId: 'w3', status: 'failed' }, T0 + MIN),
      end({ taskId: 'w4', status: 'killed' }, T0 + MIN),
    ])
    const cases: [string, string, string][] = [
      [A1, 'running', 'in_flight'], [A2, 'done', 'finished'], [A3, 'error', 'broke'], [A4, 'stopped', 'halted'],
    ]
    for (const [id, today, wire] of cases) {
      assert.equal(w.lastAgent(id)!.progress, wire, id)
      assert.equal(w.board.agentOnBoard('S1', id)!.status, today, id)
      assert.deepEqual(Object.keys(w.board.agentOnBoard('S1', id)!), ['workflowId', 'status', 'startedAt'])
    }
    const runs: [string, string][] = [['wf_1', 'in_flight'], ['wf_2', 'finished'], ['wf_3', 'broke'], ['wf_4', 'halted']]
    for (const [id, wire] of runs) assert.equal(w.lastWorkflow(id)!.progress, wire, id)
    // The listed views carry the same words.
    const list = w.board.listAgents('S1')
    assert.deepEqual(new Set(list.workers.map(a => a.progress)), new Set(['in_flight', 'finished', 'broke', 'halted']))
    assert.deepEqual(new Set(list.pipelines.map(x => x.progress)), new Set(['in_flight', 'finished', 'broke', 'halted']))
    // No old word anywhere in what went out.
    for (const m of w.rec.sent) {
      const p = m.topic === 'worker.changed' ? m.worker.progress : m.pipeline.progress
      assert.ok(['in_flight', 'finished', 'broke', 'halted'].includes(p), p)
    }
  } finally { w.done() }
})

test('agentOnBoard: today\'s shape and words for a workflow\'s agent', () => {
  const w = world()
  try {
    w.session('S1')
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeJson(path.join(runDir, `agent-${A1}.meta.json`), { agentType: 'workflow-subagent', description: 'survey', workflowPhase: 'Survey' }, T0)
    writeLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A1, key: 'survey:0', label: 'survey', phase: 'Survey' }], T0)
    setTime(runDir, T0)
    setTime(path.join(w.sub('S1'), 'workflows'), T0)
    w.board.pollAgents()
    const on = w.board.agentOnBoard('S1', A1)!
    assert.equal(on.workflowId, RUN)
    assert.equal(on.status, 'running')
    assert.equal(typeof on.startedAt, 'number')
  } finally { w.done() }
})

test('the two messages have exactly the keys topic and worker, topic and pipeline', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't', ts: T0 }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1' }),
    ])
    w.board.applyLinks('S1', [end({ taskId: 'w1', status: 'completed' }, T0 + MIN)])
    w.fire()
    const agentMsgs = w.rec.sent.filter(m => m.topic === 'worker.changed')
    const wfMsgs = w.rec.sent.filter(m => m.topic === 'pipeline.changed')
    assert.ok(agentMsgs.length > 0 && wfMsgs.length > 0)
    assert.equal(agentMsgs.length + wfMsgs.length, w.rec.sent.length, 'no other topic')
    for (const m of agentMsgs) assert.deepEqual(Object.keys(m), Object.keys(WS_AGENT))
    for (const m of agentMsgs) assert.deepEqual(Object.keys(m), ['topic', 'worker'])
    for (const m of wfMsgs) assert.deepEqual(Object.keys(m), Object.keys(WS_WORKFLOW))
    for (const m of wfMsgs) assert.deepEqual(Object.keys(m), ['topic', 'pipeline'])
    assert.equal(WS_AGENT.topic, 'worker.changed')
    assert.equal(WS_WORKFLOW.topic, 'pipeline.changed')
  } finally { w.done() }
})

test('listAgents gives exactly workers, pipelines, processes; processes are the shells module\'s Shells', () => {
  const w = world()
  try {
    assert.deepEqual(Object.keys(w.board.listAgents('nope')), ['workers', 'pipelines', 'processes'])
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't', ts: T0 }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 }),
      { kind: 'shell', ts: T0, taskId: 'b1', toolUseId: 'toolu_b', monitor: false, command: 'sleep 9', description: 'Sleep', until: 0, output: null },
    ])
    const list = w.board.listAgents('S1')
    assert.deepEqual(Object.keys(list), Object.keys(REST))
    assert.deepEqual(Object.keys(list), ['workers', 'pipelines', 'processes'])
    assert.equal(list.workers[0]!.ref, A1)
    assert.equal(list.pipelines[0]!.ref, RUN)
    assert.deepEqual(list.processes, w.host.shells.list('S1'))
    assert.equal(list.processes[0]!.ref, 'b1')
    assert.equal(list.processes[0]!.progress, 'in_flight')
  } finally { w.done() }
})
