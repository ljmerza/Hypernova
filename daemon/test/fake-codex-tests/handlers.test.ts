import { test } from 'node:test'
import assert from 'node:assert/strict'
import { WsPeer, setup } from './helpers.ts'

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

test('handlers starts with one entry per default method', async () => {
  const { StandInCodex } = await import('../fake-codex/server.ts')
  assert.deepEqual(Object.keys(new StandInCodex().handlers).sort(), [
    'account/rateLimits/read',
    'account/read',
    'initialize',
    'model/list',
    'thread/delete',
    'thread/inject_items',
    'thread/name/set',
    'thread/read',
    'thread/resume',
    'thread/start',
    'thread/unsubscribe',
    'turn/interrupt',
    'turn/start',
  ])
})

test('initialize, account/read and account/rateLimits/read', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)

  const init = (await c.call('initialize', { clientInfo: { name: 'daemon', version: '1' } })).result
  assert.equal(init.userAgent, 'fake-codex/0.163.0')
  assert.equal(typeof init.platformOs, 'string')
  assert.ok(init.platformOs.length > 0)

  const account = (await c.call('account/read', { refreshToken: false })).result
  assert.equal(account.requiresOpenaiAuth, true)
  assert.equal(account.account.type, 'chatgpt')
  assert.match(account.account.email, /^[^@\s]+@example\.com$/)
  assert.equal(typeof account.account.planType, 'string')
  assert.deepEqual(Object.keys(account).sort(), ['account', 'requiresOpenaiAuth'])

  const before = Math.floor(Date.now() / 1000)
  const limits = (await c.call('account/rateLimits/read')).result
  const after = Math.floor(Date.now() / 1000)
  const { primary, secondary, rateLimitReachedType } = limits.rateLimits
  assert.equal(rateLimitReachedType, null)
  assert.equal(primary.windowDurationMins, 300)
  assert.equal(secondary.windowDurationMins, 10080)
  for (const w of [primary, secondary]) {
    assert.equal(typeof w.usedPercent, 'number')
    assert.ok(w.usedPercent >= 0 && w.usedPercent < 100)
    assert.ok(Number.isInteger(w.resetsAt))
    assert.ok(w.resetsAt > after, 'resets ahead')
    assert.ok(w.resetsAt <= before + w.windowDurationMins * 60, 'within the window')
  }
})

test('model/list answers exactly the two models then nextCursor null', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const answer = await c.call('model/list', {})
  assert.deepEqual(answer.result, {
    data: [
      {
        model: 'gpt-test',
        displayName: 'GPT-Test',
        description: 'The default',
        hidden: false,
        isDefault: true,
        supportedReasoningEfforts: [{ reasoningEffort: 'low' }, { reasoningEffort: 'high' }],
        defaultReasoningEffort: 'low',
      },
      {
        model: 'gpt-other',
        displayName: 'GPT-Other',
        hidden: false,
        isDefault: false,
        supportedReasoningEfforts: [{ reasoningEffort: 'medium' }],
        defaultReasoningEffort: 'medium',
      },
    ],
    nextCursor: null,
  })
  assert.equal(Object.hasOwn(answer.result.data[1], 'description'), false)
})

test('thread/start makes a fresh empty thread, with the given model or gpt-test', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const a = (await c.call('thread/start', { cwd: '/tmp' })).result
  assert.deepEqual(Object.keys(a).sort(), ['model', 'reasoningEffort', 'thread'])
  assert.match(a.thread.id, UUID)
  assert.deepEqual(a, { thread: { id: a.thread.id, path: null, status: { type: 'idle' } }, model: 'gpt-test', reasoningEffort: 'low' })
  assert.ok(fake.empty.has(a.thread.id))
  const b = (await c.call('thread/start', { model: 'gpt-other' })).result
  assert.equal(b.model, 'gpt-other')
  assert.notEqual(b.thread.id, a.thread.id)
  const none = (await c.call('thread/start')).result
  assert.equal(none.model, 'gpt-test')
  assert.equal(fake.empty.size, 3)
})

