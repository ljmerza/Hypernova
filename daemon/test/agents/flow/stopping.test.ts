// How agents and workflows stop, through the real server: rules 3, 4, 6, 7, 14 and 15.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import {
  MIN, SEC, HOUR, agentOn, appendLines, clock, count, eventually, finishedNote, hook, listen, newCallId, newRunId,
  newSession, newWorkflowTaskId, openSession, quiet, row, startServer, subagent, workflowOn, writeMeta,
  type Sub,
} from './kit.ts'

// The environment first, then the server (startServer sets it before loading any of the server's modules).
const srv = await startServer()
after(() => srv.close())
const { hub, agents } = srv

/** An agent's file that stops in the middle of a Bash call (no result yet). */
function midBash(a: Sub, command: string): string {
  a.log.prompt(`${a.description}. Report what you find.`)
  a.log.say('Starting with the tests.', { stop: null })
  return a.log.bash(command, { description: 'Run a check' })
}

/** An agent's file that ends with its hand-back. */
function handedBack(a: Sub, report: string): void {
  a.log.prompt(`${a.description}. Report what you find.`)
  a.log.say('Looking around.', { stop: null })
  a.log.handback(report)
}

test('rule 3: TaskStop from the main agent stops both agents', () => {
  const s = newSession(srv, 'rule3-taskstop', clock(35 * MIN))
  s.main.prompt('Start two reviewers.')
  const a = subagent(s, { description: 'Review the reader', type: 'Explore' })
  const b = subagent(s, { description: 'Review the writer', type: 'Explore' })
  const callA = s.main.launchAgent(a)
  const callB = s.main.launchAgent(b)
  openSession(s)
  assert.equal(count(s), 2, 'rule 3: once the transcript is read, the count is 2')

  // The first stopped with a structured result, the second with only words (its input names the task).
  const stopA = s.main.call('TaskStop', { task_id: a.id })
  s.main.result(stopA, `Successfully stopped task: ${a.id} (Review the reader)`,
    { message: `Successfully stopped task: ${a.id} (Review the reader)`, task_id: a.id, task_type: 'local_agent' })
  const stopB = s.main.call('TaskStop', { task_id: b.id })
  s.main.result(stopB, 'Task stopped.')
  hub.pollTranscripts()

  assert.equal(agentOn(s, a.id)?.progress, 'halted', 'rule 3: the agent stopped by a structured TaskStop result is stopped')
  assert.equal(agentOn(s, b.id)?.progress, 'halted', 'rule 3: the agent stopped by a TaskStop whose result is only words is stopped')
  assert.equal(count(s), 0, 'rule 3: the count is 0 after both TaskStops')
  assert.notEqual(row(s, callA)?.status, 'running', "rule 3: the first launch call's row is no longer running")
  assert.notEqual(row(s, callB)?.status, 'running', "rule 3: the second launch call's row is no longer running")
})

test("rule 4: a foreground agent's call cut short", async () => {
  const s = newSession(srv, 'rule4-foreground', clock(30 * MIN))
  const client = listen(hub)
  try {
    s.main.prompt('Map the exporter, wait for it.')
    const a = subagent(s, { description: 'Map the exporter', type: 'Explore' })
    const callA = s.main.call('Agent', { description: a.description, prompt: 'Map the exporter.', subagent_type: a.type })
    writeMeta(a, { toolUseId: callA })
    midBash(a, 'grep -rn export src/exporter')
    openSession(s)
    agents.pollAgents()
    assert.equal(count(s), 1, 'rule 4: a running foreground agent counts: the count is 1')

    s.main.result(callA, '[Request interrupted by user for tool use]', 'Error: [Request interrupted by user for tool use]', true)
    hub.pollTranscripts()
    assert.equal(agentOn(s, a.id)?.progress, 'halted', "rule 4: an interrupted foreground call's agent is stopped")
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'worker.changed' && m.worker?.ref === a.id && m.worker?.progress === 'halted')),
      'rule 4: the client got {topic:"worker.changed"} with progress halted')
    assert.equal(count(s), 0, 'rule 4: the count is 0 after the interruption')

    // A second foreground call whose error result is read before its agent's meta file exists.
    const b = subagent(s, { description: 'Map the importer', type: 'Explore' })
    const callB = s.main.call('Agent', { description: b.description, prompt: 'Map the importer.', subagent_type: b.type })
    s.main.result(callB, 'API Error: Overloaded', 'Error: API Error: Overloaded', true)
    hub.pollTranscripts()
    writeMeta(b, { toolUseId: callB })
    midBash(b, 'ls src/importer')
    agents.pollAgents()
    const late = agentOn(s, b.id)
    assert.ok(late, 'rule 4: the late agent is on the board once its meta file is read')
    assert.equal(late.progress, 'halted', "rule 4: an agent whose call already failed is stopped when its files appear")
    assert.equal(count(s), 0, 'rule 4: the count stays 0')
  } finally {
    client.stop()
  }
})

