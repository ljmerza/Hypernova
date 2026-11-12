import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, deferred, setup, settle } from './support.ts'

test('sendPrompt: running, queue published and user event put before it returns', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  const sendPrompt = runner.sendPrompt
  assert.equal(sendPrompt('s1', 'hello', undefined, 'phone-1'), false)
  assert.equal(runner.isRunning('s1'), true)
  assert.deepEqual(host.sessions.get('s1')!.queue, [])
  assert.equal(host.sessions.get('s1')!.queued, 0)
  assert.equal(host.sessions.get('s1')!.stoppedForAway, false)
  const users = host.events('s1').filter((e) => e.kind === 'user')
  assert.equal(users.length, 1)
  assert.match(users[0]!.id, /^u:[0-9a-f-]{36}$/)
  assert.equal(users[0]!.text, 'hello')
  assert.equal(users[0]!.clientId, 'phone-1')
  assert.ok(!('command' in users[0]!))

  // a second prompt waits behind it
  assert.equal(sendPrompt('s1', 'second', undefined, 'phone-2'), true)
  const q = host.sessions.get('s1')!.queue as any[]
  assert.equal(q.length, 1)
  assert.equal(q[0].text, 'second')
  assert.match(q[0].id, /^q:[0-9a-f-]{36}$/)
  assert.equal(host.sessions.get('s1')!.queued, 1)
  assert.equal(fq.calls.length, 0) // the SDK is still loading
  gate.resolve()
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['hello', 'second'])
  assert.equal(host.events('s1').filter((e) => e.kind === 'user')[1]!.clientId, 'phone-2')
  assert.deepEqual(host.sessions.get('s1')!.queue, [])
  assert.equal(host.sessions.get('s1')!.queued, 0)
  assert.equal(runner.isRunning('s1'), false)
})

test('prompts run in order, one at a time; the queue is published as it changes', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gates = [deferred(), deferred(), deferred()]
  let active = 0
  let maxActive = 0
  for (const g of gates) {
    fq.scripts.push([
      { run: () => { active++; maxActive = Math.max(maxActive, active) } },
      { wait: g.promise },
      { run: () => { active-- } },
      { msg: { type: 'result', is_error: false } },
    ])
  }
  runner.sendPrompt('s1', 'a')
  runner.sendPrompt('s1', 'b')
  runner.sendPrompt('s1', 'c')
  const queued = () => host.of('upsertSession').filter((a) => a[0] === 's1' && 'queued' in (a[1] as object)).map((a) => (a[1] as any).queued)
  assert.deepEqual(queued(), [0, 1, 2])
  gates[0]!.resolve()
  await new Promise((r) => setTimeout(r, 10))
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['a', 'b'])
  assert.deepEqual(queued(), [0, 1, 2, 1])
  gates[1]!.resolve()
  gates[2]!.resolve()
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['a', 'b', 'c'])
  assert.equal(maxActive, 1)
  assert.deepEqual(queued(), [0, 1, 2, 1, 0, 0])
})

test('a typed command is marked; not with files, not for other kinds', async (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  runner.sendPrompt('s1', '/compact now')
  await settle(runner.isRunning, 's1')
  runner.sendPrompt('s1', '[[files]]/look')
  await settle(runner.isRunning, 's1')
  runner.sendPrompt('s1', '[[other]]/x', undefined, 'c9')
  await settle(runner.isRunning, 's1')
  const evs = host.events('s1').filter((e) => e.id.startsWith('u:'))
  assert.deepEqual(evs[0]!.command, { command: '/compact' })
  assert.ok(!('command' in evs[1]!))
  assert.ok(!('command' in evs[2]!) && !('clientId' in evs[2]!))
  assert.ok(!('clientId' in evs[0]!))
})

test('takeQueued with and without behind; null once started or unknown', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt('s1', 'running')
  for (const p of ['a', 'b', 'c', 'd', 'e']) runner.sendPrompt('s1', p, undefined, 'cl')
  const ids = () => (host.sessions.get('s1')!.queue as any[]).map((e) => e.id as string)
  const [, idB, , idD] = ids()
  const takeQueued = runner.takeQueued
  const one = takeQueued('s1', idB!, false)!
  assert.deepEqual(one.map((e) => e.content), ['b'])
  assert.equal(one[0]!.clientId, 'cl')
  assert.deepEqual((host.sessions.get('s1')!.queue as any[]).map((e) => e.text), ['a', 'c', 'd', 'e'])
  const rest = takeQueued('s1', idD!, true)!
  assert.deepEqual(rest.map((e) => e.content), ['d', 'e'])
  assert.deepEqual((host.sessions.get('s1')!.queue as any[]).map((e) => e.text), ['a', 'c'])
  assert.equal(host.sessions.get('s1')!.queued, 2)
  assert.equal(takeQueued('s1', 'q:nope', false), null)
  assert.equal(takeQueued('nobody', idB!, true), null)
  gate.resolve()
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['running', 'a', 'c'])
  const first = host.of('upsertSession')
  void first
  assert.equal(takeQueued('s1', ids()[0] ?? 'q:x', false), null)
})

test('a prompt taken by the runner can no longer be taken back', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt('s1', 'x')
  runner.sendPrompt('s1', 'y')
  const idY = (host.sessions.get('s1')!.queue as any[])[0].id
  gate.resolve()
  await settle(runner.isRunning, 's1')
  assert.equal(runner.takeQueued('s1', idY, false), null)
})
