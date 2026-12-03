// applyAgentList: pass-overs, new records, names, /clear, the grace for a just-noted job, forgetting, needs.

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, type Double } from './helpers.ts'
import type { AgentJob } from '../../../src/hub/registry/contract.ts'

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

const job = (id: string, sessionId: string, extra: Partial<AgentJob> = {}): AgentJob => ({ id, sessionId, cwd: '/w', state: 'working', startedAt: 3000, ...extra })

test('list passes over jobs without id, sessionId or cwd, SDK sessions, hidden cwds and replaced sessions', () => {
  const h = fake({ sdk: new Set(['sdk']), hiddenCwds: new Set(['/hidden']) })
  h.replaced.set('rep', { at: 1, pid: null, by: 'x' })
  const reg = openRegistry(h)
  reg.applyAgentList([
    job('', 'a'),
    job('j', ''),
    job('j', 'b', { cwd: '' }),
    { id: 'j', sessionId: 'c' } as unknown as AgentJob,
    job('j1', 'sdk'),
    job('j2', 'hid', { cwd: '/hidden' }),
    job('j3', 'rep'),
  ])
  assert.equal(h.recs.size, 0)
  for (const id of ['a', 'b', 'c', 'sdk', 'hid', 'rep']) assert.equal(reg.agentJobOf(id), null)
  assert.deepEqual(h.called('seeJobs')[0]!.args[0], [])
})

test('list notes the job and its state; agentStopped for stopped, done and failed', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 's1', { state: 'working' }), job('j2', 's2', { state: 'done' }), job('j3', 's3', { state: null })])
  assert.equal(reg.agentJobOf('s1'), 'j1')
  assert.equal(reg.agentStopped('s1'), false)
  assert.equal(reg.agentStopped('s2'), true)
  assert.equal(reg.agentStopped('s3'), false)
  const seen = h.called('seeJobs')[0]!.args[0] as Array<Record<string, unknown>>
  assert.equal(seen[2]!.state, '')
})

test('list new record: recentTime from the transcript time, madeTime from startedAt', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeTranscript('/w', 's1', 1_700_000_000_000)
  reg.applyAgentList([job('j1', 's1', { state: 'done', startedAt: 1_600_000_000_000 })])
  assert.deepEqual(h.upserts('s1')[0], { workFolder: '/w', startedIn: 'tty', condition: 'over', recentTime: 1_700_000_000_000, madeTime: 1_600_000_000_000 })
})

test('list new record: without a transcript, recentTime is startedAt, else now', () => {
  const realNow = Date.now
  try {
    Date.now = () => 55_555
    const h = fake()
    const reg = openRegistry(h)
    reg.applyAgentList([job('j1', 's1', { state: 'done', startedAt: 3000 }), job('j2', 's2', { state: 'done', startedAt: null })])
    assert.equal(h.upserts('s1')[0]!.recentTime, 3000)
    assert.equal(h.upserts('s1')[0]!.madeTime, 3000)
    assert.equal(h.upserts('s2')[0]!.recentTime, 55_555)
    assert.equal(h.upserts('s2')[0]!.madeTime, 55_555)
  } finally {
    Date.now = realNow
  }
})

test('list states without a process: working launching, blocked your_turn, done/stopped resting; a held record is not recreated', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j2', { state: 'blocked', sessionId: 's2', needs: 'Should I push?' })
  reg.applyAgentList([job('j1', 's1'), job('j2', 's2', { state: 'blocked' }), job('j3', 's3', { state: 'done' }), job('j4', 's4', { state: 'stopped' })])
  assert.equal(h.getSession('s1')!.condition, 'launching')
  assert.equal(h.getSession('s2')!.condition, 'your_turn')
  assert.equal(h.getSession('s2')!.inquiry, 'Should I push?')
  assert.equal(h.getSession('s3')!.condition, 'resting')
  assert.equal(h.getSession('s4')!.condition, 'resting')
  h.clearCalls()
  reg.applyAgentList([job('j1', 's1'), job('j2', 's2', { state: 'blocked' }), job('j3', 's3', { state: 'done' }), job('j4', 's4', { state: 'stopped' })])
  assert.equal(h.upserts().length, 0, 'nothing differs: no upsert')
})

test('list with a process: the poll decides its state', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy', pid: process.pid })
  reg.applyAgentList([job('j1', 's1', { state: 'done' })])
  assert.equal(h.getSession('s1')!.condition, 'busy')
  assert.equal(h.upserts('s1').length, 0)
})

