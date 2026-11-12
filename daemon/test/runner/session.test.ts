import { test } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { setup, settle } from './support.ts'

test('createSession saves the record and first fields; title from the prompt', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const before = Date.now()
  const id = runner.createSession({ cwd: '/w', providerId: 'or', prompt: 'Fix the bug\nplease', model: 'opus' })
  const m = host.managed.get(id)!
  assert.match(id, /^[0-9a-f-]{36}$/)
  assert.ok(m.createdAt >= before)
  assert.deepEqual(m, { id, cwd: '/w', providerId: 'or', model: 'opus', permissionMode: 'default', createdAt: m.createdAt, title: 'Fix the bug' })
  const up = host.of('upsertSession').find((a) => a[0] === id && (a[1] as any).origin)!
  assert.deepEqual(up[1], {
    cwd: '/w', origin: 'hypernova', state: 'starting', title: 'Fix the bug', providerId: 'or', model: 'opus', effort: null,
    permissionMode: 'default', createdAt: m.createdAt, lastActivityAt: (up[1] as any).lastActivityAt,
  })
  assert.ok(host.parsed.has(id))
  assert.equal(runner.isRunning(id), true)
  await settle(runner.isRunning, id)
  assert.equal(fq.calls.length, 1)
  assert.equal(fq.calls[0]!.prompt, 'Fix the bug\nplease')
  assert.equal(fq.calls[0]!.options.sessionId, id)
  assert.equal(fq.calls[0]!.options.resume, undefined)
})

test('createSession: title from opts.title, else New session; effort/context/approvedMcpOnly only when given', (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  const a = runner.createSession({ cwd: '/w', title: '  My title  ', effort: 'high', context: 'carried', approvedMcpOnly: true, model: '', permissionMode: 'plan' })
  const ma = host.managed.get(a)!
  assert.equal(ma.title, 'My title')
  assert.equal(ma.effort, 'high')
  assert.equal(ma.context, 'carried')
  assert.equal(ma.approvedMcpOnly, true)
  assert.equal(ma.model, null)
  assert.equal(ma.permissionMode, 'plan')
  assert.equal(ma.providerId, 'anthropic')
  assert.ok(!('engine' in ma) && !('forkFrom' in ma))
  assert.equal(host.sessions.get(a)!.effort, 'high')

  const b = runner.createSession({ cwd: '/w', effort: '', context: '', approvedMcpOnly: false })
  const mb = host.managed.get(b)!
  assert.equal(mb.title, 'New session')
  assert.ok(!('effort' in mb) && !('context' in mb) && !('approvedMcpOnly' in mb))
  assert.equal(host.sessions.get(b)!.effort, null)
})

test('createSession without a prompt leaves the session idle and starts nothing', (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const id = runner.createSession({ cwd: '/w', prompt: '   ' })
  assert.equal(host.sessions.get(id)!.state, 'idle')
  assert.equal(runner.isRunning(id), false)
  assert.equal(fq.calls.length, 0)
  assert.equal(host.of('loadQuery').length, 0)
})

test('createSession with a deleted provider: the error passes out, nothing saved or shown', (t) => {
  const { host, runner } = setup()
  t.after(() => host.cleanup())
  assert.throws(() => runner.createSession({ cwd: '/w', providerId: 'gone', prompt: 'hi' }), (e: any) => e.code === 'no_provider' && e.status === 404)
  assert.equal(host.managed.size, 0)
  assert.equal(host.sessions.size, 0)
  assert.equal(host.of('upsertSession').length, 0)
})

test('createSession with forkFrom seeds and the first query forks', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const id = runner.createSession({ cwd: '/w', prompt: 'go on', forkFrom: 'parent-1' })
  assert.deepEqual(host.of('seedFrom'), [[id, 'parent-1']])
  await settle(runner.isRunning, id)
  const o = fq.calls[0]!.options
  assert.equal(o.resume, 'parent-1')
  assert.equal(o.forkSession, true)
  assert.equal(o.sessionId, id)
})

test('prepareFork: the record, then the first prompt forks, then a later one resumes the fork', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const prepareFork = runner.prepareFork
  const id = prepareFork('parent-9', '/w', 'or')
  const m = host.managed.get(id)!
  assert.deepEqual(m, { id, cwd: '/w', providerId: 'or', model: null, permissionMode: 'default', createdAt: m.createdAt, title: 'New session', forkFrom: 'parent-9' })
  const s = host.sessions.get(id)!
  assert.equal(s.state, 'idle')
  assert.equal(s.origin, 'hypernova')
  assert.equal(s.model, null)
  assert.equal(s.title, 'New session')
  assert.deepEqual(host.of('seedFrom'), [[id, 'parent-9']])
  assert.ok(host.parsed.has(id))
  assert.equal(host.managed.get(prepareFork('p', '/w', 'or', 'Titled'))!.title, 'Titled')

  // first prompt: the transcript gets written during the turn
  fq.scripts.push([{ run: () => host.existing.add(s.transcriptPath) }, { msg: { type: 'result', is_error: false } }])
  runner.sendPrompt(id, 'first')
  await settle(runner.isRunning, id)
  assert.equal(fq.calls[0]!.options.resume, 'parent-9')
  assert.equal(fq.calls[0]!.options.forkSession, true)
  assert.equal(fq.calls[0]!.options.sessionId, id)
  assert.ok(!('forkFrom' in host.managed.get(id)!))

  runner.sendPrompt(id, 'second')
  await settle(runner.isRunning, id)
  assert.equal(fq.calls[1]!.options.resume, id)
  assert.equal(fq.calls[1]!.options.forkSession, undefined)
  assert.equal(fq.calls[1]!.options.sessionId, undefined)
})

test('a fork turn that fails before writing anything forks again with the next prompt', async (t) => {
  const { host, runner, fq } = setup()
  t.after(() => host.cleanup())
  const id = runner.prepareFork('parent-2', '/w', 'anthropic')
  fq.scripts.push([{ throw: new Error('boom') }])
  runner.sendPrompt(id, 'one')
  await settle(runner.isRunning, id)
  assert.equal(host.managed.get(id)!.forkFrom, 'parent-2')
  runner.sendPrompt(id, 'two')
  await settle(runner.isRunning, id)
  assert.equal(fq.calls[1]!.options.resume, 'parent-2')
  assert.equal(fq.calls[1]!.options.forkSession, true)
  void join
})
