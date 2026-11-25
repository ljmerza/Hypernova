// Switching agents, carrying on, blocked calls, approvals, held and queued messages, end to end.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const NO_SESSION = { status: 404, code: 'chat_missing', message: 'That session no longer exists.' }
const UNKNOWN = { status: 404, code: 'nothing_there', message: 'Unknown endpoint.' }
const view = (id: string) => ({ view: id, heading: null, askMode: null })

test('move-engine dry-run: unknown_engine, carry_over_wrong, defaults', async () => {
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/move-engine/dry-run')), { status: 400, code: 'unknown_engine', message: 'Switch to claude or codex.' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body: { toward: 'codex', carryOver: 'some' } })), { status: 400, code: 'carry_over_wrong', message: 'Carry over the latest messages, the whole conversation or nothing.' })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body: { toward: 'codex' } })).body, { to: 'codex', context: 'recent' })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body: { toward: 'claude', carryOver: 'nothing' } })).body, { to: 'claude', context: 'none' })
  assert.equal(err(await r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body: { to: 'codex' } })).code, 'unknown_engine')
  assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/move-engine/dry-run')), UNKNOWN)
})

test('move-engine: commitSwitch with the body or {}', async () => {
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/move-engine', { body: { toward: 'codex' } })).body, { chat: { switched: 's1', body: { toward: 'codex' } } })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/move-engine')).body, { chat: { switched: 's1', body: {} } })
  r.fake.set('commitSwitch', async () => { throw new HostRefusal(409, 'busy', 'Wait for the turn.') })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/move-engine')), { status: 409, code: 'busy', message: 'Wait for the turn.' })
})

test('carry-on: Codex refused, switch_value_wrong, set', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/cx/carry-on', { body: { engaged: true } })), { status: 409, code: 'engine_cannot', message: 'Codex sessions can’t do this.' })
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/carry-on', { body: { engaged: 'yes' } })), { status: 400, code: 'switch_value_wrong', message: 'Say on: true or false.' })
  r.fake.addSession({ ref: 's1' })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/carry-on', { body: { engaged: false } })).body, { chat: view('s1') })
  assert.deepEqual(r.fake.of('setAutoContinue'), [['s1', false]])
})

test('stopped-calls: list, again, dismiss and their refusals', async () => {
  assert.deepEqual(err(await r.ask('GET', '/api/chats/x/stopped-calls')), NO_SESSION)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/x/stopped-calls/b1/again')), NO_SESSION)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/x/stopped-calls/b1')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  r.fake.set('blockedList', () => [{ ref: 'b1' }])
  assert.deepEqual((await r.ask('GET', '/api/chats/s1/stopped-calls')).body, { stoppedCalls: [{ ref: 'b1' }] })
  r.fake.set('promptSession', async id => ({ id, queued: true }))
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/stopped-calls/b1/again')).body, { chat: view('s1'), addedToUpcoming: true, stoppedCalls: [{ ref: 'b1' }] })
  assert.deepEqual(r.fake.of('retryBlocked')[0]!.slice(0, 2), ['s1', 'b1'])
  assert.deepEqual((await r.ask('DELETE', '/api/chats/s1/stopped-calls/b1')).body, { stoppedCalls: [{ ref: 'b1' }] })
  r.fake.set('dismissBlocked', () => false)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/stopped-calls/b1')), { status: 404, code: 'no_blocked', message: 'That call isn’t blocked any more.' })
  assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/stopped-calls/b1')), UNKNOWN)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/stopped-calls/b.1/again')), UNKNOWN)
})

test('permits: only POST; an Always choice’s other errors pass through and answer nothing', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/api/permits/a1', { body: { verdict: 'grant' } })), UNKNOWN)
  r.fake.set('readAlwaysChoice', () => { throw new HostRefusal(403, 'forbidden_rule', 'No.') })
  assert.deepEqual(err(await r.ask('POST', '/api/permits/a1', { body: { verdict: 'remember' } })), { status: 403, code: 'forbidden_rule', message: 'No.' })
  assert.equal(r.fake.of('answerApproval').length, 0)
})

test('grant-all: chat_missing first', async () => {
  assert.deepEqual(err(await r.ask('POST', '/api/chats/x/grant-all', { body: { refs: ['a'] } })), NO_SESSION)
})

