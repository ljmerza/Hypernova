// events, terminal, open, interrupt, menu and mode, end to end over loopback.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'chat_missing', message: 'That session no longer exists.' }
const NO_TERMINAL = { status: 409, code: 'tty_missing', message: 'This session isn’t running in a shared terminal.' }
const UNSUPPORTED = { status: 409, code: 'engine_cannot', message: 'Codex sessions can’t do this.' }
const BUSY = { status: 409, code: 'tty_occupied', message: 'The terminal didn’t answer. Try again in a moment.' }
const BYPASS = 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.'

test('every action: chat_missing first, any method', async () => {
  for (const a of ['posts', 'halt', 'tty', 'show-window', 'dialog', 'ask-mode']) {
    assert.deepEqual(err(await r.ask('PATCH', `/api/chats/none/${a}`)), NO_SESSION, a)
  }
})

test('posts: last 300 by default, most, printouts cut within 256..65536 by tail; Codex history first', async () => {
  r.fake.addSession({ ref: 's1' })
  const many = Array.from({ length: 310 }, (_, i) => ({ ref: `e${i}`, category: i % 2 ? 'call' : 'assistant', printout: 'x'.repeat(300) }))
  r.fake.evs.set('s1', many)
  const all = await r.ask('GET', '/api/chats/s1/posts')
  assert.equal(all.body.posts.length, 300)
  assert.equal(all.body.posts[0].ref, 'e10')
  assert.equal(all.body.posts[1].printout.length, 300)
  const two = await r.ask('GET', '/api/chats/s1/posts?most=2&tail=10')
  // n kept to at least 256: the tool's 300 characters become tail(…, 256); the text event keeps its output
  assert.deepEqual(two.body.posts.map((e: any) => [e.ref, e.printout.length]), [['e308', 300], ['e309', 257]])
  assert.deepEqual(r.fake.of('tail'), [['x'.repeat(300), 256]])
  const big = await r.ask('GET', '/api/chats/s1/posts?most=1&tail=1e9')
  assert.equal(big.body.posts[0].printout.length, 300)
  await r.ask('GET', '/api/chats/s1/posts?most=1&tail=abc')
  assert.equal(r.fake.of('tail').length, 1)
  r.fake.evs.set('s1', [{ ref: 't', category: 'call', printout: 'y'.repeat(70000) }])
  await r.ask('GET', '/api/chats/s1/posts?tail=99999.7')
  assert.equal(r.fake.of('tail')[1]![1], 65536)
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  await r.ask('GET', '/api/chats/cx/posts')
  const names = r.fake.calls.map(c => c.name)
  assert.ok(names.lastIndexOf('ensureCodexHistory') < names.lastIndexOf('events'))
  assert.deepEqual(r.fake.of('ensureCodexHistory'), [['cx']])
})

test('tty: Codex opens its own; none is tty_missing; a live job gets a terminal when the setting is on', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual((await r.ask('POST', '/api/chats/cx/tty', { as: 'd1' })).body, { ttyRef: 'cx-cx', link: '/api/ttys/cx-cx/live?pass=tk-cx-cx-d1' })
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/tty')), NO_TERMINAL)
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt1')
  // not live: no job terminal
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/tty')), NO_TERMINAL)
  r.fake.set('isLiveTerminal', () => true)
  assert.equal((await r.ask('POST', '/api/chats/s1/tty', { as: 'd1' })).body.ttyRef, 'jt1')
  // a drifted terminal is replaced by the job's
  r.fake.set('termOf', () => 'old')
  r.fake.set('attachDrifted', () => true)
  assert.equal((await r.ask('POST', '/api/chats/s1/tty', { as: 'd1' })).body.ttyRef, 'jt1')
  // the setting off: the session's own terminal
  r.fake.set('claudeAgentsOn', () => false)
  assert.equal((await r.ask('POST', '/api/chats/s1/tty', { as: 'd1' })).body.ttyRef, 'old')
  assert.equal(r.fake.of('attachAgentsTerm').length, 2)
})

test('show-window: tty_missing, else openOnComputer’s answer; its refusal passes through', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/show-window')), NO_TERMINAL)
  r.fake.set('termOf', () => 't1')
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/show-window')).body, { opened: 't1' })
  r.fake.set('openOnComputer', async () => { throw Object.assign(new Error('No screen here.'), { status: 409, code: 'no_screen' }) })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/show-window')), { status: 409, code: 'no_screen', message: 'No screen here.' })
})

test('halt: Codex, a terminal (Esc), the server’s run, else tty_chat', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual((await r.ask('POST', '/api/chats/cx/halt')).body, { success: true })
  assert.deepEqual(r.fake.of('interruptCodex'), [['cx']])
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/halt')), { status: 409, code: 'tty_chat', message: 'This session runs in a terminal on your Mac. Press Esc there to stop it.' })
  r.fake.set('isSdk', () => true)
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/halt')).body, { success: true })
  assert.deepEqual(r.fake.of('interruptRun'), [['s1']])
  r.fake.set('termOf', () => 't1')
  await r.ask('POST', '/api/chats/s1/halt')
  assert.deepEqual(r.fake.of('pressKeys'), [['t1', '\x1b']])
  assert.equal(r.fake.of('interruptRun').length, 1)
})

