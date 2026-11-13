// events, terminal, open, interrupt, menu and mode, end to end over loopback.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'no_session', message: 'That session no longer exists.' }
const NO_TERMINAL = { status: 409, code: 'no_terminal', message: 'This session isn’t running in a shared terminal.' }
const UNSUPPORTED = { status: 409, code: 'unsupported_for_agent', message: 'Codex sessions can’t do this.' }
const BUSY = { status: 409, code: 'terminal_busy', message: 'The terminal didn’t answer. Try again in a moment.' }
const BYPASS = 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.'

test('every action: no_session first, any method', async () => {
  for (const a of ['events', 'interrupt', 'terminal', 'open', 'menu', 'mode']) {
    assert.deepEqual(err(await r.ask('PATCH', `/v1/sessions/none/${a}`)), NO_SESSION, a)
  }
})

test('events: last 300 by default, limit, outputs cut within 256..65536; Codex history first', async () => {
  r.fake.addSession({ id: 's1' })
  const many = Array.from({ length: 310 }, (_, i) => ({ id: `e${i}`, kind: i % 2 ? 'tool' : 'text', output: 'x'.repeat(300) }))
  r.fake.evs.set('s1', many)
  const all = await r.ask('GET', '/v1/sessions/s1/events')
  assert.equal(all.body.events.length, 300)
  assert.equal(all.body.events[0].id, 'e10')
  assert.equal(all.body.events[1].output.length, 300)
  const two = await r.ask('GET', '/v1/sessions/s1/events?limit=2&output=10')
  // n kept to at least 256: the tool's 300 characters become tail(…, 256); the text event keeps its output
  assert.deepEqual(two.body.events.map((e: any) => [e.id, e.output.length]), [['e308', 300], ['e309', 257]])
  assert.deepEqual(r.fake.of('tail'), [['x'.repeat(300), 256]])
  const big = await r.ask('GET', '/v1/sessions/s1/events?limit=1&output=1e9')
  assert.equal(big.body.events[0].output.length, 300)
  await r.ask('GET', '/v1/sessions/s1/events?limit=1&output=abc')
  assert.equal(r.fake.of('tail').length, 1)
  r.fake.evs.set('s1', [{ id: 't', kind: 'tool', output: 'y'.repeat(70000) }])
  await r.ask('GET', '/v1/sessions/s1/events?output=99999.7')
  assert.equal(r.fake.of('tail')[1]![1], 65536)
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  await r.ask('GET', '/v1/sessions/cx/events')
  const names = r.fake.calls.map(c => c.name)
  assert.ok(names.lastIndexOf('ensureCodexHistory') < names.lastIndexOf('events'))
  assert.deepEqual(r.fake.of('ensureCodexHistory'), [['cx']])
})

test('terminal: Codex opens its own; none is no_terminal; a live job gets a terminal when the setting is on', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/cx/terminal', { as: 'd1' })).body, { termId: 'cx-cx', url: '/v1/terms/cx-cx/ws?ticket=tk-cx-cx-d1' })
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/terminal')), NO_TERMINAL)
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt1')
  // not live: no job terminal
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/terminal')), NO_TERMINAL)
  r.fake.set('isLiveTerminal', () => true)
  assert.equal((await r.ask('POST', '/v1/sessions/s1/terminal', { as: 'd1' })).body.termId, 'jt1')
  // a drifted terminal is replaced by the job's
  r.fake.set('termOf', () => 'old')
  r.fake.set('attachDrifted', () => true)
  assert.equal((await r.ask('POST', '/v1/sessions/s1/terminal', { as: 'd1' })).body.termId, 'jt1')
  // the setting off: the session's own terminal
  r.fake.set('claudeAgentsOn', () => false)
  assert.equal((await r.ask('POST', '/v1/sessions/s1/terminal', { as: 'd1' })).body.termId, 'old')
  assert.equal(r.fake.of('attachAgentsTerm').length, 2)
})

test('open: no_terminal, else openOnComputer’s answer; its refusal passes through', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/open')), NO_TERMINAL)
  r.fake.set('termOf', () => 't1')
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/open')).body, { opened: 't1' })
  r.fake.set('openOnComputer', async () => { throw Object.assign(new Error('No screen here.'), { status: 409, code: 'no_screen' }) })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/open')), { status: 409, code: 'no_screen', message: 'No screen here.' })
})

test('interrupt: Codex, a terminal (Esc), the server’s run, else terminal_session', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/cx/interrupt')).body, { ok: true })
  assert.deepEqual(r.fake.of('interruptCodex'), [['cx']])
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/interrupt')), { status: 409, code: 'terminal_session', message: 'This session runs in a terminal on your Mac. Press Esc there to stop it.' })
  r.fake.set('isSdk', () => true)
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/interrupt')).body, { ok: true })
  assert.deepEqual(r.fake.of('interruptRun'), [['s1']])
  r.fake.set('termOf', () => 't1')
  await r.ask('POST', '/v1/sessions/s1/interrupt')
  assert.deepEqual(r.fake.of('pressKeys'), [['t1', '\x1b']])
  assert.equal(r.fake.of('interruptRun').length, 1)
})

