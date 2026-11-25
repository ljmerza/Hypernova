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
    st.addSession({ ref: 's1', condition: 'over' })
    for (const llm of [undefined, '', '  ', 5, {}]) {
      await refused(() => sx.setSessionModel('s1', { llm }), 400, 'llm_unknown', 'Say which model: one from the list, or null for the default.')
    }
    assert.equal((await sx.setSessionModel('s1', { llm: 'default' })).model, 'claude-default')
    assert.equal((await sx.setSessionModel('s1', { llm: '  opus ' })).model, 'claude-opus')
    assert.equal((await sx.setSessionModel('s1', { llm: 'claude-opus' })).model, 'claude-opus')
    await refused(() => sx.setSessionModel('s1', { llm: 'nope' }), 400, 'llm_unknown', 'Anthropic doesn’t offer that model here.')
    await refused(() => sx.setSessionModel('gone', { llm: null }), 404, 'chat_missing')
  })
  test('a terminal: types the value, keeps it on the record, shows the model', async () => {
    st.addSession({ ref: 's1', condition: 'busy' }); st.terms.set('s1', 't1'); rec('s1')
    const r = await sx.setSessionModel('s1', { llm: 'opus' })
    assert.deepEqual(r, { model: 'claude-opus', session: { ref: 's1', condition: 'busy', llm: 'claude-opus' }, applies: 'next_turn' })
    assert.deepEqual(st.called('typeAsking')[0], ['t1', 'model', '/model opus', false])
    assert.equal(st.managed.get('s1')!.model, 'opus')
    st.sessions.get('s1')!.condition = 'resting'
    assert.equal((await sx.setSessionModel('s1', { llm: 'opus' })).applies, 'now')
    assert.equal(st.called('saveManaged').length, 1, 'unchanged record not saved again')
  })
  const typingFails = [
    [{ reason: 'no_input' }, 'dialog_open', 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the model.', {}],
    [{ reason: 'busy_input', text: 'abc' }, 'unsent_text', 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', { unsentText: 'abc' }],
    [{ reason: 'not_started' }, 'still_launching', 'The session is still starting. Try again in a moment.', {}],
    [{ reason: 'not_sent' }, 'tty_occupied', 'The terminal didn’t answer. Try again in a moment.', {}],
  ] as const
  for (const [typed, obstacle, words, more] of typingFails) {
    test(`model typing fails: ${typed.reason} → busy ${obstacle}`, async () => {
      st.addSession({ ref: 's1', llm: 'x' }); st.terms.set('s1', 't1')
      st.host.typeAsking = async () => ({ typed: { ok: false, ...typed }, asked: null })
      await refused(() => sx.setSessionModel('s1', { llm: 'opus' }), 409, 'occupied', words, { obstacle, ...more })
      assert.equal(st.sessions.get('s1')!.llm, 'x')
    })
  }
  test('the server’s own run', async () => {
    st.addSession({ ref: 's1' }); st.sdk.add('s1'); rec('s1', { model: 'old' })
    assert.equal((await sx.setSessionModel('s1', { llm: 'sonnet' })).applies, 'now')
    assert.equal(st.managed.get('s1')!.model, 'sonnet')
    st.host.runIsBusy = () => true
    assert.equal((await sx.setSessionModel('s1', { llm: null })).applies, 'next_turn')
    assert.equal(st.managed.get('s1')!.model, null)
    assert.equal(st.called('typeAsking').length, 0)
  })
  test('a terminal the server does not hold', async () => {
    st.addSession({ ref: 's1' }); st.live.add('s1')
    await refused(() => sx.setSessionModel('s1', { llm: 'opus' }), 409, 'tty_llm', 'This session runs in a terminal Hypernova doesn’t hold. Type /model there on the Mac.')
  })
  test('ended: remembered for the next run, applies next turn', async () => {
    st.addSession({ ref: 's1', condition: 'over' }); rec('s1')
    const r = await sx.setSessionModel('s1', { llm: 'opus' })
    assert.equal(r.applies, 'next_turn')
    assert.equal(st.managed.get('s1')!.model, 'opus')
    assert.equal(st.sessions.get('s1')!.llm, 'claude-opus')
  })
  test('Codex: from its list, efforts checked', async () => {
    st.addSession({ ref: 's1' }); st.codex.add('s1')
    assert.deepEqual(await sx.setSessionModel('s1', { llm: null }), { model: 'gpt-a', session: st.host.sessionView('s1'), applies: 'now' })
    assert.deepEqual(st.called('setCodexModel')[0], ['s1', 'gpt-a', undefined])
    await sx.setSessionModel('s1', { llm: 'gpt-b', depth: 'medium' })
    assert.deepEqual(st.called('setCodexModel')[1], ['s1', 'gpt-b', 'medium'])
    await refused(() => sx.setSessionModel('s1', { llm: 'gpt-b', depth: 'high' }), 400, 'depth_unknown', 'GPT B doesn’t offer that reasoning effort.')
    await refused(() => sx.setSessionModel('s1', { llm: 'nope' }), 400, 'llm_unknown', 'Codex doesn’t offer that model here.')
  })
  test('over HTTP with a job: the job’s terminal is attached and passed on', async () => {
    st.flags.agentsOn = true
    st.addSession({ ref: 's1' }); st.jobs.set('s1', 'j1')
    const r = await door.send('POST', '/api/chats/s1/llm', { llm: 'opus' })
    assert.equal(r.status, 200)
    assert.deepEqual(r.body, { llm: 'claude-opus', chat: { ref: 's1', condition: 'resting', llm: 'claude-opus' }, takesEffect: 'immediately' })
    assert.deepEqual(st.called('typeAsking')[0], ['jt-j1', 'model', '/model opus', false])
  })
})