test('rule 6: agents of a session that ended, gone quiet', () => {
  const s = newSession(srv, 'rule6-ended', clock(30 * MIN))
  s.main.prompt('Two reviews, please.')
  const a = subagent(s, { description: 'Review the cache', type: 'Explore' })
  const b = subagent(s, { description: 'Review the queue', type: 'Explore' })
  const callA = s.main.launchAgent(a)
  const callB = s.main.launchAgent(b)
  writeMeta(a, { toolUseId: callA })
  writeMeta(b, { toolUseId: callB })
  const report = 'The cache evicts too early; raise its size.'
  handedBack(a, report)
  midBash(b, 'npm test -- queue')
  quiet(a.file, 5 * MIN)
  quiet(b.file, 5 * MIN)

  openSession(s)
  hub.upsertSession(s.id, { condition: 'over' })
  const board = agents.listAgents(s.id) // no poll: listing alone
  const first = board.workers.find((x) => x.ref === a.id)
  const second = board.workers.find((x) => x.ref === b.id)
  assert.equal(first?.progress, 'finished', 'rule 6: the agent whose file ends with a hand-back is done')
  assert.equal(first?.finalWords, report, "rule 6: its result is the hand-back's message")
  assert.equal(second?.progress, 'halted', 'rule 6: the agent whose file ends mid-Bash is stopped')
  assert.equal(count(s), 0, 'rule 6: the count is 0')
})

test("rule 7: a limit stops a session's quiet agents", () => {
  const s = newSession(srv, 'rule7-limit', clock(30 * MIN))
  s.main.prompt('Profile the importer.')
  const a = subagent(s, { description: 'Profile the importer', type: 'general-purpose' })
  const callA = s.main.launchAgent(a)
  writeMeta(a, { toolUseId: callA })
  midBash(a, 'node --cpu-prof importer.js')
  quiet(a.file, 90 * SEC)

  openSession(s)
  agents.pollAgents()
  assert.equal(agentOn(s, a.id)?.progress, 'in_flight', 'rule 7: the agent runs before any limit')
  assert.equal(count(s), 1, 'rule 7: the count is 1 before any limit')

  // One model's own limit: the session may go on with another, so its agents keep running.
  hub.upsertSession(s.id, { heldUp: { cause: 'model', content: "You've reached your Opus limit", refillTime: null, wakeTime: null } })
  agents.pollAgents()
  assert.equal(agentOn(s, a.id)?.progress, 'in_flight', "rule 7: one model's limit (cause model) leaves the agent running")

  hub.upsertSession(s.id, { heldUp: { cause: 'cap_hit', content: "You've hit your limit", refillTime: Date.now() + HOUR, wakeTime: null } })
  agents.pollAgents()
  assert.equal(agentOn(s, a.id)?.progress, 'halted', "rule 7: the session's own limit (cause cap_hit) stops its quiet agent")
  assert.equal(count(s), 0, 'rule 7: the count is 0 under the limit')
})

test("rule 14: the main agent's Stop and its list", async () => {
  const s = newSession(srv, 'rule14-stop-list', clock(35 * MIN))
  s.main.prompt('Three helpers, please.')
  const A = subagent(s, { description: 'Check the links', type: 'general-purpose' })
  const B = subagent(s, { description: 'Port the plugin', type: 'general-purpose' })
  const C = subagent(s, { description: 'Read the changelog', type: 'Explore' })
  const D = subagent(s, { description: 'Port the plugin tests', type: 'general-purpose' })
  const callA = s.main.launchAgent(A)
  const callB = s.main.launchAgent(B)
  const callC = s.main.launchAgent(C)
  writeMeta(A, { toolUseId: callA })
  writeMeta(B, { toolUseId: callB })
  writeMeta(C, { toolUseId: callC })
  writeMeta(D, { toolUseId: newCallId(), parentAgentId: B.id }) // started by B: its launch is in no file
  midBash(A, 'npx linkinator docs')
  midBash(B, 'npm run build --workspace plugin')
  const reportC = 'The changelog skips 4.2; nothing else is missing.'
  handedBack(C, reportC)
  midBash(D, 'npm test --workspace plugin')

  openSession(s)
  agents.pollAgents()
  assert.equal(count(s), 4, 'rule 14: the count is 4 with all four agents read')

  await hook(s, 'Stop', {
    stop_hook_active: false,
    background_tasks: [{ id: B.id, type: 'local_agent', status: 'running', description: B.description, agent_type: B.type }],
  })
  assert.equal(agentOn(s, A.id)?.progress, 'halted', "rule 14: A (mid-Bash, not in Stop's list) is stopped")
  assert.equal(agentOn(s, C.id)?.progress, 'finished', "rule 14: C (ends with a hand-back, not in Stop's list) is done")
  assert.equal(agentOn(s, C.id)?.finalWords, reportC, "rule 14: C's result is its hand-back's message")
  assert.equal(agentOn(s, B.id)?.progress, 'in_flight', "rule 14: B (in Stop's list) is running")
  assert.equal(agentOn(s, D.id)?.progress, 'in_flight', "rule 14: D (started by B, which is in the list) is running")
  assert.equal(count(s), 2, 'rule 14: the count is 2 (B and D)')

  s.main.notify(finishedNote(A, callA, { tokens: 41000, toolUses: 9, ms: 61000 }), { queue: false })
  hub.pollTranscripts()
  assert.equal(agentOn(s, A.id)?.progress, 'finished', "rule 14: A's notification (completed) makes it done")

  const snapshot = () => agents.listAgents(s.id).workers
    .filter((x) => [A.id, B.id, C.id, D.id].includes(x.ref))
    .map((x) => ({ ref: x.ref, progress: x.progress, finalWords: x.finalWords, closeTime: x.closeTime }))
    .sort((x, y) => x.ref.localeCompare(y.ref))
  const before = snapshot()
  const countBefore = count(s)
  await hook(s, 'Stop', { stop_hook_active: false }) // an older Claude Code: no background_tasks at all
  assert.deepEqual(snapshot(), before, 'rule 14: a Stop with no background_tasks changes nothing on the board')
  assert.equal(count(s), countBefore, 'rule 14: a Stop with no background_tasks leaves the count as it was')
})

