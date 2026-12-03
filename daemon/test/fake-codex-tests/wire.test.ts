import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync } from 'node:fs'
import { StandInCodex } from '../fake-codex/server.ts'
import { WsPeer, delay, setup } from './helpers.ts'

test('a request is answered with its id and recorded with its params and socket', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  c.sendRaw({ id: 'abc', method: 'thread/unsubscribe', params: { threadId: 't1' } })
  const answer = await c.next((m) => m.id === 'abc')
  assert.deepEqual(answer, { id: 'abc', result: { status: 'unsubscribed' } })
  assert.equal(fake.calls.length, 1)
  const call = fake.calls[0]!
  assert.equal(call.method, 'thread/unsubscribe')
  assert.deepEqual(call.params, { threadId: 't1' })
  // The recorded socket is the client's own: what's sent on it reaches this client.
  call.ws.send(JSON.stringify({ method: 'ping', params: { n: 1 } }))
  assert.deepEqual(await c.next((m) => m.method === 'ping'), { method: 'ping', params: { n: 1 } })
})

test('calls are recorded in arrival order, each with its own socket', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket, '/some/other/path')
  await a.call('one', { n: 1 })
  await b.call('two', { n: 2 })
  await a.call('three')
  assert.deepEqual(fake.calls.map((c) => c.method), ['one', 'two', 'three'])
  assert.equal(fake.calls[0]!.ws, fake.calls[2]!.ws)
  assert.notEqual(fake.calls[0]!.ws, fake.calls[1]!.ws)
  assert.equal(fake.calls[2]!.params, undefined)
})

test('an unknown method answers {}', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  assert.deepEqual(await c.call('no/such/method', {}), { id: 1, result: {} })
})

test('a handler that throws a coded value, a plain Error, or a non-error answers the error shape', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.handlers['coded'] = () => {
    throw { code: -32001, message: 'busy' }
  }
  fake.handlers['plain'] = () => {
    throw new Error('it broke')
  }
  fake.handlers['text'] = () => {
    throw 'just words'
  }
  fake.handlers['stringCode'] = () => {
    throw Object.assign(new Error('odd code'), { code: 'EODD' })
  }
  const c = await WsPeer.connect(socket)
  assert.deepEqual(await c.call('coded'), { id: 1, error: { code: -32001, message: 'busy' } })
  assert.deepEqual(await c.call('plain'), { id: 2, error: { code: -32603, message: 'it broke' } })
  assert.deepEqual(await c.call('text'), { id: 3, error: { code: -32603, message: 'just words' } })
  assert.deepEqual(await c.call('stringCode'), { id: 4, error: { code: -32603, message: 'odd code' } })
  assert.equal(fake.count('coded'), 1)
})

test('a replaced or added handler is used, synchronously with (params, ws), its value as it is', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const seen: unknown[] = []
  fake.handlers['initialize'] = (params, ws) => {
    seen.push(params, ws)
    return { mine: true, list: [1, 2] }
  }
  fake.handlers['custom/thing'] = () => 42
  const c = await WsPeer.connect(socket)
  assert.deepEqual(await c.call('initialize', { clientInfo: { name: 'x' } }), { id: 1, result: { mine: true, list: [1, 2] } })
  assert.deepEqual(seen[0], { clientInfo: { name: 'x' } })
  assert.equal(seen[1], fake.calls[0]!.ws)
  assert.deepEqual(await c.call('custom/thing'), { id: 2, result: 42 })
})

test("a client's notification is not recorded and not answered", async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  c.sendRaw({ method: 'initialized', params: {} })
  c.sendRaw({ method: 'initialized' })
  await c.call('after')
  assert.deepEqual(fake.calls.map((x) => x.method), ['after'])
  assert.equal(c.messages.length, 1)
})

test("a client's answer to request() lands in answers: result, and error", async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const id1 = fake.request('item/commandExecution/requestApproval', { threadId: 't' })
  const id2 = fake.request('item/fileChange/requestApproval', { threadId: 't' })
  const r1 = await c.next((m) => m.id === id1)
  const r2 = await c.next((m) => m.id === id2)
  c.sendRaw({ id: r1.id, result: { decision: 'accept' } })
  c.sendRaw({ id: r2.id, error: { code: -1, message: 'no' } })
  c.sendRaw({ id: 'str-id', result: null })
  const until = Date.now() + 2000
  while (fake.answers.size < 3 && Date.now() < until) await delay(5)
  assert.deepEqual(fake.answers.get(id1), { decision: 'accept' })
  assert.deepEqual(fake.answers.get(id2), { code: -1, message: 'no' })
  assert.ok(fake.answers.has('str-id'))
  assert.equal(fake.answers.get('str-id'), null)
  assert.equal(fake.calls.length, 0, 'answers are not calls')
})

