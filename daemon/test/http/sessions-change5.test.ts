// Change 5: the last words in the original's names, and a broke session at rest.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, rig, StoreError, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const view = (id: string) => ({ view: id, heading: null, askMode: null })
const MID_ROUND = { status: 409, code: 'mid_round', message: 'It’s still at work. Remove it once it has finished.' }

test('change 5: a broke session’s relaunch and reboot are taken; a busy one is still refused mid_round', async () => {
  // not a job: reboot goes to restartShared
  r.fake.addSession({ ref: 's1', condition: 'broke', pid: 3 })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/reboot')).body, { chat: view('s1') })
  assert.deepEqual(r.fake.of('restartShared'), [['s1']])
  // a job: relaunch and reboot respawn it
  r.fake.set('claudeAgentsOn', () => true)
  r.fake.set('agentJobOf', () => 'job1')
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/relaunch')).body, { chat: view('s1') })
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/reboot')).body, { chat: view('s1') })
  assert.deepEqual(r.fake.of('agentJobCommand'), [['respawn', 'job1'], ['respawn', 'job1']])
  // the at-rest check (removing it from the home list) takes broke as at rest
  r.fake.set('claudeAgentsOn', () => false)
  const removed = await r.ask('DELETE', '/api/chats/s1')
  assert.deepEqual(removed.body, { success: true, chat: view('s1') })
  assert.deepEqual(r.fake.of('removeFromHome'), [['s1', 3, false]])
  // a busy one, and the old word error (now unknown), are still refused mid_round
  for (const condition of ['busy', 'error']) {
    r.fake.addSession({ ref: `x-${condition}`, condition })
    assert.deepEqual(err(await r.ask('DELETE', `/api/chats/x-${condition}`)), MID_ROUND)
  }
  assert.equal(r.fake.of('removeFromHome').length, 1)
})

test('change 5: each renamed refusal code', async () => {
  // a scheduled message's store refusal bad_target → destination_wrong
  r.fake.set('sendNow', () => { throw new StoreError('bad_target', 'internal words') })
  assert.deepEqual(err(await r.ask('POST', '/api/later/d1/deliver-now')),
    { status: 400, code: 'destination_wrong', message: 'Name the session it’s for, or a folder to start one in.' })

  // mode_unavailable → ask_mode_not_offered (bypass not offered; a mode it doesn't have)
  r.fake.addSession({ ref: 's1', canSkipAsking: false })
  r.fake.set('termOf', () => 't1')
  const bypass = await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'bypassPermissions' } })
  assert.deepEqual(bypass.body, { refusal: { cause: 'ask_mode_not_offered', sentence: 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.' } })
  assert.equal(bypass.status, 409)
  r.fake.set('switchTermMode', async () => ({ ok: false, reason: 'unavailable' }))
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'auto' } })),
    { status: 409, code: 'ask_mode_not_offered', message: 'This session can’t switch to that mode.' })

  // terminal_mode → runs_in_tty
  r.fake.set('termOf', () => null)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/ask-mode', { body: { askMode: 'plan' } })),
    { status: 409, code: 'runs_in_tty', message: 'Change the mode in the terminal: Shift+Tab cycles through them.' })
  assert.deepEqual(r.fake.of('log'), [
    ['mode change refused', 's1', 'bypassPermissions', 'ask_mode_not_offered'],
    ['mode change refused', 's1', 'auto', 'ask_mode_not_offered'],
    ['mode change refused', 's1', 'plan', 'runs_in_tty'],
  ])

  // window_size_wrong → carry_over_wrong
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body: { toward: 'codex', carryOver: 'some' } })),
    { status: 400, code: 'carry_over_wrong', message: 'Carry over the latest messages, the whole conversation or nothing.' })
})

test('change 5: a Codex rename answers persisted (was kept)', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  r.fake.set('renameCodex', async () => true)
  const res = await r.ask('POST', '/api/chats/cx/retitle', { body: { handle: 'Codex one' } })
  assert.equal(res.status, 200)
  assert.deepEqual(res.body, { chat: view('cx'), persisted: true })
  assert.equal('kept' in res.body, false)
})

