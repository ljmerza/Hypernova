import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  world, A1, A2, A3, A4, RUN, T0, SEC, MIN, end, agentLink, workflowLink, launch, storeJson, writeLines, appendLines,
  metaFile, workerTranscript, setTime, said, answered,
} from './host.ts'

const AGENT_KEYS = ['ref', 'chatRef', 'callRef', 'parentWorkerRef', 'pipelineRef', 'stage', 'caption', 'variety', 'llm', 'detached', 'progress', 'busyWith', 'launchTime', 'closeTime', 'recentTime', 'units', 'callCount', 'finalWords']
const WORKFLOW_KEYS = ['ref', 'chatRef', 'callRef', 'backgroundRef', 'handle', 'gist', 'progress', 'stages', 'workerCount', 'finishedCount', 'brokeCount', 'launchTime', 'closeTime', 'units', 'callCount']

test('exact fields: an agent and a workflow as the recorded messages have them', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't', ts: T0 }), workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    const recA = JSON.parse(fs.readFileSync(new URL('../../../../protocol/fixtures/ws-agent.json', import.meta.url), 'utf8'))
    const recW = JSON.parse(fs.readFileSync(new URL('../../../../protocol/fixtures/ws-workflow.json', import.meta.url), 'utf8'))
    assert.deepEqual(Object.keys(w.lastAgent(A1)!), Object.keys(recA.worker))
    assert.deepEqual(Object.keys(w.lastAgent(A1)!), AGENT_KEYS)
    assert.deepEqual(Object.keys(w.lastWorkflow(RUN)!), Object.keys(recW.pipeline))
    assert.deepEqual(Object.keys(w.lastWorkflow(RUN)!), WORKFLOW_KEYS)
    assert.ok(!('outdated' in w.lastAgent(A1)!))
  } finally { w.done() }
})

test('label and type fall back: label to type to "agent"', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't1', ts: T0, label: 'Fix it', type: 'Explore' }),
      agentLink({ agentId: A2, toolUseId: 't2', ts: T0, type: 'Plan' }),
      agentLink({ agentId: A3, toolUseId: 't3', ts: T0 }),
    ])
    assert.equal(w.lastAgent(A1)!.caption, 'Fix it')
    assert.equal(w.lastAgent(A2)!.caption, 'Plan')
    assert.equal(w.lastAgent(A2)!.variety, 'Plan')
    assert.equal(w.lastAgent(A3)!.caption, 'agent')
    assert.equal(w.lastAgent(A3)!.variety, 'agent')
    assert.equal(w.board.agentLabel('S1', A3), null)
    assert.equal(w.board.agentLabel('S1', A2), 'Plan')
  } finally { w.done() }
})

test('activity only while running; toolUses from hooks, from the file, and Claude Code\'s count winning', () => {
  const w = world()
  try {
    w.session('S1')
    storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Look', toolUseId: 't1' }, T0)
    w.board.hookActivity('S1', A1, 'Explore', 'Read', 'app/x.ts')
    w.board.hookActivity('S1', A1, 'Explore', 'Read', 'app/y.ts')
    w.board.hookActivity('S1', A1, 'Explore', 'Grep', 'Grep')
    w.fire()
    let a = w.lastAgent(A1)!
    assert.equal(a.busyWith, 'Grep')
    assert.equal(a.callCount, 3, 'from hooks')
    // The file has more distinct calls.
    writeLines(workerTranscript(w, 'S1', A1), [
      said({ ts: T0, tools: [{ id: 'c1', name: 'Read', input: { file_path: 'x' } }] }),
      said({ ts: T0, tools: [{ id: 'c1', name: 'Read', input: { file_path: 'x' } }] }),
      said({ ts: T0, tools: [{ id: 'c2', name: 'Read', input: { file_path: 'y' } }, { id: 'c3', name: 'Grep', input: {} }, { id: 'c4', name: 'Glob', input: {} }] }),
    ])
    w.board.pollAgents()
    w.fire()
    a = w.lastAgent(A1)!
    assert.equal(a.callCount, 4, 'distinct calls in its file')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', toolUses: 44 }, T0 + MIN)])
    a = w.lastAgent(A1)!
    assert.equal(a.callCount, 44)
    assert.equal(a.busyWith, null)
    assert.ok(!('superseded' in a))
  } finally { w.done() }
})

