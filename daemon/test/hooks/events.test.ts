import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openHookEvents } from '../../src/hooks/events.ts'
import { fakeHookHost, noDrop, withSession } from '../hooks-support/hook-host.ts'

const S = 's1'

test('trace is called first, once, with only hook, session and tool', async () => {
  const f = fakeHookHost()
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'Stop', session_id: 42, tool_name: 'Bash', tool_input: { command: 'x' } }, noDrop)
  assert.deepEqual(f.traces, [{ hook: 'Stop', session: undefined, tool: 'Bash' }])
  assert.deepEqual(Object.keys(f.traces[0] as object).sort(), ['hook', 'session', 'tool'])
  withSession(f)
  await h.handle({ hook_event_name: 'SessionStart', session_id: S }, noDrop)
  assert.deepEqual(f.calls.filter((c) => c[0] === 'trace').length, 2)
  assert.equal(f.calls.findIndex((c) => c[0] === 'trace' && (c[1] as { session?: string }).session === S) >= 0, true)
})

test('a missing or empty session id, an ignored session, an unknown session with no cwd: {} and nothing else', async () => {
  for (const ev of [
    { hook_event_name: 'SessionStart' },
    { hook_event_name: 'SessionStart', session_id: '' },
    { hook_event_name: 'SessionStart', session_id: ['x'] },
    { hook_event_name: 'SessionStart', session_id: 'new-one' },
    { hook_event_name: 'SessionStart', session_id: 'new-one', cwd: 7 },
    null, 'text', 5, [],
  ]) {
    const f = fakeHookHost()
    const out = await openHookEvents(f.host).handle(ev, noDrop)
    assert.deepEqual(out, {})
    assert.deepEqual(f.names(), [], JSON.stringify(ev))
  }
  const f = fakeHookHost({ ignored: new Set(['sdk']) })
  withSession(f, 'sdk')
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'Stop', session_id: 'sdk', cwd: '/x' }, noDrop), {})
  assert.deepEqual(f.names(), [])
})

test('a new session is created with its cwd, origin terminal and transcript path; then loaded', async () => {
  const f = fakeHookHost()
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'SessionStart', session_id: S, cwd: '/w', transcript_path: '/t/a.jsonl' }, noDrop)
  assert.deepEqual(f.calls.filter((c) => c[0] !== 'trace').slice(0, 2), [
    ['changeSession', S, { cwd: '/w', origin: 'terminal', transcriptPath: '/t/a.jsonl' }],
    ['loadSession', S],
  ])
  const g = fakeHookHost()
  await openHookEvents(g.host).handle({ hook_event_name: 'SessionStart', session_id: S, cwd: '/w', transcript_path: 3 }, noDrop)
  assert.deepEqual(g.callsOf('changeSession')[0], ['changeSession', S, { cwd: '/w', origin: 'terminal' }])
})

test('cwd is written once: later hooks with another cwd never change it', async () => {
  const f = fakeHookHost()
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'SessionStart', session_id: S, cwd: '/start' }, noDrop)
  await h.handle({ hook_event_name: 'PreToolUse', session_id: S, cwd: '/elsewhere', tool_name: 'Bash', tool_use_id: 'tu1', tool_input: {} }, noDrop)
  await h.handle({ hook_event_name: 'Stop', session_id: S, cwd: '/somewhere/else' }, noDrop)
  const cwdWrites = f.callsOf('changeSession').filter((c) => 'cwd' in (c[2] as object))
  assert.equal(cwdWrites.length, 1)
  assert.equal(f.sessions.get(S)!.cwd, '/start')
})

test('a known session with a new transcript path records it; the same one does not', async () => {
  const f = fakeHookHost()
  withSession(f)
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'Notification', session_id: S, transcript_path: '/t/s1.jsonl' }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [])
  await h.handle({ hook_event_name: 'Notification', session_id: S, transcript_path: '/t/new.jsonl' }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [['changeSession', S, { transcriptPath: '/t/new.jsonl' }]])
})

