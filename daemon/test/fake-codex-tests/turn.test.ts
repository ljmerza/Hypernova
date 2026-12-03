import { test } from 'node:test'
import assert from 'node:assert/strict'
import { WsPeer, delay, setup } from './helpers.ts'
import type { Msg } from './helpers.ts'

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

function usage(turns: number) {
  return {
    totalTokens: 1050 * turns,
    inputTokens: 1000 * turns,
    cachedInputTokens: 200 * turns,
    cacheWriteInputTokens: 0,
    outputTokens: 50 * turns,
    reasoningOutputTokens: 0,
  }
}

/** Notifications about one thread, after the answer to `answerId`. */
function after(c: WsPeer, answerId: number | string, threadId: string): Msg[] {
  const i = c.messages.findIndex((m) => m.id === answerId && m.method === undefined)
  assert.ok(i >= 0, 'the answer arrived')
  return c.messages.slice(i + 1).filter((m) => m.params?.threadId === threadId)
}

test('a whole played turn: every notification in order with its fields', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const a = await WsPeer.connect(socket)
  const b = await WsPeer.connect(socket)
  const threadId = (await a.call('thread/start', {})).result.thread.id
  fake.reply = 'The reply as set.'
  const sentAt = Date.now()
  const answer = await a.call('turn/start', {
    threadId,
    clientUserMessageId: 'client-msg-1',
    input: [
      { type: 'text', text: 'first line' },
      { type: 'image', url: 'https://example.com/x.png' },
      { type: 'text', text: 'second line' },
      { type: 'localImage', path: '/tmp/y.png' },
      { type: 'text', text: 'third' },
    ],
  })
  const turnId = answer.result.turn.id
  assert.match(turnId, UUID)
  assert.deepEqual(answer.result, { turn: { id: turnId, status: 'inProgress', items: [] } })
  assert.equal(fake.running.get(threadId), turnId, 'running during the turn')
  assert.equal(fake.empty.has(threadId), false)

  for (const c of [a, b]) await c.next((m) => m.method === 'turn/completed')
  const took = Date.now() - sentAt
  assert.equal(fake.running.size, 0, 'running empty after')

  // Both clients see the same notifications; the asker sees them after its answer.
  const seen = after(a, answer.id!, threadId)
  assert.deepEqual(b.notifications().filter((m) => m.params.threadId === threadId), seen)
  assert.deepEqual(seen.map((m) => m.method), [
    'turn/started',
    'item/started',
    'item/completed',
    'item/started',
    'item/agentMessage/delta',
    'item/completed',
    'thread/tokenUsage/updated',
    'turn/completed',
  ])
  for (const m of seen) assert.equal(m.id, undefined)
  const [started, userStarted, userCompleted, replyStarted, delta, replyCompleted, tokens, completed] = seen.map((m) => m.params)

  assert.deepEqual(started, { threadId, turn: { id: turnId, status: 'inProgress', items: [] } })

  const userItem = userStarted.item
  assert.match(userItem.id, UUID)
  assert.deepEqual(userStarted, {
    threadId,
    turnId,
    item: {
      type: 'userMessage',
      id: userItem.id,
      clientId: 'client-msg-1',
      content: [{ type: 'text', text: 'first line\nsecond line\nthird', text_elements: [] }],
    },
  })
  assert.deepEqual(userCompleted, userStarted)

  const replyId = replyStarted.item.id
  assert.match(replyId, /^msg_./)
  assert.notEqual(replyId, userItem.id)
  assert.deepEqual(replyStarted, { threadId, turnId, item: { type: 'agentMessage', id: replyId, text: '', phase: 'final_answer' } })
  assert.deepEqual(delta, { threadId, turnId, itemId: replyId, delta: 'The reply as set.' })
  assert.deepEqual(replyCompleted, {
    threadId,
    turnId,
    item: { type: 'agentMessage', id: replyId, text: 'The reply as set.', phase: 'final_answer' },
  })
  assert.deepEqual(tokens, { threadId, turnId, tokenUsage: { total: usage(1), last: usage(1), modelContextWindow: 100000 } })

  assert.equal(completed.threadId, threadId)
  assert.deepEqual(Object.keys(completed.turn).sort(), ['durationMs', 'error', 'id', 'items', 'status'])
  assert.equal(completed.turn.id, turnId)
  assert.equal(completed.turn.status, 'completed')
  assert.deepEqual(completed.turn.items, [])
  assert.equal(completed.turn.error, null)
  assert.equal(typeof completed.turn.durationMs, 'number')
  assert.ok(completed.turn.durationMs > 0 && completed.turn.durationMs <= took + 5)
  // Eight steps, each a short pause after the one before.
  assert.ok(took >= 8 * 10, `the play took ${took} ms`)
  assert.ok(took < 2000, `the play took ${took} ms`)
})

