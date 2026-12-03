import '../hooks-support/home.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openHookEvents } from '../../src/hooks/events.ts'
import { fakeHookHost, noDrop, withSession, type FakeHookHost } from '../hooks-support/hook-host.ts'

const S = 's1'

function haltHookBody(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    hook_event_name: 'Interrupt', session_id: S, cwd: '/work/start', transcript_path: '/t/s1.jsonl',
    permission_mode: 'default', reason: 'stop', via: 'terminal', prompt_id: 'p-1', effort: 'high', ...extra,
  }
}

/** The calls besides the ones every event makes on a known session. */
function beyondEveryEvent(f: FakeHookHost): string[] {
  return f.names().filter((n) => n !== 'loadSession')
}

test('Interrupt with a source string calls turnInterrupted once with it and answers {}', async () => {
  for (const source of ['user', 'session', 'system', 'later-word']) {
    const f = fakeHookHost()
    withSession(f)
    const out = await openHookEvents(f.host).handle(haltHookBody({ source }), noDrop)
    assert.deepEqual(out, {})
    assert.deepEqual(f.callsOf('turnInterrupted'), [['turnInterrupted', S, source]], source)
    assert.deepEqual(beyondEveryEvent(f), ['turnInterrupted'], source)
  }
})

test('Interrupt with source missing, empty, a number or null calls turnInterrupted with null', async () => {
  const cases: Record<string, unknown>[] = [{}, { source: '' }, { source: 5 }, { source: null }, { source: ['user'] }]
  for (const extra of cases) {
    const f = fakeHookHost()
    withSession(f)
    const out = await openHookEvents(f.host).handle(haltHookBody(extra), noDrop)
    assert.deepEqual(out, {})
    assert.deepEqual(f.callsOf('turnInterrupted'), [['turnInterrupted', S, null]], JSON.stringify(extra))
  }
})

test('Interrupt with an empty agent_id still counts as the main agent', async () => {
  for (const agent_id of ['', undefined, null]) {
    const f = fakeHookHost()
    withSession(f)
    await openHookEvents(f.host).handle(haltHookBody({ source: 'user', agent_id }), noDrop)
    assert.deepEqual(f.callsOf('turnInterrupted'), [['turnInterrupted', S, 'user']])
  }
})

test('Interrupt from a subagent (non-empty agent_id) does nothing more and answers {}', async () => {
  const f = fakeHookHost()
  withSession(f)
  const out = await openHookEvents(f.host).handle(haltHookBody({ source: 'user', agent_id: 'a-1', agent_type: 'Explore' }), noDrop)
  assert.deepEqual(out, {})
  assert.deepEqual(f.callsOf('turnInterrupted'), [])
  assert.deepEqual(beyondEveryEvent(f), [])
})

test('Interrupt for an ignored session: {} and no host call', async () => {
  const f = fakeHookHost({ ignored: new Set([S]) })
  withSession(f)
  const out = await openHookEvents(f.host).handle(haltHookBody({ source: 'user' }), noDrop)
  assert.deepEqual(out, {})
  assert.deepEqual(f.names(), [])
})

test('Interrupt goes through the steps every event does: new session made, transcript, mode; nothing else', async () => {
  const f = fakeHookHost()
  const out = await openHookEvents(f.host).handle(haltHookBody({ source: 'session', permission_mode: 'plan' }), noDrop)
  assert.deepEqual(out, {})
  assert.deepEqual(f.calls.filter((c) => c[0] !== 'trace'), [
    ['changeSession', S, { cwd: '/work/start', origin: 'terminal', transcriptPath: '/t/s1.jsonl' }],
    ['loadSession', S],
    ['changeSession', S, { permissionMode: 'plan' }],
    ['turnInterrupted', S, 'session'],
  ])
  // Same as a Stop-free event would do: no state, no asks settled, no rows.
  for (const n of ['setSessionState', 'settleAsks', 'settleHandedBack', 'finishToolRow', 'mainEndedTurn', 'turnEnded', 'mainBusy']) {
    assert.equal(f.callsOf(n).length, 0, n)
  }
  // An unknown session with no cwd stops before, as for any event.
  const g = fakeHookHost()
  assert.deepEqual(await openHookEvents(g.host).handle(haltHookBody({ cwd: undefined }), noDrop), {})
  assert.deepEqual(g.names(), [])
})

test('Interrupt: trace is as for every event; reason, via and prompt_id go nowhere', async () => {
  const f = fakeHookHost()
  withSession(f)
  await openHookEvents(f.host).handle(haltHookBody({ source: 'user', reason: 'rewind-SECRETWORD', prompt_id: 'SECRETWORD', via: 'SECRETWORD' }), noDrop)
  assert.deepEqual(f.traces, [{ hook: 'Interrupt', session: S, tool: undefined }])
  assert.equal(JSON.stringify([f.calls, f.logs]).includes('SECRETWORD'), false)
})

test('ignoredSession receives the event name as it came as its second argument', async () => {
  const f = fakeHookHost()
  withSession(f)
  const h = openHookEvents(f.host)
  await h.handle(haltHookBody({ source: 'user' }), noDrop)
  await h.handle({ hook_event_name: 'Stop', session_id: S }, noDrop)
  await h.handle({ hook_event_name: 7, session_id: S }, noDrop)
  await h.handle({ session_id: S }, noDrop)
  assert.deepEqual(f.ignoredAsked, [[S, 'Interrupt'], [S, 'Stop'], [S, 7], [S, undefined]])
})
