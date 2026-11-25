/** Change 5: the last `obstacle` word, `needs_answer` → `permit_open`. */
import { test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openSending, type Sending } from '../../src/http/send.ts'
import { makeStand, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => { st = makeStand(); sx = openSending(st.host, noSleep); door = await openDoor(sx.routes) })
afterEach(async () => { await door.close(); st.cleanup() })

test('change 5: a model change and an effort change held back by an open question are refused occupied with obstacle permit_open', async () => {
  st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
  for (const [path, body, kind] of [['llm', { llm: 'opus' }, 'model'], ['depth', { depth: 'high' }, 'effort']] as const) {
    const r = await door.send('POST', `/api/chats/s1/${path}`, body)
    assert.deepEqual(r, { status: 409, body: { refusal: { cause: 'occupied', sentence: `Claude is waiting for your answer. Answer it first, then change the ${kind}.`, obstacle: 'permit_open' } } })
    assert.equal('reason' in r.body.refusal, false)
  }
  assert.equal(st.called('typeAsking').length, 0)
  assert.equal(st.called('saveManaged').length, 0)
  assert.equal(st.called('noteEffortSet').length, 0)
})
