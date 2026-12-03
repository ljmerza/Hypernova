/** Change 3: the wire's new names (routes under /api/, new keys, words and error codes; disk names kept). */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { openSending, type Sending, type Managed } from '../../src/http/send.ts'
import { makeStand, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'
import type { Exchange } from '../../src/http/kit.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => { st = makeStand(); sx = openSending(st.host, noSleep); door = await openDoor(sx.routes) })
afterEach(async () => { await door.close(); st.cleanup() })

/** The keys of the server's saved record (`sessions.json`), exactly as they are on disk today. */
const DISK_KEYS = ['id', 'cwd', 'providerId', 'model', 'permissionMode', 'createdAt']

/** A stand-in for the real host's own runs: the run it creates is saved in `sessions.json`'s names. */
function savingRuns(s: Stand, file: string) {
  s.host.createRun = (o) => {
    s.calls.push({ name: 'createRun', args: [o] })
    const id = 'run-new'
    const m: Managed = { id, cwd: o.cwd, providerId: o.providerId ?? 'anthropic', model: o.model ?? null, permissionMode: o.permissionMode ?? 'default', createdAt: s.host.now(), engine: 'sdk' }
    if (o.effort) m.effort = o.effort
    s.host.saveManaged(m)
    writeFileSync(file, JSON.stringify({ [id]: m }))
    s.addSession({ ref: id, condition: 'launching', llm: m.model, askMode: m.permissionMode, depth: m.effort ?? null })
    return id
  }
}

describe('change 3: a new session', () => {
  test('change 3: a new session started with a body in the new names is saved with the disk names and answered in the new shape', async () => {
    st.flags.shared = false
    const file = join(st.dir, 'sessions.json')
    savingRuns(st, file)
    const f = st.attachment('notes.txt')
    const r = await door.send('POST', '/api/chats', {
      engine: 'claude', workspacePath: st.projects, prompt: 'Tidy the README', llm: 'sonnet', depth: 'high',
      askMode: 'acceptEdits', backendRef: 'anthropic', uploads: [f], inputMethod: 'share',
    })
    assert.deepEqual(r, { status: 200, body: { chat: st.host.sessionView('run-new') } })
    assert.deepEqual(r.body.chat, { ref: 'run-new', condition: 'launching', llm: 'sonnet' })
    // What it starts with is the host's (and the disk's) names, with the words Claude Code takes.
    assert.deepEqual(st.called('createRun')[0], [{ cwd: st.projects, providerId: 'anthropic', model: 'sonnet', permissionMode: 'acceptEdits', effort: 'high', prompt: `Tidy the README\n[files: ${f}]` }])
    const disk = JSON.parse(readFileSync(file, 'utf8'))['run-new']
    assert.deepEqual(Object.keys(disk), [...DISK_KEYS, 'engine', 'effort'])
    assert.deepEqual(disk, { id: 'run-new', cwd: st.projects, providerId: 'anthropic', model: 'sonnet', permissionMode: 'acceptEdits', createdAt: 1_000_000, engine: 'sdk', effort: 'high' })
    assert.deepEqual(st.called('noteInbound'), [[{ deviceId: 'dev1', admin: false }, 'share']])
  })
  test('change 3: a new project and a Codex session are read under the new names', async () => {
    await door.send('POST', '/api/chats', { prompt: 'x', createWorkspace: { handle: 'fresh', isRepo: false } })
    assert.deepEqual(st.called('createProject'), [['fresh', false]])
    await door.send('POST', '/api/chats', { engine: 'codex', prompt: 'hi', workspacePath: st.projects, askMode: 'workspace-write', llm: 'gpt-a', depth: 'low', sendRef: 'c_1' })
    assert.deepEqual(st.called('createCodexSession')[0], [{ cwd: st.projects, prompt: 'hi', model: 'gpt-a', effort: 'low', mode: 'workspace-write', clientId: 'c_1' }])
  })
  test('change 3: the old body names are no longer read', async () => {
    // `agent`, `projectPath` and `attachments` are not this route's names any more.
    const r = await door.send('POST', '/api/chats', { agent: 'gpt', prompt: 'x', projectPath: st.projects })
    assert.deepEqual(r, { status: 400, body: { refusal: { cause: 'workspace_not_given', sentence: 'Pick a project for the session.' } } })
    await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects, permissionMode: 'plan', model: 'opus', effort: 'turbo' })
    const o = st.called('createSharedTerminal')[0]![0] as Record<string, unknown>
    assert.equal(o.permissionMode, undefined); assert.equal(o.model, undefined); assert.equal(o.effort, null)
  })
  test('change 3: refusals of a new session come back in the new shape (fixture rest-sessions-bad-project)', async () => {
    const r = await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: join(st.projects, 'nope') })
    assert.deepEqual(r, { status: 400, body: { refusal: { cause: 'workspace_missing', sentence: 'That project folder doesn’t exist.' } } })
  })
})