test('permission_mode is recorded on the session when it changes, and only then', async () => {
  const f = fakeHookHost()
  withSession(f)
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'Notification', session_id: S, permission_mode: 'default' }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [])
  await h.handle({ hook_event_name: 'Notification', session_id: S, permission_mode: 'acceptEdits' }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [['changeSession', S, { permissionMode: 'acceptEdits' }]])
  await h.handle({ hook_event_name: 'Notification', session_id: S, permission_mode: 7 }, noDrop)
  assert.equal(f.callsOf('changeSession').length, 1)
})

test('SessionStart idles', async () => {
  const f = fakeHookHost()
  withSession(f, S, { state: 'working' })
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'SessionStart', session_id: S }, noDrop), {})
  assert.deepEqual(f.callsOf('setSessionState'), [['setSessionState', S, 'idle', undefined]])
})

test('SessionEnd does its calls in order; endBackground unless clear/resume; clearedNote only for clear', async () => {
  const expectFor = (reason: unknown) => {
    const base = ['forgetAllowedTools', 'settleAsks', 'readFinalLines', 'setSessionState', 'mainGone']
    if (reason !== 'clear' && reason !== 'resume') base.push('endBackground')
    if (reason === 'clear') base.push('clearedNote')
    return base
  }
  for (const reason of ['logout', 'clear', 'resume', 'prompt_input_exit', undefined, 5]) {
    const f = fakeHookHost()
    withSession(f)
    const out = await openHookEvents(f.host).handle({ hook_event_name: 'SessionEnd', session_id: S, reason }, noDrop)
    assert.deepEqual(out, {})
    const names = f.names().filter((n) => n !== 'loadSession' && n !== 'restartingNow')
    assert.deepEqual(names, expectFor(reason), String(reason))
    assert.deepEqual(f.callsOf('settleAsks'), [['settleAsks', S, undefined]])
    assert.deepEqual(f.callsOf('setSessionState'), [['setSessionState', S, 'ended', undefined]])
  }
})

test('SessionEnd during a restart does nothing', async () => {
  const f = fakeHookHost({ restarting: true })
  withSession(f)
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'SessionEnd', session_id: S, reason: 'other' }, noDrop), {})
  assert.deepEqual(f.names(), ['loadSession', 'restartingNow'])
})

test('UserPromptSubmit: clears stoppedForAway, busy, settles main asks and works with "Thinking"', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'UserPromptSubmit', session_id: S, prompt: 'secret prompt' }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [['changeSession', S, { stoppedForAway: false }]])
  assert.deepEqual(f.callsOf('settleAsks'), [['settleAsks', S, true]])
  assert.deepEqual(f.callsOf('setSessionState'), [['setSessionState', S, 'working', 'Thinking']])
  assert.ok(f.names().indexOf('mainBusy') < f.names().indexOf('settleAsks'))
})

test('UserPromptSubmit while a tool runs leaves asks and state alone', async () => {
  const f = fakeHookHost({ toolRunning: true })
  withSession(f, S, { state: 'working' })
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'UserPromptSubmit', session_id: S }, noDrop), {})
  assert.deepEqual(f.callsOf('settleAsks'), [])
  assert.deepEqual(f.callsOf('setSessionState'), [])
  assert.equal(f.callsOf('mainBusy').length, 1)
  // working but no tool running: carries on as usual
  const g = fakeHookHost({ toolRunning: false })
  withSession(g, S, { state: 'working' })
  await openHookEvents(g.host).handle({ hook_event_name: 'UserPromptSubmit', session_id: S }, noDrop)
  assert.deepEqual(g.callsOf('settleAsks'), [['settleAsks', S, true]])
})

