// Switching agents, carrying on, blocked calls, approvals, held and queued messages, end to end.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'no_session', message: 'That session no longer exists.' }
const UNKNOWN = { status: 404, code: 'not_found', message: 'Unknown endpoint.' }
const view = (id: string) => ({ view: id, title: null, permissionMode: null })

test('switch preview: bad_agent, bad_context, defaults', async () => {
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/switch/preview')), { status: 400, code: 'bad_agent', message: 'Switch to claude or codex.' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/switch/preview', { body: { to: 'codex', context: 'some' } })), { status: 400, code: 'bad_context', message: 'Carry over recent, all or none.' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/switch/preview', { body: { to: 'codex' } })).body, { to: 'codex', context: 'recent' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/switch/preview', { body: { to: 'claude', context: 'none' } })).body, { to: 'claude', context: 'none' })
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/switch/preview')), UNKNOWN)
})

test('switch: commitSwitch with the body or {}', async () => {
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/switch', { body: { to: 'codex' } })).body, { session: { switched: 's1', body: { to: 'codex' } } })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/switch')).body, { session: { switched: 's1', body: {} } })
  r.fake.set('commitSwitch', async () => { throw new HostRefusal(409, 'busy', 'Wait for the turn.') })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/switch')), { status: 409, code: 'busy', message: 'Wait for the turn.' })
})

test('auto-continue: Codex refused, bad_on, set', async () => {
  r.fake.addSession({ id: 'cx', providerId: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/cx/auto-continue', { body: { on: true } })), { status: 409, code: 'unsupported_for_agent', message: 'Codex sessions can’t do this.' })
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/auto-continue', { body: { on: 'yes' } })), { status: 400, code: 'bad_on', message: 'Say on: true or false.' })
  r.fake.addSession({ id: 's1' })
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/auto-continue', { body: { on: false } })).body, { session: view('s1') })
  assert.deepEqual(r.fake.of('setAutoContinue'), [['s1', false]])
})

test('blocked: list, retry, dismiss and their refusals', async () => {
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/x/blocked')), NO_SESSION)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/x/blocked/b1/retry')), NO_SESSION)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/x/blocked/b1')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  r.fake.set('blockedList', () => [{ id: 'b1' }])
  assert.deepEqual((await r.ask('GET', '/v1/sessions/s1/blocked')).body, { blocked: [{ id: 'b1' }] })
  r.fake.set('promptSession', async id => ({ id, queued: true }))
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/blocked/b1/retry')).body, { session: view('s1'), queued: true, blocked: [{ id: 'b1' }] })
  assert.deepEqual(r.fake.of('retryBlocked')[0]!.slice(0, 2), ['s1', 'b1'])
  assert.deepEqual((await r.ask('DELETE', '/v1/sessions/s1/blocked/b1')).body, { blocked: [{ id: 'b1' }] })
  r.fake.set('dismissBlocked', () => false)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/blocked/b1')), { status: 404, code: 'no_blocked', message: 'That call isn’t blocked any more.' })
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/blocked/b1')), UNKNOWN)
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/blocked/b.1/retry')), UNKNOWN)
})

test('approvals: only POST; an Always choice’s other errors pass through and answer nothing', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/v1/approvals/a1', { body: { decision: 'allow' } })), UNKNOWN)
  r.fake.set('readAlwaysChoice', () => { throw new HostRefusal(403, 'forbidden_rule', 'No.') })
  assert.deepEqual(err(await r.ask('POST', '/v1/approvals/a1', { body: { decision: 'always' } })), { status: 403, code: 'forbidden_rule', message: 'No.' })
  assert.equal(r.fake.of('answerApproval').length, 0)
})

test('allow several: no_session first', async () => {
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/x/allow', { body: { ids: ['a'] } })), NO_SESSION)
})

