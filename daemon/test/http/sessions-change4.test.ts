// Change 4: the dialog body's showing is `appearTime` (was `shownAt`).
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

test('change 4: the dialog body from a notification is checked by appearTime; another showing is dialog_closed, its own goes through', async () => {
  r.fake.addSession({ ref: 's1', dialog: { ref: 'm1', appearTime: 1764075000000 } })
  r.fake.set('termOf', () => 't1')

  // exactly the body an app sends from a notification, for another showing
  const stale = await r.ask('POST', '/api/chats/s1/dialog', {
    body: { dialogRef: 'm1', selection: 0, alternate: false, appearTime: 1764074000000 },
  })
  assert.equal(stale.status, 409)
  assert.deepEqual(stale.body, { refusal: { cause: 'dialog_closed', sentence: 'That menu isn’t in the terminal any more.' } })
  assert.equal(r.fake.of('answerMenu').length, 0)

  // the same body with the dialog's own appearTime goes through
  const ok = await r.ask('POST', '/api/chats/s1/dialog', {
    body: { dialogRef: 'm1', selection: 0, alternate: false, appearTime: 1764075000000 },
  })
  assert.equal(ok.status, 200)
  assert.deepEqual(ok.body, { success: true })
  assert.deepEqual(r.fake.of('answerMenu'), [['t1', 'm1', { choice: 0, alt: false, cancel: false }]])
})

test('change 4: shownAt is no longer read; it is ignored like any unknown key', async () => {
  r.fake.addSession({ ref: 's1', dialog: { ref: 'm1', appearTime: 100 } })
  r.fake.set('termOf', () => 't1')
  const ok = await r.ask('POST', '/api/chats/s1/dialog', { body: { dialogRef: 'm1', selection: 0, shownAt: 99 } })
  assert.equal(ok.status, 200)
  assert.deepEqual(r.fake.of('answerMenu'), [['t1', 'm1', { choice: 0, alt: false, cancel: false }]])
})
