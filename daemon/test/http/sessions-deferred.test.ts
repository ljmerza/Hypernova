// Scheduled messages (/api/later), end to end. Bodies come in the wire's names; the store gets its own.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, StoreError, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

const UNKNOWN = { status: 404, code: 'nothing_there', message: 'Unknown endpoint.' }
const NOT_WAITING = { status: 404, code: 'nothing_there', message: 'That message isn’t waiting any more.' }

test('GET lists (by chat) with onHold; POST hold-all', async () => {
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'a', schedule: 'idle' } })
  await r.ask('POST', '/api/later', { body: { chatRef: 's2', content: 'b', schedule: 'idle' } })
  const all = await r.ask('GET', '/api/later')
  assert.equal(all.body.scheduled.length, 2)
  assert.equal(all.body.onHold, false)
  assert.deepEqual(Object.keys(all.body).sort(), ['onHold', 'scheduled'])
  assert.deepEqual(all.body.scheduled[0], { ref: 'd1', chatRef: 's1', startChat: null, content: 'a', schedule: 'idle', documents: [] })
  const one = await r.ask('GET', '/api/later?chat=s2')
  assert.deepEqual(one.body.scheduled.map((i: any) => i.ref), ['d2'])
  // the old query name isn't read
  assert.equal((await r.ask('GET', '/api/later?session=s2')).body.scheduled.length, 2)
  const badValue = { status: 400, code: 'setting_wrong', message: 'Say paused: true or false.' }
  assert.deepEqual(err(await r.ask('POST', '/api/later/hold-all', { body: { onHold: 'yes' } })), badValue)
  assert.deepEqual(err(await r.ask('POST', '/api/later/hold-all', { body: { paused: true } })), badValue)
  assert.deepEqual((await r.ask('POST', '/api/later/hold-all', { body: { onHold: true } })).body, { onHold: true })
})

test('POST: chat_unusable without a startChat; content as it is without files', async () => {
  const bad = { status: 400, code: 'chat_unusable', message: 'Name the session it’s for.' }
  assert.deepEqual(err(await r.ask('POST', '/api/later', { body: { content: 'a' } })), bad)
  assert.deepEqual(err(await r.ask('POST', '/api/later', { body: { chatRef: '', content: 'a' } })), bad)
  assert.deepEqual(err(await r.ask('POST', '/api/later', { body: { chatRef: 5, content: 'a' } })), bad)
  assert.deepEqual(err(await r.ask('POST', '/api/later', { body: { sessionId: 's1', content: 'a' } })), bad)
  const ok = await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: '  as is  ', schedule: { category: 'resting' } } })
  assert.deepEqual(ok.body, { planned: { ref: 'd1', chatRef: 's1', startChat: null, content: '  as is  ', schedule: { kind: 'idle' }, documents: [] } })
  const fresh = await r.ask('POST', '/api/later', { body: { startChat: { directory: '/w' }, content: 'go', schedule: 'now' } })
  assert.deepEqual(fresh.body.planned, { ref: 'd2', chatRef: null, startChat: { checked: { folder: '/w' } }, content: 'go', schedule: 'now', documents: [] })
})

test('POST with files: withAttachments of the trimmed content, "" when missing; a non-string content goes as it is', async () => {
  r.fake.set('attachedFiles', () => ['/f/a'])
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', schedule: 'idle' } })
  assert.deepEqual(r.fake.of('withAttachments'), [['', ['/f/a']]])
  // content that isn't a string isn't combined: the store refuses it with its own code, answered under the new one
  const res = await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 42, schedule: 'idle' } })
  assert.deepEqual(err(res), { status: 400, code: 'words_wrong', message: 'Write the message: 1 to 100,000 characters.' })
  assert.equal(r.fake.of('withAttachments').length, 1)
})

test('PUT: the item must exist; files with the ones it had; new content; schedule; startChat', async () => {
  assert.deepEqual(err(await r.ask('PUT', '/api/later/d9', { body: { content: 'x' } })), NOT_WAITING)
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'a', schedule: 'idle' } })
  r.fake.set('deferredView', item => ({ ref: item.id, content: item['text'], schedule: item['when'], documents: [{ location: '/had/one' }] }))
  r.fake.set('attachedFiles', () => ['/had/one'])
  const res = await r.ask('PUT', '/api/later/d1', { body: { uploads: [], schedule: { category: 'once', moment: 5 } } })
  assert.deepEqual(r.fake.of('attachedFiles')[1]![1], ['/had/one'])
  assert.deepEqual(r.fake.of('editedText')[0]!.slice(1), [undefined, ['/had/one']])
  assert.deepEqual(res.body.planned.content, { files: ['/had/one'] })
  assert.deepEqual(res.body.planned.schedule, { kind: 'at', at: 5 })
  await r.ask('PUT', '/api/later/d1', { body: { content: 'b' } })
  assert.deepEqual(r.fake.of('editedText')[1]!.slice(1), ['b', undefined])
  // nothing given in the wire's names (the old names aren't read): no new text, no when
  await r.ask('PUT', '/api/later/d1', { body: { text: 'old', when: 'old', attachments: [] } })
  assert.equal(r.fake.of('editedText').length, 2)
  assert.equal(r.fake.of('attachedFiles').length, 2)
  assert.deepEqual(r.fake.host.deferred().list()[0]!['when'], { kind: 'at', at: 5 })
})