describe('change 3: a prompt', () => {
  test('change 3: a prompt sent with a body in the new names is taken as before', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('a.txt')
    const r = await door.send('POST', '/api/chats/s1/say', { content: '  hello  ', uploads: [f], overwrite: true, sendRef: 'c-1', inputMethod: 'widget' })
    // fixture rest-prompt: { chat, addedToUpcoming }
    assert.deepEqual(r, { status: 200, body: { chat: { ref: 's1', condition: 'resting', llm: null }, addedToUpcoming: false } })
    assert.deepEqual(st.called('typeInto'), [['t1', `hello\n[files: ${f}]`, true, 'c-1']])
    assert.deepEqual(st.called('noteInbound'), [[{ deviceId: 'dev1', admin: false }, 'widget']])
  })
  test('change 3: park holds it while Claude waits; the answer names it parked (fixture rest-prompt-held)', async () => {
    st.addSession({ ref: 's1', condition: 'your_turn' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', park: true, sendRef: 'c1' })
    assert.deepEqual(Object.keys(r.body), ['chat', 'addedToUpcoming', 'wasParked', 'parkedRef'])
    assert.deepEqual(r.body, { chat: st.host.sessionView('s1'), addedToUpcoming: true, wasParked: true, parkedRef: st.heldList[0]!.id })
    assert.deepEqual(st.called('hold'), [['s1', 'hi', 'c1']])
  })
  test('change 3: a refusal comes back in the new shape with its new code', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    // The old `hold` is no longer read: it is refused, not held.
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', hold: true })
    assert.deepEqual(r, { status: 409, body: { refusal: { cause: 'permit_open', sentence: 'Claude is waiting for your answer above. Answer it first.' } } })
    assert.equal(st.called('hold').length, 0)
    // Its extra fields take the `Error` rows' names.
    st.addSession({ ref: 's2' }); st.switched.set('s2', 's9')
    assert.deepEqual(await door.send('POST', '/api/chats/s2/say', { content: 'hi' }),
      { status: 409, body: { refusal: { cause: 'moved_on', sentence: 'This conversation went on in another session. Write there.', nowIn: 's9' } } })
    // fixture rest-prompt-attachment-gone
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { content: 'x', uploads: ['/etc/passwd'] }),
      { status: 410, body: { refusal: { cause: 'upload_missing', sentence: 'An attached file is no longer on the Mac. Attach it again.' } } })
  })
  test('change 3: proceed after a limit reads `cause`', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/proceed', { cause: 'cap_hit' })
    assert.deepEqual(r.body, { chat: st.host.sessionView('s1'), addedToUpcoming: false })
    assert.deepEqual(st.called('typeContinue'), [['continue please']])
    await door.send('POST', '/api/chats/s1/proceed', { reason: 'cap_hit' })
    assert.equal(st.called('typeContinue').length, 1, 'the old `reason` is not read')
  })
})