test('a played turn without clientUserMessageId has clientId null; no text inputs give empty text', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const answer = await c.call('turn/start', { threadId: 'th-x', input: [{ type: 'image', url: 'u' }] })
  await c.next((m) => m.method === 'turn/completed')
  const item = after(c, answer.id!, 'th-x').find((m) => m.method === 'item/started')!.params.item
  assert.equal(item.clientId, null)
  assert.deepEqual(item.content, [{ type: 'text', text: '', text_elements: [] }])
})

test('the delta carries reply as it is when the delta is sent', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  fake.reply = 'before'
  await c.call('turn/start', { threadId: 'th-r', input: [{ type: 'text', text: 'go' }] })
  fake.reply = 'changed after the answer'
  const delta = await c.next((m) => m.method === 'item/agentMessage/delta')
  assert.equal(delta.params.delta, 'changed after the answer')
  const done2 = await c.next((m) => m.method === 'item/completed' && m.params.item.type === 'agentMessage')
  assert.equal(done2.params.item.text, 'changed after the answer')
})

test('tokens: running totals per thread, last 1050 each turn, a second thread starts at its own first turn', async (t) => {
  const { socket, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const usageOf = async (threadId: string) => {
    const answer = await c.call('turn/start', { threadId, input: [{ type: 'text', text: 'x' }] })
    await c.next((m) => m.method === 'turn/completed' && m.params.turn.id === answer.result.turn.id)
    const n = after(c, answer.id!, threadId).find((m) => m.method === 'thread/tokenUsage/updated')!
    assert.equal(n.params.turnId, answer.result.turn.id)
    return n.params.tokenUsage
  }
  const one = await usageOf('thread-1')
  assert.deepEqual(one.total, usage(1))
  assert.equal(one.total.totalTokens, 1050)
  assert.equal(one.total.cachedInputTokens, 200)
  assert.deepEqual(one.last, usage(1))
  const two = await usageOf('thread-1')
  assert.deepEqual(two.total, usage(2))
  assert.equal(two.total.totalTokens, 2100)
  assert.equal(two.total.cachedInputTokens, 400)
  assert.equal(two.last.totalTokens, 1050)
  assert.deepEqual(two.last, usage(1))
  assert.equal(two.modelContextWindow, 100000)
  const other = await usageOf('thread-2')
  assert.deepEqual(other.total, usage(1))
  assert.deepEqual(other.last, usage(1))
  const three = await usageOf('thread-1')
  assert.equal(three.total.totalTokens, 3150)
})

test('a turn that is not played does not count tokens', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  fake.autoTurn = false
  await c.call('turn/start', { threadId: 'th-t', input: [] })
  fake.end('th-t', 'completed')
  fake.autoTurn = true
  await c.call('turn/start', { threadId: 'th-t', input: [] })
  const n = await c.next((m) => m.method === 'thread/tokenUsage/updated')
  assert.deepEqual(n.params.tokenUsage.total, usage(1))
})

test('autoTurn false: answered and running, nothing played; end sends turn/completed; end without a turn sends nothing', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const c = await WsPeer.connect(socket)
  const answer = await c.call('turn/start', { threadId: 'th-m', input: [{ type: 'text', text: 'x' }] })
  const turnId = answer.result.turn.id
  assert.deepEqual(answer.result, { turn: { id: turnId, status: 'inProgress', items: [] } })
  assert.equal(fake.running.get('th-m'), turnId)
  await delay(250)
  assert.deepEqual(c.notifications(), [], 'nothing played')
  assert.equal(fake.running.get('th-m'), turnId)

  fake.end('th-m', 'completed')
  const completed = await c.next((m) => m.method === 'turn/completed')
  assert.equal(completed.params.threadId, 'th-m')
  assert.equal(completed.params.turn.id, turnId)
  assert.equal(completed.params.turn.status, 'completed')
  assert.equal(completed.params.turn.error, null)
  assert.ok(completed.params.turn.durationMs > 0)
  assert.equal(fake.running.has('th-m'), false)

  fake.end('th-m', 'completed')
  fake.end('never-started', 'failed')
  await c.call('sync')
  assert.equal(c.notifications().length, 1, 'end with no running turn sends nothing')
})

