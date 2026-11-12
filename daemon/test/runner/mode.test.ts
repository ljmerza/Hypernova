import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, deferred, setup, settle, ticks } from './support.ts'

test('setMode at rest: saved, upserted, now; unknown session: now and nothing else', async (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const setMode = runner.setMode
  assert.equal(await setMode('s1', 'acceptEdits'), 'now')
  assert.equal(host.managed.get('s1')!.permissionMode, 'acceptEdits')
  assert.equal(host.sessions.get('s1')!.permissionMode, 'acceptEdits')
  const n = host.calls.length
  assert.equal(await setMode('nobody', 'plan'), 'now')
  assert.equal(host.calls.length, n)
})

test('setMode mid-turn asks the query; Bypass never passed; errors ignored', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const calls: string[] = []
  const q = { setPermissionMode: async (m: string) => { calls.push(m) } }
  runner.testTurn('s1', q)
  assert.equal(runner.isRunning('s1'), true)
  assert.equal(runner.runningQuery('s1') as unknown, q)
  assert.equal(await runner.setMode('s1', 'plan'), 'next_turn')
  assert.equal(await runner.setMode('s1', 'bypassPermissions'), 'next_turn')
  assert.deepEqual(calls, ['plan'])
  assert.equal(host.managed.get('s1')!.permissionMode, 'bypassPermissions')
  runner.testTurn('s1', { setPermissionMode: () => { throw new Error('sync') } })
  assert.equal(await runner.setMode('s1', 'default'), 'next_turn')
  runner.testTurn('s1', { setPermissionMode: () => Promise.reject(new Error('async')) })
  assert.equal(await runner.setMode('s1', 'acceptEdits'), 'next_turn')
  runner.testTurn('s1', null)
  assert.equal(runner.isRunning('s1'), false)
  assert.equal(runner.runningQuery('s1'), null)
  assert.equal(await runner.setMode('s1', 'plan'), 'now')
  void fq
})

test('setMode during a real turn reaches the fake query; before the query exists it is now', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  fq.modeThrows = 'async'
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt('s1', 'go')
  assert.equal(await runner.setMode('s1', 'plan'), 'now')
  await ticks()
  assert.equal(await runner.setMode('s1', 'acceptEdits'), 'next_turn')
  assert.deepEqual(fq.calls[0]!.q.modeCalls, ['acceptEdits'])
  gate.resolve()
  await settle(runner.isRunning, 's1')
  runner.sendPrompt('s1', 'next')
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls[1]!.options.permissionMode, 'acceptEdits')
})

test('setEffort at rest and mid-turn', (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { effort: 'low' })
  const setEffort = runner.setEffort
  assert.equal(setEffort('s1', 'high'), 'now')
  assert.equal(host.managed.get('s1')!.effort, 'high')
  assert.equal(host.sessions.get('s1')!.effort, 'high')
  const saves = host.of('saveManaged').length
  runner.testTurn('s1', { setPermissionMode: async () => {} })
  assert.equal(setEffort('s1', 'high'), 'next_turn')
  assert.equal(host.of('saveManaged').length, saves) // unchanged: not saved again
  assert.deepEqual(host.of('upsertSession').at(-1), ['s1', { effort: 'high' }])
  assert.equal(setEffort('nobody', 'max'), 'now')
  assert.deepEqual(host.of('upsertSession').at(-1), ['nobody', { effort: 'max' }])
})

test('sdkAwayRule is never; every function works taken off the object', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const { childEnv, createSession, prepareFork, sendPrompt, takeQueued, interrupt, setMode, setEffort, isRunning, runningQuery, sdkAwayRule, testTurn } = runner
  assert.equal(sdkAwayRule(), 'never')
  assert.equal(childEnv({}).HYPERNOVA_MANAGED, '1')
  const id = createSession({ cwd: '/w' })
  const fork = prepareFork(id, '/w', 'anthropic')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }])
  assert.equal(sendPrompt(id, 'a'), false)
  assert.equal(sendPrompt(id, 'b'), true)
  const qid = (host.sessions.get(id)!.queue as any[])[0].id
  assert.equal(takeQueued(id, qid, false)!.length, 1)
  assert.equal(isRunning(id), true)
  await ticks()
  assert.ok(runningQuery(id))
  assert.equal(await setMode(id, 'plan'), 'next_turn')
  assert.equal(setEffort(id, 'low'), 'next_turn')
  await interrupt(id)
  await settle(isRunning, id)
  testTurn(fork, null)
  assert.equal(isRunning(fork), false)
})
