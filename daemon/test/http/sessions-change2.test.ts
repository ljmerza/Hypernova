// Change 2: the names the table gained (the dialog body's page/shift, the show-window answer, the chat verdict).
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

test('change 2: the dialog body reads page and shift (not step and move); the pick to answerMenu is as before', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('termOf', () => 't1')
  const ok = await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', selection: 1, shift: 1, page: 3 } })
  assert.deepEqual(ok.body, { success: true })
  assert.deepEqual(r.fake.of('answerMenu'), [['t1', 'm1', { choice: 1, alt: false, cancel: false, move: 1, step: 3 }]])
  // the new names are the ones checked
  const badStep = { status: 400, code: 'step_mismatch', message: 'move is -1 or 1; step is a tab’s number from 0.' }
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { shift: 2 } })), badStep)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/dialog', { body: { page: 99 } })), badStep)
  // the old names are no longer read: neither checked nor handed on
  const old = await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm2', move: 9, step: 99 } })
  assert.deepEqual(old.body, { success: true })
  assert.deepEqual(r.fake.of('answerMenu')[1], ['t1', 'm2', { alt: false, cancel: false }])
})

test('change 2: the show-window answer gives program and beforehand (not app and already)', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('termOf', () => 't1')
  r.fake.set('openOnComputer', async () => ({ ok: true, app: 'Terminal', already: false }))
  const res = await r.ask('POST', '/api/chats/s1/show-window')
  assert.equal(res.status, 200)
  assert.deepEqual(res.body, { ok: true, program: 'Terminal', beforehand: false })
  assert.equal('app' in res.body, false)
  assert.equal('already' in res.body, false)
  // a host already speaking the new names passes through as it is
  r.fake.set('openOnComputer', async () => ({ program: 'iTerm', beforehand: true }))
  assert.deepEqual((await r.ask('POST', '/api/chats/s1/show-window')).body, { program: 'iTerm', beforehand: true })
  assert.deepEqual(r.fake.of('openOnComputer'), [['t1'], ['t1']])
})

test('change 2: the verdict chat is read where session was, and handed to the host as chat', async () => {
  const res = await r.ask('POST', '/api/permits/a1', { body: { verdict: 'chat', sentence: 'm' }, as: 'phone1' })
  assert.equal(res.status, 200)
  assert.deepEqual(res.body, { success: true })
  assert.deepEqual(r.fake.of('answerApproval'), [['a1', { verdict: 'chat', sentence: 'm', responses: undefined }, 'phone']])
  assert.equal(r.fake.of('noteDecision').length, 1)
  // the old word is refused and answers nothing
  assert.deepEqual(err(await r.ask('POST', '/api/permits/a2', { body: { verdict: 'session' }, as: 'phone1' })),
    { status: 400, code: 'verdict_wrong', message: 'Answer with grant, refuse, remember or chat.' })
  assert.equal(r.fake.of('answerApproval').length, 1)
  assert.equal(r.fake.of('noteDecision').length, 1)
})
