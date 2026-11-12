import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, deferred, setup, settle, ticks } from './support.ts'

test('Stop with one queued prompt: dropped, exact words, no second Stopped., query interrupted, idle', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt('s1', 'running')
  runner.sendPrompt('s1', 'waiting', undefined, 'phone')
  await ticks()
  const interrupt = runner.interrupt
  await interrupt('s1')
  const n = host.events('s1').find((e) => e.kind === 'notice')!
  assert.match(n.id, /^n:[0-9a-f-]{36}$/)
  assert.equal(n.text, 'Stopped. 1 queued message wasn’t sent.')
  assert.equal(n.tone, 'info')
  assert.deepEqual(n.unsent, { reason: 'dropped', prompts: [{ text: 'waiting', clientId: 'phone' }] })
  assert.deepEqual(host.sessions.get('s1')!.queue, [])
  assert.equal(host.sessions.get('s1')!.queued, 0)
  assert.equal(fq.calls[0]!.q.interruptCalls, 1)
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls.length, 1)
  assert.equal(host.of('notice').length, 0)
  assert.ok(!host.events('s1').some((e) => e.kind === 'result'))
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.deepEqual(host.traces[0]!.ends, [0])
})

test('Stop with three queued prompts: the plural words', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }])
  runner.sendPrompt('s1', 'running')
  for (const p of ['a', 'b', 'c']) runner.sendPrompt('s1', p)
  await ticks()
  await runner.interrupt('s1')
  const n = host.events('s1').find((e) => e.kind === 'notice')!
  assert.equal(n.text, 'Stopped. 3 queued messages weren’t sent.')
  assert.deepEqual((n.unsent as any).prompts.map((p: any) => p.text), ['a', 'b', 'c'])
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls.length, 1)
})

test('Stop with nothing queued says Stopped. once at the end', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }])
  runner.sendPrompt('s1', 'running')
  await ticks()
  await runner.interrupt('s1')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(host.of('notice'), [['s1', 'Stopped.', 'info']])
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  // the result after a Stop adds nothing (no result event, no cost)
  assert.ok(!host.events('s1').some((e) => e.kind === 'result'))
  assert.equal(host.sessions.get('s1')!.costUsd, undefined)
})

test('the controller is aborted when the query interrupt throws', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  fq.interruptThrows = true
  fq.scripts.push([{ wait: new Promise(() => {}) }])
  runner.sendPrompt('s1', 'running')
  await ticks()
  await runner.interrupt('s1')
  assert.equal(fq.calls[0]!.options.abortController.signal.aborted, true)
  await settle(runner.isRunning, 's1')
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.deepEqual(host.of('notice'), [['s1', 'Stopped.', 'info']])
  assert.equal(host.of('notice').filter((n) => String(n[1]).startsWith('Claude Code stopped')).length, 0)
})

test('Stop when idle or unknown does nothing', async (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const before = host.calls.length
  await runner.interrupt('s1')
  await runner.interrupt('nobody')
  assert.equal(host.calls.length, before)
})

test('a Stop while the SDK loads: the turn does not start', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const load = deferred<void>()
  const real = host.loadQuery
  host.loadQuery = async () => { await load.promise; return real() }
  runner.sendPrompt('s1', 'running')
  runner.sendPrompt('s1', 'next')
  await runner.interrupt('s1')
  load.resolve()
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls.length, 0)
  assert.equal(host.of('notice').length, 0) // the dropped-prompts notice already said it
  assert.equal(host.events('s1').filter((e) => e.kind === 'notice').length, 1)
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  // and with nothing queued it says Stopped.
  host.loadQuery = async () => { await new Promise((r) => setTimeout(r, 5)); return real() }
  runner.sendPrompt('s1', 'again')
  await runner.interrupt('s1')
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls.length, 0)
  assert.deepEqual(host.of('notice'), [['s1', 'Stopped.', 'info']])
})

test('a Stop while approved MCP settings load: the query never starts, the trace ends with 0', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1', { approvedMcpOnly: true })
  const mcp = deferred<{ settings: string; strict: boolean }>()
  host.approvedMcp = () => mcp.promise
  runner.sendPrompt('s1', 'go')
  await ticks()
  await runner.interrupt('s1')
  mcp.resolve({ settings: '{}', strict: false })
  await settle(runner.isRunning, 's1')
  assert.equal(fq.calls.length, 0)
  assert.deepEqual(host.traces[0]!.ends, [0])
  assert.deepEqual(host.of('notice'), [['s1', 'Stopped.', 'info']])
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

test('a Stop from an earlier turn is forgotten: a prompt sent after a Stop runs normally', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }])
  runner.sendPrompt('s1', 'one')
  await ticks()
  const stopping = runner.interrupt('s1')
  runner.sendPrompt('s1', 'two') // sent after the Stop: not dropped
  await stopping
  await settle(runner.isRunning, 's1')
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['one', 'two'])
  assert.ok(host.events('s1').some((e) => e.kind === 'result' && e.ok === true))
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})
