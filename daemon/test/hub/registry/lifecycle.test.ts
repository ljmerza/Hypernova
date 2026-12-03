// Removing, replacing, forgetting, restarts and the main agent's turn.

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, type Double } from './helpers.ts'

let fakes: Double[] = []
const fake = (...a: Parameters<typeof makeFake>) => {
  const f = makeFake(...a)
  fakes.push(f)
  return f
}
afterEach(() => {
  for (const f of fakes) f.cleanup()
  fakes = []
})

test('opening calls nothing on the host', () => {
  const h = fake()
  openRegistry(h)
  assert.equal(h.calls.length, 0)
})

test('removeFromHome makes its calls in order and ends with the final patch', () => {
  const realNow = Date.now
  try {
    Date.now = () => 123_456
    const h = fake()
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'busy', pid: 42 })
    reg.applyAgentList([{ id: 'j1', sessionId: 's1', cwd: '/w', state: 'failed' }])
    reg.mainStopped('s1')
    h.clearCalls()
    reg.removeFromHome('s1', 42, true)
    assert.deepEqual(
      h.calls.map((c) => [c.fn, ...c.args]),
      [
        ['dbg', 'session', 'removed', { session: 's1' }],
        ['setRemoval', 's1', 42, 123_456, true],
        ['resolveSession', 's1', false, 'removed'],
        ['forgetSessionAllowed', 's1'],
        ['endSessionAgents', 's1'],
        ['forgetBlocked', 's1'],
        ['runsAgain', 's1'],
        ['upsertSession', 's1', { condition: 'over', busyWith: null, inquiry: null, pid: null, pausedAway: false, engineOutdated: undefined, heldUp: null, reviewPrCount: undefined }],
      ],
    )
    assert.equal(reg.agentJobOf('s1'), null)
    assert.equal(reg.jobDied('s1'), null)
    assert.equal(reg.agentStopped('s1'), false)
    assert.equal(reg.mainIsIdle('s1'), false)
  } finally {
    Date.now = realNow
  }
})

test('removeFromHome defaults open to false and forgets a noted job', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.noteAgentJob('s1', 'j1')
  reg.removeFromHome('s1', null)
  assert.equal(h.called('setRemoval')[0]!.args[3], false)
  assert.deepEqual(h.removals.get('s1')!.pid, null)
  assert.equal(reg.agentJobOf('s1'), null)
})

test('the removed debug line is written literally in one call in the source', () => {
  const src = readFileSync(new URL('../../../src/hub/registry/registry.ts', import.meta.url), 'utf8')
  assert.equal(src.split("host.dbg('session', 'removed', { session: id })").length - 1, 1)
})

test('replaceSession carries what was allowed, forgets its job and turn, marks it replaced and removes the record', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy' })
  reg.applyAgentList([{ id: 'j1', sessionId: 's1', cwd: '/w', state: 'failed' }])
  reg.mainStopped('s1')
  h.clearCalls()
  reg.replaceSession('s1', 's2', 77)
  assert.deepEqual(
    h.calls.map((c) => [c.fn, ...c.args]),
    [
      ['carryAllowed', 's1', 's2'],
      ['forgetBlocked', 's1'],
      ['setReplaced', 's1', 's2', 77],
      ['removeRecord', 's1', 's2'],
    ],
  )
  assert.equal(reg.agentJobOf('s1'), null)
  assert.equal(reg.jobDied('s1'), null)
  assert.equal(reg.mainIsIdle('s1'), false)
  assert.equal(h.getSession('s1'), undefined)
})

test('forgetSession forgets its job, state and death, forgets what was blocked and removes the record', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.applyAgentList([{ id: 'j1', sessionId: 's1', cwd: '/w', state: 'failed' }])
  h.clearCalls()
  reg.forgetSession('s1')
  assert.deepEqual(h.calls.map((c) => [c.fn, ...c.args]), [['forgetBlocked', 's1'], ['removeRecord', 's1', undefined]])
  assert.equal(reg.agentJobOf('s1'), null)
  assert.equal(reg.agentStopped('s1'), false)
  assert.equal(reg.jobDied('s1'), null)
})

test('restart mark expires: isRestarting until the mark runs out, then dropped when asked', () => {
  const realNow = Date.now
  try {
    let now = 10_000
    Date.now = () => now
    const h = fake()
    const reg = openRegistry(h)
    assert.equal(reg.isRestarting('s1'), false)
    reg.markRestarting('s1', 5, 1000)
    assert.equal(reg.isRestarting('s1'), true)
    assert.equal(reg.isRestarting('s1', 10_999), true)
    assert.equal(reg.isRestarting('s1', 11_000), false, 'until > now')
    // Dropped when asked: even an earlier time no longer sees it.
    assert.equal(reg.isRestarting('s1', 10_500), false)
    reg.markRestarting('s1', null, 1000)
    now = 10_999
    assert.equal(reg.isRestarting('s1'), true)
    now = 11_001
    assert.equal(reg.isRestarting('s1'), false)
  } finally {
    Date.now = realNow
  }
})

test('clearRestarting: the restart did not happen', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.markRestarting('s1', 5, 60_000)
  reg.clearRestarting('s1')
  assert.equal(reg.isRestarting('s1'), false)
})

test('main turn: mainStopped, mainActive only after the Stop, mainEnded', () => {
  const realNow = Date.now
  try {
    Date.now = () => 1000
    const h = fake()
    const reg = openRegistry(h)
    assert.equal(reg.mainIsIdle('s1'), false)
    reg.mainActive('s1') // nothing to clear
    reg.mainStopped('s1')
    assert.equal(reg.mainIsIdle('s1'), true)
    reg.mainActive('s1') // same moment: not after
    assert.equal(reg.mainIsIdle('s1'), true)
    reg.mainActive('s1', 1001)
    assert.equal(reg.mainIsIdle('s1'), false)
    reg.mainStopped('s1')
    reg.mainEnded('s1')
    assert.equal(reg.mainIsIdle('s1'), false)
  } finally {
    Date.now = realNow
  }
})

test('each openRegistry is independent', () => {
  const h = fake()
  const a = openRegistry(h)
  const b = openRegistry(h)
  a.noteAgentJob('s1', 'j1')
  a.mainStopped('s1')
  a.markRestarting('s1', 1, 10_000)
  assert.equal(b.agentJobOf('s1'), null)
  assert.equal(b.mainIsIdle('s1'), false)
  assert.equal(b.isRestarting('s1'), false)
})
