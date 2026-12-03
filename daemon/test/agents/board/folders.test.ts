import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  world, A1, A2, A3, A4, RUN, T0, SEC, MIN, end, workflowLink, storeJson, writeLines, appendLines,
  metaFile, workerTranscript, setTime, said,
} from './host.ts'

test('meta files: read once, read again when unparseable at first, inherit names no model, the type set from the meta', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [{ kind: 'agent', ts: T0 + MIN, toolUseId: 't1', agentId: A1, label: 'From the link', type: 'general-purpose', model: null, background: true, report: null }])
    storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Review the parser', toolUseId: 'toolu_01AB', model: 'claude-sonnet-5-5' }, T0)
    storeJson(metaFile(w, 'S1', A2), { agentType: 'Plan', description: 'Port it', model: 'inherit', parentAgentId: A1 }, T0)
    storeJson(metaFile(w, 'S1', A3), '{"agentType":"Expl', T0)
    setTime(w.sub('S1'), T0)
    w.board.pollAgents()
    w.fire()
    const a1 = w.lastAgent(A1)!
    assert.equal(a1.variety, 'Explore', 'the meta sets the type')
    assert.equal(a1.caption, 'From the link', 'the label only fills')
    assert.equal(a1.callRef, 't1')
    assert.equal(a1.llm, 'claude-sonnet-5-5')
    assert.equal(a1.launchTime, T0, 'moved back to the meta file\'s time')
    const a2 = w.lastAgent(A2)!
    assert.equal(a2.llm, null)
    assert.equal(a2.parentWorkerRef, A1)
    assert.equal(a2.caption, 'Port it')
    assert.equal(w.board.agentOnBoard('S1', A3), null, 'not yet parseable')
    // Written in full later; the folder's time is unchanged, but it counts as unread.
    storeJson(metaFile(w, 'S1', A3), { agentType: 'Explore', description: 'Third' }, T0)
    setTime(w.sub('S1'), T0)
    w.board.pollAgents()
    assert.equal(w.board.agentLabel('S1', A3), 'Third')
    // A meta file changed after being read is not read again.
    w.clear()
    storeJson(metaFile(w, 'S1', A2), { agentType: 'Other', description: 'Changed' }, T0)
    setTime(w.sub('S1'), T0 + 5 * SEC)
    w.board.pollAgents()
    w.fire()
    assert.equal(w.board.agentLabel('S1', A2), 'Port it')
  } finally { w.done() }
})

test('a folder is read again only when its time changed', () => {
  const w = world()
  try {
    w.session('S1')
    storeJson(metaFile(w, 'S1', A1), { description: 'One' }, T0)
    setTime(w.sub('S1'), T0)
    w.board.pollAgents()
    assert.ok(w.board.agentOnBoard('S1', A1))
    storeJson(metaFile(w, 'S1', A2), { description: 'Two' }, T0)
    setTime(w.sub('S1'), T0)
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A2), null, 'same time: not read')
    setTime(w.sub('S1'), T0 + SEC)
    w.board.pollAgents()
    assert.ok(w.board.agentOnBoard('S1', A2))
  } finally { w.done() }
})