test('dialog: Codex refused, tty_missing, step_mismatch, answers, and the terminal’s refusals', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/dialog', { body: { selection: 1 } })), UNSUPPORTED)
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { shift: 5 } })), NO_TERMINAL)
  r.fake.set('termOf', () => 't1')
  const badStep = { status: 400, code: 'step_mismatch', message: 'move is -1 or 1; step is a tab’s number from 0.' }
  for (const body of [{ shift: 0 }, { shift: '1' }, { page: 21 }, { page: -1 }, { page: 1.5 }, { page: '2' }]) {
    assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body })), badStep, JSON.stringify(body))
  }
  assert.equal(r.fake.of('answerMenu').length, 0)
  await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', selection: 2, alternate: true, backOut: 'yes', shift: -1, page: 20 } })
  await r.ask('POST', '/api/chats/s1/dialog', { body: { selection: 1.5, backOut: true, page: 0 } })
  assert.deepEqual(r.fake.of('answerMenu'), [
    ['t1', 'm1', { choice: 2, alt: true, cancel: false, move: -1, step: 20 }],
    ['t1', '', { alt: false, cancel: true, step: 0 }],
  ])
  r.fake.set('answerMenu', async () => ({ ok: false, reason: 'menu_gone' }))
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { selection: 1 } })), { status: 409, code: 'dialog_closed', message: 'That menu isn’t in the terminal any more.' })
  r.fake.set('answerMenu', async () => ({ ok: false, reason: 'timeout' }))
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { selection: 1 } })), { status: 409, code: 'dialog_changed', message: 'The terminal didn’t take that answer. Open it to check.' })
})

test('dialog: a live job gets its terminal when the setting is on', async () => {
  r.fake.addSession({ ref: 's1', dialog: { ref: '7', appearTime: 'then' } })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('isLiveTerminal', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt')
  const ok = await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 7, appearTime: 'then', selection: 0 } })
  assert.deepEqual(ok.body, { success: true })
  assert.deepEqual(r.fake.of('answerMenu'), [['jt', '7', { choice: 0, alt: false, cancel: false }]])
})

test('ask-mode on Codex: ask_mode_wrong, else setCodexMode with the view', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/ask-mode', { body: { askMode: 'plan' } })), { status: 400, code: 'ask_mode_wrong', message: 'Codex runs read-only or workspace-write.' })
  const ok = await r.ask('POST', '/api/chats/cx/ask-mode', { body: { askMode: 'read-only' } })
  assert.deepEqual(ok.body, { chat: { view: 'cx', heading: null, askMode: null }, takesEffect: 'next_turn' })
  assert.deepEqual(r.fake.of('setCodexMode'), [['cx', 'read-only']])
})

test('ask-mode: ask_mode_wrong; default when missing; a switched terminal records the mode it shows', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'yolo' } })), { status: 400, code: 'ask_mode_wrong', message: 'That isn’t a permission mode.' })
  assert.equal(r.fake.of('log').length, 0)
  r.fake.set('termOf', () => 't1')
  const def = await r.ask('POST', '/api/chats/s1/ask-mode')
  assert.deepEqual(def.body, { chat: { view: 's1', heading: null, askMode: 'default' } })
  r.fake.set('switchTermMode', async () => ({ ok: true, mode: 'plan' }))
  const shown = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'auto' } })
  assert.equal(shown.body.chat.askMode, 'plan')
  assert.deepEqual(r.fake.of('switchTermMode'), [['t1', 'default'], ['t1', 'auto']])
})

test('ask-mode: the terminal’s refusals, each logged with only the id’s start, the mode and the code', async () => {
  r.fake.addSession({ ref: 'abcdefghijkl' })
  r.fake.set('termOf', () => 't1')
  const cases: [string | undefined, string, unknown][] = [
    ['no_input', 'acceptEdits', { status: 409, code: 'dialog_open', message: 'Claude is showing something in the terminal. Answer it first, then change the mode.' }],
    ['unavailable', 'bypassPermissions', { status: 409, code: 'ask_mode_not_offered', message: BYPASS }],
    ['unavailable', 'auto', { status: 409, code: 'ask_mode_not_offered', message: 'This session can’t switch to that mode.' }],
    ['timeout', 'plan', BUSY],
    [undefined, 'plan', BUSY],
  ]
  for (const [reason, mode, want] of cases) {
    r.fake.set('switchTermMode', async () => (reason ? { ok: false, reason } : { ok: false }))
    assert.deepEqual(err(await r.ask('POST', '/api/chats/abcdefghijkl/ask-mode', { body: { askMode: mode } })), want)
  }
  assert.deepEqual(r.fake.of('log'), cases.map(([, mode, want]) => ['mode change refused', 'abcdefgh', mode, (want as any).code]))
  assert.equal(r.fake.of('upsertSession').length, 0)
})

test('ask-mode: no terminal and not the server’s run is runs_in_tty; the server’s run applies', async () => {
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'plan' } })), { status: 409, code: 'runs_in_tty', message: 'Change the mode in the terminal: Shift+Tab cycles through them.' })
  assert.deepEqual(r.fake.of('log'), [['mode change refused', 's1', 'plan', 'runs_in_tty']])
  r.fake.set('isSdk', () => true)
  r.fake.set('setRunMode', async () => 'next_turn')
  const ok = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'plan' } })
  assert.deepEqual(ok.body, { chat: { view: 's1', heading: null, askMode: null }, takesEffect: 'next_turn' })
  assert.deepEqual(r.fake.of('setRunMode'), [['s1', 'plan']])
})

test('ask-mode: a job’s opened terminal is used when the setting is on (live or not)', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt')
  const ok = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'plan' } })
  assert.equal(ok.status, 200)
  assert.deepEqual(r.fake.of('switchTermMode'), [['jt', 'plan']])
})
