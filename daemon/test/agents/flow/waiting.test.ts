// Agents that end their turn but wait on background commands of their own, through the real server: rules 11, 12, 13.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import {
  HOUR, MIN, SEC, agentHook, agentOn, clock, count, eventually, finishedNote, listen, logLines, newCallId, newChat,
  lookAhead, commandExits, processOn, openSession, quiet, row, settle, shellEndNote, startServer, subagent, waitsNote, storeMeta,
  type Sess, type Sub,
} from './kit.ts'

// The environment first, then the server (startServer sets it before loading any of the server's modules).
const srv = await startServer()
after(() => srv.close())
const { hub, agents } = srv

const WAITING_ONE = 'Waiting for its background command'

type DetachedRun = { callId: string; shellId: string; outputFile: string; command: string; description: string }
type Waiting = { s: Sess; a: Sub; callId: string; shell: DetachedRun; lastWords: string }

/**
 * A session whose one agent started a background command and ended its turn saying it waits (nothing read yet).
 * Its lines start [startAgoMs] back, [stepMs] apart.
 */
function waitingAgent(name: string, startAgoMs: number, stepMs = 2 * SEC): Waiting {
  const s = newChat(srv, name, clock(startAgoMs, stepMs))
  s.main.prompt('Build the app in the background and tell me how it goes.')
  const a = subagent(s, { description: 'Build the app', type: 'general-purpose' })
  const callId = s.main.launchAgent(a)
  storeMeta(a, { toolUseId: callId, model: 'claude-sonnet-5-5' })
  a.log.prompt('Build the app. Report what you find.')
  const command = './gradlew assembleRelease'
  const description = 'Build the release'
  const shell = { ...a.log.backgroundBash(command, description), command, description }
  const lastWords = 'The release build is running in the background; I will wait for it to finish.'
  a.log.say(lastWords, { stop: 'end_turn' })
  return { s, a, callId, shell, lastWords }
}

/** A SubagentStop list's entry naming the agent itself, as Claude Code 2.1.334 sends it (CHANGE-5). */
function selfEntry(a: Sub) {
  return { id: a.id, type: 'subagent', status: 'running', description: a.description, agent_type: a.type }
}

/** A SubagentStop list's entry naming one of the agent's background commands, still running (CHANGE-5: `type: "shell"`). */
function shellEntry(shellId: string, description: string, command: string) {
  return { id: shellId, type: 'shell', status: 'running', description, command }
}

/** SubagentStop naming the agent's background command, still running, and the agent itself. */
function stopWhileWaiting(w: Waiting) {
  return agentHook(w.a, 'SubagentStop', {
    stop_hook_active: false,
    last_assistant_message: w.lastWords,
    background_tasks: [shellEntry(w.shell.shellId, w.shell.description, w.shell.command), selfEntry(w.a)],
  })
}

/** Claude Code's word in the main transcript that the agent waits, then the transcripts read. */
function sayItWaits(w: Waiting): void {
  w.s.main.notify(waitsNote(w.a, w.callId))
  hub.scanTranscripts()
}