test('a workflow\'s view: phases, counts, tokens and tool uses with and without reported totals; superseded agents not counted', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1', phases: [{ title: 'Survey', detail: 'Read the code' }] })])
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeLines(path.join(runDir, 'journal.jsonl'), [
      { type: 'started', agentId: A1, key: 'survey:0', label: 'survey:agents', phase: 'Survey' },
      { type: 'started', agentId: A2, key: 'fix:0', label: 'fix:parser', phase: 'Implement' },
      { type: 'started', agentId: A3, key: 'fix:1', label: 'fix:lexer', phase: 'Implement' },
      { type: 'result', agentId: A1, result: { summary: 'Agents link by toolUseId' } },
      { type: 'failed', agentId: A2, error: 'tool budget exhausted' },
      { type: 'started', agentId: A4, key: 'fix:0', label: 'fix:parser', phase: 'Implement' },
    ], T0 + MIN)
    writeLines(workerTranscript(w, 'S1', A1, RUN), [said({ ts: T0, id: 'm1', tools: [{ id: 'c1', name: 'Read', input: {} }], usage: { input_tokens: 100, output_tokens: 10 } })], T0)
    writeLines(workerTranscript(w, 'S1', A3, RUN), [said({ ts: T0, id: 'm1', tools: [{ id: 'c1', name: 'Read', input: {} }, { id: 'c2', name: 'Read', input: {} }], usage: { input_tokens: 200, output_tokens: 20 } })], T0)
    w.clock.now = T0 + MIN
    w.board.pollAgents()
    w.fire()
    let wf = w.lastWorkflow(RUN)!
    assert.deepEqual(wf.stages, [{ heading: 'Survey', subline: 'Read the code' }, { heading: 'Implement', subline: null }])
    assert.equal(wf.workerCount, 3, 'the superseded attempt is not counted')
    assert.equal(wf.finishedCount, 1)
    assert.equal(wf.brokeCount, 0, 'the failed attempt was superseded')
    // A1 done: its file isn't followed (it ended first); A3 running: followed.
    assert.equal(wf.units, 220)
    assert.equal(wf.callCount, 2)
    const list = w.board.listAgents('S1')
    assert.deepEqual(list.workers.map(a => a.ref).sort(), [A1, A3, A4].sort())
    // Reported totals win.
    w.board.applyLinks('S1', [end({ taskId: 'w1', status: 'completed', tokens: 99999, toolUses: 77, agentCount: 5 }, T0 + 2 * MIN)])
    wf = w.lastWorkflow(RUN)!
    assert.equal(wf.units, 99999)
    assert.equal(wf.callCount, 77)
    assert.equal(wf.workerCount, 5)
    assert.equal(wf.progress, 'finished')
    // Its running agents ended with it, by a guess.
    assert.equal(w.lastAgent(A3)!.progress, 'finished')
    assert.equal(w.lastAgent(A4)!.progress, 'finished')
  } finally { w.done() }
})

test('sending: a status change goes out at once with its workflow; small changes batched to once a second', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1' })])
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A1, key: 'k', label: 'survey:agents', phase: 'Survey' }], T0)
    w.board.pollAgents()
    assert.equal(w.lastAgent(A1)!.progress, 'in_flight')
    w.clear()
    w.timers.length = 0
    // Small changes: activity from two hooks; a third a little later.
    storeJson(metaFile(w, 'S1', A2), { description: 'Plain' }, T0)
    w.board.hookActivity('S1', A2, 'Explore', 'Read', 'x')
    assert.equal(w.rec.sent.length, 1, 'a new agent goes out at once')
    w.clear()
    w.clock.now += 100
    w.board.hookActivity('S1', A2, 'Explore', 'Read', 'y')
    w.clock.now += 100
    w.board.hookActivity('S1', A2, 'Explore', 'Read', 'z')
    assert.equal(w.rec.sent.length, 0, 'batched')
    assert.equal(w.timers.length, 1, 'one timer for the session')
    assert.ok(w.timers[0]!.ms <= 1000 && w.timers[0]!.ms > 0)
    w.advance(1000)
    assert.equal(w.rec.sent.length, 1, 'once, with its latest view')
    assert.equal((w.rec.sent[0] as { worker: { busyWith: string } }).worker.busyWith, 'Read: z')
    // A status change goes out at once, with its workflow and whatever else waits.
    w.clear()
    w.board.hookActivity('S1', A2, 'Explore', 'Bash', 'make')
    assert.equal(w.rec.sent.length, 0)
    appendLines(path.join(runDir, 'journal.jsonl'), [{ type: 'result', agentId: A1, result: 'fine' }], T0)
    w.board.pollAgents()
    const kinds = w.rec.sent.map(m => (m.topic === 'worker.changed' ? `agent:${m.worker.ref}:${m.worker.progress}` : `workflow:${m.pipeline.ref}:${m.pipeline.finishedCount}`))
    assert.ok(kinds.includes(`agent:${A1}:finished`))
    assert.ok(kinds.includes(`workflow:${RUN}:1`))
    assert.ok(kinds.includes(`agent:${A2}:in_flight`), 'what waited went with it')
  } finally { w.done() }
})