describe('the effort', () => {
  test('refusals and a terminal change', async () => {
    st.addSession({ ref: 's1', condition: 'launching' }); st.terms.set('s1', 't1'); rec('s1', { effort: 'low' })
    let r = await door.send('POST', '/api/chats/s1/depth', { depth: 'turbo' })
    assert.deepEqual(r, { status: 400, body: { refusal: { cause: 'depth_unknown', sentence: 'Claude Code’s effort is low, medium, high, xhigh or max.' } } })
    r = await door.send('POST', '/api/chats/s1/depth', { depth: 'xhigh', confirmSwitch: true })
    assert.equal(r.status, 200)
    assert.deepEqual(r.body, { depth: 'xhigh', chat: st.host.sessionView('s1'), takesEffect: 'following_round' })
    assert.deepEqual(st.called('typeAsking')[0], ['t1', 'effort', '/effort xhigh', true])
    assert.equal(st.managed.get('s1')!.effort, 'xhigh')
    assert.equal(st.sessions.get('s1')!.depth, 'xhigh')
    assert.deepEqual(st.called('noteEffortSet'), [['s1']])
  })
  test('typing fails with the effort’s words', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    st.host.typeAsking = async () => ({ typed: { ok: false, reason: 'no_input' }, asked: null })
    const r = await door.send('POST', '/api/chats/s1/depth', { depth: 'low' })
    assert.deepEqual(r.body.refusal, { cause: 'occupied', sentence: 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the effort.', obstacle: 'dialog_open' })
  })
  test('the server’s run, a terminal not held, ended', async () => {
    st.addSession({ ref: 's1' }); st.sdk.add('s1')
    st.host.setRunEffort = () => 'next_turn'
    assert.deepEqual((await door.send('POST', '/api/chats/s1/depth', { depth: 'max' })).body, { depth: 'max', chat: st.host.sessionView('s1'), takesEffect: 'following_round' })
    st.addSession({ ref: 's2' }); st.live.add('s2')
    assert.deepEqual((await door.send('POST', '/api/chats/s2/depth', { depth: 'max' })), { status: 409, body: { refusal: { cause: 'tty_depth', sentence: 'This session runs in a terminal Hypernova doesn’t hold. Type /effort there on the Mac.' } } })
    st.addSession({ ref: 's3', condition: 'over' })
    assert.deepEqual((await door.send('POST', '/api/chats/s3/depth', { depth: 'max' })), { status: 409, body: { refusal: { cause: 'not_open', sentence: 'Only an open session’s effort can be changed.' } } })
    assert.deepEqual(st.called('noteEffortSet'), [['s1']])
  })
})

describe('moveSession', () => {
  test('refusals in order', async () => {
    await refused(() => sx.moveSession('nope', 'or'), 404, 'chat_missing')
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    await refused(() => sx.moveSession('cx', 'or'), 409, 'engine_cannot', 'Codex sessions can’t do this.')
    st.addSession({ ref: 's1' })
    await refused(() => sx.moveSession('s1', ''), 404, 'backend_missing', 'That provider isn’t set up on this Mac.')
    await refused(() => sx.moveSession('s1', 'zzz'), 404, 'backend_missing')
    st.restarting.add('s1')
    await refused(() => sx.moveSession('s1', 'or'), 409, 'occupied', 'This session is moving to another provider right now. Try again in a moment.')
    st.restarting.delete('s1')
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'backend_unchanged', 'This session already runs on that provider.')
    st.sessions.get('s1')!.backendRef = 'or'
    await refused(() => sx.moveSession('s1', 'or'), 409, 'backend_unchanged')
    for (const state of ['busy', 'launching', 'your_turn']) {
      st.sessions.get('s1')!.condition = state
      await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'occupied', 'Claude is still at work in this session. Try again once it stops.')
    }
    st.sessions.get('s1')!.heldUp = { cause: 'cap_hit' }
    st.pending.add('s1')
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'occupied')
    st.pending.delete('s1')
    st.sessions.get('s1')!.condition = 'resting'
    st.host.runIsBusy = () => true
    await refused(() => sx.moveSession('s1', 'anthropic'), 409, 'occupied')
  })
  test('needs_you only for a limit’s own dialog is not busy', async () => {
    st.addSession({ ref: 's1', condition: 'your_turn', heldUp: { cause: 'cap_hit' } }); st.sdk.add('s1')
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
  })
  test('the server’s own run', async () => {
    st.addSession({ ref: 's1', llm: 'm', heldUp: 'x' }); st.sdk.add('s1'); rec('s1')
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
    assert.deepEqual(st.called('setManagedProvider'), [['s1', 'or']])
    assert.deepEqual(st.called('upsertSession').at(-1), ['s1', { backendRef: 'or', llm: null, heldUp: null }])
  })
  test('a terminal it did not start, or open elsewhere: a fork', async () => {
    st.addSession({ ref: 's1', heading: 'T' }); st.terms.set('s1', 't1')
    assert.equal((await sx.moveSession('s1', 'or')).forked, true)
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.workFolder, forkFrom: 's1', providerId: 'or', permissionMode: 'default', title: 'T' }])
    st.addSession({ ref: 's2', heading: null }); st.live.add('s2')
    st.flags.shared = false
    const r = await sx.moveSession('s2', 'or')
    assert.equal(r.forked, true)
    assert.deepEqual(st.called('prepareFork')[0], ['s2', st.sessions.get('s2')!.workFolder, 'or', null])
    assert.equal(st.called('endTermAndWait').length, 0)
  })
  test('ended with and without shared terminals', async () => {
    st.addSession({ ref: 's1', condition: 'over' })
    assert.deepEqual(await sx.moveSession('s1', 'or'), { id: 's1', forked: false })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.workFolder, resume: 's1', providerId: 'or', permissionMode: 'default' }])
    st.flags.shared = false
    st.addSession({ ref: 's2', condition: 'over', llm: 'x' })
    assert.deepEqual(await sx.moveSession('s2', 'or'), { id: 's2', forked: false })
    assert.equal((st.called('saveManaged')[0]![0] as any).model, null)
    assert.deepEqual(st.called('setManagedProvider'), [['s2', 'or']])
    assert.equal(st.sessions.get('s2')!.backendRef, 'or')
  })
  test('over HTTP: 405, Codex and the answer', async () => {
    st.addSession({ ref: 's1', condition: 'over' })
    assert.deepEqual(await door.send('GET', '/api/chats/s1/backend'), { status: 405, body: { refusal: { cause: 'wrong_verb', sentence: 'Switch providers with POST.' } } })
    assert.deepEqual(await door.send('POST', '/api/chats/s1/backend', { backendRef: 7 }), { status: 404, body: { refusal: { cause: 'backend_missing', sentence: 'That provider isn’t set up on this Mac.' } } })
    assert.deepEqual(await door.send('POST', '/api/chats/s1/backend', { backendRef: 'or' }), { status: 200, body: { chat: st.host.sessionView('s1'), branchedOff: false } })
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    assert.equal((await door.send('GET', '/api/chats/cx/backend')).body.refusal.cause, 'engine_cannot')
  })
})

