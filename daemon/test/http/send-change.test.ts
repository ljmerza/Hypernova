/** setSessionModel, the effort, moveSession, restartShared, resume, checkScheduledStart. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { rmSync } from 'node:fs'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, refused, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => { st = makeStand(); sx = openSending(st.host, noSleep); door = await openDoor(sx.routes) })
afterEach(async () => { await door.close(); st.cleanup() })

const rec = (id: string, extra: Record<string, unknown> = {}) =>
  st.managed.set(id, { id, cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1, ...extra })

describe('setSessionModel', () => {
  test('the wanted model must be null, "default" or a non-empty string', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    for (const model of [undefined, '', '  ', 5, {}]) {
      await refused(() => sx.setSessionModel('s1', { model }), 400, 'unknown_model', 'Say which model: one from the list, or null for the default.')
    }
    assert.equal((await sx.setSessionModel('s1', { model: 'default' })).model, 'claude-default')
    assert.equal((await sx.setSessionModel('s1', { model: '  opus ' })).model, 'claude-opus')
    assert.equal((await sx.setSessionModel('s1', { model: 'claude-opus' })).model, 'claude-opus')
    await refused(() => sx.setSessionModel('s1', { model: 'nope' }), 400, 'unknown_model', 'Anthropic doesn’t offer that model here.')
    await refused(() => sx.setSessionModel('gone', { model: null }), 404, 'no_session')
  })
  test('a terminal: types the value, keeps it on the record, shows the model', async () => {
    st.addSession({ id: 's1', state: 'working' }); st.terms.set('s1', 't1'); rec('s1')
    const r = await sx.setSessionModel('s1', { model: 'opus' })
    assert.deepEqual(r, { model: 'claude-opus', session: { id: 's1', state: 'working', model: 'claude-opus' }, applies: 'next_turn' })
    assert.deepEqual(st.called('typeAsking')[0], ['t1', 'model', '/model opus', false])
    assert.equal(st.managed.get('s1')!.model, 'opus')
    st.sessions.get('s1')!.state = 'idle'
    assert.equal((await sx.setSessionModel('s1', { model: 'opus' })).applies, 'now')
    assert.equal(st.called('saveManaged').length, 1, 'unchanged record not saved again')
  })
  const typingFails = [
    [{ reason: 'no_input' }, 'waiting', 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the model.', {}],
    [{ reason: 'busy_input', text: 'abc' }, 'typing', 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', { pending: 'abc' }],
    [{ reason: 'not_started' }, 'starting', 'The session is still starting. Try again in a moment.', {}],
    [{ reason: 'not_sent' }, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.', {}],
  ] as const
  for (const [typed, reason, words, more] of typingFails) {
    test(`model typing fails: ${typed.reason} → busy ${reason}`, async () => {
      st.addSession({ id: 's1', model: 'x' }); st.terms.set('s1', 't1')
      st.host.typeAsking = async () => ({ typed: { ok: false, ...typed }, asked: null })
      await refused(() => sx.setSessionModel('s1', { model: 'opus' }), 409, 'busy', words, { reason, ...more })
      assert.equal(st.sessions.get('s1')!.model, 'x')
    })
  }
  test('the server’s own run', async () => {
    st.addSession({ id: 's1' }); st.sdk.add('s1'); rec('s1', { model: 'old' })
    assert.equal((await sx.setSessionModel('s1', { model: 'sonnet' })).applies, 'now')
    assert.equal(st.managed.get('s1')!.model, 'sonnet')
    st.host.runIsBusy = () => true
    assert.equal((await sx.setSessionModel('s1', { model: null })).applies, 'next_turn')
    assert.equal(st.managed.get('s1')!.model, null)
    assert.equal(st.called('typeAsking').length, 0)
  })
  test('a terminal the server does not hold', async () => {
    st.addSession({ id: 's1' }); st.live.add('s1')
    await refused(() => sx.setSessionModel('s1', { model: 'opus' }), 409, 'terminal_model', 'This session runs in a terminal Hypernova doesn’t hold. Type /model there on the Mac.')
  })
  test('ended: remembered for the next run, applies next turn', async () => {
    st.addSession({ id: 's1', state: 'ended' }); rec('s1')
    const r = await sx.setSessionModel('s1', { model: 'opus' })
    assert.equal(r.applies, 'next_turn')
    assert.equal(st.managed.get('s1')!.model, 'opus')
    assert.equal(st.sessions.get('s1')!.model, 'claude-opus')
  })
  test('Codex: from its list, efforts checked', async () => {
    st.addSession({ id: 's1' }); st.codex.add('s1')
    assert.deepEqual(await sx.setSessionModel('s1', { model: null }), { model: 'gpt-a', session: st.host.sessionView('s1'), applies: 'now' })
    assert.deepEqual(st.called('setCodexModel')[0], ['s1', 'gpt-a', undefined])
    await sx.setSessionModel('s1', { model: 'gpt-b', effort: 'medium' })
    assert.deepEqual(st.called('setCodexModel')[1], ['s1', 'gpt-b', 'medium'])
    await refused(() => sx.setSessionModel('s1', { model: 'gpt-b', effort: 'high' }), 400, 'unknown_effort', 'GPT B doesn’t offer that reasoning effort.')
    await refused(() => sx.setSessionModel('s1', { model: 'nope' }), 400, 'unknown_model', 'Codex doesn’t offer that model here.')
  })
  test('over HTTP with a job: the job’s terminal is attached and passed on', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1' }); st.jobs.set('s1', 'j1')
    const r = await door.send('POST', '/v1/sessions/s1/model', { model: 'opus' })
    assert.equal(r.status, 200)
    assert.deepEqual(r.body, { model: 'claude-opus', session: { id: 's1', state: 'idle', model: 'claude-opus' }, applies: 'now' })
    assert.deepEqual(st.called('typeAsking')[0], ['jt-j1', 'model', '/model opus', false])
  })
})

describe('the effort', () => {
  test('refusals and a terminal change', async () => {
    st.addSession({ id: 's1', state: 'starting' }); st.terms.set('s1', 't1'); rec('s1', { effort: 'low' })
    let r = await door.send('POST', '/v1/sessions/s1/effort', { effort: 'turbo' })
    assert.deepEqual(r, { status: 400, body: { error: { code: 'unknown_effort', message: 'Claude Code’s effort is low, medium, high, xhigh or max.' } } })
    r = await door.send('POST', '/v1/sessions/s1/effort', { effort: 'xhigh', confirmSwitch: true })
    assert.equal(r.status, 200)
    assert.deepEqual(r.body, { effort: 'xhigh', session: st.host.sessionView('s1'), applies: 'next_turn' })
    assert.deepEqual(st.called('typeAsking')[0], ['t1', 'effort', '/effort xhigh', true])
    assert.equal(st.managed.get('s1')!.effort, 'xhigh')
    assert.equal(st.sessions.get('s1')!.effort, 'xhigh')
    assert.deepEqual(st.called('noteEffortSet'), [['s1']])
  })
  test('typing fails with the effort’s words', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
    st.host.typeAsking = async () => ({ typed: { ok: false, reason: 'no_input' }, asked: null })
    const r = await door.send('POST', '/v1/sessions/s1/effort', { effort: 'low' })
    assert.deepEqual(r.body.error, { code: 'busy', message: 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the effort.', reason: 'waiting' })
  })
  test('the server’s run, a terminal not held, ended', async () => {
    st.addSession({ id: 's1' }); st.sdk.add('s1')
    st.host.setRunEffort = () => 'next_turn'
    assert.deepEqual((await door.send('POST', '/v1/sessions/s1/effort', { effort: 'max' })).body, { effort: 'max', session: st.host.sessionView('s1'), applies: 'next_turn' })
    st.addSession({ id: 's2' }); st.live.add('s2')
    assert.deepEqual((await door.send('POST', '/v1/sessions/s2/effort', { effort: 'max' })), { status: 409, body: { error: { code: 'terminal_effort', message: 'This session runs in a terminal Hypernova doesn’t hold. Type /effort there on the Mac.' } } })
    st.addSession({ id: 's3', state: 'ended' })
    assert.deepEqual((await door.send('POST', '/v1/sessions/s3/effort', { effort: 'max' })), { status: 409, body: { error: { code: 'not_open', message: 'Only an open session’s effort can be changed.' } } })
    assert.deepEqual(st.called('noteEffortSet'), [['s1']])
  })
})

describe('moveSession', () => {
  test('refusals in order', async () => {
    await refused(() => sx.moveSession('nope', 'or'), 404, 'no_session')
    st.addSession({ id: 'cx' }); st.codex.add('cx')
    await refused(() => sx.moveSession('cx', 'or'), 409, 'unsupported_for_agent', 'Codex sessions can’t do this.')
    st.addSession({ id: 's1' })
    await refused(() => sx.moveSession('s1', ''), 404, 'no_provider', 'That provider isn’t set up on this Mac.')
    await refused(() => sx.moveSession('s1', 'zzz'), 404, 'no_provider')
    st.restarting.add('s1')
    await refused(() => sx.moveSession('s1', 'or'), 409, 'busy', 'This session is moving to another provider right now. Try again in a moment.')
    st.restarting.delete('s1')
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'same_provider', 'This session already runs on that provider.')
    st.sessions.get('s1')!.providerId = 'or'
    await refused(() => sx.moveSession('s1', 'or'), 409, 'same_provider')
    for (const state of ['working', 'starting', 'needs_you']) {
      st.sessions.get('s1')!.state = state
      await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'busy', 'Claude is still at work in this session. Try again once it stops.')
    }
    st.sessions.get('s1')!.blocked = { kind: 'limit' }
    st.pending.add('s1')
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'busy')
    st.pending.delete('s1')
    st.sessions.get('s1')!.state = 'idle'
    st.host.runIsBusy = () => true
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'busy')
  })
  test('needs_you only for a limit’s own dialog is not busy', async () => {
    st.addSession({ id: 's1', state: 'needs_you', blocked: { kind: 'limit' } }); st.sdk.add('s1')
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
  })
  test('the server’s own run', async () => {
    st.addSession({ id: 's1', model: 'm', blocked: 'x' }); st.sdk.add('s1'); rec('s1')
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
    assert.deepEqual(st.called('setManagedProvider'), [['s1', 'or']])
    assert.deepEqual(st.called('upsertSession').at(-1), ['s1', { providerId: 'or', model: null, blocked: null }])
  })
  test('a terminal it did not start, or open elsewhere: a fork', async () => {
    st.addSession({ id: 's1', title: 'T' }); st.terms.set('s1', 't1')
    assert.equal((await sx.moveSession('s1', 'or')).forked, true)
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.cwd, forkFrom: 's1', providerId: 'or', permissionMode: 'default', title: 'T' }])
    st.addSession({ id: 's2', title: null }); st.live.add('s2')
    st.flags.shared = false
    const r = await sx.moveSession('s2', 'or')
    assert.equal(r.forked, true)
    assert.deepEqual(st.called('prepareFork')[0], ['s2', st.sessions.get('s2')!.cwd, 'or', null])
    assert.equal(st.called('endTermAndWait').length, 0)
  })
  test('ended with and without shared terminals', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', providerId: 'or', permissionMode: 'default' }])
    st.flags.shared = false
    st.addSession({ id: 's2', state: 'ended', model: 'x' })
    assert.deepEqual(await sx.moveSession('s2', 'or'), { id: 's2', forked: false })
    assert.equal((st.called('saveManaged')[0]![0] as any).model, null)
    assert.deepEqual(st.called('setManagedProvider'), [['s2', 'or']])
    assert.equal(st.sessions.get('s2')!.providerId, 'or')
  })
  test('over HTTP: 405, Codex and the answer', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    assert.deepEqual(await door.send('GET', '/v1/sessions/s1/provider'), { status: 405, body: { error: { code: 'method', message: 'Switch providers with POST.' } } })
    assert.deepEqual(await door.send('POST', '/v1/sessions/s1/provider', { providerId: 7 }), { status: 404, body: { error: { code: 'no_provider', message: 'That provider isn’t set up on this Mac.' } } })
    assert.deepEqual(await door.send('POST', '/v1/sessions/s1/provider', { providerId: 'or' }), { status: 200, body: { session: st.host.sessionView('s1'), forked: false } })
    st.addSession({ id: 'cx' }); st.codex.add('cx')
    assert.equal((await door.send('GET', '/v1/sessions/cx/provider')).body.error.code, 'unsupported_for_agent')
  })
})

describe('restartShared', () => {
  test('refusals', async () => {
    st.addSession({ id: 'cx' }); st.codex.add('cx')
    await refused(() => sx.restartShared('cx'), 409, 'not_agents', 'A Codex session can’t be restarted here.')
    st.addSession({ id: 's1' }); st.restarting.add('s1')
    await refused(() => sx.restartShared('s1'), 409, 'busy', 'This session is restarting right now. Try again in a moment.')
    st.restarting.delete('s1'); st.live.add('s1')
    await refused(() => sx.restartShared('s1'), 409, 'terminal_open', 'It’s open in a terminal Hypernova doesn’t hold. Restart it there.')
    st.live.delete('s1')
    await refused(() => sx.restartShared('s1'), 409, 'not_open', 'Nothing is running for this session: it loads its MCP servers with its next prompt.')
  })
  test('restarts with the given-back mode and the remembered, else saved, model', async () => {
    st.addSession({ id: 's1', state: 'idle', permissionMode: 'acceptEdits' }); st.terms.set('s1', 't1'); rec('s1', { model: 'saved' })
    await sx.restartShared('s1')
    assert.deepEqual(st.called('resolveSession'), [['s1']])
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', permissionMode: 'acceptEdits', model: 'saved' }])
    assert.deepEqual(st.called('markRestarting'), [['s1', 4242, 60000], ['s1', 4242, 15000]])
  })
})

describe('resume with no message', () => {
  test('the table', async () => {
    assert.equal((await door.send('POST', '/v1/sessions/nope/resume', {})).body.error.code, 'no_session')
    st.addSession({ id: 'sw', state: 'ended' }); st.switched.set('sw', 'x')
    assert.deepEqual((await door.send('POST', '/v1/sessions/sw/resume')).body, { session: st.host.sessionView('sw'), forked: false })
    st.addSession({ id: 'cx', state: 'ended' }); st.codex.add('cx')
    await door.send('POST', '/v1/sessions/cx/resume'); assert.deepEqual(st.called('resumeCodex'), [['cx']])
    st.addSession({ id: 'open' })
    await door.send('POST', '/v1/sessions/open/resume'); assert.deepEqual(st.called('undelete'), [['open']])
    st.addSession({ id: 'run', state: 'ended' }); st.sdk.add('run')
    await door.send('POST', '/v1/sessions/run/resume')
    assert.equal(st.sessions.get('run')!.state, 'idle'); assert.equal(st.sessions.get('run')!.lastActivityAt, 1_000_000)
    const g = st.addSession({ id: 'gone', state: 'ended' }); rmSync(g.cwd, { recursive: true })
    assert.deepEqual(await door.send('POST', '/v1/sessions/gone/resume'), { status: 409, body: { error: { code: 'folder_gone', message: `The folder it ran in is gone from the Mac: ${g.cwd}` } } })
    assert.equal(st.called('createSharedTerminal').length + st.called('createAgentsJob').length, 0)
    assert.equal((await door.send('GET', '/v1/sessions/open/resume')).status, 404, 'not its own: falls through')
  })
  test('no shared terminals: taken over with the remembered model, idle', async () => {
    st.flags.shared = false
    st.addSession({ id: 's1', state: 'ended' })
    await sx.setSessionModel('s1', { model: 'opus' })
    const r = await door.send('POST', '/v1/sessions/s1/resume')
    assert.equal(r.status, 200)
    assert.equal((st.called('saveManaged')[0]![0] as any).model, 'opus')
    assert.equal(st.sessions.get('s1')!.state, 'idle')
    assert.equal(st.called('needSdk').length, 1)
  })
  test('as a job, or a shared terminal, forked when it runs as another id', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 'j', state: 'ended' }); st.transcript('j')
    st.host.createAgentsJob = async (o) => { st.calls.push({ name: 'createAgentsJob', args: [o] }); return 'j2' }
    st.addSession({ id: 'j2' })
    assert.deepEqual((await door.send('POST', '/v1/sessions/j/resume')).body, { session: st.host.sessionView('j2'), forked: true })
    st.addSession({ id: 't', state: 'ended' }); rec('t', { model: 'saved' })
    assert.deepEqual((await door.send('POST', '/v1/sessions/t/resume')).body, { session: st.host.sessionView('t'), forked: false })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('t')!.cwd, resume: 't', model: 'saved', permissionMode: 'default' }])
  })
})

describe('checkScheduledStart', () => {
  test('passes non-objects and missing folders through', () => {
    assert.equal(sx.checkScheduledStart(null, false), null)
    assert.equal(sx.checkScheduledStart('x', false), 'x')
    const o = { folder: 5 }
    assert.equal(sx.checkScheduledStart(o, false), o)
  })
  test('modes', () => {
    const f = st.projects
    for (const m of ['default', 'acceptEdits', 'plan', 'auto']) assert.equal(sx.checkScheduledStart({ folder: f, permissionMode: m }, false).permissionMode, m)
    for (const m of ['dontAsk', 'manual', 'read-only', 7]) {
      assert.throws(() => sx.checkScheduledStart({ folder: f, permissionMode: m }, true), (e: any) => e.status === 400 && e.code === 'bad_mode' && e.message === 'That isn’t a permission mode this can start in.')
    }
    assert.equal(sx.checkScheduledStart({ folder: f, agent: 'codex', permissionMode: 'workspace-write' }, false).folder, f)
    assert.throws(() => sx.checkScheduledStart({ folder: f, agent: 'codex', permissionMode: 'plan' }, false), (e: any) => e.code === 'bad_mode')
    assert.equal(sx.checkScheduledStart({ folder: f, permissionMode: null }, false).folder, f)
  })
})
