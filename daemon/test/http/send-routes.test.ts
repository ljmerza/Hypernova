/** The routes end to end over real loopback HTTP. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { mkdirSync } from 'node:fs'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
let slept: number
beforeEach(async () => {
  st = makeStand()
  slept = 0
  sx = openSending(st.host, { sleep: async () => { slept++ } })
  door = await openDoor(sx.routes)
})
afterEach(async () => { await door.close(); st.cleanup() })

/** The error answer on an `/api/…` path (Change 3): `{refusal:{cause, sentence, …extra}}`. */
const err = (status: number, code: string, message: string, extra: Record<string, unknown> = {}) => ({ status, body: { refusal: { cause: code, sentence: message, ...extra } } })

describe('POST /api/chats (was POST /v1/sessions)', () => {
  test('refusals in order, nothing started', async () => {
    const p = st.projects
    assert.deepEqual(await door.send('POST', '/api/chats', { engine: 'gpt', prompt: 'x', workspacePath: p }), err(400, 'unknown_engine', 'Pick Claude or Codex.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: '  ', workspacePath: p }), err(400, 'words_missing', 'Write what you want Claude to do.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { engine: 'codex', workspacePath: p }), err(400, 'words_missing', 'Write what you want Codex to do.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x' }), err(400, 'workspace_not_given', 'Pick a project for the session.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: join(p, 'nope') }), err(400, 'workspace_missing', 'That project folder doesn’t exist.'))
    mkdirSync(join(p, 'guarded'))
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: join(p, 'guarded') }), err(409, 'folder_guarded', 'The system guards that folder.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { engine: 'codex', prompt: 'x', workspacePath: p, askMode: 'plan' }), err(400, 'ask_mode_wrong', 'Codex runs read-only or workspace-write.'))
    st.flags.root = true
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: p, askMode: 'bypassPermissions' }),
      err(409, 'skip_asking_as_root', 'Claude Code won’t skip permissions as root. Run Hypernova as a normal user (see docs/LINUX.md), or pick another mode.'))
    st.flags.root = false
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: p, depth: 'huge' }), err(400, 'depth_unknown', 'Claude Code’s effort is low, medium, high, xhigh or max.'))
    assert.deepEqual(await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: p, uploads: ['/etc/passwd'] }), err(410, 'upload_missing', 'An attached file is no longer on the Mac. Attach it again.'))
    for (const n of ['createSharedTerminal', 'createAgentsJob', 'createRun', 'createCodexSession', 'noteInbound']) assert.equal(st.called(n).length, 0, n)
  })
  test('Claude Code in a shared terminal, with files; noteInbound with inputMethod', async () => {
    const f = st.attachment('pic.png')
    st.addSession({ ref: 'st-new' })
    st.host.createSharedTerminal = (o) => { st.calls.push({ name: 'createSharedTerminal', args: [o] }); return 'st-new' }
    const r = await door.send('POST', '/api/chats', { prompt: ' do it ', workspacePath: st.projects, llm: 'opus', askMode: 'plan', depth: 'high', uploads: [f], inputMethod: 'share' })
    assert.deepEqual(r, { status: 200, body: { chat: st.host.sessionView('st-new') } })
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.projects, providerId: undefined, model: 'opus', permissionMode: 'plan', effort: 'high', prompt: ` do it \n[files: ${f}]` }])
    assert.deepEqual(st.called('noteInbound'), [[{ deviceId: 'dev1', admin: false }, 'share']])
  })
  test('files with no prompt are enough; empty effort is none', async () => {
    const f = st.attachment('a.txt')
    assert.equal((await door.send('POST', '/api/chats', { workspacePath: st.projects, uploads: [f], depth: '' })).status, 200)
    assert.equal((st.called('createSharedTerminal')[0]![0] as any).effort, null)
  })
  test('a job when the setting is on; the SDK when there are no shared terminals', async () => {
    st.flags.agentsOn = true
    await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects })
    assert.equal(st.called('createAgentsJob').length, 1)
    st.flags.shared = false
    await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects })
    assert.equal(st.called('needSdk').length, 1)
    assert.equal('approvedMcpOnly' in (st.called('createRun')[0]![0] as object), false)
    st.flags.sdkMissing = true
    assert.equal((await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects })).body.refusal.cause, 'agent_kit_absent')
  })
  test('a new project', async () => {
    const r = await door.send('POST', '/api/chats', { prompt: 'x', createWorkspace: { handle: 'fresh', isRepo: false } })
    assert.equal(r.status, 200)
    assert.deepEqual(st.called('createProject'), [['fresh', false]])
    assert.equal((st.called('createSharedTerminal')[0]![0] as any).cwd, join(st.projects, 'fresh'))
    await door.send('POST', '/api/chats', { prompt: 'x', createWorkspace: { handle: 'fresh2' } })
    assert.deepEqual(st.called('createProject')[1], ['fresh2', true])
  })
  test('Codex: by agent, or when Claude Code is not here', async () => {
    await door.send('POST', '/api/chats', { engine: 'codex', prompt: ' hi ', workspacePath: st.projects, llm: ' gpt-a ', depth: '', sendRef: 'ok_1' })
    assert.deepEqual(st.called('createCodexSession')[0], [{ cwd: st.projects, prompt: ' hi ', model: 'gpt-a', effort: null, mode: 'read-only', clientId: 'ok_1' }])
    st.flags.claudeHere = false
    await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects, askMode: 'workspace-write', sendRef: 'bad id!' })
    const o = st.called('createCodexSession')[1]![0] as any
    assert.equal(o.mode, 'workspace-write'); assert.equal('clientId' in o, false)
    st.flags.codexInstalled = false
    await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects })
    assert.equal(st.called('createSharedTerminal').length, 1)
  })
  test('deferredOps.start: title, MCP args, approved MCP only', async () => {
    const id = await sx.deferredOps.start({ agent: 'claude', folder: st.projects, permissionMode: 'default', prompt: 'p', title: 'Nightly', mcpArgs: ['--mcp-config', 'x'] })
    assert.equal(typeof id, 'string')
    assert.deepEqual(st.called('createSharedTerminal')[0], [{ cwd: st.projects, providerId: undefined, model: undefined, permissionMode: 'default', effort: null, prompt: 'p', title: 'Nightly', extraArgs: ['--mcp-config', 'x'] }])
    st.flags.shared = false
    await sx.deferredOps.start({ agent: 'claude', folder: st.projects, permissionMode: 'default', prompt: 'p', title: null })
    assert.equal((st.called('createRun')[0]![0] as any).approvedMcpOnly, true)
    assert.equal('title' in (st.called('createRun')[0]![0] as any), false)
    await sx.deferredOps.start({ agent: 'codex', folder: st.projects, permissionMode: 'read-only', prompt: 'p', title: 'T' })
    assert.equal((st.called('createCodexSession')[0]![0] as any).title, 'T')
    assert.equal(st.called('noteInbound').length, 0)
  })
  test('GET /api/chats is not this piece’s', async () => {
    assert.equal((await door.send('GET', '/api/chats')).status, 404)
  })
})