test('PreToolUse for the main agent: busy, tool row, state with the row summary; {}', async () => {
  const f = fakeHookHost()
  withSession(f)
  const out = await openHookEvents(f.host).handle(
    { hook_event_name: 'PreToolUse', session_id: S, tool_name: 'Bash', tool_use_id: 'tu1', tool_input: { command: 'ls' } }, noDrop)
  assert.deepEqual(out, {})
  assert.deepEqual(f.callsOf('startToolRow'), [['startToolRow', S, 'tu1', 'Bash', { command: 'ls' }]])
  assert.deepEqual(f.callsOf('setSessionState'), [['setSessionState', S, 'working', 'Bash: summary of Bash']])
  assert.equal(f.callsOf('mainBusy').length, 1)
})

test('PreToolUse without a tool id: busy only', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'PreToolUse', session_id: S, tool_name: 'Bash', tool_input: { command: 'ls' } }, noDrop)
  assert.deepEqual(f.callsOf('startToolRow'), [])
  assert.deepEqual(f.callsOf('setSessionState'), [])
  assert.equal(f.callsOf('mainBusy').length, 1)
})

test('PreToolUse for a subagent reports it and does nothing else', async () => {
  const f = fakeHookHost()
  withSession(f)
  const out = await openHookEvents(f.host).handle({
    hook_event_name: 'PreToolUse', session_id: S, agent_id: 'a1', agent_type: 'Explore', tool_name: 'Grep', tool_use_id: 'tu9', tool_input: { pattern: 'x' },
  }, noDrop)
  assert.deepEqual(out, {})
  assert.deepEqual(f.callsOf('agentActivity'), [['agentActivity', S, 'a1', 'Explore', 'Grep', 'words for Grep']])
  assert.deepEqual(f.names().filter((n) => !['loadSession', 'toolWords', 'isAttachmentRead'].includes(n)), ['agentActivity'])
  // a tool name missing: "Tool" for the card, "" for the words
  const g = fakeHookHost()
  withSession(g)
  await openHookEvents(g.host).handle({ hook_event_name: 'PreToolUse', session_id: S, agent_id: 'a1' }, noDrop)
  assert.deepEqual(g.callsOf('agentActivity'), [['agentActivity', S, 'a1', undefined, 'Tool', 'words for ']])
  assert.deepEqual(g.callsOf('toolWords'), [['toolWords', '', {}]])
})

test('PreToolUse with a truthy non-string agent_id is still a subagent: {} and no tool row', async () => {
  const f = fakeHookHost()
  withSession(f)
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'PreToolUse', session_id: S, agent_id: 5, tool_name: 'Bash', tool_use_id: 'x' }, noDrop), {})
  assert.deepEqual(f.callsOf('agentActivity'), [])
  assert.deepEqual(f.callsOf('startToolRow'), [])
  assert.deepEqual(f.callsOf('mainBusy'), [])
})

test('PostToolUse: resolves asks, launch, finishes the row', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'PostToolUse', session_id: S, tool_name: 'Task', tool_use_id: 'tu1', tool_response: { ok: 1 } }, noDrop)
  assert.deepEqual(f.names().filter((n) => n !== 'loadSession'), ['resolveAsksForTool', 'launched', 'finishToolRow'])
  assert.deepEqual(f.callsOf('finishToolRow'), [['finishToolRow', S, 'tu1', false, '', { ok: 1 }]])
  assert.deepEqual(f.callsOf('launched'), [['launched', S, 'tu1', { ok: 1 }]])
})

test('PostToolUseFailure: failed, with the error text or "Failed"', async () => {
  const f = fakeHookHost()
  withSession(f)
  const h = openHookEvents(f.host)
  await h.handle({ hook_event_name: 'PostToolUseFailure', session_id: S, tool_name: 'Bash', tool_use_id: 'tu1', error: 'exit 1' }, noDrop)
  await h.handle({ hook_event_name: 'PostToolUseFailure', session_id: S, tool_name: 'Bash', tool_use_id: 'tu2' }, noDrop)
  assert.deepEqual(f.callsOf('finishToolRow'), [
    ['finishToolRow', S, 'tu1', true, 'exit 1', undefined],
    ['finishToolRow', S, 'tu2', true, 'Failed', undefined],
  ])
  assert.deepEqual(f.callsOf('launched'), [])
})

