/** Change 6: the dictation marker's key, `via` → `inputMethod`, on the new-session and say bodies. */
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

const who = { deviceId: 'dev1', admin: false }

test('change 6: POST /api/chats and PUT /api/chats/{id}/say pass inputMethod to noteInbound; a body sending only via passes undefined', async () => {
  st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')

  // The new-session route: the value passed as it came (not this piece's business), then `via` alone.
  assert.equal((await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects, inputMethod: 'dictation' })).status, 200)
  assert.equal((await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects, inputMethod: 'voice' })).status, 200)
  assert.equal((await door.send('POST', '/api/chats', { prompt: 'x', workspacePath: st.projects, via: 'dictation' })).status, 200)
  const nw = st.called('noteInbound')
  assert.equal(nw.length, 3)
  assert.deepEqual(nw[0], [who, 'dictation'])
  assert.deepEqual(nw[1], [who, 'voice'])
  assert.deepEqual(nw[2], [who, undefined])

  // The say route: the same.
  st.calls.length = 0
  assert.equal((await door.send('PUT', '/api/chats/s1/say', { content: 'one', inputMethod: 'dictation' })).status, 200)
  assert.equal((await door.send('PUT', '/api/chats/s1/say', { content: 'two', via: 'dictation' })).status, 200)
  const ns = st.called('noteInbound')
  assert.equal(ns.length, 2)
  assert.deepEqual(ns[0], [who, 'dictation'])
  assert.deepEqual(ns[1], [who, undefined])
  assert.deepEqual(st.called('typeInto').map((a) => a[1]), ['one', 'two'])

  // The proceed route notes nothing, as before, whichever key is sent.
  st.calls.length = 0
  assert.equal((await door.send('PATCH', '/api/chats/s1/proceed', { inputMethod: 'dictation' })).status, 200)
  assert.equal(st.called('noteInbound').length, 0)
})