test('change 5: grant reaches the host as allow; allow is refused verdict_wrong', async () => {
  const res = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'grant', sentence: 'm' }, as: 'phone1' })
  assert.equal(res.status, 200)
  assert.deepEqual(res.body, { success: true })
  assert.deepEqual(r.fake.of('answerApproval'), [['a1', { verdict: 'allow', sentence: 'm', responses: undefined }, 'phone']])
  assert.equal(r.fake.of('noteDecision').length, 1)
  const old = await r.ask('POST', '/api/permits/a2', { body: { verdict: 'allow' }, as: 'phone1' })
  assert.equal(old.status, 400)
  assert.deepEqual(old.body, { refusal: { cause: 'verdict_wrong', sentence: 'Answer with grant, refuse, remember or chat.' } })
  assert.equal(r.fake.of('answerApproval').length, 1)
  assert.equal(r.fake.of('noteDecision').length, 1)
})

test('change 5: each carryOver word reaches the host as its old word; missing (or only windowTokens) is recent; others are carry_over_wrong', async () => {
  const ask = (body: unknown) => r.ask('POST', '/api/chats/s1/move-engine/dry-run', { body })
  for (const [word, old] of [['latest', 'recent'], ['whole', 'all'], ['nothing', 'none']]) {
    assert.deepEqual((await ask({ toward: 'codex', carryOver: word })).body, { to: 'codex', context: old })
  }
  assert.deepEqual((await ask({ toward: 'claude' })).body, { to: 'claude', context: 'recent' })
  assert.deepEqual((await ask({ toward: 'claude', windowTokens: 'all' })).body, { to: 'claude', context: 'recent' })
  assert.deepEqual((await ask({ toward: 'claude', windowTokens: 'bogus' })).body, { to: 'claude', context: 'recent' })
  assert.deepEqual(r.fake.of('previewSwitch'), [
    ['s1', 'codex', 'recent'], ['s1', 'codex', 'all'], ['s1', 'codex', 'none'],
    ['s1', 'claude', 'recent'], ['s1', 'claude', 'recent'], ['s1', 'claude', 'recent'],
  ])
  const wrong = { status: 400, code: 'carry_over_wrong', message: 'Carry over the latest messages, the whole conversation or nothing.' }
  for (const carryOver of ['recent', 'all', 'none', 'LATEST', '', null, 1]) {
    assert.deepEqual(err(await ask({ toward: 'codex', carryOver })), wrong)
  }
  assert.equal(r.fake.of('previewSwitch').length, 6)
})

test('change 5: resting and cap_hit reach the store as idle and limit; idle or limit from a phone are refused', async () => {
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'a', schedule: { category: 'resting' } } })
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'b', schedule: { category: 'cap_hit' } } })
  assert.deepEqual(r.fake.host.deferred().list().map(i => i['when']), [{ kind: 'idle' }, { kind: 'limit' }])
  // an edit too
  assert.equal((await r.ask('PUT', '/api/later/d1', { body: { schedule: { category: 'cap_hit' } } })).status, 200)
  assert.deepEqual(r.fake.host.deferred().list().map(i => i['when']), [{ kind: 'limit' }, { kind: 'limit' }])

  const refused = { status: 400, code: 'bad_when', message: 'That isn’t a time or condition it can wait for.' }
  for (const category of ['idle', 'limit']) {
    assert.deepEqual(err(await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'c', schedule: { category } } })), refused)
    assert.deepEqual(err(await r.ask('PUT', '/api/later/d2', { body: { schedule: { category } } })), refused)
  }
  assert.equal(r.fake.host.deferred().list().length, 2)
  assert.deepEqual(r.fake.host.deferred().list().map(i => i['when']), [{ kind: 'limit' }, { kind: 'limit' }])
})
