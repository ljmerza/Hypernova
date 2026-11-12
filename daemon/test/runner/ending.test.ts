import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addSession, deferred, setup, settle, ticks } from './support.ts'

const toolUse = (id: string, name: string) => ({ type: 'assistant', message: { id: 'a-' + id, content: [{ type: 'tool_use', id, name, input: {} }] } })

test('running tool events close done after a good turn; launchers stay running; older events left alone', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const p = host.ensureParsed(host.sessions.get('s1')!)
  const old = { id: 'old', kind: 'tool', ts: 1, name: 'Bash', status: 'running' }
  p.events.push(old)
  p.byId.set('old', old)
  fq.scripts.push([{ msg: toolUse('b', 'Bash') }, { msg: toolUse('w', 'Task') }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt('s1', 'go')
  await settle(runner.isRunning, 's1')
  assert.equal(p.byId.get('b')!.status, 'done')
  assert.equal(p.byId.get('w')!.status, 'running')
  assert.equal(old.status, 'running')
  assert.ok(host.of('emitEvent').some((a) => a[1] === 'b'))
  assert.ok(!host.of('emitEvent').some((a) => a[1] === 'w' || a[1] === 'old'))
  assert.deepEqual(host.traces[0]!.ends, [0])
  assert.equal(runner.runningQuery('s1'), null)
})

test('after a Stop running tools close error; a launcher stays running unless aborted', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ msg: toolUse('b', 'Bash') }, { msg: toolUse('w', 'Agent') }, { wait: gate.promise }])
  runner.sendPrompt('s1', 'go')
  await ticks()
  await runner.interrupt('s1')
  await settle(runner.isRunning, 's1')
  const p = host.parsed.get('s1')!
  assert.equal(p.byId.get('b')!.status, 'error')
  assert.equal(p.byId.get('w')!.status, 'running')
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

test('aborted (interrupt throws): launchers close error too', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  fq.interruptThrows = true
  const gate = deferred()
  fq.scripts.push([{ msg: toolUse('w', 'Workflow') }, { wait: gate.promise }])
  runner.sendPrompt('s1', 'go')
  await ticks()
  const ctrl = fq.calls[0]!.options.abortController
  await runner.interrupt('s1')
  assert.equal(ctrl.signal.aborted, true)
  await settle(runner.isRunning, 's1')
  assert.equal(host.parsed.get('s1')!.byId.get('w')!.status, 'error')
  assert.deepEqual(host.of('notice').map((a) => a[1]), ['Stopped.'])
  assert.equal(host.sessions.get('s1')!.state, 'idle')
})

test('a stream that throws: error notice, state error, trace ended once with 1, tools closed, next prompt runs', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  fq.scripts.push([
    { msg: { type: 'stream_event', event: { type: 'message_start', message: { id: 'm' } } } },
    { msg: { type: 'stream_event', event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'half' } } } },
    { msg: toolUse('b', 'Bash') },
    { throw: new Error('process exited with code 1') },
  ])
  runner.sendPrompt('s1', 'one')
  runner.sendPrompt('s1', 'two')
  await settle(runner.isRunning, 's1')
  assert.deepEqual(host.of('notice')[0], ['s1', 'Claude Code stopped with an error: process exited with code 1', 'error'])
  const errIdx = host.calls.findIndex((c) => c.fn === 'setState' && c.args[1] === 'error')
  assert.ok(errIdx > 0)
  // no idle between the failure and the error state
  const ends = host.calls.slice(0, errIdx).filter((c) => c.fn === 'setState').map((c) => c.args[1])
  assert.ok(!ends.slice(1).includes('idle'))
  assert.deepEqual(host.traces.map((tr) => tr.ends), [[1], [0]])
  const p = host.parsed.get('s1')!
  assert.equal(p.byId.get('t:m')!.streaming, false)
  assert.equal(p.byId.get('b')!.status, 'done')
  assert.deepEqual(fq.calls.map((c) => c.prompt), ['one', 'two'])
  assert.equal(host.sessions.get('s1')!.state, 'idle')
  assert.ok(host.of('log').some((l) => l.includes('s1')))
})

test('a stream ending without a result ends in error state', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  fq.scripts.push([])
  runner.sendPrompt('s1', 'one')
  await settle(runner.isRunning, 's1')
  assert.equal(host.sessions.get('s1')!.state, 'error')
  assert.deepEqual(host.traces[0]!.ends, [0])
  assert.equal(host.of('notice').length, 0)
})

test('runningQuery is the very query object while running, null after; isRunning around a turn', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  addSession(host, 's1')
  const gate = deferred()
  fq.scripts.push([{ wait: gate.promise }, { msg: { type: 'result', is_error: false } }])
  const { runningQuery, isRunning } = runner
  assert.equal(isRunning('s1'), false)
  assert.equal(runningQuery('s1'), null)
  runner.sendPrompt('s1', 'go')
  assert.equal(isRunning('s1'), true)
  assert.equal(runningQuery('s1'), null) // the SDK is loading
  await ticks()
  const q = runningQuery('s1') as any
  assert.equal(q, fq.calls[0]!.q)
  assert.equal(q.extra(), 'more methods')
  gate.resolve()
  await settle(isRunning, 's1')
  assert.equal(isRunning('s1'), false)
  assert.equal(runningQuery('s1'), null)
})