test('DELETE, again, deliver-now', async () => {
  await r.ask('POST', '/api/later', { body: { chatRef: 's1', content: 'a', schedule: 'idle' } })
  assert.deepEqual((await r.ask('POST', '/api/later/d1/again')).body.planned.ref, 'd1')
  assert.deepEqual((await r.ask('POST', '/api/later/d1/deliver-now')).body.planned.ref, 'd1')
  assert.deepEqual((await r.ask('DELETE', '/api/later/d1')).body, { success: true })
  assert.deepEqual(err(await r.ask('DELETE', '/api/later/d1')), NOT_WAITING)
  assert.deepEqual(err(await r.ask('POST', '/api/later/d1/again')), NOT_WAITING)
  assert.deepEqual(err(await r.ask('POST', '/api/later/d1/deliver-now')), NOT_WAITING)
})

test('the store’s refusals by code under their new codes, any other with its own words; other errors pass through', async () => {
  const table: [string, number, string, string][] = [
    ['bad_target', 400, 'destination_wrong', 'Name the session it’s for, or a folder to start one in.'],
    ['bad_text', 400, 'words_wrong', 'Write the message: 1 to 100,000 characters.'],
    ['bad_when', 400, 'bad_when', 'That isn’t a time or condition it can wait for.'],
    ['in_the_past', 400, 'in_the_past', 'That time has already passed.'],
    ['too_many', 409, 'over_count', 'Too many messages are waiting already. Cancel some first.'],
    ['in_flight', 409, 'in_flight', 'That message is being sent right now.'],
    ['not_found', 404, 'nothing_there', 'That message isn’t waiting any more.'],
    ['odd_one', 400, 'odd_one', 'store says odd'],
  ]
  for (const [storeCode, status, code, message] of table) {
    r.fake.set('sendNow', () => { throw new StoreError(storeCode, storeCode === 'odd_one' ? 'store says odd' : 'internal words') })
    assert.deepEqual(err(await r.ask('POST', '/api/later/d1/deliver-now')), { status, code, message })
  }
  r.fake.set('sendNow', () => { throw new HostRefusal(409, 'session_busy', 'The sending piece says no.', { why: 1 }) })
  assert.deepEqual(err(await r.ask('POST', '/api/later/d1/deliver-now')), { status: 409, code: 'session_busy', message: 'The sending piece says no.', why: 1 })
})

test('every other /api/later path or method is 404 Unknown endpoint', async () => {
  for (const [m, p] of [['DELETE', '/api/later'], ['GET', '/api/later/d1'], ['GET', '/api/later/hold-all'], ['POST', '/api/later/paused'], ['POST', '/api/later/d1'], ['GET', '/api/later/d1/again'], ['POST', '/api/later/d1/retry'], ['POST', '/api/later/d1/send-now'], ['POST', '/api/later/a/b/c'], ['PUT', '/api/later/'], ['POST', '/api/later/x.y/again']] as const) {
    assert.deepEqual(err(await r.ask(m, p)), UNKNOWN, `${m} ${p}`)
  }
  // a path merely starting with the word isn't this piece's (still the front door's 404)
  assert.deepEqual(err(await r.ask('GET', '/api/laterx')), UNKNOWN)
})

test('change 1: a scheduled message in the new names reaches the store in its own names and words (an at one)', async () => {
  const body = { chatRef: 's1', content: 'Now run the tests.', schedule: { category: 'once', moment: 1800000000000 } }
  const res = await r.ask('POST', '/api/later', { body })
  assert.equal(res.status, 200)
  assert.deepEqual(r.fake.host.deferred().list(), [{ id: 'd1', sessionId: 's1', text: 'Now run the tests.', when: { kind: 'at', at: 1800000000000 } }])
  // the answer is what deferredView gave, as it gave it
  assert.equal(r.fake.of('deferredView').length, 1)
  assert.deepEqual(res.body, { planned: { ref: 'd1', chatRef: 's1', startChat: null, content: 'Now run the tests.', schedule: { kind: 'at', at: 1800000000000 }, documents: [] } })
})

test('change 1: a repeat one with a new chat reaches the store in its names, through checkScheduledStart; the answer is deferredView’s', async () => {
  const made = { ref: 'view-made', startChat: { directory: '/tmp/x' }, schedule: { category: 'weekly' }, documents: [] }
  r.fake.set('deferredView', () => made)
  r.fake.set('checkScheduledStart', ns => ns)
  const body = {
    startChat: { directory: '/tmp/hn/later-folder', engine: 'claude', askMode: 'plan', heading: 'Weekly report' },
    confirmRun: true,
    content: 'Write the report.',
    schedule: { category: 'weekly', weekPattern: [1, 2, 3, 4, 5], clock: '09:00' },
  }
  const res = await r.ask('POST', '/api/later', { body })
  assert.equal(res.status, 200)
  const newSession = { folder: '/tmp/hn/later-folder', agent: 'claude', permissionMode: 'plan', title: 'Weekly report' }
  assert.deepEqual(r.fake.of('checkScheduledStart'), [[newSession, true]])
  assert.deepEqual(r.fake.host.deferred().list(), [{
    id: 'd1',
    newSession,
    text: 'Write the report.',
    when: { kind: 'repeat', days: [1, 2, 3, 4, 5], time: '09:00' },
  }])
  assert.deepEqual(res.body, { planned: made })
})

test('change 1: a store refusal is answered with its new code in the new shape', async () => {
  r.fake.set('sendNow', () => { throw new StoreError('too_many', 'internal words') })
  const res = await r.ask('POST', '/api/later/d1/deliver-now')
  assert.equal(res.status, 409)
  assert.deepEqual(res.body, { refusal: { cause: 'over_count', sentence: 'Too many messages are waiting already. Cancel some first.' } })
  const gone = await r.ask('DELETE', '/api/later/nope')
  assert.equal(gone.status, 404)
  assert.deepEqual(gone.body, { refusal: { cause: 'nothing_there', sentence: 'That message isn’t waiting any more.' } })
})