test('a run\'s folder and journal: started, result, failed, a retry superseding the earlier attempt', () => {
  const w = world()
  try {
    w.session('S1')
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    storeJson(path.join(runDir, `agent-${A1}.meta.json`), { agentType: 'workflow-subagent', description: 'survey:agents', workflowPhase: 'Survey', model: 'inherit' }, T0)
    writeLines(path.join(runDir, 'journal.jsonl'), [
      { type: 'started', agentId: A1, key: 'survey:0', label: 'survey:agents', phase: 'Survey' },
      { type: 'started', agentId: A2, key: 'fix:0', label: 'fix:parser', phase: 'Implement' },
    ], T0 + 10 * SEC)
    setTime(runDir, T0)
    setTime(path.join(w.sub('S1'), 'workflows'), T0)
    w.clock.now = T0 + 20 * SEC
    w.board.pollAgents()
    const wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'in_flight')
    assert.equal(wf.launchTime, T0, 'started at its folder\'s time')
    assert.equal(w.lastAgent(A1)!.pipelineRef, RUN)
    assert.equal(w.lastAgent(A1)!.stage, 'Survey')
    assert.equal(w.lastAgent(A1)!.variety, 'workflow-subagent')
    assert.equal(w.lastAgent(A2)!.caption, 'fix:parser')
    assert.equal(w.lastAgent(A2)!.launchTime, T0 + 10 * SEC)

    writeLines(workerTranscript(w, 'S1', A1, RUN), [said({ ts: T0, text: 'hi' })], T0 + 15 * SEC)
    appendLines(path.join(runDir, 'journal.jsonl'), [
      { type: 'result', agentId: A1, result: { summary: 'Agents link by toolUseId', files: ['n.ts'] } },
      { type: 'failed', agentId: A2, error: 'Agent stopped: tool budget exhausted' },
    ], T0 + 30 * SEC)
    w.clear()
    w.board.pollAgents()
    assert.equal(w.lastAgent(A1)!.progress, 'finished')
    assert.equal(w.lastAgent(A1)!.finalWords, 'Agents link by toolUseId')
    assert.equal(w.lastAgent(A1)!.closeTime, T0 + 15 * SEC, 'at its file\'s time')
    assert.equal(w.lastAgent(A2)!.progress, 'broke')
    assert.equal(w.lastAgent(A2)!.finalWords, 'Agent stopped: tool budget exhausted')
    assert.equal(w.lastAgent(A2)!.closeTime, T0 + 30 * SEC, 'at the journal\'s time')

    // A retry under the same key: the earlier attempt (already ended by Claude Code's word) keeps its status, superseded.
    w.clear()
    appendLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A3, key: 'fix:0', label: 'fix:parser', phase: 'Implement' }], T0 + 40 * SEC)
    w.board.pollAgents()
    const sup = w.lastAgent(A2)!
    assert.equal(sup.outdated, true)
    assert.equal(sup.progress, 'broke')
    assert.equal(w.lastAgent(A3)!.progress, 'in_flight')

    // A running attempt superseded by a retry: stopped, sent at once, left out.
    w.clear()
    appendLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A4, key: 'fix:0', label: 'fix:parser', phase: 'Implement' }], T0 + 50 * SEC)
    w.board.pollAgents()
    const sup2 = w.lastAgent(A3)!
    assert.equal(sup2.outdated, true)
    assert.equal(sup2.progress, 'halted')
    assert.equal(sup2.closeTime, T0 + 50 * SEC)
    const list = w.board.listAgents('S1')
    assert.deepEqual(list.workers.map(a => a.ref).sort(), [A1, A4].sort())
    const v = list.pipelines[0]!
    assert.equal(v.workerCount, 2)
    assert.equal(v.brokeCount, 0)
    assert.equal(v.finishedCount, 1)
  } finally { w.done() }
})

test('a journal rewritten shorter is read again from its start; replayed lines don\'t supersede', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    const jp = path.join(runDir, 'journal.jsonl')
    writeLines(jp, [
      { type: 'started', agentId: A1, key: 'k', label: 'one-with-a-long-label-to-make-it-longer', phase: 'P' },
      { type: 'started', agentId: A2, key: 'k', label: 'two-with-a-long-label-to-make-it-longer', phase: 'P' },
    ], T0)
    w.board.pollAgents()
    assert.equal(w.board.listAgents('S1').workers.length, 1)
    writeLines(jp, [{ type: 'started', agentId: A1, key: 'k', label: 'one' }, { type: 'result', agentId: A2, result: 'ok' }], T0)
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A2)!.status, 'done')
    assert.equal(w.lastAgent(A2)!.outdated, undefined)
  } finally { w.done() }
})

test('a journal line cut between looks is read whole once complete', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    const jp = path.join(w.sub('S1'), 'workflows', RUN, 'journal.jsonl')
    fs.mkdirSync(path.dirname(jp), { recursive: true })
    const line = JSON.stringify({ type: 'started', agentId: A1, key: 'k', label: 'café:é' })
    fs.writeFileSync(jp, Buffer.from(line).subarray(0, 40))
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A1), null)
    fs.appendFileSync(jp, Buffer.concat([Buffer.from(line).subarray(40), Buffer.from('\n')]))
    w.board.pollAgents()
    assert.equal(w.board.agentLabel('S1', A1), 'café:é')
  } finally { w.done() }
})