test('rule 11: an agent waiting on its own background command, until it hands back', async () => {
  const w = waitingAgent('rule11-waiting', 35 * MIN)
  const { s, a } = w
  openSession(s)
  agents.pollWorkers()

  const client = listen(hub)
  try {
    const stillWaiting = (when: string) => {
      const ag = agentOn(s, a.id)
      assert.ok(ag, `rule 11 (${when}): the agent is on the board`)
      assert.equal(ag.progress, 'in_flight', `rule 11 (${when}): an agent waiting on its command is running`)
      assert.equal(ag.busyWith, WAITING_ONE, `rule 11 (${when}): its activity is "${WAITING_ONE}"`)
      assert.equal(ag.closeTime, null, `rule 11 (${when}): closeTime is null`)
      assert.equal(ag.finalWords, null, `rule 11 (${when}): finalWords is null`)
      assert.equal(count(s), 1, `rule 11 (${when}): the count is 1`)
      assert.equal(row(s, w.callId)?.status, 'running', `rule 11 (${when}): its launch call's row is running`)
    }

    await stopWhileWaiting(w)
    stillWaiting('after SubagentStop naming its command')

    sayItWaits(w)
    stillWaiting("after Claude Code's word that it waits")

    await settle()
    const wrong = client.got.filter((m) => m.topic === 'worker.changed' && m.worker?.ref === a.id && m.worker?.progress !== 'in_flight')
    assert.deepEqual(wrong.map((m) => m.worker.progress), [], 'rule 11: no {topic:"worker.changed"} for it with any progress but in_flight while it waits')

    // The command ends: Claude Code tells the agent in its own file.
    a.log.taskNotice(shellEndNote(w.shell.shellId, w.shell.callId, w.shell.description, w.shell.outputFile))
    agents.pollWorkers()
    const woke = agentOn(s, a.id)
    assert.equal(woke?.progress, 'in_flight', 'rule 11: after its command ended the agent is running')
    assert.ok(!(woke?.busyWith ?? '').startsWith('Waiting'), `rule 11: its activity no longer says it waits (got ${JSON.stringify(woke?.busyWith)})`)

    const nextCommand = 'ls -la app/build/outputs/apk/release'
    await agentHook(a, 'PreToolUse', { tool_name: 'Bash', tool_input: { command: nextCommand, description: 'List the outputs' }, tool_use_id: newCallId() })
    assert.ok((agentOn(s, a.id)?.busyWith ?? '').startsWith('Bash'), "rule 11: a PreToolUse (Bash) from it makes its activity start with Bash")

    // It hands back and stops with nothing left going.
    const lsCall = a.log.bash(nextCommand, { description: 'List the outputs' })
    a.log.result(lsCall, 'app-release.apk', { stdout: 'app-release.apk', stderr: '', interrupted: false })
    const report = 'The release build passes; app-release.apk is 14 MB.'
    a.log.handback(report)
    await agentHook(a, 'SubagentStop', { stop_hook_active: false, last_assistant_message: report, background_tasks: [selfEntry(a)] })
    const done = agentOn(s, a.id)
    assert.equal(done?.progress, 'finished', 'rule 11: SubagentStop naming no command (only the agent itself) after the hand-back: done')
    assert.equal(done?.finalWords, report, "rule 11: its result is the hand-back's message")
    assert.equal(done?.busyWith, null, 'rule 11: activity is null once done')
    assert.equal(count(s), 0, 'rule 11: the count is 0 once done')

    s.main.notify(finishedNote(a, w.callId, { tokens: 88000, toolUses: 7, ms: 9 * 60_000 }))
    hub.scanTranscripts()
    const still = agentOn(s, a.id)
    assert.equal(still?.progress, 'finished', "rule 11: Claude Code's word that it finished leaves it done")
    assert.equal(still?.finalWords, report, "rule 11: ... with the same result")
    assert.equal(row(s, w.callId)?.status, 'done', "rule 11: its launch call's row is done")
  } finally {
    client.stop()
  }
})

test('rule 11: an agent waiting on two background commands', async () => {
  const s = newChat(srv, 'rule11-two-commands', clock(30 * MIN))
  s.main.prompt('Run both test suites in the background.')
  const a = subagent(s, { description: 'Run the suites', type: 'general-purpose' })
  const callId = s.main.launchAgent(a)
  storeMeta(a, { toolUseId: callId })
  a.log.prompt('Run the unit and the e2e suites. Report what you find.')
  const unit = a.log.backgroundBash('npm run test:unit', 'Unit suite')
  const e2e = a.log.backgroundBash('npm run test:e2e', 'E2E suite')
  const waitWords = 'Both suites are running; I will wait for them.'
  a.log.say(waitWords, { stop: 'end_turn' })
  openSession(s)
  agents.pollWorkers()

  await agentHook(a, 'SubagentStop', {
    stop_hook_active: false,
    last_assistant_message: waitWords,
    background_tasks: [
      shellEntry(unit.shellId, 'Unit suite', 'npm run test:unit'),
      shellEntry(e2e.shellId, 'E2E suite', 'npm run test:e2e'),
      selfEntry(a),
    ],
  })
  assert.equal(agentOn(s, a.id)?.busyWith, 'Waiting for its 2 background commands',
    'rule 11: SubagentStop naming two commands: "Waiting for its 2 background commands"')

  // One user line carrying both commands' notifications, one after the other, then a reply ending its turn.
  a.log.taskNotice(
    shellEndNote(unit.shellId, unit.callId, 'Unit suite', unit.outputFile) + '\n' +
    shellEndNote(e2e.shellId, e2e.callId, 'E2E suite', e2e.outputFile),
  )
  const final = 'Both suites pass: 412 unit tests and 37 e2e tests.'
  a.log.say(final, { stop: 'end_turn' })
  await agentHook(a, 'SubagentStop', { stop_hook_active: false, last_assistant_message: final, background_tasks: [selfEntry(a)] })
  assert.equal(agentOn(s, a.id)?.progress, 'finished', 'rule 11: SubagentStop naming no command (only the agent itself) after both ended: done')
})

