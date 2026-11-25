// Agents and workflows from their launch to their end, through the real server: rules 1, 2, 5 and 18.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import {
  MIN, clock, count, newAgentId, eventually, finishedNote, listen, newCallId, newMsgId, newRunId, newSession, newWorkflowTaskId,
  openSession, row, startServer, subagent, taskNote, touch, workflowOn, agentOn, appendLines, writeJson, writeMeta,
  type Usage,
} from './kit.ts'

// The environment first, then the server (startServer sets it before loading any of the server's modules).
const srv = await startServer()
after(() => srv.close())
const { hub, agents } = srv

test('rule 1: an agent from its launch to its end', async () => {
  const s = newSession(srv, 'rule1-importer', clock(35 * MIN))
  const client = listen(hub)
  try {
    s.main.prompt('Tidy the importer, and have someone lint it in the background.')
    const a = subagent(s, { description: 'Lint the importer', type: 'general-purpose' })
    const callId = s.main.launchAgent(a)
    writeMeta(a, { toolUseId: callId, model: 'claude-sonnet-5-5', isBuiltIn: true, spawnDepth: 1 })

    a.log.prompt('Lint the importer. Report what you find.')
    // Reply 1: one text block.
    const u1: Usage = { input_tokens: 6, cache_creation_input_tokens: 1200, cache_read_input_tokens: 14000, output_tokens: 25 }
    a.log.block(newMsgId(), { type: 'text', text: 'I will start with the linter.' }, { usage: u1 })
    // A reply Claude Code didn't bill: it adds nothing, however large.
    a.log.block(newMsgId(), { type: 'text', text: 'Side note.' }, {
      usage: { input_tokens: 5000, cache_creation_input_tokens: 5000, cache_read_input_tokens: 5000, output_tokens: 777 },
      stop: null, top: { isUnmetered: true },
    })
    // Reply 2: a text block and a Bash call, logged once per block under the same id, its output growing.
    const m2 = newMsgId()
    const ctx2 = { input_tokens: 4, cache_creation_input_tokens: 300, cache_read_input_tokens: 15200 }
    const command = 'npm run lint -- src/importer'
    a.log.block(m2, { type: 'text', text: 'Running the linter now.' }, { usage: { ...ctx2, output_tokens: 30 } })
    const bashId = newCallId()
    a.log.block(m2, { type: 'tool_use', id: bashId, name: 'Bash', input: { command, description: 'Lint the importer' } },
      { usage: { ...ctx2, output_tokens: 75 }, stop: 'tool_use' })
    const expectedTokens = (4 + 300 + 15200) + 25 + 75

    openSession(s)
    agents.pollAgents()

    const ag = agentOn(s, a.id)
    assert.ok(ag, 'rule 1: the launched agent is on the board after pollAgents')
    assert.equal(ag.progress, 'in_flight', 'rule 1: the agent is running')
    assert.equal(ag.caption, a.description, "rule 1: label is the meta file's description")
    assert.equal(ag.variety, 'general-purpose', "rule 1: type is the meta file's agentType")
    assert.equal(ag.callRef, callId, "rule 1: toolUseId is the launch call's id")
    assert.equal(ag.busyWith, `Bash: ${command}`, 'rule 1: activity is "Bash: <its command>"')
    assert.equal(ag.units, expectedTokens,
      "rule 1: tokens = the latest reply's context + each reply's output once (at its largest), unmetered reply adding nothing")
    assert.equal(count(s), 1, 'rule 1: the count is 1 while the agent runs')
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'worker.changed' && m.worker?.ref === a.id)),
      'rule 1: the client got {topic:"worker.changed"} for the agent')
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'chat.changed' && m.chat?.ref === s.id && m.chat?.busyWorkerCount === 1)),
      'rule 1: the client got {topic:"chat.changed"} for the session with busyWorkerCount 1')

    // The agent finishes: its Bash result and its hand-back, then Claude Code's notification in the main transcript.
    a.log.result(bashId, 'No problems found in src/importer.', { stdout: 'No problems found in src/importer.', stderr: '', interrupted: false })
    const report = 'The importer lints clean; two unused imports were already gone.'
    a.log.handback(report)
    agents.pollAgents()

    const userRowsBefore = hub.getSession(s.id)!.parse!.events.filter((e) => e.kind === 'user').length
    s.main.notify(finishedNote(a, callId, { tokens: 171000, toolUses: 44, ms: 134000 }))
    hub.pollTranscripts()

    const end = agentOn(s, a.id)
    assert.ok(end, 'rule 1: the agent is still on the board after it ended')
    assert.equal(end.progress, 'finished', 'rule 1: the notification (completed) makes the agent done')
    assert.equal(end.finalWords, report, "rule 1: the agent's result is the hand-back's message")
    assert.equal(end.units, 171000, "rule 1: tokens are the notification's <subagent_tokens>")
    assert.equal(end.callCount, 44, "rule 1: toolUses are the notification's <tool_uses>")
    assert.equal(end.busyWith, null, 'rule 1: an ended agent has no activity')
    assert.equal(row(s, callId)?.status, 'done', "rule 1: the launch call's row is done")
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'post.added' && m.chatRef === s.id && m.post?.ref === callId && m.post?.progress === 'finished')),
      'rule 1: the client got {topic:"post.added"} for the call with progress finished')
    assert.equal(count(s), 0, 'rule 1: the count is 0 once the agent is done')
    const userRows = hub.getSession(s.id)!.parse!.events.filter((e) => e.kind === 'user')
    assert.equal(userRows.length, userRowsBefore, 'rule 1: the notification made no user row')
    assert.ok(!userRows.some((e) => e.kind === 'user' && e.text.includes('task-notification')), 'rule 1: no user row shows the notification')
  } finally {
    client.stop()
  }
})

