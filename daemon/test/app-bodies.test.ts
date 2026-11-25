// The sending routes read what the app really sends (the wire rename, batch T2, 2026-11-24): the bodies and
// refusal fields below are word for word what the app's HubChat.kt and HubCalls.kt build and read, so a rename
// on one side alone fails here. Through the sending piece (http/send.ts) and its stand-in host, over loopback.
import { test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openSending, type Sending } from '../src/http/send.ts'
import { makeStand, noSleep, type Stand } from './http/send-host.ts'
import { openDoor, type Door } from './http/send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => {
  st = makeStand()
  sx = openSending(st.host, noSleep)
  door = await openDoor(sx.routes)
})
afterEach(async () => {
  await door.close()
  st.cleanup()
})

/** A session at rest in a terminal the server holds. */
function atRest(id: string): void {
  st.addSession({ ref: id })
  st.terms.set(id, `t-${id}`)
}

test('say, as the app sends it from the box (HubChat.kt): its words and its send reference reach the terminal', async () => {
  atRest('s1')
  const r = await door.send('POST', '/api/chats/s1/say', { content: '[Hypernova test] hello', sendRef: 'app-ref-1', park: true })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  const typed = st.called('typeInto')
  assert.equal(typed.length, 1, JSON.stringify(st.calls.map((c) => c.name)))
  assert.equal(typed[0]![1], '[Hypernova test] hello')
  assert.equal(typed[0]![3], 'app-ref-1')
})

test('say with files and overwrite, as the app sends a replacement: the uploads go with the words', async () => {
  atRest('s1')
  const file = st.attachment('pic.png')
  const r = await door.send('POST', '/api/chats/s1/say', { content: 'look at this', sendRef: 'app-ref-2', uploads: [file], overwrite: true })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  const typed = st.called('typeInto')
  assert.equal(typed.length, 1)
  assert.equal(typed[0]![1], `look at this\n[files: ${file}]`)
  assert.equal(typed[0]![2], true, 'overwrite')
  assert.equal(typed[0]![3], 'app-ref-2')
})

test('proceed after a limit, as the app sends it (HubCalls.kt): the limit’s own continue words', async () => {
  atRest('s1')
  const r = await door.send('POST', '/api/chats/s1/proceed', { cause: 'cap_hit' })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  assert.deepEqual(st.called('typeContinue'), [['continue please']])
  // A plain Continue (no body, as the app's other Continue sends it) is not the limit's.
  atRest('s2')
  assert.equal((await door.send('POST', '/api/chats/s2/proceed')).status, 200)
  assert.equal(st.called('typeContinue').length, 1)
})

test('a new chat in a new project, as the app sends it: the project is made with its name', async () => {
  const r = await door.send('POST', '/api/chats', { prompt: '[Hypernova test] first', askMode: 'default', createWorkspace: { handle: 'fresh-one', isRepo: true } })
  assert.equal(r.status, 200, JSON.stringify(r.body))
  assert.deepEqual(st.called('createProject'), [['fresh-one', true]])
})

test('unsent text in the terminal: the refusal carries the words where the app reads them (unsentText)', async () => {
  atRest('s1')
  st.host.typeInto = async () => ({ ok: false, reason: 'busy_input', text: 'half typed' })
  const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', sendRef: 'app-ref-3', park: true })
  assert.equal(r.status, 409)
  assert.equal(r.body.refusal.cause, 'unsent_text')
  assert.equal(r.body.refusal.unsentText, 'half typed')
  assert.equal('pending' in r.body.refusal, false)
})

test('a model change a busy terminal holds back: occupied, with what holds it and the unsent words, in the wire’s names', async () => {
  atRest('s1')
  st.host.typeAsking = async () => ({ typed: { ok: false, reason: 'busy_input', text: 'abc' }, asked: null })
  const r = await door.send('POST', '/api/chats/s1/llm', { llm: 'opus' })
  assert.equal(r.status, 409)
  assert.equal(r.body.refusal.cause, 'occupied')
  assert.equal(r.body.refusal.obstacle, 'unsent_text')
  assert.equal(r.body.refusal.unsentText, 'abc')
  assert.equal('reason' in r.body.refusal, false)
  assert.equal('pending' in r.body.refusal, false)
})
