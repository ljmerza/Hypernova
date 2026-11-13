// Scheduled messages (/v2/deferred), end to end.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, StoreError, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const UNKNOWN = { status: 404, code: 'not_found', message: 'Unknown endpoint.' }
const NOT_WAITING = { status: 404, code: 'not_found', message: 'That message isn’t waiting any more.' }

test('GET lists (by session) with paused; POST paused', async () => {
  await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: 'a', when: 'idle' } })
  await r.ask('POST', '/v2/deferred', { body: { sessionId: 's2', text: 'b', when: 'idle' } })
  const all = await r.ask('GET', '/v2/deferred')
  assert.equal(all.body.items.length, 2)
  assert.equal(all.body.paused, false)
  assert.deepEqual(all.body.items[0], { id: 'd1', sessionId: 's1', text: 'a', when: 'idle', files: [] })
  const one = await r.ask('GET', '/v2/deferred?session=s2')
  assert.deepEqual(one.body.items.map((i: any) => i.id), ['d2'])
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred/paused', { body: { paused: 'yes' } })), { status: 400, code: 'bad_value', message: 'Say paused: true or false.' })
  assert.deepEqual((await r.ask('POST', '/v2/deferred/paused', { body: { paused: true } })).body, { paused: true })
})

test('POST: bad_session without a newSession; text as it is without files', async () => {
  const bad = { status: 400, code: 'bad_session', message: 'Name the session it’s for.' }
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred', { body: { text: 'a' } })), bad)
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred', { body: { sessionId: '', text: 'a' } })), bad)
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred', { body: { sessionId: 5, text: 'a' } })), bad)
  const ok = await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: '  as is  ', when: { idle: true } } })
  assert.deepEqual(ok.body, { item: { id: 'd1', sessionId: 's1', text: '  as is  ', when: { idle: true }, files: [] } })
  const fresh = await r.ask('POST', '/v2/deferred', { body: { newSession: { cwd: '/w' }, text: 'go', when: 'now' } })
  assert.deepEqual(fresh.body.item, { id: 'd2', newSession: { checked: { cwd: '/w' } }, text: 'go', when: 'now', files: [] })
})

test('POST with files: withAttachments of the trimmed text, "" when missing; a non-string text goes as it is', async () => {
  r.fake.set('attachedFiles', () => ['/f/a'])
  await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', when: 'idle' } })
  assert.deepEqual(r.fake.of('withAttachments'), [['', ['/f/a']]])
  // a text that isn't a string isn't combined: the store refuses it with its own code
  const res = await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: 42, when: 'idle' } })
  assert.deepEqual(err(res), { status: 400, code: 'bad_text', message: 'Write the message: 1 to 100,000 characters.' })
  assert.equal(r.fake.of('withAttachments').length, 1)
})

test('PUT: the item must exist; files with the ones it had; a new text; when; newSession', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/v2/deferred/d9', { body: { text: 'x' } })), NOT_WAITING)
  await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: 'a', when: 'idle' } })
  r.fake.set('deferredView', item => ({ ...item, files: [{ path: '/had/one' }] }))
  r.fake.set('attachedFiles', () => ['/had/one'])
  const res = await r.ask('PUT', '/v2/deferred/d1', { body: { attachments: [], when: 'later' } })
  assert.deepEqual(r.fake.of('attachedFiles')[1]![1], ['/had/one'])
  assert.deepEqual(r.fake.of('editedText')[0]!.slice(1), [undefined, ['/had/one']])
  assert.deepEqual(res.body.item.text, { files: ['/had/one'] })
  assert.equal(res.body.item.when, 'later')
  await r.ask('PUT', '/v2/deferred/d1', { body: { text: 'b' } })
  assert.deepEqual(r.fake.of('editedText')[1]!.slice(1), ['b', undefined])
  // nothing given: no new text, no when
  await r.ask('PUT', '/v2/deferred/d1', { body: {} })
  assert.equal(r.fake.of('editedText').length, 2)
  assert.equal(r.fake.of('attachedFiles').length, 2)
})

test('DELETE, retry, send-now', async () => {
  await r.ask('POST', '/v2/deferred', { body: { sessionId: 's1', text: 'a', when: 'idle' } })
  assert.deepEqual((await r.ask('POST', '/v2/deferred/d1/retry')).body.item.id, 'd1')
  assert.deepEqual((await r.ask('POST', '/v2/deferred/d1/send-now')).body.item.id, 'd1')
  assert.deepEqual((await r.ask('DELETE', '/v2/deferred/d1')).body, { ok: true })
  assert.deepEqual(err(await r.ask('DELETE', '/v2/deferred/d1')), NOT_WAITING)
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred/d1/retry')), NOT_WAITING)
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred/d1/send-now')), NOT_WAITING)
})

test('the store’s refusals by code, any other with its own words; other errors pass through', async () => {
  const table: [string, number, string][] = [
    ['bad_target', 400, 'Name the session it’s for, or a folder to start one in.'],
    ['bad_text', 400, 'Write the message: 1 to 100,000 characters.'],
    ['bad_when', 400, 'That isn’t a time or condition it can wait for.'],
    ['in_the_past', 400, 'That time has already passed.'],
    ['too_many', 409, 'Too many messages are waiting already. Cancel some first.'],
    ['in_flight', 409, 'That message is being sent right now.'],
    ['not_found', 404, 'That message isn’t waiting any more.'],
    ['odd_one', 400, 'store says odd'],
  ]
  for (const [code, status, message] of table) {
    r.fake.set('sendNow', () => { throw new StoreError(code, code === 'odd_one' ? 'store says odd' : 'internal words') })
    assert.deepEqual(err(await r.ask('POST', '/v2/deferred/d1/send-now')), { status, code, message })
  }
  r.fake.set('sendNow', () => { throw new HostRefusal(409, 'session_busy', 'The sending piece says no.', { why: 1 }) })
  assert.deepEqual(err(await r.ask('POST', '/v2/deferred/d1/send-now')), { status: 409, code: 'session_busy', message: 'The sending piece says no.', why: 1 })
})

test('every other /v2/deferred path or method is 404 Unknown endpoint', async () => {
  for (const [m, p] of [['DELETE', '/v2/deferred'], ['GET', '/v2/deferred/d1'], ['GET', '/v2/deferred/paused'], ['POST', '/v2/deferred/d1'], ['GET', '/v2/deferred/d1/retry'], ['POST', '/v2/deferred/d1/other'], ['POST', '/v2/deferred/a/b/c'], ['PUT', '/v2/deferred/'], ['POST', '/v2/deferred/x.y/retry']] as const) {
    assert.deepEqual(err(await r.ask(m, p)), UNKNOWN, `${m} ${p}`)
  }
  // a path merely starting with the word isn't this piece's (still the front door's 404)
  assert.deepEqual(err(await r.ask('GET', '/v2/deferredx')), UNKNOWN)
})