test('rule 2: a workflow from its launch to its end', async () => {
  const clk = clock(32 * MIN)
  const s = newSession(srv, 'rule2-sweep', clk)
  const client = listen(hub)
  try {
    const name = 'importer-sweep'
    const script = [
      'export const meta = {',
      `  name: '${name}',`,
      "  description: 'Survey the importer, fix it, then verify',",
      '  phases: [',
      "    { title: 'Survey', detail: 'Read the importer' },",
      "    { title: 'Fix' },",
      "    { title: 'Verify', detail: 'Run the checks' },",
      '  ],',
      '}',
      "phase('Survey')",
      "const found = await agent('Survey the importer', { label: 'survey:importer' })",
      "phase('Fix')",
      "await agent('Fix what the survey found', { label: 'fix:importer' })",
      '',
    ].join('\n')
    const runId = newRunId()
    const taskId = newWorkflowTaskId()

    s.main.prompt('Sweep the importer with a workflow.')
    const callId = s.main.call('Workflow', { script })
    s.main.result(callId, [{ type: 'text', text: `Workflow "${name}" launched in the background (task ${taskId}, run ${runId}).` }], {
      status: 'async_launched', taskId, taskType: 'local_workflow', workflowName: name, runId, summary: 'Survey the importer, fix it, then verify',
    })

    const runDir = `${s.subagents}/workflows/${runId}`
    const first = subagent(s, { description: 'survey:importer', type: 'workflow-subagent', dir: runDir })
    const second = subagent(s, { description: 'fix:importer', type: 'workflow-subagent', dir: runDir })
    writeMeta(first, { workflowPhase: 'Survey', model: 'inherit' })
    writeMeta(second, { workflowPhase: 'Fix', model: 'inherit' })
    touch(first.file) // the first agent's file: empty
    second.log.prompt('Fix what the survey found.')
    second.log.say('Fixing the date parsing first.', {
      stop: null, usage: { input_tokens: 3, cache_creation_input_tokens: 100, cache_read_input_tokens: 9000, output_tokens: 20 },
    })
    second.log.bash('npm test -- importer', { description: 'Run the importer tests' })

    const journal = `${runDir}/journal.jsonl`
    const firstSummary = 'The importer parses dates twice; fix in parseRow.'
    appendLines(journal, [
      { type: 'started', agentId: first.id, key: 'survey:0', label: first.description, phase: 'Survey' },
      { type: 'result', agentId: first.id, result: { summary: firstSummary, files: ['importer.ts'] } },
      { type: 'started', agentId: second.id, key: 'fix:0', label: second.description, phase: 'Fix' },
    ])

    openSession(s)
    agents.pollAgents()

    const wf = workflowOn(s, runId)
    assert.ok(wf, 'rule 2: the workflow is on the board under its run id')
    assert.equal(wf.handle, name, "rule 2: the workflow's name is the script's")
    assert.equal(wf.callRef, callId, "rule 2: the workflow's toolUseId is the call's id")
    assert.equal(wf.progress, 'in_flight', 'rule 2: the workflow is running')
    assert.deepEqual(wf.stages.map((p) => p.heading), ['Survey', 'Fix', 'Verify'], "rule 2: the phases' titles, in the script's order")
    assert.equal(wf.workerCount, 2, 'rule 2: workerCount is 2')
    assert.equal(wf.finishedCount, 1, 'rule 2: finishedCount is 1')
    const a1 = agentOn(s, first.id)
    assert.ok(a1, 'rule 2: the first agent is on the board')
    assert.equal(a1.progress, 'finished', 'rule 2: the first agent (with a result in the journal) is done')
    assert.equal(a1.finalWords, firstSummary, "rule 2: the first agent's result is the journal's summary")
    assert.equal(a1.pipelineRef, runId, "rule 2: the first agent's pipelineRef is the run id")
    assert.equal(a1.stage, 'Survey', "rule 2: the first agent's stage is its meta file's phase")
    assert.equal(agentOn(s, second.id)?.progress, 'in_flight', 'rule 2: the second agent is running')
    assert.equal(count(s), 1, 'rule 2: the count counts the second agent (the only one running)')
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'worker.changed' && m.worker?.ref === first.id && m.worker?.progress === 'finished')),
      'rule 2: the client got {topic:"worker.changed"} for the first agent with progress finished')

    // The run ends: the second's result, the run's summary, then the workflow's notification.
    const secondSummary = 'parseRow now parses dates once; tests pass.'
    appendLines(journal, [{ type: 'result', agentId: second.id, result: { summary: secondSummary } }])
    const startTime = Date.now() - 31 * MIN
    const durationMs = 9 * MIN
    const totalTokens = 254000
    const totalToolCalls = 57
    writeJson(`${s.folder}/workflows/${runId}.json`, {
      runId, taskId, workflowName: name, summary: 'Survey the importer, fix it, then verify',
      status: 'completed', startTime, durationMs,
      phases: [{ title: 'Survey', detail: 'Read the importer' }, { title: 'Fix' }, { title: 'Verify', detail: 'Run the checks' }],
      agentCount: 2, totalTokens, totalToolCalls,
      workflowProgress: [
        { type: 'workflow_phase', title: 'Survey' },
        { type: 'workflow_agent', agentId: first.id, phaseTitle: 'Survey', label: first.description, model: 'claude-sonnet-5-5',
          state: 'completed', startedAt: startTime + 1000, durationMs: 3 * MIN, tokens: 104000, toolCalls: 21, resultPreview: firstSummary },
        { type: 'workflow_phase', title: 'Fix' },
        { type: 'workflow_agent', agentId: second.id, phaseTitle: 'Fix', label: second.description, model: 'claude-sonnet-5-5',
          state: 'completed', startedAt: startTime + 3 * MIN + 2000, durationMs: 5 * MIN, tokens: 150000, toolCalls: 36, resultPreview: secondSummary },
      ],
    })
    agents.pollAgents()

    s.main.notify(taskNote({
      taskId, toolUseId: callId, status: 'completed', summary: `Workflow "${name}" completed`,
      result: 'Both steps finished.',
      usage: [['agent_count', 2], ['agents_done', 2], ['agents_error', 0], ['subagent_tokens', totalTokens], ['tool_uses', totalToolCalls], ['duration_ms', durationMs]],
    }), { at: clk.next(10 * 60 * 1000) })
    hub.pollTranscripts()

    const end = workflowOn(s, runId)
    assert.ok(end, 'rule 2: the workflow is still on the board after it ended')
    assert.equal(end.progress, 'finished', 'rule 2: the workflow is done')
    assert.equal(end.finishedCount, 2, 'rule 2: finishedCount is 2')
    assert.equal(end.units, totalTokens, "rule 2: the workflow's tokens are the run's total tokens")
    assert.equal(end.callCount, totalToolCalls, "rule 2: the workflow's toolUses are the run's total tool calls")
    assert.equal(end.launchTime, startTime, "rule 2: launchTime is the summary's startTime")
    assert.equal(end.closeTime, startTime + durationMs, "rule 2: closeTime is the summary's startTime + durationMs")
    const a2 = agentOn(s, second.id)
    assert.ok(a2, 'rule 2: the second agent is still on the board')
    assert.equal(a2.finalWords, secondSummary, "rule 2: the second agent's result is the journal's summary")
    assert.equal(a2.units, 150000, "rule 2: the second agent's tokens are its progress entry's")
    assert.equal(row(s, callId)?.status, 'done', "rule 2: the Workflow call's row is done")
    assert.equal(count(s), 0, 'rule 2: the count is 0 once the run ended')
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'pipeline.changed' && m.pipeline?.ref === runId && m.pipeline?.progress === 'finished')),
      'rule 2: the client got {topic:"pipeline.changed"} with progress finished')
  } finally {
    client.stop()
  }
})