describe('/say and /proceed (were /prompt and /continue)', () => {
  test('no session, empty, bad attachments', async () => {
    assert.deepEqual(await door.send('POST', '/api/chats/nope/say', { content: 'x' }), err(404, 'chat_missing', 'That session no longer exists.'))
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { content: '   ' }), err(400, 'nothing_given', 'Write something first.'))
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { content: 'x', uploads: 'no' }), err(400, 'upload_list_wrong', 'Attach up to 10 files.'))
    assert.equal(st.called('noteInbound').length, 0)
  })
  test('a prompt: trimmed, with files, any method, answer shape', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('a.txt')
    const r = await door.send('PUT', '/api/chats/s1/say', { content: '  hello  ', uploads: [f], overwrite: true, sendRef: 'c-1', inputMethod: 'widget' })
    assert.deepEqual(r, { status: 200, body: { chat: st.host.sessionView('s1'), addedToUpcoming: false } })
    assert.deepEqual(st.called('typeInto')[0], ['t1', `hello\n[files: ${f}]`, true, 'c-1'])
    assert.deepEqual(st.called('noteInbound'), [[{ deviceId: 'dev1', admin: false }, 'widget']])
  })
  test('a forked prompt says so', async () => {
    st.addSession({ ref: 's1' }); st.live.add('s1')
    st.host.createSharedTerminal = () => 'new1'
    st.addSession({ ref: 'new1' })
    assert.deepEqual((await door.send('POST', '/api/chats/s1/say', { content: 'hi' })).body, { chat: st.host.sessionView('new1'), branchedOff: true, addedToUpcoming: false })
  })
  test('hold: held while Claude waits on the person', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', park: true, sendRef: 'c1' })
    assert.deepEqual(r.body, { chat: st.host.sessionView('s1'), addedToUpcoming: true, wasParked: true, parkedRef: st.heldList[0]!.id })
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { content: 'hi' }), err(409, 'permit_open', 'Claude is waiting for your answer above. Answer it first.'))
  })
  test('a prompt goes to where a recent /clear continues', async () => {
    st.addSession({ ref: 'a', condition: 'over' }); st.addSession({ ref: 'b' }); st.terms.set('b', 'tb'); st.cleared.set('a', 'b')
    const r = await door.send('POST', '/api/chats/a/say', { content: 'hi' })
    assert.equal(r.body.chat.ref, 'b')
    assert.equal(st.called('typeInto')[0]![0], 'tb')
  })
  test('continue: plain words, after a limit, Codex', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('PATCH', '/api/chats/s1/proceed', { via: 'x' })
    assert.equal(r.status, 200)
    assert.deepEqual(st.called('typeInto')[0], ['t1', "I'm back. Please continue where you left off.", false, undefined])
    await door.send('POST', '/api/chats/s1/proceed', { cause: 'cap_hit', clientId: 'k' })
    assert.deepEqual(st.called('typeContinue'), [['continue please']])
    assert.equal(st.called('noteInbound').length, 0, 'continue is not counted')
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    assert.deepEqual(await door.send('POST', '/api/chats/cx/proceed', { cause: 'cap_hit' }), err(409, 'engine_cannot', 'Codex sessions can’t do this.'))
    assert.equal((await door.send('POST', '/api/chats/cx/proceed', {})).status, 200)
  })
  test('clear, then follow: the answer names where the clear moved', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    let scans = 0
    st.host.scanTerms = () => { scans++; if (scans === 3) st.cleared.set('s1', 's2') }
    st.addSession({ ref: 's2' })
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/clear', park: true })
    assert.equal(r.status, 200)
    assert.equal(r.body.chat.ref, 's2')
    assert.deepEqual(st.called('noteCleared'), [['s1'], ['s1']])
    assert.equal(scans, 3); assert.equal(slept, 2)
  })
  test('clear, then follow: not moving looks 80 times; a refusal un-notes it', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    let scans = 0
    st.host.scanTerms = () => { scans++ }
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/new', park: true })
    assert.equal(r.body.chat.ref, 's1')
    assert.equal(scans, 80); assert.equal(slept, 79)
    st.host.typeInto = async () => ({ ok: false, reason: 'not_started' })
    assert.equal((await door.send('POST', '/api/chats/s1/say', { content: '/reset', park: true })).body.refusal.cause, 'still_launching')
    assert.deepEqual(st.called('unnoteCleared'), [['s1']])
  })
  test('clear held: that is the answer', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/clear', park: true })
    assert.equal(r.body.wasParked, true)
    assert.deepEqual(st.called('noteCleared'), [['s1']])
  })
  test('the command, then the words: /clear then the words go where it moved', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    st.addSession({ ref: 's2' }); st.terms.set('s2', 't2')
    st.host.scanTerms = () => { st.cleared.set('s1', 's2') }
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/clear now read this', sendRef: 'w1' })
    assert.equal(r.status, 200)
    assert.equal(r.body.chat.ref, 's2')
    assert.deepEqual(st.called('typeInto'), [['t1', '/clear', false, undefined], ['t2', 'now read this', false, 'w1']])
  })
  test('the command, then the words: not moving and no terminal holds the words there', async () => {
    st.addSession({ ref: 's1', condition: 'over' })
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/clear then this' })
    assert.equal(r.body.wasParked, true)
    assert.deepEqual(st.called('hold'), [['s1', 'then this', null]])
  })
  test('the command, then the words: the command held holds the words behind it', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/compact keep the tests', sendRef: 'q' })
    assert.equal(r.body.wasParked, true)
    assert.deepEqual(st.called('hold'), [['s1', '/compact', null], ['s1', 'keep the tests', 'q']])
  })
  test('the command, then the words: a refusal of the words holds them; switched goes up', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    let n = 0
    st.host.typeInto = async () => (++n === 1 ? { ok: true } : { ok: false, reason: 'not_sent' })
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/model opus please', overwrite: true })
    assert.equal(r.body.wasParked, true)
    assert.deepEqual(st.called('hold'), [['s1', 'opus please', null]])
    st.addSession({ ref: 's3' }); st.terms.set('s3', 't3')
    let m = 0
    st.host.typeInto = async () => { if (++m === 1) st.switched.set('s3', 's4'); return { ok: true } }
    assert.deepEqual(await door.send('POST', '/api/chats/s3/say', { content: '/model opus please' }), err(409, 'moved_on', 'This conversation went on in another session. Write there.', { nowIn: 's4' }))
  })
  test('the command, then the words: a forked command forks the answer', async () => {
    st.addSession({ ref: 's1' }); st.live.add('s1')
    st.addSession({ ref: 'f1' }); st.terms.set('f1', 'tf')
    st.host.createSharedTerminal = () => 'f1'
    const r = await door.send('POST', '/api/chats/s1/say', { content: '/model opus and go' })
    assert.deepEqual(r.body, { chat: st.host.sessionView('f1'), branchedOff: true, addedToUpcoming: false })
    assert.deepEqual(st.called('typeInto')[0], ['tf', 'opus and go', false, undefined])
  })
  test('with files, a command is not split', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('x')
    await door.send('POST', '/api/chats/s1/say', { content: '/review this', uploads: [f] })
    assert.equal(st.called('typeInto').length, 1)
  })
})

