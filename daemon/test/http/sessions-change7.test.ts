// Change 7: one refusal says "ended", not "stopped".
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

test('change 7: ending a session that is neither a claude agents job nor Codex is 409 not_job_mode, saying “ended”', async () => {
  r.fake.addSession({ ref: 's1' })
  const res = await r.ask('POST', '/api/chats/s1/end')
  assert.deepEqual(err(res), {
    status: 409, code: 'not_job_mode', message: 'Only a session in claude agents can be ended or restarted here.',
  })
  assert.deepEqual(r.fake.of('interruptCodex'), [])
  assert.deepEqual(r.fake.of('agentJobCommand'), [])
})
