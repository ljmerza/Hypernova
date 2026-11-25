/** Change 7: the last keys in the original's names (batch wire-last): proceed's `sendRef`, `okToSwitch`, and `paid` gone. */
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

const continueWords = "I'm back. Please continue where you left off."

test('change 7: the proceed body names the send `sendRef`; `clientId` alone is ignored', async () => {
  st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
  assert.equal((await door.send('PATCH', '/api/chats/s1/proceed', { sendRef: 'go-1' })).status, 200)
  assert.equal((await door.send('PATCH', '/api/chats/s1/proceed', { sendRef: 'go-1' })).status, 200)
  assert.deepEqual(st.called('typeInto'), [['t1', continueWords, false, 'go-1']], 'the same sendRef is one send, carried to the terminal')

  st.calls.length = 0
  assert.equal((await door.send('PATCH', '/api/chats/s1/proceed', { clientId: 'old-1' })).status, 200)
  assert.equal((await door.send('PATCH', '/api/chats/s1/proceed', { clientId: 'old-1' })).status, 200)
  assert.deepEqual(st.called('typeInto'), [['t1', continueWords, false, undefined], ['t1', continueWords, false, undefined]], 'clientId is not read')
})

for (const [kind, path, body] of [['model', 'llm', { llm: 'opus' }], ['effort', 'depth', { depth: 'high' }]] as const) {
  test(`change 7: the ${kind} body says yes to Claude Code's question with \`okToSwitch\`; \`confirmSwitch\` alone is ignored`, async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const command = kind === 'model' ? '/model opus' : '/effort high'
    assert.equal((await door.send('POST', `/api/chats/s1/${path}`, { ...body, okToSwitch: true })).status, 200)
    assert.equal((await door.send('POST', `/api/chats/s1/${path}`, { ...body, confirmSwitch: true })).status, 200)
    assert.deepEqual(st.called('typeAsking'), [['t1', kind, command, true], ['t1', kind, command, false]])
    // Through the code-level API too, for the model.
    if (kind === 'model') {
      st.calls.length = 0
      await sx.setSessionModel('s1', { llm: 'opus', okToSwitch: true })
      await sx.setSessionModel('s1', { llm: 'opus', confirmSwitch: true })
      assert.deepEqual(st.called('typeAsking'), [['t1', 'model', command, true], ['t1', 'model', command, false]])
    }
  })
}

test('change 7: a paid model takes `okToPay` only; `paid: true` alone is refused as saying nothing', async () => {
  st.addSession({ ref: 's1', condition: 'over', backendRef: 'or' })
  const refusal = { status: 409, body: { refusal: { cause: 'paid_needs_ok', sentence: 'This session runs on OpenRouter, which costs money. Confirm to switch its model.' } } }
  assert.deepEqual(await door.send('POST', '/api/chats/s1/llm', { llm: 'paid-one', paid: true }), refusal)
  assert.deepEqual(await door.send('POST', '/api/chats/s1/llm', { llm: 'paid-one' }), refusal)
  assert.equal(st.called('upsertSession').length, 0, 'nothing recorded')
  const r = await door.send('POST', '/api/chats/s1/llm', { llm: 'paid-one', okToPay: true })
  assert.equal(r.status, 200)
  assert.equal(r.body.llm, 'paid/one')
})