function summary(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    runId: RUN, taskId: 'w1a2b3c4d', workflowName: 'parser-survey', summary: 'Survey the parser, then fix it',
    status: 'completed', startTime: T0, durationMs: 600000,
    phases: [{ title: 'Survey', detail: 'Read the code' }, { title: 'Implement' }, { title: '' }],
    agentCount: 2, totalTokens: 300000, totalToolCalls: 60,
    workflowProgress: [
      { type: 'workflow_phase', title: 'Survey' },
      { type: 'workflow_agent', agentId: A1, phaseTitle: 'Survey', label: 'survey:agents', model: 'claude-sonnet-5-5', state: 'completed', startedAt: T0 + 1000, durationMs: 120000, tokens: 150000, toolCalls: 30, resultPreview: 'Agents link by toolUseId' },
      { type: 'workflow_agent', agentId: A2, phaseTitle: 'Implement', label: 'fix:parser', state: 'failed', startedAt: T0 + 130000, durationMs: 60000, tokens: 150000, toolCalls: 30 },
      { type: 'workflow_agent', agentId: '../../etc', state: 'completed' },
    ],
    ...extra,
  }
}

test('a run summary ends the run and its agents with their totals and results', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = w.toolEvent('S1', 'tw')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    storeJson(path.join(w.sums('S1'), `${RUN}.json`), summary(), T0 + 11 * MIN)
    storeJson(path.join(w.sums('S1'), 'wf_zz.json'), summary(), T0 + 11 * MIN)
    storeJson(path.join(w.sums('S1'), 'notes.json'), summary(), T0 + 11 * MIN)
    w.clock.now = T0 + 12 * MIN
    w.board.pollAgents()
    const wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'finished')
    assert.equal(wf.handle, 'parser-survey')
    assert.equal(wf.backgroundRef, 'w1a2b3c4d')
    assert.equal(wf.launchTime, T0)
    assert.equal(wf.closeTime, T0 + 600000)
    assert.deepEqual(wf.stages, [{ heading: 'Survey', subline: 'Read the code' }, { heading: 'Implement', subline: null }])
    assert.equal(wf.units, 300000)
    assert.equal(wf.callCount, 60)
    assert.equal(wf.workerCount, 2)
    assert.equal(wf.finishedCount, 1)
    assert.equal(wf.brokeCount, 1)
    assert.equal(ev.status, 'completed')
    const a1 = w.lastAgent(A1)!
    assert.equal(a1.progress, 'finished')
    assert.equal(a1.launchTime, T0 + 1000)
    assert.equal(a1.closeTime, T0 + 121000)
    assert.equal(a1.units, 150000)
    assert.equal(a1.callCount, 30)
    assert.equal(a1.finalWords, 'Agents link by toolUseId')
    assert.equal(a1.llm, 'claude-sonnet-5-5')
    assert.equal(a1.caption, 'survey:agents')
    assert.equal(w.lastAgent(A2)!.progress, 'broke')
    assert.equal(w.board.listAgents('S1').pipelines.length, 1, 'only names that are run ids')
    assert.equal(w.board.agentsRunning('S1'), 0)
  } finally { w.done() }
})

test('a summary still saying it runs doesn\'t end it; one unreadable at first is read again; one rewritten later is read again', () => {
  const w = world()
  try {
    w.session('S1')
    const p = path.join(w.sums('S1'), `${RUN}.json`)
    storeJson(p, summary({ status: 'running', durationMs: undefined, workflowProgress: [] }), T0)
    setTime(w.sums('S1'), T0)
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
    // Being written: not parseable.
    storeJson(p, '{"runId":', T0 + MIN)
    setTime(w.sums('S1'), T0 + MIN)
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
    storeJson(p, summary(), T0 + MIN)
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'finished')
    // Rewritten later (a run started again ends): read again.
    storeJson(p, summary({ status: 'failed', summary: 'Second try' }), T0 + 2 * MIN)
    setTime(w.sums('S1'), T0 + 2 * MIN)
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'broke')
    assert.equal(w.lastWorkflow(RUN)!.gist, 'Second try')
  } finally { w.done() }
})

test('a summary older than the latest start-again is ignored, a newer one ends the run', () => {
  const w = world()
  try {
    w.session('S1')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw1', ts: T0, taskId: 'w1' })])
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw2', ts: T0 + 10 * MIN, taskId: 'w2' })])
    const p = path.join(w.sums('S1'), `${RUN}.json`)
    storeJson(p, summary({ taskId: 'w1' }), T0 + 5 * MIN)
    setTime(w.sums('S1'), T0 + 5 * MIN)
    w.clock.now = T0 + 11 * MIN
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
    assert.equal(w.lastWorkflow(RUN)!.backgroundRef, 'w2')
    storeJson(p, summary({ taskId: 'w2', startTime: T0 + 10 * MIN }), T0 + 20 * MIN)
    setTime(w.sums('S1'), T0 + 20 * MIN)
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'finished')
    void end
  } finally { w.done() }
})
