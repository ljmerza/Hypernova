// The account, uploads, files, folders and previews, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, ADMIN, DEVICE } from './settings-harness.ts'

const D = DEVICE('d1')
const err = (cause: string, sentence: string) => ({ refusal: { cause, sentence } })

test('the account: check, sign-in and its defaults, cancel', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('POST', '/api/identity/verify', { token: D })).body, { identity: { checked: true } })
    let reply = await r.ask('POST', '/api/identity/signin', { token: D })
    assert.deepEqual(reply.body, { identity: { where: 'phone', o: { method: 'subscription', again: false } } })
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: null, signinWay: null, anew: 'yes' } })
    assert.deepEqual(reply.body, { identity: { where: 'phone', o: { method: 'subscription', again: false } } })
    // The wire's words become the host's: computer → mac, handset → phone, plan_signin → subscription.
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'computer', signinWay: 'console', anew: true } })
    assert.deepEqual(reply.body, { identity: { where: 'mac', o: { method: 'console', again: true } } })
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'handset', signinWay: 'plan_signin' } })
    assert.deepEqual(reply.body, { identity: { where: 'phone', o: { method: 'subscription', again: false } } })
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'handset', signinWay: '' } })
    assert.deepEqual(reply.body, err('bad_method', 'Sign in with the subscription or the Console.'))
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'computer', signinWay: 'x' } })
    assert.deepEqual(reply.body, err('bad_method', 'Sign in with the subscription or the Console.'))
    // The old words are no longer the wire's.
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'handset', signinWay: 'subscription' } })
    assert.deepEqual(reply.body, err('bad_method', 'Sign in with the subscription or the Console.'))
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'mac' } })
    assert.deepEqual(reply.body, err('place_wrong', 'Sign in on the phone or on the Mac.'))
    reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: '', signinWay: 'x' } })
    assert.deepEqual(reply.body, err('place_wrong', 'Sign in on the phone or on the Mac.'), 'where is checked first')
    reply = await r.ask('DELETE', '/api/identity/signin', { token: D })
    assert.deepEqual(reply.body, { success: true })
    assert.equal(r.of('cancelLogin').length, 1)
    assert.equal((await r.ask('GET', '/api/identity/signin', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('the machine’s word in the sign-in refusal', async () => {
  const r = await rig({ machine: 'server' })
  try {
    const reply = await r.ask('POST', '/api/identity/signin', { token: D, body: { place: 'desk' } })
    assert.deepEqual(reply.body, err('place_wrong', 'Sign in on the phone or on the server.'))
  } finally {
    await r.close()
  }
})

test('an attachment is saved, named and logged', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/uploads?handle=photo.jpg', { token: D, raw: Buffer.alloc(1000, 7) })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { upload: { handle: 'photo.jpg', byteCount: 1000 } })
    assert.deepEqual(r.of('log'), [['attachment', 'photo.jpg', '1 KB']])
    reply = await r.ask('POST', '/api/uploads?handle=', { token: ADMIN, raw: 'abc' })
    assert.deepEqual(reply.body, { upload: { handle: 'file', byteCount: 3 } })
    reply = await r.ask('POST', '/api/uploads', { token: D, raw: 'abc' })
    assert.deepEqual(reply.body, { upload: { handle: 'file', byteCount: 3 } })
    assert.deepEqual(r.of('log').at(-1), ['attachment', 'file', '0 KB'])
  } finally {
    await r.close()
  }
})

test('a client log is saved and logged', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('POST', '/api/phone-logs', { token: D, raw: 'x'.repeat(500), headers: { 'content-type': 'text/plain; charset=utf-8' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { journal: { byteCount: 500 } })
    assert.deepEqual(r.of('takeClientLogSlot'), [['d1']])
    assert.deepEqual(r.of('log'), [['client log saved', 'd1', '0 KB']])
    const names = r.calls.map((c) => c.name)
    assert.deepEqual(names.filter((n) => ['isClientLogType', 'takeClientLogSlot', 'saveClientLog', 'log'].includes(n)), ['isClientLogType', 'takeClientLogSlot', 'saveClientLog', 'log'])
  } finally {
    await r.close()
  }
})

test('files, folders and a file', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('GET', '/api/listing', { token: D })).body, { dir: '/projects' })
    assert.deepEqual((await r.ask('GET', '/api/listing?location=', { token: D })).body, { dir: '/projects' })
    assert.deepEqual((await r.ask('GET', '/api/listing?location=/projects/a', { token: D })).body, { dir: '/projects/a' })
    assert.deepEqual((await r.ask('GET', '/api/directories', { token: D })).body, { path: null, hidden: false })
    assert.deepEqual((await r.ask('GET', '/api/directories?location=/x&dotfiles=1', { token: D })).body, { path: '/x', hidden: true })
    assert.deepEqual((await r.ask('GET', '/api/document?location=/projects/a/x.txt', { token: D })).body, { f: { p: '/projects/a/x.txt', max: null }, download: false })
    assert.deepEqual((await r.ask('GET', '/api/document?location=/p&asFile=1', { token: D })).body, { f: { p: '/p', max: 777 }, download: true })
    assert.deepEqual((await r.ask('GET', '/api/document?location=/p&download=1', { token: D })).body, { f: { p: '/p', max: null }, download: false })
    assert.deepEqual((await r.ask('GET', '/api/document', { token: D })).body, { f: { p: '', max: null }, download: false })
    const head = await r.ask('HEAD', '/api/document?location=/p', { token: D })
    assert.equal(head.status, 200)
    assert.equal(r.of('sendChecked').length, 5)
    assert.equal((await r.ask('POST', '/api/document', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('a preview: its base for the admin and for a device, and its errors as refusals', async () => {
  const r = await rig({
    createPreview: (body: any, base: string) => {
      if (body.fail === 'full') throw Object.assign(new Error('Port is closed.'), { status: 409, code: 'port_closed', extra: { port: 3000 } })
      if (body.fail === 'plain') throw new Error('Something odd.')
      return { url: `${base}/preview/${body.port}` }
    },
  })
  try {
    let reply = await r.ask('POST', '/api/share-link', { token: ADMIN, body: { port: 3000 } })
    assert.deepEqual(reply.body, { url: `http://127.0.0.1:4321/preview/3000` })
    reply = await r.ask('POST', '/api/share-link', { token: D, body: { port: 3000 } })
    assert.deepEqual(reply.body, { url: `http://127.0.0.1:${r.port}/preview/3000` })
    reply = await r.ask('POST', '/api/share-link', { token: D, body: { port: 1 }, headers: { 'x-forwarded-host': 'phone.example', 'x-forwarded-proto': 'https' } })
    assert.deepEqual(reply.body, { url: 'https://phone.example/preview/1' })
    reply = await r.ask('POST', '/api/share-link', { token: D, body: { fail: 'full' } })
    assert.equal(reply.status, 409)
    assert.deepEqual(reply.body, { refusal: { cause: 'port_closed', sentence: 'Port is closed.', port: 3000 } })
    reply = await r.ask('POST', '/api/share-link', { token: D, body: { fail: 'plain' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('share_link_refused', 'Something odd.'))
  } finally {
    await r.close()
  }
})
