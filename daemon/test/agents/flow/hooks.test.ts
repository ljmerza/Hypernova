// Claude Code's hooks reaching the board, through the real server: rules 8, 9, 10, 16 and 17.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { rmSync } from 'node:fs'
import { join } from 'node:path'
import {
  MIN, agentHook, agentOn, clock, count, delay, eventually, finishedNote, hook, hookBody, listen, logLines, newAgentId,
  newCallId, newSession, openSession, rawRow, row, settle, startServer, subagent, writeJson, writeMeta,
} from './kit.ts'

// The environment first, then the server (startServer sets it before loading any of the server's modules).
const srv = await startServer()
after(() => srv.close())
const { hub, agents, hooks, store } = srv

test("rule 8: a subagent's own PreToolUse hook sets its activity", async () => {
  const s = newSession(srv, 'rule8-subagent-hooks', clock(30 * MIN))
  s.main.prompt('Have someone check the build.')
  const a = subagent(s, { description: 'Check the build', type: 'general-purpose' })
  const callA = s.main.launchAgent(a)
  writeMeta(a, { toolUseId: callA })
  a.log.prompt('Check the build. Report what you find.')
  a.log.say('Looking at the build scripts.', { stop: null })
  openSession(s)
  agents.pollAgents()

  const client = listen(hub)
  try {
    const command = 'make check'
    const subCall = newCallId()
    await agentHook(a, 'PreToolUse', { tool_name: 'Bash', tool_input: { command, description: 'Run the checks' }, tool_use_id: subCall })

    const ag = agentOn(s, a.id)
    assert.equal(ag?.busyWith, `Bash: ${command}`, "rule 8: a subagent's PreToolUse makes its activity \"Bash: <command>\"")
    assert.equal(ag?.progress, 'in_flight', 'rule 8: the agent is running')
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'worker.changed' && m.worker?.ref === a.id)),
      'rule 8: a listening client got {topic:"worker.changed"} for it')
    assert.equal(rawRow(s, subCall), undefined, "rule 8: the main transcript's rows have nothing under the subagent's tool_use_id")
  } finally {
    client.stop()
  }
})

test("rule 8: hooks from an agent with no meta file (one of Claude Code's own helpers) stay off the board", async () => {
  const s = newSession(srv, 'rule8-helper', clock(30 * MIN))
  s.main.prompt('What does the importer do?')
  openSession(s)

  const client = listen(hub)
  try {
    const helperId = newAgentId() // no meta file anywhere
    for (const path of ['src/importer.ts', 'src/exporter.ts', 'README.md']) {
      await hook(s, 'PreToolUse', {
        agent_id: helperId, agent_type: 'statusline-setup', tool_name: 'Read', tool_input: { file_path: join(s.cwd, path) }, tool_use_id: newCallId(),
      })
    }
    await settle()
    assert.equal(agentOn(s, helperId), undefined, 'rule 8: an agent with no meta file is not on the board')
    assert.ok(!client.got.some((m) => m.topic === 'worker.changed' && m.worker?.ref === helperId), 'rule 8: no {topic:"worker.changed"} names the agent with no meta file')
    assert.equal(count(s), 0, 'rule 8: the count stays 0')
    await eventually(() => logLines(srv, 'no meta file', helperId).length > 0)
    assert.equal(logLines(srv, 'no meta file', helperId).length, 1,
      'rule 8: daemon.log has exactly one "no meta file" line with the agent\'s id, after three hooks')
  } finally {
    client.stop()
  }
})