test('rule 15: the session ends', async () => {
  const clk = clock(35 * MIN)
  const s = newSession(srv, 'rule15-session-end', clk)
  s.main.prompt('Three helpers and a workflow.')
  const P = subagent(s, { description: 'Bench the parser', type: 'general-purpose' })
  const Q = subagent(s, { description: 'Read the issues', type: 'Explore' })
  const R = subagent(s, { description: 'Check the docs', type: 'Explore' })
  const callP = s.main.launchAgent(P)
  const callQ = s.main.launchAgent(Q)
  const callR = s.main.launchAgent(R)
  writeMeta(P, { toolUseId: callP })
  writeMeta(Q, { toolUseId: callQ })
  writeMeta(R, { toolUseId: callR })
  midBash(P, 'npm run bench')
  const reportQ = 'Three open issues touch the parser.'
  handedBack(Q, reportQ)
  midBash(R, 'npx markdownlint docs')

  const name = 'docs-pass'
  const runId = newRunId()
  const taskId = newWorkflowTaskId()
  const callW = s.main.call('Workflow', {
    script: `export const meta = { name: '${name}', description: 'Tidy the docs', phases: [{ title: 'Tidy', detail: 'One page at a time' }] }\nphase('Tidy')\nawait agent('Tidy the docs', { label: 'tidy:docs' })\n`,
  })
  s.main.result(callW, `Workflow "${name}" launched in the background.`,
    { status: 'async_launched', taskId, taskType: 'local_workflow', workflowName: name, runId, summary: 'Tidy the docs' })
  const runDir = `${s.subagents}/workflows/${runId}`
  const W = subagent(s, { description: 'tidy:docs', type: 'workflow-subagent', dir: runDir })
  writeMeta(W, { workflowPhase: 'Tidy', model: 'inherit' })
  midBash(W, 'ls docs')
  appendLines(`${runDir}/journal.jsonl`, [{ type: 'started', agentId: W.id, key: 'tidy:0', label: W.description, phase: 'Tidy' }])

  openSession(s)
  agents.pollAgents()
  assert.equal(workflowOn(s, runId)?.progress, 'in_flight', 'rule 15: the workflow runs before the session ends')
  const countBefore = count(s)
  assert.ok(countBefore > 0, 'rule 15: something counts as running before the session ends')

  await hook(s, 'SessionEnd', { reason: 'clear' })
  assert.equal(count(s), countBefore, 'rule 15: SessionEnd with reason clear leaves the count unchanged')

  const reportR = 'The docs build clean; two broken anchors fixed.'
  R.log.handback(reportR) // no poll after it: read as the session ends
  await hook(s, 'SessionEnd', { reason: 'prompt_input_exit' })

  assert.equal(agentOn(s, P.id)?.progress, 'halted', 'rule 15: P (mid-Bash) is stopped when the process quits')
  assert.equal(agentOn(s, Q.id)?.progress, 'finished', 'rule 15: Q (ends with a hand-back) is done')
  assert.equal(agentOn(s, Q.id)?.finalWords, reportQ, "rule 15: Q's result is its hand-back's message")
  assert.equal(agentOn(s, R.id)?.progress, 'finished', 'rule 15: R (its hand-back its last word, written just before the end) is done')
  assert.equal(agentOn(s, R.id)?.finalWords, reportR, "rule 15: R's result is its hand-back's message")
  const wf = workflowOn(s, runId)
  assert.equal(wf?.progress, 'halted', 'rule 15: the workflow is stopped')
  assert.equal(typeof wf?.closeTime, 'number', 'rule 15: the stopped workflow has a closeTime')
  assert.equal(agentOn(s, W.id)?.progress, 'halted', "rule 15: the workflow's agent is stopped")
  for (const [who, id] of [['P', callP], ['Q', callQ], ['R', callR], ['the workflow', callW]] as const) {
    assert.notEqual(row(s, id)?.status, 'running', `rule 15: ${who}'s launch call's row is no longer running`)
  }
  assert.equal(count(s), 0, 'rule 15: the count is 0')
  assert.equal(agents.backgroundRunning(s.id), false, 'rule 15: backgroundRunning is false')
})