test('PostToolUse from a subagent: agentToolDone only', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'PostToolUse', session_id: S, agent_id: 'a1', tool_name: 'Bash', tool_use_id: 'tu1' }, noDrop)
  assert.deepEqual(f.names().filter((n) => n !== 'loadSession'), ['agentToolDone'])
})

test('Stop: ends the turn, settles main asks, keeps the last text (at most 200 characters), idles', async () => {
  const f = fakeHookHost()
  withSession(f, S, { state: 'working' })
  const long = 'x'.repeat(250)
  await openHookEvents(f.host).handle({ hook_event_name: 'Stop', session_id: S, last_assistant_message: long, background_tasks: [1] }, noDrop)
  assert.deepEqual(f.names().filter((n) => n !== 'loadSession'), ['mainEndedTurn', 'turnEnded', 'settleAsks', 'changeSession', 'setSessionState'])
  assert.deepEqual(f.callsOf('turnEnded'), [['turnEnded', S, [1]]])
  assert.deepEqual(f.callsOf('settleAsks'), [['settleAsks', S, true]])
  const lastText = (f.callsOf('changeSession')[0]![2] as { lastText: string }).lastText
  assert.equal(lastText, 'x'.repeat(199) + '…')
  assert.equal(lastText.length, 200)
  const g = fakeHookHost()
  withSession(g)
  await openHookEvents(g.host).handle({ hook_event_name: 'Stop', session_id: S, last_assistant_message: 'done' }, noDrop)
  assert.deepEqual(g.callsOf('changeSession'), [['changeSession', S, { lastText: 'done' }]])
  const e = fakeHookHost()
  withSession(e)
  await openHookEvents(e.host).handle({ hook_event_name: 'Stop', session_id: S, last_assistant_message: '' }, noDrop)
  assert.deepEqual(e.callsOf('changeSession'), [])
})

test("a subagent's Stop doesn't stop the session", async () => {
  const f = fakeHookHost()
  withSession(f, S, { state: 'working' })
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'Stop', session_id: S, agent_id: 'a1', last_assistant_message: 'x' }, noDrop), {})
  assert.deepEqual(f.names(), ['loadSession'])
})

test('SubagentStop settles the asks of that agent only', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'SubagentStop', session_id: S, agent_id: 'a1', last_assistant_message: 'bye', background_tasks: 'b' }, noDrop)
  assert.deepEqual(f.callsOf('agentEnded'), [['agentEnded', S, 'a1', 'bye', 'b']])
  const match = f.callsOf('settleHandedBack')[0]![2] as (a: { agentId: string | null }) => boolean
  assert.equal(match({ agentId: 'a1' }), true)
  assert.equal(match({ agentId: 'a2' }), false)
  assert.equal(match({ agentId: null }), false)
  const g = fakeHookHost()
  withSession(g)
  assert.deepEqual(await openHookEvents(g.host).handle({ hook_event_name: 'SubagentStop', session_id: S }, noDrop), {})
  assert.deepEqual(g.names(), ['loadSession'])
})