test('rule 9: a subagent asks for approval', async () => {
  const now = Date.now()
  store.addDevice({ id: randomUUID(), name: 'Test phone', model: 'Pixel 11', createdAt: now, lastSeenAt: now }, 'flow-test-token-' + randomUUID())

  const s = newSession(srv, 'rule9-approval', clock(30 * MIN))
  s.main.prompt('Have someone run the migrations.')
  const a = subagent(s, { description: 'Run the migrations', type: 'general-purpose' })
  const callA = s.main.launchAgent(a)
  writeMeta(a, { toolUseId: callA })
  a.log.prompt('Run the migrations. Report what you find.')
  a.log.say('Checking the migration list.', { stop: null })
  openSession(s)
  agents.pollAgents()

  const client = listen(hub)
  try {
    const res = { on: () => {}, writableEnded: false }
    const asking = hooks.handleHook(
      hookBody(s, 'PermissionRequest', {
        agent_id: a.id, agent_type: a.type, tool_name: 'Bash', tool_input: { command: 'npm run migrate', description: 'Run the migrations' },
      }),
      {} as never, res as never,
    )
    let settled = false
    void asking.then(() => { settled = true }, () => { settled = true })

    const mine = () => hub.pendingApprovals().filter((p) => p.chatRef === s.id)
    assert.ok(await eventually(() => mine().length > 0), 'rule 9: the PermissionRequest is pending for the session')
    assert.equal(mine().length, 1, 'rule 9: exactly one approval is pending for the session')
    const ap = mine()[0]!
    assert.equal(ap.workerRef, a.id, "rule 9: the approval's workerRef is the agent's")
    assert.equal(ap.workerCaption, a.description, "rule 9: the approval's workerCaption is its meta file's description")
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'permit.opened' && m.permit?.workerRef === a.id)),
      'rule 9: a listening client got {topic:"permit.opened"} with the agent\'s id as workerRef')
    await delay(50)
    assert.equal(settled, false, "rule 9: the hook's promise stays open while the approval waits")

    await hook(s, 'Stop', {
      stop_hook_active: false,
      background_tasks: [{ id: a.id, type: 'subagent', status: 'running', description: a.description, agent_type: a.type }],
    })
    assert.ok(hub.pendingApprovals().some((p) => p.ref === ap.ref), "rule 9: the main agent's Stop leaves the agent's approval pending")
    assert.equal(settled, false, "rule 9: the hook's promise is still open after Stop")

    assert.equal(hub.answerApproval(ap.ref, { verdict: 'allow' }, 'phone'), true, 'rule 9: answerApproval accepts the answer')
    assert.deepEqual(await asking,
      { hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: { behavior: 'allow' } } },
      "rule 9: the hook's promise resolves to the allow decision")
    assert.equal(hub.getSession(s.id)!.condition, 'resting', 'rule 9: the session is resting (the main agent rests while its agent works)')
    assert.equal(count(s), 1, 'rule 9: the count is 1')
  } finally {
    client.stop()
  }
})

test('rule 10: SubagentStop ends an agent; one already stopped stays stopped', async () => {
  const s = newSession(srv, 'rule10-subagent-stop', clock(30 * MIN))
  s.main.prompt('Two quick reviews.')
  const a = subagent(s, { description: 'Review the router', type: 'Explore' })
  const b = subagent(s, { description: 'Review the views', type: 'Explore' })
  s.main.launchAgent(a)
  s.main.launchAgent(b)
  openSession(s)

  const client = listen(hub)
  try {
    const message = 'The router is fine; one dead route in admin.ts.'
    await agentHook(a, 'SubagentStop', { stop_hook_active: false, last_assistant_message: message })
    const first = agentOn(s, a.id)
    assert.equal(first?.progress, 'finished', 'rule 10: SubagentStop makes the agent done')
    assert.equal(first?.finalWords, message, "rule 10: its result is SubagentStop's last_assistant_message")
    assert.ok(await eventually(() => client.got.some((m) => m.topic === 'chat.changed' && m.chat?.ref === s.id && m.chat?.busyWorkerCount === 1)),
      'rule 10: a listening client got {topic:"chat.changed"} with busyWorkerCount 1')

    const stopB = s.main.call('TaskStop', { task_id: b.id })
    s.main.result(stopB, `Successfully stopped task: ${b.id} (Review the views)`,
      { message: `Successfully stopped task: ${b.id} (Review the views)`, task_id: b.id, task_type: 'local_agent' })
    hub.pollTranscripts()
    assert.equal(agentOn(s, b.id)?.progress, 'halted', 'rule 10: TaskStop stops the second agent')
    await agentHook(b, 'SubagentStop', { stop_hook_active: false })
    assert.equal(agentOn(s, b.id)?.progress, 'halted', 'rule 10: a SubagentStop (no message) after TaskStop leaves it stopped')
    assert.equal(count(s), 0, 'rule 10: the count is 0')
  } finally {
    client.stop()
  }
})