test('the running count: at least 1 while a workflow runs with no agent running; published only on change; shells recounted each time', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, taskId: 'w1' })])
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 1 }])
    assert.deepEqual(w.rec.recounts, ['S1'])
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't1', ts: T0 })])
    assert.deepEqual(w.rec.running, [{ sessionId: 'S1', n: 1 }], 'still 1: not published again')
    assert.deepEqual(w.rec.recounts, ['S1', 'S1'])
    w.board.applyLinks('S1', [agentLink({ agentId: A2, toolUseId: 't2', ts: T0 })])
    assert.deepEqual(w.rec.running.at(-1), { sessionId: 'S1', n: 2 })
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed' }, T0), end({ taskId: A2, status: 'completed' }, T0)])
    assert.deepEqual(w.rec.running.at(-1), { sessionId: 'S1', n: 1 })
    assert.equal(w.board.agentsRunning('S1'), 1)
    w.board.applyLinks('S1', [end({ taskId: 'w1', status: 'completed' }, T0)])
    assert.equal(w.board.agentsRunning('S1'), 0)
    // A session the server doesn't have: never published.
    w.board.applyLinks('NOPE', [agentLink({ agentId: A1, toolUseId: 't1', ts: T0 })])
    assert.equal(w.rec.running.filter(r => r.sessionId === 'NOPE').length, 0)
    assert.equal(w.board.agentsRunning('NOPE'), 0)
    assert.equal(w.board.agentsRunning('never'), 0)
  } finally { w.done() }
})

test('a secret in a label, an activity, a report and a workflow\'s name is masked in what is sent', () => {
  const w = world()
  try {
    w.session('S1')
    const secret = 'sk-ant-api03-ABCDEF'
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't1', ts: T0, label: `use ${secret} now` }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, name: `wf ${secret}`, summary: `sum ${secret}` }),
    ])
    storeJson(metaFile(w, 'S1', A1), { description: 'x' }, T0)
    w.board.hookActivity('S1', A1, 'x', 'Bash', `curl -H ${secret} x`)
    w.fire()
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: `report ${secret} done` } }] })])
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed' }, T0 + MIN)])
    const all = JSON.stringify(w.rec.sent)
    assert.ok(!all.includes('sk-ant'), all)
    assert.equal(w.lastAgent(A1)!.caption, 'use ••• now')
    assert.equal(w.lastAgent(A1)!.finalWords, 'report ••• done')
    assert.equal(w.lastWorkflow(RUN)!.handle, 'wf •••')
    assert.ok(w.agents().some(a => a.busyWith === 'Bash: curl -H ••• x'))
    assert.ok(!JSON.stringify(w.board.listAgents('S1')).includes('sk-ant'))
  } finally { w.done() }
})

test('texts are cut to their sizes', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [
      agentLink({ agentId: A1, toolUseId: 't1', ts: T0, label: 'L'.repeat(500) }),
      workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0, name: 'N'.repeat(500), summary: 'S'.repeat(500) }),
    ])
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'R'.repeat(900) }, T0)])
    assert.equal(w.lastAgent(A1)!.caption.length, 120)
    assert.equal(w.lastAgent(A1)!.finalWords!.length, 600)
    assert.equal(w.lastWorkflow(RUN)!.handle.length, 80)
    assert.equal(w.lastWorkflow(RUN)!.gist!.length, 300)
    void SEC
    void setTime
    void answered
  } finally { w.done() }
})

test('sending: an urgent change goes out at that moment; a small change made later in the same call waits for the next batch', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't1', ts: T0 })])
    assert.equal(w.lastAgent(A1)!.progress, 'in_flight', 'linked: sent at once')
    w.clear()
    w.timers.length = 0
    w.clock.now = T0 + 2 * SEC
    // One look: A2's meta file makes a new agent (urgent); then, last in the look, A1's own file is followed (small).
    storeJson(metaFile(w, 'S1', A2), { agentType: 'Explore', description: 'Other' }, T0 + SEC)
    writeLines(workerTranscript(w, 'S1', A1), [
      said({ ts: T0 + SEC, tools: [{ id: 'c1', name: 'Read', input: { file_path: 'app-parser-fix/parser.ts' } }], usage: { input_tokens: 20000, output_tokens: 100 } }),
    ], T0 + SEC)
    writeLines(workerTranscript(w, 'S1', A2), [said({ ts: T0 + SEC, text: 'Starting.' })], T0 + SEC)
    w.board.pollAgents()
    assert.ok(w.lastAgent(A2), 'the new agent went out at once')
    const a1 = w.lastAgent(A1)
    if (a1) {
      assert.equal(a1.busyWith, null, "A1's small change isn't in the urgent batch")
      assert.equal(a1.units, null)
      assert.equal(a1.callCount, null)
    }
    assert.equal(w.timers.length, 1, 'the small change waits for a timer')
    w.advance(1000)
    assert.equal(w.lastAgent(A1)!.busyWith, 'Read: app-parser-fix/parser.ts')
    assert.ok(w.lastAgent(A1)!.units! > 0)
  } finally { w.done() }
})
