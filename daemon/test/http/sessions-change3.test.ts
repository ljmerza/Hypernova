// Change 3: the words left typed in a busy terminal are answered as `unsentText` (was `pending`).
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

test('change 3: the unsent_text refusal answers unsentText and no pending, through the front door', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('takeFromQueue', async () => ({ ok: false, code: 'typing', pending: 'half a thou' }))
  for (const [method, path] of [['DELETE', '/api/chats/s1/upcoming/q1'], ['POST', '/api/chats/s1/upcoming/q1/reopen']] as const) {
    const res = await r.ask(method, path)
    assert.equal(res.status, 409)
    assert.deepEqual(res.body, {
      refusal: {
        cause: 'unsent_text',
        sentence: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.',
        unsentText: 'half a thou',
      },
    })
    assert.equal('pending' in res.body.refusal, false)
  }
  // with no words from the host, neither field is there
  r.fake.set('takeFromQueue', async () => ({ ok: false, code: 'typing' }))
  const bare = await r.ask('DELETE', '/api/chats/s1/upcoming/q1')
  assert.equal(bare.status, 409)
  assert.deepEqual(Object.keys(bare.body.refusal).sort(), ['cause', 'sentence'])
})
