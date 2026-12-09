// Change 5: headless runs the server didn't start (`host.headlessRun(id, entrypoint)` passes an entry over).

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, type Double, type FakeOptions } from './helpers.ts'

let fakes: Double[] = []
const fake = (o: FakeOptions = {}) => {
  const f = makeFake(o)
  fakes.push(f)
  return f
}
afterEach(() => {
  for (const f of fakes) f.cleanup()
  fakes = []
})

const P = process.pid

test('change 5: an interactive sdk-cli entry the host calls headless makes no record, no upsert, no broadcast and is not open', () => {
  const h = fake()
  h.headlessRule = () => true
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { entrypoint: 'sdk-cli', status: 'busy', name: 'derived name' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1'), undefined)
  assert.equal(h.recs.size, 0)
  assert.deepEqual(h.upserts('s1'), [])
  assert.deepEqual(h.called('broadcast'), [])
  assert.deepEqual(h.called('noteProcess'), [])
  assert.deepEqual(h.called('ensureParsed'), [])
  assert.deepEqual(h.called('resend'), [])
  assert.deepEqual(h.called('noteOpen').map((c) => c.args[0]), [[]])
  assert.deepEqual(h.headlessCalls, [{ id: 's1', entrypoint: 'sdk-cli' }])
})

test('change 5: the same entry with the host answering false is live and gets its record', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { entrypoint: 'sdk-cli', status: 'busy' }))
  reg.pollRegistry()
  assert.deepEqual(h.headlessCalls, [{ id: 's1', entrypoint: 'sdk-cli' }])
  const r = h.getSession('s1')
  assert.ok(r)
  assert.equal(r.pid, P)
  assert.equal(r.condition, 'busy')
  assert.deepEqual(h.called('noteOpen').map((c) => c.args[0]), [['s1']])
})

test('change 5: an entry with no entrypoint is asked with it absent and is live when the answer is false', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1'))
  reg.pollRegistry()
  assert.equal(h.headlessCalls.length, 1)
  assert.equal(h.headlessCalls[0]!.id, 's1')
  assert.equal(h.headlessCalls[0]!.entrypoint, undefined)
  assert.equal(h.getSession('s1')!.pid, P)
})

test('change 5: an entrypoint that is not a string is passed as read', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { entrypoint: 7 }))
  reg.pollRegistry()
  assert.deepEqual(h.headlessCalls, [{ id: 's1', entrypoint: 7 }])
  assert.equal(h.getSession('s1')!.pid, P)
})

test('change 5: each entry asks once per poll', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { entrypoint: 'cli' }))
  reg.pollRegistry()
  reg.pollRegistry()
  assert.deepEqual(h.headlessCalls, [
    { id: 's1', entrypoint: 'cli' },
    { id: 's1', entrypoint: 'cli' },
  ])
})

test('change 5: a session with a pid from an earlier poll that the host now calls headless ends like any process gone away', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { entrypoint: 'sdk-cli', status: 'busy' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.pid, P)
  h.headlessRule = (id, ep) => id === 's1' && ep === 'sdk-cli'
  h.clearCalls()
  reg.pollRegistry()
  assert.deepEqual(h.upserts('s1'), [{ condition: 'over', busyWith: null, pid: null, engineOutdated: undefined }])
  assert.equal(h.getSession('s1')!.condition, 'over')
  assert.equal(h.getSession('s1')!.pid, null)
  // Its process is still alive: its agents didn't stop.
  assert.deepEqual(h.called('endSessionAgents'), [])
  assert.deepEqual(h.called('noteProcess'), [])
})

test('change 5: an SDK session is passed over before headlessRun is asked', () => {
  const h = fake({ sdk: new Set(['sdk']) })
  h.headlessRule = () => true
  const reg = openRegistry(h)
  h.writeEntry(P, entry('sdk', { entrypoint: 'sdk-ts' }))
  reg.pollRegistry()
  assert.deepEqual(h.headlessCalls, [])
  assert.equal(h.recs.size, 0)
})

test('change 5: a job process that counts is passed over too when the host calls it headless', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.applyAgentList([{ id: 'j1', sessionId: 's1', cwd: '/w', state: 'working', startedAt: 3000 }])
  assert.equal(h.getSession('s1')!.condition, 'launching')
  h.headlessRule = () => true
  h.clearCalls()
  h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'busy', entrypoint: 'sdk-cli' }))
  reg.pollRegistry()
  assert.deepEqual(h.headlessCalls, [{ id: 's1', entrypoint: 'sdk-cli' }])
  assert.equal(h.getSession('s1')!.pid, null)
  assert.equal(h.getSession('s1')!.condition, 'launching')
  assert.deepEqual(
    h.upserts('s1').filter((p) => 'pid' in p || 'condition' in p),
    [],
  )
  assert.deepEqual(h.called('noteProcess'), [])
  assert.deepEqual(h.called('installedClaudeVersion'), [])
})

test('change 5: applyAgentList never asks headlessRun', () => {
  const h = fake()
  h.headlessRule = () => true
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', entrypoint: 'sdk-cli' }))
  reg.applyAgentList([
    { id: 'j1', sessionId: 's1', cwd: '/w', state: 'working', startedAt: 3000 },
    { id: 'j2', sessionId: 's2', cwd: '/w', state: 'done', startedAt: 3000 },
  ])
  assert.deepEqual(h.headlessCalls, [])
  assert.ok(h.getSession('s1'))
  assert.ok(h.getSession('s2'))
})