describe('restartShared', () => {
  test('refusals', async () => {
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    await refused(() => sx.restartShared('cx'), 409, 'not_job_mode', 'A Codex session can’t be restarted here.')
    st.addSession({ ref: 's1' }); st.restarting.add('s1')
    await refused(() => sx.restartShared('s1'), 409, 'occupied', 'This session is restarting right now. Try again in a moment.')
    st.restarting.delete('s1'); st.live.add('s1')
    await refused(() => sx.restartShared('s1'), 409, 'tty_showing', 'It’s open in a terminal Hypernova doesn’t hold. Restart it there.')
    st.live.delete('s1')
    await refused(() => sx.restartShared('s1'), 409, 'not_open', 'Nothing is running for this session: it loads its MCP servers with its next prompt.')
  })
  test('restarts with the given-back mode and the remembered, else saved, model', async () => {
    st.addSession({ ref: 's1', condition: 'resting', askMode: 'acceptEdits' }); st.terms.set('s1', 't1'); rec('s1', { model: 'saved' })
    await sx.restartShared('s1')
    assert.deepEqual(st.called('resolveSession'), [['s1']])
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.workFolder, resume: 's1', permissionMode: 'acceptEdits', model: 'saved' }])
    assert.deepEqual(st.called('markRestarting'), [['s1', 4242, 60000], ['s1', 4242, 15000]])
  })
})