describe('/llm and /depth (were /model and /effort) over HTTP', () => {
  test('405s, no session and Codex', async () => {
    assert.deepEqual(await door.send('POST', '/api/chats/nope/llm', { llm: null }), err(404, 'chat_missing', 'That session no longer exists.'))
    st.addSession({ ref: 's1' })
    assert.deepEqual(await door.send('GET', '/api/chats/s1/llm'), err(405, 'wrong_verb', 'Change the model with POST.'))
    assert.deepEqual(await door.send('PUT', '/api/chats/s1/depth', {}), err(405, 'wrong_verb', 'Change the effort with POST.'))
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    assert.deepEqual(await door.send('GET', '/api/chats/cx/depth'), err(405, 'wrong_verb', 'Change the effort with POST.'))
    assert.deepEqual(await door.send('POST', '/api/chats/cx/depth', { depth: 'low' }), err(409, 'engine_cannot', 'Codex sessions can’t do this.'))
    assert.equal((await door.send('POST', '/api/chats/cx/llm', { llm: 'gpt-b' })).body.llm, 'gpt-b')
    assert.deepEqual(await door.send('POST', '/api/chats/s1/llm', { llm: 'x' }), err(400, 'llm_unknown', 'Anthropic doesn’t offer that model here.'))
  })
  test('paths that are not its own fall through', async () => {
    st.addSession({ ref: 's1' })
    for (const p of ['/v1/sessions/s1', '/v1/sessions/s1/other', '/api/chats/a.b/say', '/v2/sessions/s1/prompt', '/api/chats/s1/say/x']) {
      assert.equal((await door.send('POST', p, {})).status, 404, p)
    }
    assert.equal(st.called('noteInbound').length, 0)
  })
})