test('rule 5: a failed agent', () => {
  const s = newSession(srv, 'rule5-failed', clock(30 * MIN))
  s.main.prompt('Have someone port the plugin.')
  const a = subagent(s, { description: 'Port the plugin', type: 'general-purpose' })
  const callId = s.main.launchAgent(a)
  openSession(s)

  const summary = 'Agent "Port the plugin" failed: the plugin folder vanished halfway through'
  s.main.notify(taskNote({ taskId: a.id, toolUseId: callId, status: 'failed', summary }))
  hub.pollTranscripts()

  const r = row(s, callId)
  assert.ok(r, "rule 5: the launch call has a row")
  assert.equal(r.status, 'error', "rule 5: a failed agent's launch row is error")
  assert.equal(r.output, summary, "rule 5: the row's output is the notification's summary")
  assert.equal(agentOn(s, a.id)?.progress, 'broke', "rule 5: the agent's progress is broke")
})

test("rule 18: the Agent SDK's task messages", () => {
  const s = newSession(srv, 'rule18-sdk', clock(30 * MIN))
  touch(s.transcript) // an empty transcript
  openSession(s)

  const agentId = newAgentId()
  const toolUseId = newCallId()
  agents.sdkTask(s.id, {
    type: 'system', subtype: 'task_started', task_id: agentId, tool_use_id: toolUseId,
    description: 'Review the exporter', subagent_type: 'Explore', task_type: 'local_agent', is_backgrounded: true,
  })
  assert.equal(agentOn(s, agentId)?.progress, 'in_flight', 'rule 18: task_started puts a running agent on the board')
  assert.equal(count(s), 1, 'rule 18: the count is 1 after task_started')

  agents.sdkTask(s.id, {
    type: 'system', subtype: 'task_progress', task_id: agentId,
    usage: { total_tokens: 20100, tool_uses: 3, duration_ms: 4000 }, last_tool_name: 'Grep',
  })
  const mid = agentOn(s, agentId)
  assert.equal(mid?.units, 20100, "rule 18: task_progress sets units to its usage's total")
  assert.equal(mid?.busyWith, 'Grep', "rule 18: task_progress with no summary makes busyWith the last tool's name")

  agents.sdkTask(s.id, {
    type: 'system', subtype: 'task_notification', task_id: agentId, tool_use_id: toolUseId, status: 'completed',
    summary: 'Agent "Review the exporter" finished', usage: { total_tokens: 171000, tool_uses: 44, duration_ms: 134000 },
  })
  const end = agentOn(s, agentId)
  assert.equal(end?.progress, 'finished', 'rule 18: task_notification (completed) makes the agent done')
  assert.equal(end?.units, 171000, "rule 18: units are the notification's usage total")
  assert.equal(count(s), 0, 'rule 18: the count is 0 after the notification')
})