test('rule 12: the cap on a wait', async () => {
  // Every line is written a few minutes before the file's last write, as Claude Code would have.
  const under = waitingAgent('rule12-under-cap', (110 + 6) * MIN, 20 * SEC)
  const past = waitingAgent('rule12-past-cap', (130 + 6) * MIN, 20 * SEC)
  openSession(under.s)
  openSession(past.s)
  agents.pollWorkers()
  for (const w of [under, past]) {
    await stopWhileWaiting(w)
    sayItWaits(w)
  }
  quiet(under.a.file, 110 * MIN) // 1 h 50 min
  quiet(past.a.file, 130 * MIN)  // 2 h 10 min

  // 1. Both commands still run: neither agent is capped, however long ago its file was written.
  agents.pollWorkers()
  for (const [w, what] of [[under, '1 h 50 min'], [past, '2 h 10 min']] as const) {
    const ag = agentOn(w.s, w.a.id)
    assert.equal(ag?.progress, 'in_flight', `rule 12: an agent quiet ${what} whose command still runs is running`)
    assert.equal(ag?.busyWith, WAITING_ONE, `rule 12: ... and still waiting (${what})`)
    assert.equal(count(w.s), 1, `rule 12: ... and its session's count is 1 (${what})`)
    const cmd = processOn(w.s, w.shell.shellId, w.shell.callId)
    assert.ok(cmd, `rule 12: its command is on the board (processes) (${what})`)
    assert.equal(cmd.progress, 'in_flight', `rule 12: ... and still in_flight after the SubagentStop naming it (${what})`)
  }

  // 2. Thirteen hours on, the commands still run: still no cap.
  lookAhead(srv, 13 * HOUR)
  for (const w of [under, past]) {
    assert.equal(agentOn(w.s, w.a.id)?.progress, 'in_flight', 'rule 12: with the clock 13 h on and its command still running, it is running')
    assert.equal(count(w.s), 1, "rule 12: ... and its session's count is 1 (13 h on)")
  }

  // 3. The second agent's command ends with no wake-up. The look before saw it running, so the cap waits 2 h from then.
  commandExits(past.shell.outputFile, 'BUILD SUCCESSFUL in 4m 12s\n')
  lookAhead(srv, 13 * HOUR)
  const ended = processOn(past.s, past.shell.shellId, past.shell.callId)
  assert.ok(ended, 'rule 12: the ended command is on the board (processes)')
  assert.notEqual(ended.progress, 'in_flight', 'rule 12: once its output file ends with "[exited with code 0]" the command is no longer in_flight')
  assert.equal(agentOn(past.s, past.a.id)?.progress, 'in_flight',
    'rule 12: the agent whose command just ended is still running (its command was seen running at the look before)')

  // 4. Past that deadline, with nothing of its own still going, it is capped; the other agent's command still runs.
  lookAhead(srv, 15 * HOUR + 10 * MIN)
  const p = agentOn(past.s, past.a.id)
  assert.equal(p?.progress, 'halted', 'rule 12: 2 h 10 min after its command was last seen running, the waiting agent is stopped')
  assert.equal(p?.finalWords, null, 'rule 12: the capped agent has no result')
  assert.equal(p?.busyWith, null, 'rule 12: the capped agent has no activity')
  assert.equal(count(past.s), 0, "rule 12: the capped agent's session count is 0")
  assert.equal(agentOn(under.s, under.a.id)?.progress, 'in_flight', 'rule 12: the agent whose command still runs is still running (15 h 10 min on)')

  lookAhead(srv, 15 * HOUR + 10 * MIN)
  await eventually(() => logLines(srv, 'waited past its cap', past.s.id).length > 0)
  assert.equal(logLines(srv, 'waited past its cap', past.s.id).length, 1,
    "rule 12: daemon.log has exactly one 'waited past its cap' line with the session's id, after two looks")

  // 5. A hook from it brings it back.
  await agentHook(past.a, 'PreToolUse', {
    tool_name: 'Bash', tool_input: { command: 'tail -n 20 build.log', description: 'Read the build log' }, tool_use_id: newCallId(),
  })
  const back = agentOn(past.s, past.a.id)
  assert.equal(back?.progress, 'in_flight', 'rule 12: a PreToolUse from the capped agent makes it running again')
  assert.ok((back?.busyWith ?? '').startsWith('Bash'), 'rule 12: ... its activity starting with Bash')
})