test('a new turn/start replaces the running turn', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const c = await WsPeer.connect(socket)
  const first = (await c.call('turn/start', { threadId: 'th-p', input: [] })).result.turn.id
  const second = (await c.call('turn/start', { threadId: 'th-p', input: [] })).result.turn.id
  assert.notEqual(first, second)
  assert.equal(fake.running.get('th-p'), second)
  fake.end('th-p', 'completed')
  const completed = await c.next((m) => m.method === 'turn/completed')
  assert.equal(completed.params.turn.id, second)
})

test('turn/interrupt mid-play: turn/completed interrupted, and the play stops before its item/completed', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const answer = await c.call('turn/start', { threadId: 'th-i', input: [{ type: 'text', text: 'long job' }] })
  const turnId = answer.result.turn.id
  await c.next((m) => m.method === 'turn/started')
  await c.call('turn/interrupt', { threadId: 'th-i', turnId })
  const completed = await c.next((m) => m.method === 'turn/completed')
  assert.equal(completed.params.turn.status, 'interrupted')
  assert.equal(completed.params.turn.id, turnId)
  assert.equal(fake.running.has('th-i'), false)
  await delay(300) // well past the rest of the play
  const methods = after(c, answer.id!, 'th-i').map((m) => m.method)
  assert.ok(!methods.some((m, i) => m === 'item/completed' && i > methods.indexOf('item/agentMessage/delta')))
  const replyCompleted = c.notifications('item/completed').filter((m) => m.params.item.type === 'agentMessage')
  assert.equal(replyCompleted.length, 0, 'no item/completed for the reply')
  assert.equal(c.notifications('thread/tokenUsage/updated').length, 0)
  assert.equal(c.notifications('turn/completed').length, 1)
  assert.equal(methods.includes('item/agentMessage/delta'), true, 'played up to the delta')
})

test('a turn replaced mid-play stops silently and the new turn is not ended by the old play', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  const first = (await c.call('turn/start', { threadId: 'th-q', input: [] })).result.turn.id
  await c.next((m) => m.method === 'turn/started')
  fake.autoTurn = false
  const second = (await c.call('turn/start', { threadId: 'th-q', input: [] })).result.turn.id
  await delay(300)
  assert.equal(fake.running.get('th-q'), second)
  const forFirst = c.notifications().filter((m) => m.params.turnId === first || m.params.turn?.id === first)
  assert.deepEqual(forFirst.map((m) => m.method), ['turn/started', 'item/started', 'item/completed', 'item/started', 'item/agentMessage/delta'])
  assert.equal(c.notifications('turn/completed').length, 0)
})

test('end with failed carries an error message', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  fake.autoTurn = false
  const c = await WsPeer.connect(socket)
  await c.call('turn/start', { threadId: 'th-f', input: [] })
  fake.end('th-f', 'failed')
  const completed = await c.next((m) => m.method === 'turn/completed')
  assert.equal(completed.params.turn.status, 'failed')
  assert.equal(typeof completed.params.turn.error.message, 'string')
  assert.ok(completed.params.turn.error.message.length > 0)
  assert.deepEqual(Object.keys(completed.params.turn.error), ['message'])
})

test('close() mid-play stops the play and ends the clients', async (t) => {
  const { socket, fake, done } = await setup()
  t.after(done)
  const c = await WsPeer.connect(socket)
  await c.call('turn/start', { threadId: 'th-c', input: [] })
  await c.next((m) => m.method === 'turn/started')
  const closed = c.closed()
  await fake.close()
  await closed
  const n = c.messages.length
  await delay(250)
  assert.equal(c.messages.length, n)
})