test('notify and request reach every connected client; request ids count up from 1000', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket)
  fake.notify('some/event', { x: 1 })
  const ids = [fake.request('first', { y: 2 }), fake.request('second', null), fake.request('third', {})]
  assert.deepEqual(ids, [1000, 1001, 1002])
  for (const c of [a, b]) {
    assert.deepEqual(await c.next((m) => m.method === 'some/event'), { method: 'some/event', params: { x: 1 } })
    assert.deepEqual(await c.next((m) => m.method === 'first'), { id: 1000, method: 'first', params: { y: 2 } })
    assert.deepEqual(await c.next((m) => m.method === 'second'), { id: 1001, method: 'second', params: null })
    await c.next((m) => m.id === 1002)
    assert.equal(Object.hasOwn(c.messages[0]!, 'jsonrpc'), false)
  }
})

test('request ids belong to each stand-in and keep counting', async () => {
  const fake = new StandInCodex()
  assert.equal(fake.request('a', {}), 1000) // no clients: still counts
  assert.equal(fake.request('b', {}), 1001)
  assert.equal(new StandInCodex().request('a', {}), 1000)
  await fake.close()
})

test('waitFor: a call already made, one arriving later, the test, and count', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  await c.call('thread/read', { threadId: 'a' })
  const already = await fake.waitFor('thread/read')
  assert.deepEqual(already.params, { threadId: 'a' })

  const later = fake.waitFor('thread/read', (p) => p.threadId === 'b')
  const other = fake.waitFor('other/method', undefined, 3000)
  await c.call('thread/read', { threadId: 'c' })
  await c.call('thread/read', { threadId: 'b' })
  assert.deepEqual((await later).params, { threadId: 'b' })
  assert.equal(await Promise.race([other.then(() => 'resolved'), delay(50).then(() => 'pending')]), 'pending')
  await c.call('other/method', { z: 1 })
  assert.deepEqual((await other).params, { z: 1 })
  assert.equal(fake.count('thread/read'), 3)
  assert.equal(fake.count('other/method'), 1)
  assert.equal(fake.count('never'), 0)
})

test('waitFor rejects after ms with an Error naming the method and time', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const started = Date.now()
  await assert.rejects(fake.waitFor('turn/start', undefined, 100), (err: unknown) => {
    assert.ok(err instanceof Error)
    assert.match(err.message, /turn\/start/)
    assert.match(err.message, /100/)
    return true
  })
  assert.ok(Date.now() - started >= 90)
  // A test that never passes also rejects, even though calls of the method exist.
  const c = await WsPeer.connect(socket)
  await c.call('turn/start', { threadId: 'x' })
  await assert.rejects(fake.waitFor('turn/start', (p) => p.threadId === 'y', 50), /turn\/start/)
})

test('close() ends the clients at once and frees the socket path for another stand-in', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket)
  const closedA = a.closed()
  const closedB = b.closed()
  await fake.close()
  await Promise.all([closedA, closedB])
  assert.equal(existsSync(socket), false)
  await assert.rejects(WsPeer.connect(socket))

  const second = new StandInCodex()
  await second.start(socket)
  t.after(() => second.close())
  const c = await WsPeer.connect(socket)
  assert.deepEqual(await c.call('thread/unsubscribe'), { id: 1, result: { status: 'unsubscribed' } })
  assert.equal(fake.calls.length, 0)
  assert.equal(second.calls.length, 1)
})

test('close() is safe without start and when called twice', async (t) => {
  await new StandInCodex().close()
  const { fake, done } = await setup()
  t.after(done)
  await fake.close()
  await fake.close()
})

test('start rejects when the socket path is taken', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const other = new StandInCodex()
  await assert.rejects(other.start(socket))
  await other.close()
})

test('the HTTP server answers a plain request without an upgrade', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const { request } = await import('node:http')
  const status = await new Promise<number | undefined>((resolve, reject) => {
    request({ socketPath: socket, path: '/rpc' }, (res) => {
      res.resume()
      resolve(res.statusCode)
    })
      .on('error', reject)
      .end()
  })
  assert.equal(status, 426)
})
