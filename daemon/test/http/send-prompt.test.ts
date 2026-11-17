/** promptSession, promptOrHold, heldReady, continuesIn and the lent functions. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { rmSync } from 'node:fs'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, refused, noSleep, type Stand } from './send-host.ts'

let st: Stand
let sx: Sending
beforeEach(() => { st = makeStand(); sx = openSending(st.host, noSleep) })
afterEach(() => st.cleanup())

describe('promptSession: step 1', () => {
  test('no session', async () => {
    await refused(() => sx.promptSession('nope', 'hi'), 404, 'no_session', 'That session no longer exists.')
  })
  test('switched agents names where it went', async () => {
    st.addSession({ id: 's1' }); st.switched.set('s1', 's9')
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'switched', 'This conversation went on in another session. Write there.', { to: 's9' })
  })
  test('an ended session whose folder is gone', async () => {
    const s = st.addSession({ id: 's1', state: 'ended' })
    rmSync(s.cwd, { recursive: true })
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'folder_gone', `The folder it ran in is gone from the Mac: ${s.cwd}`)
    assert.equal(st.called('undelete').length, 0)
  })
  test('a Codex session with its folder gone still goes to Codex; undelete first', async () => {
    const s = st.addSession({ id: 's1', state: 'ended' }); st.codex.add('s1')
    rmSync(s.cwd, { recursive: true })
    st.host.promptCodex = async (id, text, clientId) => { st.calls.push({ name: 'promptCodex', args: [id, text, clientId] }); return { queued: true } }
    assert.deepEqual(await sx.promptSession('s1', 'hi', { clientId: 'c' }), { id: 's1', queued: true })
    assert.deepEqual(st.called('undelete'), [['s1']])
    assert.deepEqual(st.called('promptCodex'), [['s1', 'hi', 'c']])
    assert.deepEqual(st.called('upsertSession')[0], ['s1', { stoppedForAway: false }])
  })
})

describe('promptSession: terminals', () => {
  test('typed into its terminal', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
    st.host.typeInto = async (...a) => { st.calls.push({ name: 'typeInto', args: a }); return { ok: true, queued: true } }
    assert.deepEqual(await sx.promptSession('s1', 'hi', { replace: true, clientId: 'c' }), { id: 's1', queued: true })
    assert.deepEqual(st.called('typeInto'), [['t1', 'hi', true, 'c']])
    assert.ok(st.called('upsertSession').some(a => a[0] === 's1' && (a[1] as any).stoppedForAway === false))
  })
  test('after a limit through typeContinue with typing, keys and a sleep', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
    assert.deepEqual(await sx.promptSession('s1', 'carry on', { afterLimit: true }), { id: 's1', queued: false })
    assert.deepEqual(st.called('typeContinue'), [['carry on']])
    assert.deepEqual(st.called('pressKeys'), [['t1', '\x15']])
    assert.deepEqual(st.called('typeInto'), [['t1', 'carry on', false, undefined]])
  })
  const failures = [
    [{ reason: 'no_input' }, 'waiting', 'Claude is showing something in the terminal (a question or a menu). Open the terminal to answer it.', undefined],
    [{ reason: 'busy_input', text: 'half typed' }, 'typing', 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', { pending: 'half typed' }],
    [{ reason: 'busy_input' }, 'typing', 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', undefined],
    [{ reason: 'not_started' }, 'starting', 'The session is still starting. Try again in a moment.', undefined],
    [{ reason: 'not_seen' }, 'not_seen', 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to check it.', undefined],
    [{ reason: 'not_sent' }, 'not_sent', 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to send it.', undefined],
    [{ reason: 'weird' }, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.', undefined],
    [{ reason: undefined }, 'terminal_busy', 'The terminal didn’t answer. Try again in a moment.', undefined],
  ] as const
  for (const [typed, code, words, extra] of failures) {
    test(`typing failed: ${typed.reason ?? 'no reason'} → ${code}`, async () => {
      st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
      st.host.typeInto = async () => ({ ok: false, ...typed })
      const r = await refused(() => sx.promptSession('s1', 'hi'), 409, code, words)
      assert.deepEqual(r.extra, extra)
      assert.equal(st.called('upsertSession').length, 0)
    })
  }
  test('a job: its terminal is attached, then typed into', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1' }); st.jobs.set('s1', 'j1')
    await sx.promptSession('s1', 'hi')
    assert.deepEqual(st.called('attachAgentsTerm'), [['s1', st.sessions.get('s1')!.cwd, 'j1']])
    assert.deepEqual(st.called('typeInto')[0], ['jt-j1', 'hi', false, undefined])
  })
  test('a job whose terminal does not open', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1' }); st.jobs.set('s1', 'j1')
    st.host.attachAgentsTerm = async () => null
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'terminal_busy', 'The background session didn’t open. Try again in a moment.')
  })
  test('a drifted terminal with the setting on goes to its job', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1'); st.drifted.add('t1'); st.jobs.set('s1', 'j1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('typeInto')[0]![0], 'jt-j1')
  })
  test('the setting off: jobs are not looked at', async () => {
    st.addSession({ id: 's1', state: 'ended' }); st.jobs.set('s1', 'j1'); st.transcript('s1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('attachAgentsTerm').length, 0)
    assert.equal(st.called('createAgentsJob').length, 0)
  })
  test('resumed as a job that runs as another id: sent there, forked', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1', state: 'ended', title: 'Fix it', effort: 'high', permissionMode: 'plan' }); st.transcript('s1')
    st.addSession({ id: 's2' }); st.terms.set('s2', 't2')
    st.host.createAgentsJob = async (o) => { st.calls.push({ name: 'createAgentsJob', args: [o] }); return 's2' }
    assert.deepEqual(await sx.promptSession('s1', 'hi'), { id: 's2', queued: false, forked: true })
    assert.deepEqual(st.called('createAgentsJob')[0], [{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', name: 'Fix it', permissionMode: 'plan', effort: 'high' }])
    assert.deepEqual(st.called('typeInto')[0], ['t2', 'hi', false, undefined])
  })
  test('resume as a job: not when it did not run as a job, when typeOnly, or when it is the server’s run', async () => {
    st.flags.agentsOn = true
    st.flags.ranAsJob = false
    st.addSession({ id: 's1', state: 'ended' }); st.transcript('s1')
    await sx.promptSession('s1', 'hi')
    assert.equal(st.called('createAgentsJob').length, 0)
    st.flags.ranAsJob = true
    st.addSession({ id: 's3', state: 'ended' }); st.transcript('s3'); st.sdk.add('s3')
    await sx.promptSession('s3', 'hi')
    assert.equal(st.called('createAgentsJob').length, 0)
    assert.deepEqual(st.called('runPrompt'), [['s3', 'hi', undefined]])
  })
  test('a job name is left out for "New session"', async () => {
    st.flags.agentsOn = true
    st.addSession({ id: 's1', state: 'ended', title: 'New session' }); st.transcript('s1')
    await sx.promptSession('s1', 'hi')
    assert.deepEqual(st.called('createAgentsJob')[0], [{ cwd: st.sessions.get('s1')!.cwd, resume: 's1', permissionMode: 'default' }])
  })
})

describe('promptSession: the server’s own run, forks and resumes', () => {
  test('the server’s own run', async () => {
    st.addSession({ id: 's1' }); st.sdk.add('s1')
    st.host.runPrompt = (id, text, c) => { st.calls.push({ name: 'runPrompt', args: [id, text, c] }); return true }
    assert.deepEqual(await sx.promptSession('s1', 'hi', { clientId: 'c' }), { id: 's1', queued: true })
    assert.equal(st.called('needSdk').length, 1)
  })
  test('the SDK missing is a refusal that goes up', async () => {
    st.addSession({ id: 's1' }); st.sdk.add('s1'); st.flags.sdkMissing = true
    await refused(() => sx.promptSession('s1', 'hi'), 409, 'sdk_missing')
  })
  test('open elsewhere: a fork in a shared terminal', async () => {
    st.addSession({ id: 's1' }); st.live.add('s1')
    const r = await sx.promptSession('s1', 'hi')
    assert.equal(r.forked, true); assert.equal(r.queued, false); assert.notEqual(r.id, 's1')
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.cwd, prompt: 'hi', forkFrom: 's1', permissionMode: 'default' }])
  })
  test('open elsewhere without shared terminals: a fork through the SDK', async () => {
    st.flags.shared = false
    st.addSession({ id: 's1' }); st.live.add('s1')
    const r = await sx.promptSession('s1', 'hi')
    assert.equal(r.forked, true)
    assert.equal(st.called('needSdk').length, 1)
    assert.deepEqual(st.called('createRun')[0], [{ cwd: st.sessions.get('s1')!.cwd, prompt: 'hi', forkFrom: 's1', permissionMode: 'default' }])
  })
  test('hooks missing means no shared terminals', async () => {
    st.flags.hooks = false
    assert.equal(await sx.sharedTerminals(), false)
    st.flags.hooks = true
    assert.equal(await sx.sharedTerminals(), true)
  })
  test('ended: a resume in place with the remembered model, then forgotten', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    await sx.setSessionModel('s1', { model: 'opus' })
    assert.deepEqual(await sx.promptSession('s1', 'hi'), { id: 's1', queued: false, forked: false })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.sessions.get('s1')!.cwd, prompt: 'hi', resume: 's1', model: 'opus', permissionMode: 'default' }])
    await sx.promptSession('s1', 'again')
    assert.equal('model' in (st.called('createSharedTerminal')[1]![0] as object), false)
  })
  test('ended without shared terminals: taken over and run by the server', async () => {
    st.flags.shared = false
    st.addSession({ id: 's1', state: 'ended', effort: 'max' })
    await sx.setSessionModel('s1', { model: 'sonnet' })
    assert.deepEqual(await sx.promptSession('s1', 'hi', { clientId: 'c' }), { id: 's1', queued: false, forked: false })
    assert.deepEqual(st.called('saveManaged')[0], [{ id: 's1', cwd: st.sessions.get('s1')!.cwd, providerId: 'anthropic', model: 'sonnet', permissionMode: 'default', createdAt: 1_000_000, effort: 'max' }])
    assert.equal(st.sessions.get('s1')!.origin, 'hypernova')
    assert.deepEqual(st.called('runPrompt'), [['s1', 'hi', 'c']])
  })
  test('taking over leaves out a non-Claude effort and keeps an existing record', async () => {
    st.flags.shared = false
    st.addSession({ id: 's1', state: 'ended', effort: 'weird' })
    await sx.promptSession('s1', 'hi')
    assert.equal('effort' in (st.called('saveManaged')[0]![0] as object), false)
    assert.equal((st.called('saveManaged')[0]![0] as any).model, null)
    st.addSession({ id: 's2', state: 'ended', origin: 'elsewhere' })
    st.managed.set('s2', { id: 's2', cwd: '/', providerId: 'or', model: 'm', permissionMode: 'plan', createdAt: 1 })
    await sx.promptSession('s2', 'hi')
    assert.equal(st.called('saveManaged').length, 1)
    assert.equal(st.sessions.get('s2')!.origin, 'elsewhere')
  })
  test('noFork on an ended session still resumes in place', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    assert.deepEqual(await sx.promptSession('s1', 'hi', { noFork: true }), { id: 's1', queued: false, forked: false })
  })
})

describe('promptOrHold', () => {
  test('an immediate command is never held', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    await refused(() => sx.promptOrHold('s1', '/btw hello'), 409, 'needs_answer')
    assert.equal(st.called('hold').length, 0)
  })
  test('held while its queue is rebuilt, or behind prompts held already', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1'); st.rebuilding.add('s1')
    const r = await sx.promptOrHold('s1', 'a', 'c1')
    assert.deepEqual(r, { id: 's1', queued: true, heldId: st.heldList[0]!.id })
    st.rebuilding.delete('s1')
    const r2 = await sx.promptOrHold('s1', 'b')
    assert.equal(r2.heldId, st.heldList[1]!.id)
    assert.deepEqual(st.called('hold')[1], ['s1', 'b', null])
    assert.equal(st.called('typeInto').length, 0)
  })
  test('prompts held for an ended session do not hold new ones', async () => {
    st.addSession({ id: 's1', state: 'ended' })
    st.heldList.push({ id: 'old', session: 's1', text: 'x', clientId: null })
    const r = await sx.promptOrHold('s1', 'hi')
    assert.equal(r.heldId, undefined)
    assert.equal(st.called('createSharedTerminal').length, 1)
  })
  test('held when the text cannot go into Claude Code’s queue now', async () => {
    st.addSession({ id: 's1', queue: [{ text: '/compact' }] }); st.terms.set('s1', 't1')
    assert.ok((await sx.promptOrHold('s1', 'plain')).heldId)
    st.addSession({ id: 's2', state: 'working' }); st.terms.set('s2', 't2')
    assert.ok((await sx.promptOrHold('s2', '/compact')).heldId)
    st.addSession({ id: 's3', queue: [{ text: 'a' }] }); st.terms.set('s3', 't3')
    assert.ok((await sx.promptOrHold('s3', '/compact')).heldId)
    st.addSession({ id: 's4', state: 'working' }); st.terms.set('s4', 't4')
    assert.equal((await sx.promptOrHold('s4', 'plain')).heldId, undefined)
    st.addSession({ id: 's5', state: 'idle' }); st.terms.set('s5', 't5')
    assert.equal((await sx.promptOrHold('s5', '/compact')).heldId, undefined)
  })
  test('Codex and the server’s run go through their own line', async () => {
    st.addSession({ id: 's1', state: 'working', queue: [{ text: '/compact' }] }); st.codex.add('s1')
    assert.equal((await sx.promptOrHold('s1', '/compact')).heldId, undefined)
    st.addSession({ id: 's2', state: 'working', queue: [{ text: '/compact' }] }); st.sdk.add('s2')
    assert.equal((await sx.promptOrHold('s2', '/compact')).heldId, undefined)
  })
  test('a waiting refusal holds; anything else goes up', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
    st.host.typeInto = async () => ({ ok: false, reason: 'no_input' })
    assert.ok((await sx.promptOrHold('s1', 'hi')).heldId)
    // (s1 now has a held prompt, so the next ones there would queue behind it)
    st.addSession({ id: 's2' }); st.terms.set('s2', 't2')
    st.host.typeInto = async () => ({ ok: false, reason: 'busy_input' })
    await refused(() => sx.promptOrHold('s2', 'hi2'), 409, 'typing')
    st.host.typeInto = async () => { throw new Error('boom') }
    await assert.rejects(sx.promptOrHold('s2', 'hi3'), /boom/)
    assert.equal(st.heldList.length, 1)
  })
})

describe('heldReady', () => {
  test('the table, first that applies', () => {
    assert.equal(sx.heldReady('nope'), 'ended')
    st.addSession({ id: 'e', state: 'ended' }); assert.equal(sx.heldReady('e'), 'ended')
    st.addSession({ id: 'p' }); st.pending.add('p'); st.codex.add('p'); assert.equal(sx.heldReady('p'), 'wait')
    st.addSession({ id: 'm', menu: { x: 1 } }); st.codex.add('m'); assert.equal(sx.heldReady('m'), 'wait')
    st.addSession({ id: 'n', state: 'needs_you' }); st.sdk.add('n'); assert.equal(sx.heldReady('n'), 'wait')
    st.addSession({ id: 'nq', state: 'needs_you', question: 'Which?' }); st.sdk.add('nq'); assert.equal(sx.heldReady('nq'), 'ready')
    st.addSession({ id: 'st', state: 'starting' }); st.sdk.add('st'); assert.equal(sx.heldReady('st'), 'wait')
    st.addSession({ id: 'c', queue: [{ text: '/compact' }] }); st.codex.add('c'); assert.equal(sx.heldReady('c', '/x'), 'ready')
    st.addSession({ id: 'nt' }); assert.equal(sx.heldReady('nt'), 'wait')
    st.flags.agentsOn = true; st.jobs.set('nt', 'j'); assert.equal(sx.heldReady('nt'), 'ready')
    st.flags.agentsOn = false
    st.addSession({ id: 'rb' }); st.terms.set('rb', 't'); st.rebuilding.add('rb'); assert.equal(sx.heldReady('rb'), 'wait')
    st.addSession({ id: 'q', queue: [{ text: '/compact' }] }); st.terms.set('q', 't'); assert.equal(sx.heldReady('q', 'plain'), 'wait')
    assert.equal(sx.heldReady('q'), 'ready')
    st.addSession({ id: 'ok', state: 'working' }); st.terms.set('ok', 't'); assert.equal(sx.heldReady('ok', 'plain'), 'ready')
    assert.equal(sx.heldReady('ok', '/compact'), 'wait')
    assert.equal(sx.heldOps.ready('ok', 'plain'), 'ready')
  })
})

describe('continuesIn, tooLate, lent functions, onBroadcast', () => {
  test('continuesIn: the emptied conversation after a /clear', () => {
    st.addSession({ id: 'a', state: 'ended' }); st.addSession({ id: 'b' }); st.cleared.set('a', 'b')
    assert.equal(sx.continuesIn('a'), 'b')
    st.sessions.get('b')!.state = 'ended'; assert.equal(sx.continuesIn('a'), 'a')
    st.sessions.get('b')!.state = 'idle'; st.sessions.get('a')!.state = 'idle'; assert.equal(sx.continuesIn('a'), 'a')
    st.cleared.set('a', 'gone'); st.sessions.get('a')!.state = 'ended'; assert.equal(sx.continuesIn('a'), 'a')
    assert.equal(sx.continuesIn('x'), 'x')
  })
  test('tooLate puts a notice', () => {
    sx.tooLate('s1')
    const [id, ev] = st.called('putEvent')[0] as [string, any]
    assert.equal(id, 's1')
    assert.match(ev.id, /^n:[0-9a-f-]{36}$/)
    assert.deepEqual({ ...ev, id: 'x' }, { id: 'x', kind: 'notice', ts: 1_000_000, text: 'That message had already gone to Claude, so it wasn’t changed.', tone: 'info' })
  })
  test('heldOps.send types only and resolves nothing', async () => {
    st.addSession({ id: 's1' }); st.terms.set('s1', 't1')
    assert.equal(await sx.heldOps.send('s1', 'hi', null), undefined)
    assert.deepEqual(st.called('typeInto')[0], ['t1', 'hi', false, undefined])
    await sx.heldOps.send('s1', 'hi', 'c9')
    assert.deepEqual(st.called('typeInto')[1], ['t1', 'hi', false, 'c9'])
  })
  test('heldOps.changed and unsent', () => {
    sx.heldOps.changed('nope')
    assert.equal(st.called('upsertSession').length, 0)
    st.addSession({ id: 's1' }); sx.heldOps.changed('s1')
    assert.deepEqual(st.called('upsertSession'), [['s1', {}]])
    sx.heldOps.unsent('s1', { reason: 'returned', text: 'Back to you', prompts: [1] })
    sx.heldOps.unsent('s1', { reason: 'ended', text: 'Gone', prompts: [] })
    const evs = st.called('putEvent').map(a => ({ ...(a[1] as any), id: 'x' }))
    assert.deepEqual(evs, [
      { id: 'x', kind: 'notice', ts: 1_000_000, text: 'Back to you', tone: 'warn', unsent: { reason: 'returned', prompts: [1] } },
      { id: 'x', kind: 'notice', ts: 1_000_000, text: 'Gone', tone: 'info', unsent: { reason: 'ended', prompts: [] } },
    ])
  })
  test('deferredOps.current and send', async () => {
    st.addSession({ id: 'a', state: 'ended' }); st.addSession({ id: 'b' }); st.terms.set('b', 'tb')
    st.host.wentOn = (id) => (id === 'old' ? 'a' : id)
    st.cleared.set('a', 'b')
    assert.equal(sx.deferredOps.current('old'), 'b')
    await sx.deferredOps.send('old', 'later')
    assert.deepEqual(st.called('typeInto')[0], ['tb', 'later', false, undefined])
  })
  test('onBroadcast kicks held prompts for approvals and session updates only', () => {
    sx.onBroadcast({ t: 'approval.resolved', sessionId: 's1' })
    sx.onBroadcast({ t: 'session', session: { id: 's2' } })
    sx.onBroadcast({ t: 'session' })
    sx.onBroadcast({ t: 'other', sessionId: 's3' })
    sx.onBroadcast(null)
    assert.deepEqual(st.called('kickHeld'), [['s1'], ['s2']])
  })
})