test('rule 16: the session rests while only its agents work', async () => {
  const s = newSession(srv, 'rule16-rests', clock(30 * MIN))
  s.main.prompt('Survey the tests in the background.')
  const a = subagent(s, { description: 'Survey the tests', type: 'Explore' })
  const callA = s.main.launchAgent(a)
  openSession(s)

  const registryFile = join(srv.claude, 'sessions', `${process.pid}.json`)
  try {
    const now = Date.now()
    writeJson(registryFile, { pid: process.pid, sessionId: s.id, cwd: s.cwd, kind: 'interactive', status: 'busy', startedAt: now - 1000, updatedAt: now })
    hub.pollRegistry()
    assert.equal(hub.getSession(s.id)!.condition, 'busy', 'rule 16: a busy registry entry: the session is busy')

    await hook(s, 'Stop', {
      stop_hook_active: false,
      background_tasks: [{ id: a.id, type: 'subagent', status: 'running', description: a.description, agent_type: a.type }],
    })
    hub.pollRegistry()
    assert.equal(hub.getSession(s.id)!.condition, 'resting', 'rule 16: after Stop the session is resting, though the registry still says busy')

    // The agent's news: its queue copy, then the prompt line a second from now (the main agent's own turn).
    const text = finishedNote(a, callA, { tokens: 52000, toolUses: 12, ms: 70000 })
    s.main.notify(text, { prompt: false, at: new Date(Date.now()).toISOString() })
    s.main.notify(text, { queue: false, at: new Date(Date.now() + 1000).toISOString() })
    hub.pollTranscripts()
    hub.pollRegistry()
    assert.equal(hub.getSession(s.id)!.condition, 'busy', "rule 16: the notification's prompt line makes the session busy again")
    assert.equal(count(s), 0, 'rule 16: the count is 0 once the agent is done')
  } finally {
    rmSync(registryFile, { force: true })
  }
})

test("rule 17: a foreground call gone to the background doesn't hold the turn", async () => {
  const s = newSession(srv, 'rule17-foreground', clock(30 * MIN))
  s.main.prompt('Look into the flaky test.')
  const agentId = newAgentId()
  const input = { description: 'Chase the flaky test', prompt: 'Find why test 12 flakes.', subagent_type: 'general-purpose' }
  const callId = s.main.call('Agent', input)
  openSession(s)
  assert.equal(hub.toolRunning(s.id), true, 'rule 17: an open foreground Agent call holds the turn')

  await hook(s, 'PostToolUse', {
    tool_name: 'Agent', tool_input: input, tool_use_id: callId,
    tool_response: { isAsync: true, status: 'async_launched', agentId, description: input.description, prompt: input.prompt },
  })
  assert.equal(row(s, callId)?.status, 'running', "rule 17: the call's row is still running (its agent runs)")
  assert.equal(hub.toolRunning(s.id), false, 'rule 17: once the call went to the background it no longer holds the turn')

  const t = newSession(srv, 'rule17-background', clock(30 * MIN))
  t.main.prompt('Look into the slow test.')
  t.main.launchAgent(subagent(t, { description: 'Chase the slow test', type: 'general-purpose' }))
  openSession(t)
  assert.equal(hub.toolRunning(t.id), false, 'rule 17: a background launch (call and launch result) does not hold the turn')
})