describe('change 3: model, effort, provider, resume answers', () => {
  test('change 3: the model answer (fixture rest-session-model) and okToPay', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/llm', { llm: 'sonnet' })
    assert.deepEqual(Object.keys(r.body), ['llm', 'chat', 'takesEffect'])
    assert.deepEqual(r.body, { llm: 'sonnet', chat: st.host.sessionView('s1'), takesEffect: 'immediately' })
    st.addSession({ ref: 'p', backendRef: 'or', condition: 'over' })
    assert.deepEqual(await door.send('POST', '/api/chats/p/llm', { llm: 'paid-one', confirmPaid: true }),
      { status: 409, body: { refusal: { cause: 'paid_needs_ok', sentence: 'This session runs on OpenRouter, which costs money. Confirm to switch its model.' } } })
    assert.deepEqual((await door.send('POST', '/api/chats/p/llm', { llm: 'paid-one', okToPay: true })).body,
      { llm: 'paid/one', chat: st.host.sessionView('p'), takesEffect: 'following_round' })
  })
  test('change 3: Claude Code’s question comes back with heading and caution (fixture rest-session-model-confirm)', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const warning = ['Your next response will be slower and use more tokens', 'This conversation is cached for the current model. Switching to Sonnet 5.5 means the full history gets re-read.']
    st.host.typeAsking = async () => ({ typed: { ok: true }, asked: { title: 'Switch model?', warning }, answered: 'no' })
    const r = await door.send('POST', '/api/chats/s1/llm', { llm: 'sonnet' })
    assert.deepEqual(r, { status: 409, body: { refusal: {
      cause: 'confirm_switch',
      sentence: 'Claude Code asked before switching, and the model stays as it was: Switch model? Your next response will be slower and use more tokens. This conversation is cached for the current model. Switching to Sonnet 5.5 means the full history gets re-read.',
      heading: 'Switch model?',
      caution: warning,
    } } })
  })
  test('change 3: the effort answer (fixture rest-session-effort) and a Codex model (fixture rest-codex-session-model)', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/depth', { depth: 'max' })
    assert.deepEqual(Object.keys(r.body), ['depth', 'chat', 'takesEffect'])
    assert.deepEqual(r.body, { depth: 'max', chat: st.host.sessionView('s1'), takesEffect: 'immediately' })
    assert.deepEqual(st.called('upsertSession').at(-1), ['s1', { depth: 'max' }])
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    assert.deepEqual((await door.send('POST', '/api/chats/cx/llm', { llm: 'gpt-b', depth: 'medium' })).body, { llm: 'gpt-b', chat: st.host.sessionView('cx'), takesEffect: 'immediately' })
    assert.deepEqual(st.called('setCodexModel'), [['cx', 'gpt-b', 'medium']])
  })
  test('change 3: the provider (fixture rest-session-provider) and resume (fixture rest-session-resume) answers', async () => {
    st.addSession({ ref: 's1', condition: 'over' })
    assert.deepEqual((await door.send('POST', '/api/chats/s1/backend', { backendRef: 'or' })).body, { chat: st.host.sessionView('s1'), branchedOff: false })
    st.addSession({ ref: 's2', condition: 'over' })
    assert.deepEqual((await door.send('POST', '/api/chats/s2/backend', { providerId: 'or' })),
      { status: 404, body: { refusal: { cause: 'backend_missing', sentence: 'That provider isn’t set up on this Mac.' } } }, 'the old `providerId` is not read')
    assert.deepEqual((await door.send('POST', '/api/chats/s2/pick-up', {})).body, { chat: st.host.sessionView('s2'), branchedOff: false })
    assert.deepEqual(await door.send('GET', '/api/chats/s2/backend'), { status: 405, body: { refusal: { cause: 'wrong_verb', sentence: 'Switch providers with POST.' } } })
  })
})

describe('change 3: the old paths', () => {
  const OLD: [string, string, unknown][] = [
    ['POST', '/v1/sessions', { prompt: 'x', projectPath: '.' }],
    ['POST', '/v1/sessions/s1/prompt', { text: 'hi' }],
    ['POST', '/v1/sessions/s1/continue', {}],
    ['POST', '/v1/sessions/s1/model', { model: 'opus' }],
    ['POST', '/v1/sessions/s1/effort', { effort: 'high' }],
    ['POST', '/v1/sessions/s1/provider', { providerId: 'or' }],
    ['POST', '/v1/sessions/s1/resume', {}],
    ['POST', '/v2/sessions/s1/prompt', { text: 'hi' }],
  ]
  test('change 3: an old /v1/… path is not answered by this piece', async () => {
    st.addSession({ ref: 's1', condition: 'over' }); st.terms.set('s1', 't1')
    for (const [method, path, body] of OLD) {
      // Straight to the routes: it resolves false (not its own) and reads nothing.
      let read = false
      const call = { req: {} as Exchange['req'], res: {} as Exchange['res'], url: new URL(path, 'http://x'), method, path, deviceId: null, admin: false, lan: false, body: async () => { read = true; return body } } as Exchange
      assert.equal(await sx.routes(call), false, path)
      assert.equal(read, false, path + ': body not read')
      // Over HTTP the front door answers it, not this piece (here: the test door's 404).
      const r = await door.send(method, path, body)
      assert.equal(r.status, 404, path)
      assert.deepEqual(r.body, { error: { code: 'not_found', message: 'Not here.' } }, path)
    }
    for (const n of ['typeInto', 'createSharedTerminal', 'createAgentsJob', 'createRun', 'createCodexSession', 'typeAsking', 'noteInbound', 'undelete', 'upsertSession']) {
      assert.equal(st.called(n).length, 0, n)
    }
  })
})