test('list name titles only a New session, cut to 80', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s2', { heading: 'Kept title' })
  const long = 'n'.repeat(120)
  reg.applyAgentList([job('j1', 's1', { name: long }), job('j2', 's2', { name: 'other' })])
  assert.equal(h.getSession('s1')!.heading.length, 80)
  assert.equal(h.getSession('s2')!.heading, 'Kept title')
})

test('list /clear in a job moves held prompts and the cleared title to the new session', () => {
  const h = fake({ cleared: new Set(['old>new']) })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 'old')])
  reg.applyAgentList([job('j1', 'new'), job('j2', 'unrelated')])
  assert.deepEqual(h.called('moveHeld').map((c) => c.args), [['old', 'new']])
  assert.deepEqual(h.called('carryClearedTitle').map((c) => c.args), [['old', 'new']])
  assert.equal(reg.agentJobOf('new'), 'j1')
})

test('list /clear without the link noted moves nothing', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 'old')])
  reg.applyAgentList([job('j1', 'new')])
  assert.equal(h.called('moveHeld').length, 0)
})

test('poll /clear in a job process moves held prompts like the list does', () => {
  const h = fake({ cleared: new Set(['old>new']) })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 'old'), job('j1', 'new')])
  h.clearCalls()
  h.writeEntry(process.pid, entry('new', { kind: 'bg', jobId: 'j1', status: 'busy' }))
  reg.pollRegistry()
  assert.deepEqual(h.called('moveHeld').map((c) => c.args), [['old', 'new']])
})

test('list keeps a just-noted job for 15 seconds when a list does not name it, then forgets it', () => {
  const realNow = Date.now
  try {
    let now = 1_000_000
    Date.now = () => now
    const h = fake({ transcripts: new Set(['s1']) })
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'launching' })
    reg.noteAgentJob('s1', 'j1')
    assert.equal(reg.agentJobOf('s1'), 'j1')
    assert.equal(reg.agentStopped('s1'), false)
    now += 14_999
    reg.applyAgentList([])
    assert.equal(reg.agentJobOf('s1'), 'j1')
    assert.equal(h.getSession('s1')!.condition, 'launching')
    now += 1
    reg.applyAgentList([])
    assert.equal(reg.agentJobOf('s1'), null)
    assert.equal(h.getSession('s1')!.condition, 'over')
  } finally {
    Date.now = realNow
  }
})

test('list forgets an unnamed job: a conversation (transcript or managed) ends, a shell job is forgotten', () => {
  const h = fake({ transcripts: new Set(['conv']), managed: new Set(['mgd']) })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 'conv'), job('j2', 'mgd'), job('j3', 'shell'), job('j4', 'withpid'), job('j5', 'ended', { state: 'done' })])
  h.getSession('withpid')!.pid = process.pid
  h.getSession('withpid')!.condition = 'busy'
  h.getSession('ended')!.condition = 'over'
  h.clearCalls()
  reg.applyAgentList([])
  assert.deepEqual(h.upserts('conv'), [{ condition: 'over', busyWith: null }])
  assert.deepEqual(h.upserts('mgd'), [{ condition: 'over', busyWith: null }])
  assert.equal(h.getSession('shell'), undefined)
  assert.deepEqual(h.called('removeRecord').map((c) => c.args[0]), ['shell'])
  assert.deepEqual(h.called('forgetBlocked').map((c) => c.args[0]), ['shell'])
  assert.equal(h.getSession('withpid')!.condition, 'busy')
  assert.equal(h.getSession('ended')!.condition, 'over', 'an ended record is left alone')
  assert.equal(h.upserts('ended').length, 0)
  for (const id of ['conv', 'mgd', 'shell', 'withpid']) assert.equal(reg.agentJobOf(id), null)
})

test('list needs: a hook failure prefix is removed and the rest cut to 300', () => {
  const h = fake()
  const reg = openRegistry(h)
  const ask = 'Why ' + 'x'.repeat(400)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: `  PermissionRequest hook failed: socket hang up ·   ${ask}  ` })
  h.writeJobState('j2', { state: 'blocked', sessionId: 's2', needs: 'PermissionRequest hook failed: socket hang up · approve Bash: ls' })
  h.addRec('s2', { tty: { ref: 't' } })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' }), job('j2', 's2', { state: 'blocked' })])
  const q = h.getSession('s1')!.inquiry as string
  assert.equal(q.length, 300)
  assert.ok(q.startsWith('Why xxx'))
  // The ask is a dialog's needs once the prefix is gone: with a terminal, no question.
  assert.equal(h.getSession('s2')!.condition, 'your_turn')
  assert.equal(h.getSession('s2')!.inquiry, null)
})