test('thread/resume refuses an empty thread, and accepts it after thread/inject_items', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const id = (await c.call('thread/start', {})).result.thread.id
  const refused = await c.call('thread/resume', { threadId: id })
  assert.deepEqual(refused, { id: 2, error: { code: -32600, message: `no rollout found for thread id ${id}` } })
  assert.equal(Object.hasOwn(refused, 'result'), false)

  assert.deepEqual((await c.call('thread/inject_items', { threadId: id, items: [] })).result, {})
  assert.equal(fake.empty.has(id), false)
  assert.deepEqual((await c.call('thread/resume', { threadId: id })).result, { thread: { id, status: { type: 'idle' } } })
})

test('thread/resume accepts a thread unknown to the stand-in, and one after a turn; active while a turn runs', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const c = await WsPeer.connect(socket)
  assert.deepEqual((await c.call('thread/resume', { threadId: 'old-thread' })).result, {
    thread: { id: 'old-thread', status: { type: 'idle' } },
  })
  const id = (await c.call('thread/start', {})).result.thread.id
  await c.call('turn/start', { threadId: id, input: [{ type: 'text', text: 'hi' }] })
  assert.equal(fake.empty.has(id), false)
  assert.deepEqual((await c.call('thread/resume', { threadId: id })).result, { thread: { id, status: { type: 'active' } } })
  fake.end(id, 'completed')
  assert.deepEqual((await c.call('thread/resume', { threadId: id })).result, { thread: { id, status: { type: 'idle' } } })
  // A test may add to empty itself.
  fake.empty.add('made-up')
  assert.equal((await c.call('thread/resume', { threadId: 'made-up' })).error.code, -32600)
})

test('thread/read and thread/unsubscribe', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  assert.deepEqual((await c.call('thread/read', { threadId: 'th-1', includeTurns: true })).result, { thread: { id: 'th-1', turns: [] } })
  assert.deepEqual((await c.call('thread/unsubscribe', { threadId: 'th-1' })).result, { status: 'unsubscribed' })
})

test('thread/name/set notifies thread/name/updated to every client', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket)
  assert.deepEqual((await a.call('thread/name/set', { threadId: 'th-2', name: 'My thread' })).result, {})
  for (const c of [a, b]) {
    assert.deepEqual(await c.next((m) => m.method === 'thread/name/updated'), {
      method: 'thread/name/updated',
      params: { threadId: 'th-2', threadName: 'My thread' },
    })
  }
})

test('thread/delete forgets the running turn without turn/completed and notifies thread/deleted', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket)
  const id = (await a.call('thread/start', {})).result.thread.id
  await a.call('turn/start', { threadId: id, input: [] })
  assert.ok(fake.running.has(id))
  assert.deepEqual((await a.call('thread/delete', { threadId: id })).result, {})
  assert.equal(fake.running.has(id), false)
  for (const c of [a, b]) {
    assert.deepEqual(await c.next((m) => m.method === 'thread/deleted'), { method: 'thread/deleted', params: { threadId: id } })
  }
  fake.end(id, 'completed') // nothing left to end
  await a.call('sync')
  assert.equal(a.notifications('turn/completed').length, 0)
  assert.equal(b.notifications('turn/completed').length, 0)
})

test('turn/interrupt ends the running turn as interrupted', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const c = await WsPeer.connect(socket)
  const turnId = (await c.call('turn/start', { threadId: 'th', input: [] })).result.turn.id
  assert.deepEqual((await c.call('turn/interrupt', { threadId: 'th', turnId })).result, {})
  const done2 = await c.next((m) => m.method === 'turn/completed')
  assert.equal(done2.params.turn.id, turnId)
  assert.equal(done2.params.turn.status, 'interrupted')
  assert.equal(done2.params.turn.error, null)
  assert.equal(fake.running.size, 0)
})