test('parked: where it is, openForChange, edit, remove, and gone/sending with tooLate', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/x/parked/h1', { body: { content: 'a' } })), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  r.fake.addSession({ ref: 's2' })
  r.fake.set('holdsIt', () => false)
  r.fake.set('continuesIn', () => 's2')
  assert.deepEqual((await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { openForChange: true } })).body, { chat: view('s2') })
  assert.deepEqual(r.fake.of('setHeldEditing'), [['s2', 'h1', true]])
  r.fake.set('holdsIt', () => true)
  await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { openForChange: false, content: '  new words ' } })
  assert.deepEqual(r.fake.of('editHeld'), [['s1', 'h1', 'new words']])
  const empty = { status: 400, code: 'nothing_given', message: 'Write something first.' }
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { content: '   ' } })), empty)
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { openForChange: 'yes' } })), empty)
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { text: 'old key' } })), empty)
  assert.deepEqual((await r.ask('DELETE', '/api/chats/s1/parked/h1')).body, { chat: view('s1') })
  assert.deepEqual(r.fake.of('removeHeld'), [['s1', 'h1']])
  r.fake.set('removeHeld', () => 'gone')
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/parked/h1')), { status: 404, code: 'parked_missing', message: 'That message isn’t held any more: it was sent or removed.' })
  r.fake.set('editHeld', () => 'sending')
  assert.deepEqual(err(await r.ask('PUT', '/api/chats/s1/parked/h1', { body: { content: 'x' } })), { status: 409, code: 'sending', message: 'That message is being sent right now.' })
  assert.deepEqual(r.fake.of('tooLate'), [['s1'], ['s1']])
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/parked/h1')), UNKNOWN)
})

test('upcoming: remove and reopen in the session it continues in, percent-decoded id, every refusal', async () => {
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/x/upcoming/q1')), NO_SESSION)
  r.fake.addSession({ ref: 's1' })
  r.fake.set('continuesIn', () => 's2')
  assert.deepEqual((await r.ask('DELETE', '/api/chats/s1/upcoming/q%3A1')).body, { chat: view('s2') })
  r.fake.set('takeFromQueue', async () => ({ ok: true, heldId: 'h9' }))
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/upcoming/q:2/reopen')).body, { chat: view('s2'), parkedRef: 'h9', content: '' })
  r.fake.set('takeFromQueue', async () => ({ ok: true, heldId: 'h9', text: 'words' }))
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/upcoming/q_3/reopen')).body, { chat: view('s2'), parkedRef: 'h9', content: 'words' })
  assert.deepEqual(r.fake.of('takeFromQueue'), [['s2', 'q:1', 'remove'], ['s2', 'q:2', 'edit'], ['s2', 'q_3', 'edit']])
  const refusals: [{ ok: false; code: string; pending?: string }, unknown][] = [
    [{ ok: false, code: 'gone' }, { status: 404, code: 'no_queued', message: 'That message isn’t queued any more: Claude has it.' }],
    [{ ok: false, code: 'typing', pending: 'half a thou' }, { status: 409, code: 'unsent_text', message: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', unsentText: 'half a thou' }],
    [{ ok: false, code: 'typing' }, { status: 409, code: 'unsent_text', message: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.' }],
    [{ ok: false, code: 'waiting' }, { status: 409, code: 'dialog_open', message: 'Claude is showing something in the terminal (a question or a menu). Answer it first.' }],
    [{ ok: false, code: 'unreadable' }, { status: 409, code: 'upcoming_unreadable', message: 'Claude Code’s queue holds a message whose words it didn’t log, so it can’t be taken apart here. Open the terminal to change it.' }],
    [{ ok: false, code: 'no_terminal' }, { status: 409, code: 'tty_missing', message: 'This session isn’t running in a shared terminal.' }],
    [{ ok: false, code: 'weird' }, { status: 409, code: 'tty_occupied', message: 'The terminal didn’t answer. Try again in a moment.' }],
  ]
  for (const [answer, want] of refusals) {
    r.fake.set('takeFromQueue', async () => answer)
    assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/upcoming/q1')), want, answer.code)
  }
  assert.deepEqual(r.fake.of('tooLate'), [['s2']])
  assert.deepEqual(err(await r.ask('GET', '/api/chats/s1/upcoming/q1')), UNKNOWN)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/upcoming/q1/reopen')), UNKNOWN)
  assert.deepEqual(err(await r.ask('DELETE', '/api/chats/s1/upcoming/q.1')), UNKNOWN)
})