test('list needs: unreadable, missing or empty needs leave a blocked job needing you with no question', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', '{oops')
  h.writeJobState('j2', { state: 'blocked', sessionId: 's2' })
  h.writeJobState('j3', { state: 'blocked', sessionId: 's3', needs: '   ' })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' }), job('j2', 's2', { state: 'blocked' }), job('j3', 's3', { state: 'blocked' }), job('j4', 's4', { state: 'blocked' })])
  for (const id of ['s1', 's2', 's3', 's4']) {
    assert.equal(h.getSession(id)!.condition, 'your_turn', id)
    assert.equal(h.getSession(id)!.inquiry, null, id)
  }
})

test('list needs: dialog needs (approve, answer, awaiting input) are not questions with a terminal, are without', () => {
  const h = fake()
  const reg = openRegistry(h)
  const needs = ['approve Edit: a.ts', 'answer: pick one', 'awaiting input…']
  needs.forEach((n, i) => {
    h.writeJobState(`t${i}`, { state: 'blocked', needs: n })
    h.writeJobState(`n${i}`, { state: 'blocked', needs: n })
    h.addRec(`st${i}`, { tty: { ref: 'x' } })
  })
  reg.applyAgentList(needs.flatMap((_, i) => [job(`t${i}`, `st${i}`, { state: 'blocked' }), job(`n${i}`, `sn${i}`, { state: 'blocked' })]))
  needs.forEach((n, i) => {
    assert.equal(h.getSession(`st${i}`)!.inquiry, null)
    assert.equal(h.getSession(`sn${i}`)!.inquiry, n)
  })
})

test('agentJobState reads state and sessionId from the state file; null when unreadable or not an object', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'working', sessionId: 's1' })
  h.writeJobState('j2', { state: '', sessionId: 5 })
  h.writeJobState('j3', '[1]')
  h.writeJobState('j4', 'nope')
  assert.deepEqual(reg.agentJobState('j1'), { state: 'working', sessionId: 's1' })
  assert.deepEqual(reg.agentJobState('j2'), { state: null, sessionId: null })
  assert.equal(reg.agentJobState('j3'), null)
  assert.equal(reg.agentJobState('j4'), null)
  assert.equal(reg.agentJobState('missing'), null)
  assert.equal(reg.agentJobState('../sessions'), null)
})

test('list death reason change is noted and re-sent', () => {
  const ends = new Map([['j1', { state: 'failed', reason: 'a', respawning: false }]])
  const h = fake({ jobEnds: ends })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 's1', { state: 'failed' })])
  ends.set('j1', { state: 'failed', reason: 'b', respawning: false })
  h.clearCalls()
  reg.applyAgentList([job('j1', 's1', { state: 'failed' })])
  assert.deepEqual(reg.jobDied('s1'), { reason: 'b' })
  assert.deepEqual(h.called('resend').map((c) => c.args[0]), ['s1'])
})

test('list: a job removed with no process and listed with no pid is judged by its start time alone (resumed after the removal comes back)', () => {
  const realNow = Date.now
  try {
    Date.now = () => 50_000
    // Listed with no pid, started after the removal: resumed, mark cleared, back on Home.
    const h = fake()
    const reg = openRegistry(h)
    const pids: unknown[] = []
    const real = h.stoppedProcess
    h.stoppedProcess = (mark, pid, startedAt) => {
      pids.push(pid)
      return real(mark, pid, startedAt)
    }
    reg.removeFromHome('s1', null)
    assert.equal(h.removals.get('s1')!.pid, null)
    const listed = { id: 'j1', sessionId: 's1', cwd: '/w', state: 'working', startedAt: 60_000 } as AgentJob
    assert.equal('pid' in listed, false)
    reg.applyAgentList([listed])
    assert.equal(pids.length, 1)
    assert.equal(pids[0], undefined)
    assert.equal(h.removals.has('s1'), false)
    assert.equal(h.recs.get('s1')!.condition, 'launching')
    assert.equal(reg.agentJobOf('s1'), 'j1')

    // Listed with no pid, started before the removal: still off Home, passed over.
    const h2 = fake()
    const reg2 = openRegistry(h2)
    reg2.removeFromHome('s2', null)
    const before = h2.upserts('s2').length
    reg2.applyAgentList([{ id: 'j2', sessionId: 's2', cwd: '/w', state: 'working', startedAt: 40_000 } as AgentJob])
    assert.equal(h2.removals.has('s2'), true)
    assert.equal(h2.recs.get('s2')!.condition, 'over')
    assert.equal(h2.upserts('s2').length, before)
    assert.equal(reg2.agentJobOf('s2'), null)
  } finally {
    Date.now = realNow
  }
})