test('menu: Codex refused, no_terminal, bad_step, answers, and the terminal’s refusals', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/menu', { body: { choice: 1 } })), UNSUPPORTED)
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { move: 5 } })), NO_TERMINAL)
  r.fake.set('termOf', () => 't1')
  const badStep = { status: 400, code: 'bad_step', message: 'move is -1 or 1; step is a tab’s number from 0.' }
  for (const body of [{ move: 0 }, { move: '1' }, { step: 21 }, { step: -1 }, { step: 1.5 }, { step: '2' }]) {
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body })), badStep, JSON.stringify(body))
  }
  assert.equal(r.fake.of('answerMenu').length, 0)
  await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 'm1', choice: 2, alt: true, cancel: 'yes', move: -1, step: 20 } })
  await r.ask('POST', '/v1/sessions/s1/menu', { body: { choice: 1.5, cancel: true, step: 0 } })
  assert.deepEqual(r.fake.of('answerMenu'), [
    ['t1', 'm1', { choice: 2, alt: true, cancel: false, move: -1, step: 20 }],
    ['t1', '', { alt: false, cancel: true, step: 0 }],
  ])
  r.fake.set('answerMenu', async () => ({ ok: false, reason: 'menu_gone' }))
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { choice: 1 } })), { status: 409, code: 'menu_gone', message: 'That menu isn’t in the terminal any more.' })
  r.fake.set('answerMenu', async () => ({ ok: false, reason: 'timeout' }))
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/menu', { body: { choice: 1 } })), { status: 409, code: 'menu_moved', message: 'The terminal didn’t take that answer. Open it to check.' })
})

test('menu: a live job gets its terminal when the setting is on', async () => {
  r.fake.addSession({ id: 's1', menu: { id: '7', shownAt: 'then' } })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('isLiveTerminal', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt')
  const ok = await r.ask('POST', '/v1/sessions/s1/menu', { body: { menuId: 7, shownAt: 'then', choice: 0 } })
  assert.deepEqual(ok.body, { ok: true })
  assert.deepEqual(r.fake.of('answerMenu'), [['jt', '7', { choice: 0, alt: false, cancel: false }]])
})

test('mode on Codex: bad_mode, else setCodexMode with the view', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/mode', { body: { permissionMode: 'plan' } })), { status: 400, code: 'bad_mode', message: 'Codex runs read-only or workspace-write.' })
  const ok = await r.ask('POST', '/v1/sessions/cx/mode', { body: { permissionMode: 'read-only' } })
  assert.deepEqual(ok.body, { session: { view: 'cx', title: null, permissionMode: null }, applies: 'next_turn' })
  assert.deepEqual(r.fake.of('setCodexMode'), [['cx', 'read-only']])
})

test('mode: bad_mode; default when missing; a switched terminal records the mode it shows', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'yolo' } })), { status: 400, code: 'bad_mode', message: 'That isn’t a permission mode.' })
  assert.equal(r.fake.of('log').length, 0)
  r.fake.set('termOf', () => 't1')
  const def = await r.ask('POST', '/v1/sessions/s1/mode')
  assert.deepEqual(def.body, { session: { view: 's1', title: null, permissionMode: 'default' } })
  r.fake.set('switchTermMode', async () => ({ ok: true, mode: 'plan' }))
  const shown = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'auto' } })
  assert.equal(shown.body.session.permissionMode, 'plan')
  assert.deepEqual(r.fake.of('switchTermMode'), [['t1', 'default'], ['t1', 'auto']])
})

test('mode: the terminal’s refusals, each logged with only the id’s start, the mode and the code', async () => {
  r.fake.addSession({ id: 'abcdefghijkl' })
  r.fake.set('termOf', () => 't1')
  const cases: [string | undefined, string, unknown][] = [
    ['no_input', 'acceptEdits', { status: 409, code: 'waiting', message: 'Claude is showing something in the terminal. Answer it first, then change the mode.' }],
    ['unavailable', 'bypassPermissions', { status: 409, code: 'mode_unavailable', message: BYPASS }],
    ['unavailable', 'auto', { status: 409, code: 'mode_unavailable', message: 'This session can’t switch to that mode.' }],
    ['timeout', 'plan', BUSY],
    [undefined, 'plan', BUSY],
  ]
  for (const [reason, mode, want] of cases) {
    r.fake.set('switchTermMode', async () => (reason ? { ok: false, reason } : { ok: false }))
    assert.deepEqual(err(await r.ask('POST', '/v1/sessions/abcdefghijkl/mode', { body: { permissionMode: mode } })), want)
  }
  assert.deepEqual(r.fake.of('log'), cases.map(([, mode, want]) => ['mode change refused', 'abcdefgh', mode, (want as any).code]))
  assert.equal(r.fake.of('upsertSession').length, 0)
})

test('mode: no terminal and not the server’s run is terminal_mode; the server’s run applies', async () => {
  r.fake.addSession({ id: 's1' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'plan' } })), { status: 409, code: 'terminal_mode', message: 'Change the mode in the terminal: Shift+Tab cycles through them.' })
  assert.deepEqual(r.fake.of('log'), [['mode change refused', 's1', 'plan', 'terminal_mode']])
  r.fake.set('isSdk', () => true)
  r.fake.set('setRunMode', async () => 'next_turn')
  const ok = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'plan' } })
  assert.deepEqual(ok.body, { session: { view: 's1', title: null, permissionMode: null }, applies: 'next_turn' })
  assert.deepEqual(r.fake.of('setRunMode'), [['s1', 'plan']])
})

test('mode: a job’s opened terminal is used when the setting is on (live or not)', async () => {
  r.fake.addSession({ id: 's1' })
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  r.fake.set('attachAgentsTerm', async () => 'jt')
  const ok = await r.ask('POST', '/v1/sessions/s1/mode', { body: { permissionMode: 'plan' } })
  assert.equal(ok.status, 200)
  assert.deepEqual(r.fake.of('switchTermMode'), [['jt', 'plan']])
})