describe('change 3: what this piece gives other pieces', () => {
  test('change 3: a sessions.json record written in the old format reads back and is written back in it', async () => {
    const file = join(st.dir, 'sessions.json')
    // Written before this change: the disk's names.
    writeFileSync(file, JSON.stringify({ s1: { id: 's1', cwd: '/w', providerId: 'anthropic', model: 'opus', permissionMode: 'plan', createdAt: 5, engine: 'term', effort: 'low' } }))
    for (const [id, m] of Object.entries(JSON.parse(readFileSync(file, 'utf8')) as Record<string, Managed>)) st.managed.set(id, m)
    st.host.saveManaged = (m) => { st.calls.push({ name: 'saveManaged', args: [m] }); st.managed.set(m.id, m); writeFileSync(file, JSON.stringify({ [m.id]: m })) }
    st.addSession({ ref: 's1', condition: 'over' })
    await sx.setSessionModel('s1', { llm: 'sonnet' })
    const back = JSON.parse(readFileSync(file, 'utf8')).s1
    assert.deepEqual(back, { id: 's1', cwd: '/w', providerId: 'anthropic', model: 'sonnet', permissionMode: 'plan', createdAt: 5, engine: 'term', effort: 'low' })
    // And a resume uses what it read.
    await door.send('POST', '/api/chats/s1/pick-up', {})
    assert.equal((st.called('createSharedTerminal')[0]![0] as any).model, 'sonnet')
  })
  test('change 3: taking over saves the disk names and marks the session in the wire’s', async () => {
    st.flags.shared = false
    st.addSession({ ref: 's1', condition: 'over', askMode: 'bypassPermissions', depth: 'high' })
    await sx.promptSession('s1', 'hi')
    const m = st.called('saveManaged')[0]![0] as Record<string, unknown>
    assert.deepEqual(Object.keys(m), [...DISK_KEYS, 'effort'])
    assert.equal(m.permissionMode, 'default')
    assert.equal(st.sessions.get('s1')!.startedIn, 'this_app')
    assert.ok(st.called('upsertSession').some(([, p]) => (p as any).pausedAway === false))
  })
  test('change 3: the chat notices take the Event rows', () => {
    sx.tooLate('s1')
    sx.heldOps.unsent('s1', { reason: 'returned', text: 'These came back.', prompts: [{ text: 'one', clientId: 'c1' }, { text: 'two', clientId: null }] })
    const [a, b] = st.called('putEvent').map(x => x[1] as Record<string, unknown>)
    assert.deepEqual(Object.keys(a!), ['ref', 'category', 'stamp', 'content', 'mood'])
    assert.deepEqual({ ...b!, ref: 'x' }, {
      ref: 'x', category: 'heads_up', stamp: 1_000_000, content: 'These came back.', mood: 'alert',
      notDelivered: { cause: 'handed_back', drafts: [{ content: 'one', sendRef: 'c1' }, { content: 'two', sendRef: null }] },
    })
  })
  test('change 3: the live feed is read under its new names', () => {
    sx.onBroadcast({ topic: 'permit.settled', chatRef: 'a' })
    sx.onBroadcast({ topic: 'chat.changed', chat: { ref: 'b' } })
    sx.onBroadcast({ t: 'approval.resolved', sessionId: 'c' })
    sx.onBroadcast({ t: 'session', session: { id: 'd' } })
    assert.deepEqual(st.called('kickHeld'), [['a'], ['b']])
  })
  test('change 3: sessions are read in the wire’s words (condition, dialog, inquiry, upcoming)', () => {
    st.addSession({ ref: 'q', upcoming: [{ content: '/compact' }] }); st.terms.set('q', 't')
    assert.equal(sx.heldReady('q', 'plain'), 'wait')
    st.addSession({ ref: 'd', dialog: { ref: 'm' } }); st.terms.set('d', 't')
    assert.equal(sx.heldReady('d'), 'wait')
    st.addSession({ ref: 'y', condition: 'your_turn', inquiry: 'Which?' }); st.terms.set('y', 't')
    assert.equal(sx.heldReady('y'), 'ready')
    st.addSession({ ref: 'o', condition: 'over' })
    assert.equal(sx.heldReady('o'), 'ended')
  })
  test('change 3: a scheduled start is checked under DeferredItem.newSession’s names', () => {
    const r = sx.checkScheduledStart({ engine: 'claude', directory: st.projects, askMode: 'plan', heading: 'T' }, false)
    assert.deepEqual(r, { engine: 'claude', directory: st.projects, askMode: 'plan', heading: 'T' })
    assert.throws(() => sx.checkScheduledStart({ engine: 'claude', directory: st.projects, askMode: 'bypassPermissions' }, false), (e: any) => e.status === 403 && e.code === 'confirm_run')
    assert.throws(() => sx.checkScheduledStart({ directory: join(st.projects, 'nope') }, false), (e: any) => e.status === 400 && e.code === 'workspace_missing')
    // The old names are not this check's: no string `directory`, so it is returned as is.
    const old = { agent: 'claude', folder: st.projects, permissionMode: 'bypassPermissions' }
    assert.equal(sx.checkScheduledStart(old, false), old)
  })
})