describe('resume with no message', () => {
  test('the table', async () => {
    assert.equal((await door.send('POST', '/api/chats/nope/pick-up', {})).body.refusal.cause, 'chat_missing')
    st.addSession({ ref: 'sw', condition: 'over' }); st.switched.set('sw', 'x')
    assert.deepEqual((await door.send('POST', '/api/chats/sw/pick-up')).body, { chat: st.host.sessionView('sw'), branchedOff: false })
    st.addSession({ ref: 'cx', condition: 'over' }); st.codex.add('cx')
    await door.send('POST', '/api/chats/cx/pick-up'); assert.deepEqual(st.called('resumeCodex'), [['cx']])
    st.addSession({ ref: 'open' })
    await door.send('POST', '/api/chats/open/pick-up'); assert.deepEqual(st.called('undelete'), [['open']])
    st.addSession({ ref: 'run', condition: 'over' }); st.sdk.add('run')
    await door.send('POST', '/api/chats/run/pick-up')
    assert.equal(st.sessions.get('run')!.condition, 'resting'); assert.equal(st.sessions.get('run')!.recentTime, 1_000_000)
    const g = st.addSession({ ref: 'gone', condition: 'over' }); rmSync(g.workFolder, { recursive: true })
    assert.deepEqual(await door.send('POST', '/api/chats/gone/pick-up'), { status: 409, body: { refusal: { cause: 'folder_gone', sentence: `The folder it ran in is gone from the Mac: ${g.workFolder}` } } })
    assert.equal(st.called('createSharedTerminal').length + st.called('createAgentsJob').length, 0)
    assert.equal((await door.send('GET', '/api/chats/open/pick-up')).status, 404, 'not its own: falls through')
  })
  test('no shared terminals: taken over with the remembered model, idle', async () => {
    st.flags.shared = false
    st.addSession({ ref: 's1', condition: 'over' })
    await sx.setSessionModel('s1', { llm: 'opus' })
    const r = await door.send('POST', '/api/chats/s1/pick-up')
    assert.equal(r.status, 200)
    assert.equal((st.called('saveManaged')[0]![0] as any).model, 'opus')
    assert.equal(st.sessions.get('s1')!.condition, 'resting')
    assert.equal(st.called('needSdk').length, 1)
  })
  test('as a job, or a shared terminal, forked when it runs as another id', async () => {
    st.flags.agentsOn = true
    st.addSession({ ref: 'j', condition: 'over' }); st.transcript('j')
    st.host.createAgentsJob = async (o) => { st.calls.push({ name: 'createAgentsJob', args: [o] }); return 'j2' }
    st.addSession({ ref: 'j2' })
    assert.deepEqual((await door.send('POST', '/api/chats/j/pick-up')).body, { chat: st.host.sessionView('j2'), branchedOff: true })
    st.addSession({ ref: 't', condition: 'over' }); rec('t', { model: 'saved' })
    assert.deepEqual((await door.send('POST', '/api/chats/t/pick-up')).body, { chat: st.host.sessionView('t'), branchedOff: false })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('t')!.workFolder, resume: 't', model: 'saved', permissionMode: 'default' }])
  })
})

describe('checkScheduledStart', () => {
  test('passes non-objects and missing folders through', () => {
    assert.equal(sx.checkScheduledStart(null, false), null)
    assert.equal(sx.checkScheduledStart('x', false), 'x')
    const o = { directory: 5 }
    assert.equal(sx.checkScheduledStart(o, false), o)
  })
  test('modes', () => {
    const f = st.projects
    for (const m of ['default', 'acceptEdits', 'plan', 'auto']) assert.equal(sx.checkScheduledStart({ directory: f, askMode: m }, false).askMode, m)
    for (const m of ['dontAsk', 'manual', 'read-only', 7]) {
      assert.throws(() => sx.checkScheduledStart({ directory: f, askMode: m }, true), (e: any) => e.status === 400 && e.code === 'ask_mode_wrong' && e.message === 'That isn’t a permission mode this can start in.')
    }
    assert.equal(sx.checkScheduledStart({ directory: f, engine: 'codex', askMode: 'workspace-write' }, false).directory, f)
    assert.throws(() => sx.checkScheduledStart({ directory: f, engine: 'codex', askMode: 'plan' }, false), (e: any) => e.code === 'ask_mode_wrong')
    assert.equal(sx.checkScheduledStart({ directory: f, askMode: null }, false).directory, f)
  })
})