test('StopFailure keeps lastText and blocks with the reading of the error', async () => {
  const f = fakeHookHost()
  withSession(f, S, { state: 'working' })
  const before = Date.now()
  await openHookEvents(f.host).handle({
    hook_event_name: 'StopFailure', session_id: S, error: 'rate_limit',
    last_assistant_message: "You've hit your session limit · resets 2am", error_details: 'details',
  }, noDrop)
  assert.deepEqual(f.callsOf('changeSession'), [])
  assert.deepEqual(f.names().filter((n) => n !== 'loadSession'), ['mainEndedTurn', 'settleAsks', 'blockAndKeep', 'setSessionState'])
  const [, id, reading, at] = f.callsOf('blockAndKeep')[0]! as [string, string, { kind: string; text: string }, number]
  assert.equal(id, S)
  assert.equal(reading.kind, 'limit')
  assert.equal(reading.text, "You've hit your session limit · resets 2am")
  assert.ok(at >= before && at <= Date.now())
  assert.deepEqual(f.callsOf('setSessionState'), [['setSessionState', S, 'idle', undefined]])
  // no message: the details are read; another provider is read as one
  const g = fakeHookHost({ builtIn: false })
  withSession(g)
  await openHookEvents(g.host).handle({ hook_event_name: 'StopFailure', session_id: S, error: 'rate_limit', error_details: 'API Error: 429 too many' }, noDrop)
  const r2 = g.callsOf('blockAndKeep')[0]![2] as { kind: string; provider: string; text: string }
  assert.equal(r2.kind, 'provider')
  assert.equal(r2.provider, 'limited')
  assert.equal(r2.text, 'API Error: 429 too many')
})

test("StopFailure from a subagent doesn't stop the session", async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'StopFailure', session_id: S, agent_id: 'a', error: 'x' }, noDrop)
  assert.deepEqual(f.names(), ['loadSession'])
})

test("Notification's only idle_prompt idles", async () => {
  for (const [type, idles] of [['idle_prompt', true], ['permission_prompt', false], [undefined, false]] as const) {
    const f = fakeHookHost()
    withSession(f, S, { state: 'working' })
    assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'Notification', session_id: S, notification_type: type }, noDrop), {})
    assert.deepEqual(f.callsOf('setSessionState').length, idles ? 1 : 0)
  }
})

test('PermissionDenied records the refusal', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle({ hook_event_name: 'PermissionDenied', session_id: S, tool_name: 'Bash', tool_input: { command: 'rm' }, reason: 'risky', tool_use_id: 'tu5' }, noDrop)
  await openHookEvents(f.host).handle({ hook_event_name: 'PermissionDenied', session_id: S }, noDrop)
  assert.deepEqual(f.callsOf('noteRefused'), [
    ['noteRefused', S, { tool: 'Bash', input: { command: 'rm' }, reason: 'auto_mode', why: 'risky', toolUseId: 'tu5' }],
    ['noteRefused', S, { tool: '', input: {}, reason: 'auto_mode', why: null, toolUseId: null }],
  ])
})

test('an unknown event gives {} and does nothing past loading', async () => {
  const f = fakeHookHost()
  withSession(f)
  assert.deepEqual(await openHookEvents(f.host).handle({ hook_event_name: 'Mystery', session_id: S }, noDrop), {})
  assert.deepEqual(f.names(), ['loadSession'])
})

test('malformed fields never make handle throw', async () => {
  const weird = [null, 0, 1, '', 'x', [], {}, true, { a: 1 }, [1, 2]]
  const events = ['SessionStart', 'SessionEnd', 'UserPromptSubmit', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'Stop',
    'SubagentStop', 'StopFailure', 'Notification', 'PermissionDenied', 'PermissionRequest', 'Other']
  for (const name of events) {
    for (const w of weird) {
      const f = fakeHookHost()
      withSession(f)
      const ev: Record<string, unknown> = { hook_event_name: name, session_id: S }
      for (const k of ['cwd', 'transcript_path', 'permission_mode', 'agent_id', 'agent_type', 'tool_name', 'tool_input', 'tool_use_id',
        'tool_response', 'error', 'error_details', 'last_assistant_message', 'background_tasks', 'reason', 'notification_type', 'permission_suggestions']) ev[k] = w
      const out = await openHookEvents(f.host).handle(ev, noDrop)
      assert.equal(typeof out, 'object')
    }
  }
})
