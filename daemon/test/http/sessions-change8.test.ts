// Change 8: a rename waits for the open question instead of being refused.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, HostRefusal, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

/** A Claude Code session open in a terminal the server holds. */
const openSession = () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('termOf', () => 't1')
}

test('change 8: an approval open (renameWaits true): 200 pending, held, nothing typed, no heading, no renamed', async () => {
  openSession()
  r.fake.set('renameWaits', () => true)
  const res = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: '  New   name ' } })
  assert.equal(res.status, 200)
  // The view is read after holdRename, so it shows the waiting name.
  assert.deepEqual(res.body, { chat: { view: 's1', heading: null, askMode: null, waitingName: 'New name' }, pending: true })
  assert.deepEqual(r.fake.of('renameWaits'), [['s1']])
  assert.deepEqual(r.fake.of('holdRename'), [['s1', 'New name']])
  assert.deepEqual(r.fake.of('promptSession'), [])
  assert.deepEqual(r.fake.of('renamed'), [])
  assert.deepEqual(r.fake.of('upsertSession'), [])
  assert.equal(r.fake.sessions.get('s1')!['heading'], undefined)
})

test('change 8: the prompt free: typed as before, renamed called, no holdRename, no pending key', async () => {
  openSession()
  const res = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'Fresh' } })
  assert.equal(res.status, 200)
  assert.deepEqual(res.body, { chat: { view: 's1', heading: 'Fresh', askMode: null } })
  assert.equal('pending' in res.body, false)
  assert.deepEqual(r.fake.of('promptSession'), [['s1', '/rename Fresh', { noFork: true }]])
  assert.deepEqual(r.fake.of('renamed'), [['s1', 'Fresh']])
  assert.deepEqual(r.fake.of('holdRename'), [])
  assert.deepEqual(r.fake.of('upsertSession'), [])
  // renameWaits was asked before anything was typed.
  const names = r.fake.calls.map(c => c.name)
  assert.ok(names.indexOf('renameWaits') < names.indexOf('promptSession'))
})

for (const code of ['permit_open', 'dialog_open']) {
  test(`change 8: typing refused with ${code}: 200 pending and held`, async () => {
    openSession()
    r.fake.set('promptSession', async () => { throw new HostRefusal(409, code, 'Claude is waiting for your answer above. Answer it first.') })
    const res = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'Later' } })
    assert.equal(res.status, 200)
    assert.deepEqual(res.body, { chat: { view: 's1', heading: null, askMode: null, waitingName: 'Later' }, pending: true })
    assert.deepEqual(r.fake.of('promptSession'), [['s1', '/rename Later', { noFork: true }]])
    assert.deepEqual(r.fake.of('holdRename'), [['s1', 'Later']])
    assert.deepEqual(r.fake.of('renamed'), [])
  })
}

test('change 8: typing refused with another code passes through; nothing held', async () => {
  openSession()
  r.fake.set('promptSession', async () => { throw new HostRefusal(409, 'tty_missing', 'No terminal.', { extraKey: 1 }) })
  const res = await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'Nope' } })
  assert.deepEqual(err(res), { status: 409, code: 'tty_missing', message: 'No terminal.', extraKey: 1 })
  assert.deepEqual(r.fake.of('holdRename'), [])
  assert.deepEqual(r.fake.of('renamed'), [])
})

test('change 8: the checks before it are unchanged, with renameWaits true; nothing held', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('renameWaits', () => true)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: '  ' } })),
    { status: 400, code: 'handle_wrong', message: 'Give it a name.' })
  // An ended session: no job, no terminal, not open elsewhere.
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'x' } })),
    { status: 409, code: 'not_open', message: 'Only an open session can be renamed.' })
  r.fake.set('isSdk', () => true)
  assert.deepEqual(err(await r.ask('POST', '/api/chats/s1/retitle', { body: { handle: 'x' } })),
    { status: 409, code: 'tty_missing', message: 'Only a session in a terminal can be renamed.' })
  assert.deepEqual(r.fake.of('holdRename'), [])
  assert.deepEqual(r.fake.of('promptSession'), [])
})

test('change 8: Codex unchanged: no renameWaits or holdRename asked', async () => {
  r.fake.addSession({ ref: 'cx', backendRef: 'codex' })
  r.fake.set('renameWaits', () => true)
  r.fake.set('renameCodex', async () => true)
  const res = await r.ask('POST', '/api/chats/cx/retitle', { body: { handle: 'Codex one' } })
  assert.deepEqual(res.body, { chat: { view: 'cx', heading: null, askMode: null }, persisted: true })
  assert.deepEqual(r.fake.of('renameCodex'), [['cx', 'Codex one']])
  assert.deepEqual(r.fake.of('renameWaits'), [])
  assert.deepEqual(r.fake.of('holdRename'), [])
  assert.deepEqual(r.fake.of('renamed'), [])
})