test('held: where it is, editing, edit, remove, and gone/sending with tooLate', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/x/held/h1', { body: { text: 'a' } })), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  r.fake.addSession({ id: 's2' })
  r.fake.set('holdsIt', () => false)
  r.fake.set('continuesIn', () => 's2')
  assert.deepEqual((await r.ask('PUT', '/v1/sessions/s1/held/h1', { body: { editing: true } })).body, { session: view('s2') })
  assert.deepEqual(r.fake.of('setHeldEditing'), [['s2', 'h1', true]])
  r.fake.set('holdsIt', () => true)
  await r.ask('PUT', '/v1/sessions/s1/held/h1', { body: { editing: false, text: '  new words ' } })
  assert.deepEqual(r.fake.of('editHeld'), [['s1', 'h1', 'new words']])
  const empty = { status: 400, code: 'empty', message: 'Write something first.' }
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/s1/held/h1', { body: { text: '   ' } })), empty)
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/s1/held/h1', { body: { editing: 'yes' } })), empty)
  assert.deepEqual((await r.ask('DELETE', '/v1/sessions/s1/held/h1')).body, { session: view('s1') })
  assert.deepEqual(r.fake.of('removeHeld'), [['s1', 'h1']])
  r.fake.set('removeHeld', () => 'gone')
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/held/h1')), { status: 404, code: 'no_held', message: 'That message isn’t held any more: it was sent or removed.' })
  r.fake.set('editHeld', () => 'sending')
  assert.deepEqual(err(await r.ask('PUT', '/v1/sessions/s1/held/h1', { body: { text: 'x' } })), { status: 409, code: 'sending', message: 'That message is being sent right now.' })
  assert.deepEqual(r.fake.of('tooLate'), [['s1'], ['s1']])
  assert.deepEqual(err(await r.ask('POST', '/v1/sessions/s1/held/h1')), UNKNOWN)
})

test('queue: remove and edit in the session it continues in, percent-decoded id, every refusal', async () => {
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/x/queue/q1')), NO_SESSION)
  r.fake.addSession({ id: 's1' })
  r.fake.set('continuesIn', () => 's2')
  assert.deepEqual((await r.ask('DELETE', '/v1/sessions/s1/queue/q%3A1')).body, { session: view('s2') })
  r.fake.set('takeFromQueue', async () => ({ ok: true, heldId: 'h9' }))
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/queue/q:2/edit')).body, { session: view('s2'), heldId: 'h9', text: '' })
  r.fake.set('takeFromQueue', async () => ({ ok: true, heldId: 'h9', text: 'words' }))
  assert.deepEqual((await r.ask('POST', '/v1/sessions/s1/queue/q_3/edit')).body, { session: view('s2'), heldId: 'h9', text: 'words' })
  assert.deepEqual(r.fake.of('takeFromQueue'), [['s2', 'q:1', 'remove'], ['s2', 'q:2', 'edit'], ['s2', 'q_3', 'edit']])
  const refusals: [{ ok: false; code: string; pending?: string }, unknown][] = [
    [{ ok: false, code: 'gone' }, { status: 404, code: 'no_queued', message: 'That message isn’t queued any more: Claude has it.' }],
    [{ ok: false, code: 'typing', pending: 'half a thou' }, { status: 409, code: 'typing', message: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', pending: 'half a thou' }],
    [{ ok: false, code: 'typing' }, { status: 409, code: 'typing', message: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.' }],
    [{ ok: false, code: 'waiting' }, { status: 409, code: 'waiting', message: 'Claude is showing something in the terminal (a question or a menu). Answer it first.' }],
    [{ ok: false, code: 'unreadable' }, { status: 409, code: 'queue_unreadable', message: 'Claude Code’s queue holds a message whose words it didn’t log, so it can’t be taken apart here. Open the terminal to change it.' }],
    [{ ok: false, code: 'no_terminal' }, { status: 409, code: 'no_terminal', message: 'This session isn’t running in a shared terminal.' }],
    [{ ok: false, code: 'weird' }, { status: 409, code: 'terminal_busy', message: 'The terminal didn’t answer. Try again in a moment.' }],
  ]
  for (const [answer, want] of refusals) {
    r.fake.set('takeFromQueue', async () => answer)
    assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/queue/q1')), want, answer.code)
  }
  assert.deepEqual(r.fake.of('tooLate'), [['s2']])
  assert.deepEqual(err(await r.ask('GET', '/v1/sessions/s1/queue/q1')), UNKNOWN)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/queue/q1/edit')), UNKNOWN)
  assert.deepEqual(err(await r.ask('DELETE', '/v1/sessions/s1/queue/q.1')), UNKNOWN)
})
