// Codex's requests through the stub's askOwner and back to Codex.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, until, pause, type Rig } from './helpers.ts'

async function withTurn(f: (r: Rig, id: string, turn: string) => Promise<void>) {
  const r = await rig()
  try {
    r.fake.autoPlay = false
    const id = await r.codex.startConversation({ cwd: '/w', prompt: 'go' })
    await until(() => r.codex.forTests.turnOf(id) !== null)
    await f(r, id, r.codex.forTests.turnOf(id)!)
  } finally { await r.done() }
}

test('an approval goes through to Codex’s answer', () => withTurn(async (r, id, turn) => {
  const rid = r.fake.request('item/commandExecution/requestApproval', {
    threadId: id, turnId: turn, itemId: 'cmd-1', command: 'rm -rf build && echo sk-secret', cwd: '/w', reason: 'clean up',
  })
  const ask = await r.host.nextAsk()
  assert.equal(ask.toolUseId, 'cmd-1')
  assert.deepEqual(ask.card, {
    sessionId: id, canAlways: false, questions: null, plan: null, reason: 'clean up', kind: 'tool', toolName: 'Bash',
    summary: 'Bash: rm -rf build && echo ***', input: { command: 'rm -rf build && echo ***', cwd: '/w' },
  })
  ask.answer({ decision: 'allow' })
  assert.deepEqual(await r.fake.waitForAnswer(rid), { decision: 'accept' })
}))

test('a file change card lists the changed paths from the chat', () => withTurn(async (r, id, turn) => {
  r.fake.notify('item/started', { threadId: id, turnId: turn, item: { id: 'fc', type: 'fileChange', status: 'inProgress', changes: [{ path: '/w/a.ts', kind: { type: 'update' } }, { path: '/w/b.ts', kind: { type: 'add' } }] } })
  await until(() => r.host.events(id).some((e) => e.id === 'fc#1'))
  const rid = r.fake.request('item/fileChange/requestApproval', { threadId: id, turnId: turn, itemId: 'fc' })
  const ask = await r.host.nextAsk()
  assert.equal(ask.card.summary, 'Edit: /w/a.ts and 1 more')
  assert.deepEqual(ask.card.input, { file_path: '/w/a.ts', files: ['/w/a.ts', '/w/b.ts'] })
  ask.answer({ decision: 'deny' })
  assert.deepEqual(await r.fake.waitForAnswer(rid), { decision: 'decline' })
}))

test('questions and permissions are answered in their own shapes', () => withTurn(async (r, id, turn) => {
  const q = r.fake.request('item/tool/requestUserInput', { threadId: id, turnId: turn, itemId: 'q', questions: [{ id: 'q1', header: 'H', question: 'Which?', options: [{ label: 'A', description: 'a' }] }] })
  const ask = await r.host.nextAsk()
  assert.equal(ask.card.kind, 'question')
  ask.answer({ decision: 'allow', answers: { 'Which?': 'A' } })
  assert.deepEqual(await r.fake.waitForAnswer(q), { answers: { q1: { answers: ['A'] } } })

  const p = r.fake.request('item/permissions/requestApproval', { threadId: id, turnId: turn, itemId: 'p', permissions: { network: { enabled: true }, fileSystem: null } })
  const ask2 = await r.host.nextAsk()
  ask2.answer({ decision: 'session' })
  assert.deepEqual(await r.fake.waitForAnswer(p), { permissions: { network: { enabled: true } }, scope: 'turn' })
}))

test('a request resolved elsewhere is not answered by us', () => withTurn(async (r, id, turn) => {
  const rid = r.fake.request('item/commandExecution/requestApproval', { threadId: id, turnId: turn, itemId: 'c', command: 'ls', cwd: '/w' })
  const ask = await r.host.nextAsk()
  r.fake.notify('serverRequest/resolved', { threadId: id, requestId: rid })
  assert.deepEqual(await ask.settled, { decision: 'terminal' })
  assert.equal(ask.signal.aborted, true)
  await pause(50)
  assert.equal(r.fake.answers.has(rid), false)
}))

test('a timed-out answer cancels and stops the turn', () => withTurn(async (r, id, turn) => {
  const rid = r.fake.request('item/commandExecution/requestApproval', { threadId: id, turnId: turn, itemId: 'c', command: 'ls', cwd: '/w' })
  const ask = await r.host.nextAsk()
  ask.answer({ decision: 'timeout' })
  assert.deepEqual(await r.fake.waitForAnswer(rid), { decision: 'cancel' })
  const stop = await r.fake.waitFor('turn/interrupt')
  assert.deepEqual(stop.params, { threadId: id, turnId: turn })
}))

test('a secret question leaves the terminal notice and no answer', () => withTurn(async (r, id, turn) => {
  const rid = r.fake.request('item/tool/requestUserInput', { threadId: id, turnId: turn, itemId: 'q', questions: [{ id: 'pw', header: 'Password', question: 'Password?', isSecret: true }] })
  await until(() => r.host.notices(id).length > 0)
  assert.deepEqual(r.host.notices(id).map((n) => [n.text, n.tone]), [['Codex is asking something Hypernova can’t show. Open the terminal to answer it.', 'warn']])
  assert.equal(r.host.asks.length, 0)
  // and requests Hypernova doesn't know at all
  r.fake.request('item/somethingElse/request', { threadId: id })
  r.fake.request('item/commandExecution/requestApproval', { threadId: 'unknown-thread', command: 'ls' })
  await pause(50)
  assert.equal(r.fake.answers.has(rid), false)
  assert.equal(r.fake.answers.size, 0)
  assert.equal(r.host.asks.length, 0)
}))

test('a disconnection aborts the waiting requests', () => withTurn(async (r, id, turn) => {
  r.fake.request('item/commandExecution/requestApproval', { threadId: id, turnId: turn, itemId: 'c', command: 'ls', cwd: '/w' })
  const ask = await r.host.nextAsk()
  r.fake.dropConnections()
  assert.deepEqual(await ask.settled, { decision: 'terminal' })
}))