test('rule 13: the server restarted mid-wait: a waiting agent is found waiting, then capped once its command ends', () => {
  // Everything is written before the server hears of the session.
  const s = newChat(srv, 'rule13-restart-waiting', clock(30 * MIN))
  s.main.prompt('Build the docs site in the background.')
  const a = subagent(s, { description: 'Build the docs site', type: 'general-purpose' })
  const callId = s.main.launchAgent(a)
  storeMeta(a, { toolUseId: callId })
  a.log.prompt('Build the docs site. Report what you find.')
  const shell = a.log.backgroundBash('npm run docs:build', 'Build the docs')
  a.log.say('The docs build is running; I will wait for it.', { stop: 'end_turn' })
  a.log.hookDone('SubagentStop') // the attachment Claude Code writes after the SubagentStop hook
  s.main.notify(waitsNote(a, callId))

  openSession(s)
  agents.pollWorkers()
  assert.equal(agentOn(s, a.id)?.progress, 'in_flight', 'rule 13: an agent found waiting after a restart is running')
  assert.equal(agentOn(s, a.id)?.busyWith, WAITING_ONE, `rule 13: its activity is "${WAITING_ONE}"`)
  assert.equal(count(s), 1, 'rule 13: the count is 1')

  quiet(a.file, 3 * HOUR)
  agents.pollWorkers()
  assert.equal(agentOn(s, a.id)?.progress, 'in_flight', 'rule 13: with its file 3 hours quiet but its command still running, the waiting agent is running')
  assert.equal(count(s), 1, 'rule 13: ... and the count is 1')

  commandExits(shell.outputFile, 'Built 214 pages.\n')
  agents.pollWorkers()
  lookAhead(srv, 2 * HOUR + 10 * MIN)
  assert.equal(agentOn(s, a.id)?.progress, 'halted', 'rule 13: 2 h 10 min after its command ended, the waiting agent is stopped')
})

test('rule 13: the server restarted after the wait: an agent that waited, then handed back, is done', () => {
  const s = newChat(srv, 'rule13-restart-finished', clock(30 * MIN))
  s.main.prompt('Build the docs site in the background.')
  const a = subagent(s, { description: 'Build the docs site', type: 'general-purpose' })
  const callId = s.main.launchAgent(a)
  storeMeta(a, { toolUseId: callId })
  a.log.prompt('Build the docs site. Report what you find.')
  const shell = a.log.backgroundBash('npm run docs:build', 'Build the docs')
  a.log.say('The docs build is running; I will wait for it.', { stop: 'end_turn' })
  s.main.notify(waitsNote(a, callId))
  a.log.taskNotice(shellEndNote(shell.shellId, shell.callId, 'Build the docs', shell.outputFile))
  const report = 'The docs site builds; 3 broken links remain in guides/.'
  a.log.handback(report)
  s.main.notify(finishedNote(a, callId, { tokens: 61000, toolUses: 6, ms: 4 * 60_000 }))

  openSession(s)
  agents.pollWorkers()
  const ag = agentOn(s, a.id)
  assert.equal(ag?.progress, 'finished', 'rule 13: an agent that waited, then handed back and finished, is done after a restart')
  assert.equal(ag?.finalWords, report, "rule 13: its result is the hand-back's message")
})
