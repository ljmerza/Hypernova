import { test } from 'node:test'
import assert from 'node:assert/strict'
import { AppServerLink, ServerRefused, type WireMessage } from '../../src/codex/appserver.ts'
import { FakeAppServer } from './fake-appserver.ts'
import { until } from './helpers.ts'

async function withFake(f: (fake: FakeAppServer, link: AppServerLink) => Promise<void>) {
  const fake = await FakeAppServer.start()
  const link = new AppServerLink()
  try { await f(fake, link) } finally { link.close(); await fake.close() }
}

test('handshake: initialize then initialized, over a socket path with spaces', () => withFake(async (fake, link) => {
  assert.match(fake.socketPath, / /)
  const result = await link.connect(fake.socketPath, '1.2.3')
  assert.deepEqual(result, { userAgent: 'fake-codex/0.164.0' })
  assert.equal(link.isOpen, true)
  await fake.waitFor('initialized')
  assert.deepEqual(fake.calls.map((c) => c.method), ['initialize', 'initialized'])
  assert.deepEqual(fake.calls[0]!.params, { clientInfo: { name: 'hypernova', title: 'Hypernova', version: '1.2.3' }, capabilities: { experimentalApi: true } })
  assert.equal(typeof fake.calls[0]!.id, 'number')
  assert.equal(fake.calls[1]!.id, undefined)
}))

test('call answers, and an error answer is a ServerRefused', () => withFake(async (fake, link) => {
  await link.connect(fake.socketPath, '1')
  fake.handlers['echo'] = (p) => ({ back: p })
  fake.handlers['nope'] = () => { throw { code: -32600, message: 'not today' } }
  assert.deepEqual(await link.call('echo', { a: 1 }), { back: { a: 1 } })
  const err = await link.call('nope', {}).catch((e) => e)
  assert.ok(err instanceof ServerRefused)
  assert.equal(err.code, -32600)
  assert.equal(err.message, 'not today')
  const ids = fake.calls.filter((c) => c.id !== undefined).map((c) => c.id as number)
  assert.deepEqual(ids, [...ids].sort((a, b) => a - b))
}))

test('a call that times out rejects and its late answer is ignored', () => withFake(async (fake, link) => {
  await link.connect(fake.socketPath, '1')
  fake.handlers['slow'] = () => new Promise((r) => setTimeout(() => r({ late: true }), 80))
  await assert.rejects(link.call('slow', {}, 20), { message: 'Codex didn’t answer slow in time.' })
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(link.isOpen, true)
}))

test('a closed link rejects waiting calls, then onClosed runs; sending after throws', () => withFake(async (fake, link) => {
  await link.connect(fake.socketPath, '1')
  fake.handlers['never'] = () => new Promise(() => {})
  const order: string[] = []
  link.onClosed = () => order.push('closed')
  const waiting = link.call('never', {}).catch((e) => { order.push('rejected:' + e.message) })
  await fake.waitFor('never')
  fake.dropConnections()
  await waiting
  await until(() => order.length === 2)
  assert.deepEqual(order, ['rejected:Codex disconnected', 'closed'])
  assert.equal(link.isOpen, false)
  await assert.rejects(link.call('x'), { message: 'Codex is disconnected' })
  assert.throws(() => link.reply(1, {}), { message: 'Codex is disconnected' })
}))

test('server requests, notifications, and garbage', () => withFake(async (fake, link) => {
  const requests: WireMessage[] = []
  const notes: WireMessage[] = []
  link.onServerRequest = (m) => requests.push(m)
  link.onNotification = (m) => notes.push(m)
  await link.connect(fake.socketPath, '1')
  fake.sendRaw('this is not json')
  fake.sendRaw('[1,2]')
  fake.sendRaw(JSON.stringify({ id: 'unknown', result: {} }))
  fake.sendRaw(JSON.stringify({ id: 999, result: {} }))
  fake.notify('thing/happened', { a: 1 })
  const rid = fake.request('item/commandExecution/requestApproval', { threadId: 't' })
  await until(() => requests.length === 1 && notes.length === 1)
  assert.equal(notes[0]!.method, 'thing/happened')
  assert.deepEqual(notes[0]!.params, { a: 1 })
  assert.equal(requests[0]!.id, rid)
  link.reply(rid, { decision: 'accept' })
  assert.deepEqual(await fake.waitForAnswer(rid), { decision: 'accept' })
  assert.equal(link.isOpen, true)
}))

test('a connect failure rejects', async () => {
  const link = new AppServerLink()
  await assert.rejects(link.connect('/nonexistent/dir/codex.sock', '1'))
  assert.equal(link.isOpen, false)
})
