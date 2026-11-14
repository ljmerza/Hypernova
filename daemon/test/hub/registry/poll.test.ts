// pollRegistry: pass-overs, the states table, questions, versions, stamps, names, ends, noteOpen.

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, deadPid, type Fake } from './helpers.ts'

let fakes: Fake[] = []
const fake = (...a: Parameters<typeof makeFake>) => {
  const f = makeFake(...a)
  fakes.push(f)
  return f
}
afterEach(() => {
  for (const f of fakes) f.cleanup()
  fakes = []
})

const P = process.pid
const listJob = (id: string, sessionId: string, state = 'working') => ({ id, sessionId, cwd: '/w', state, startedAt: 3000 })

// ── Pass-overs
test('poll passes over unreadable, non-JSON and non-object files and entries without sessionId or pid', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeRaw('broken.json', '{not json')
  h.writeRaw('array.json', '[1,2]')
  h.writeRaw('notes.txt', JSON.stringify({ pid: P, sessionId: 'txt', kind: 'interactive' }))
  h.writeRaw('nosession.json', JSON.stringify({ pid: P, kind: 'interactive', status: 'busy' }))
  h.writeRaw('nopid.json', JSON.stringify({ sessionId: 'nopid', kind: 'interactive', status: 'busy' }))
  h.writeRaw('strpid.json', JSON.stringify({ pid: String(P), sessionId: 'strpid', kind: 'interactive' }))
  reg.pollRegistry()
  assert.equal(h.upserts().length, 0)
  assert.equal(h.recs.size, 0)
})

test('poll passes over kinds other than interactive and bg processes that do not count', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s-other', { kind: 'sdk-cli' }))
  h.writeRaw('b.json', JSON.stringify({ pid: P, ...entry('s-spare', { kind: 'bg', jobId: 'jspare' }) }))
  reg.pollRegistry()
  assert.equal(h.recs.size, 0)
})

test('poll counts a bg process only while the setting is on, with a string jobId, and once the list named its session', () => {
  const h = fake({ agentsOn: true })
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'busy' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1'), undefined, 'a spare nobody started')
  reg.applyAgentList([listJob('j1', 's1')])
  h.clearCalls()
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.state, 'working')
  assert.equal(h.getSession('s1')!.pid, P)

  const h2 = fake({ agentsOn: false })
  const reg2 = openRegistry(h2)
  reg2.noteAgentJob('s1', 'j1')
  h2.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'busy' }))
  reg2.pollRegistry()
  assert.equal(h2.getSession('s1'), undefined, 'setting off')

  const h3 = fake()
  const reg3 = openRegistry(h3)
  reg3.noteAgentJob('s1', 'j1')
  h3.writeEntry(P, entry('s1', { kind: 'bg', jobId: 7, status: 'busy' }))
  reg3.pollRegistry()
  assert.equal(h3.getSession('s1'), undefined, 'jobId not a string')
})

test('poll passes over SDK sessions, hidden cwds, processes from before boot and dead processes', async () => {
  const dead = await deadPid()
  const h = fake({ sdk: new Set(['sdk']), hiddenCwds: new Set(['/hidden']), beforeBoot: (s) => s === 1 })
  const reg = openRegistry(h)
  h.writeRaw('a.json', JSON.stringify({ pid: P, ...entry('sdk') }))
  h.writeRaw('b.json', JSON.stringify({ pid: P, ...entry('hid', { cwd: '/hidden' }) }))
  h.writeRaw('c.json', JSON.stringify({ pid: P, ...entry('boot', { startedAt: 1 }) }))
  h.writeRaw('d.json', JSON.stringify({ pid: dead, ...entry('dead') }))
  reg.pollRegistry()
  assert.equal(h.recs.size, 0)
  assert.equal(h.called('noteProcess').length, 0)
})

test('poll passes over the old process of a restart', () => {
  const h = fake()
  const reg = openRegistry(h)
  reg.markRestarting('s1', P, 5000)
  h.writeEntry(P, entry('s1', { status: 'busy' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1'), undefined)
  reg.clearRestarting('s1')
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.state, 'working')
})

test('poll clears a removal mark when the process is not the one it stopped', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.removals.set('s1', { at: 1000, pid: 999999 })
  h.writeEntry(P, entry('s1', { status: 'busy', startedAt: 2000 }))
  reg.pollRegistry()
  assert.deepEqual(h.called('clearRemoval').map((c) => c.args[0]), ['s1'])
  assert.equal(h.getSession('s1')!.state, 'working')
})

test('poll passes over a removed session whose process is older than the mark', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.removals.set('s1', { at: 10_000, pid: null })
  h.writeEntry(P, entry('s1', { status: 'busy', startedAt: 2000 }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1'), undefined)
})

// ── The states table
test('poll states table: busy working, waiting needs_you, idle idle, unknown idle', () => {
  const cases: Array<[string, string]> = [
    ['busy', 'working'],
    ['waiting', 'needs_you'],
    ['idle', 'idle'],
    ['weird', 'idle'],
  ]
  for (const [status, want] of cases) {
    const h = fake()
    const reg = openRegistry(h)
    h.writeEntry(P, entry('s1', { status }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.state, want, status)
    assert.equal(h.getSession('s1')!.question, null)
  }
})

test('poll states table: a job process blocked in the list needs you even while idle in the registry, with its question in words', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'Which database should I use?' })
  reg.applyAgentList([listJob('j1', 's1', 'blocked')])
  h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'idle' }))
  reg.pollRegistry()
  const r = h.getSession('s1')!
  assert.equal(r.state, 'needs_you')
  assert.equal(r.question, 'Which database should I use?')
  assert.equal(r.activity, 'Which database should I use?')
})

test('poll question: a blocked job process with a dialog needs has no question', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'approve Bash: rm -rf build' })
  reg.applyAgentList([listJob('j1', 's1', 'blocked')])
  h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'idle' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.state, 'needs_you')
  assert.equal(h.getSession('s1')!.question, null)
})

test('poll question: only a job process gets one; not with status waiting, a pending approval, or an interactive process', () => {
  // status waiting on a job process
  {
    const h = fake()
    const reg = openRegistry(h)
    h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'Which one?' })
    reg.applyAgentList([listJob('j1', 's1', 'blocked')])
    h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'waiting' }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.state, 'needs_you')
    assert.equal(h.getSession('s1')!.question, null)
  }
  // pending approval
  {
    const h = fake({ pending: new Set(['s1']) })
    const reg = openRegistry(h)
    h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'Which one?' })
    reg.applyAgentList([listJob('j1', 's1', 'blocked')])
    h.writeEntry(P, entry('s1', { kind: 'bg', jobId: 'j1', status: 'idle' }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.question, null)
  }
  // interactive process of a session whose job is blocked
  {
    const h = fake()
    const reg = openRegistry(h)
    h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'Which one?' })
    reg.applyAgentList([listJob('j1', 's1', 'blocked')])
    h.writeEntry(P, entry('s1', { kind: 'interactive', status: 'idle' }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.state, 'idle')
    assert.equal(h.getSession('s1')!.question, null)
  }
})

// ── Versions
test('poll agentOutdated: set for a job process from its version, installed version read at most once per poll', () => {
  const h = fake({ installed: '2.1.0' })
  const reg = openRegistry(h)
  reg.applyAgentList([listJob('j1', 's1'), listJob('j2', 's2'), listJob('j3', 's3')])
  h.writeRaw('1.json', JSON.stringify({ pid: P, ...entry('s1', { kind: 'bg', jobId: 'j1', version: '2.0.0' }) }))
  h.writeRaw('2.json', JSON.stringify({ pid: P, ...entry('s2', { kind: 'bg', jobId: 'j2', version: '2.0.5' }) }))
  h.writeRaw('3.json', JSON.stringify({ pid: P, ...entry('s3', { kind: 'bg', jobId: 'j3', version: 7 }) }))
  h.clearCalls()
  reg.pollRegistry()
  assert.equal(h.called('installedClaudeVersion').length, 1)
  assert.deepEqual(h.getSession('s1')!.agentOutdated, { runs: '2.0.0', installed: '2.1.0' })
  assert.deepEqual(h.getSession('s2')!.agentOutdated, { runs: '2.0.5', installed: '2.1.0' })
  const p3 = h.upserts('s3')[0]!
  assert.ok('agentOutdated' in p3)
  assert.equal(p3.agentOutdated, undefined)
  h.clearCalls()
  reg.pollRegistry()
  assert.equal(h.called('installedClaudeVersion').length, 1, 'once per poll, again next poll')
})

test('poll agentOutdated: the installed version is not read at all without a job process', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeEntry(P, entry('s1', { status: 'busy', version: '1.0.0' }))
  reg.pollRegistry()
  assert.equal(h.called('installedClaudeVersion').length, 0)
  assert.equal(h.called('outdatedClaude').length, 0)
  assert.ok(!('agentOutdated' in h.upserts('s1')[1]!))
})

// ── Stamps
test('poll new record: lastActivityAt from statusUpdatedAt, else updatedAt, else now', () => {
  const realNow = Date.now
  try {
    Date.now = () => 77_777
    const h = fake()
    const reg = openRegistry(h)
    h.writeRaw('a.json', JSON.stringify({ pid: P, ...entry('a', { statusUpdatedAt: 111, updatedAt: 222 }) }))
    h.writeRaw('b.json', JSON.stringify({ pid: P, ...entry('b', { statusUpdatedAt: undefined, updatedAt: 222 }) }))
    h.writeRaw('c.json', JSON.stringify({ pid: P, ...entry('c', { statusUpdatedAt: 'x', updatedAt: null }) }))
    reg.pollRegistry()
    assert.deepEqual(h.upserts('a')[0], { cwd: '/w', origin: 'terminal', lastActivityAt: 111 })
    assert.equal(h.upserts('b')[0]!.lastActivityAt, 222)
    assert.equal(h.upserts('c')[0]!.lastActivityAt, 77_777)
  } finally {
    Date.now = realNow
  }
})

test('poll lastActivityAt on a state change is the later of the record and the status stamp; unchanged state leaves it', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { state: 'idle', lastActivityAt: 9000 })
  h.writeEntry(P, entry('s1', { status: 'busy', statusUpdatedAt: 5000 }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.lastActivityAt, 9000, 'a daemon restart is not activity')
  h.writeEntry(P, entry('s1', { status: 'idle', statusUpdatedAt: 12_000 }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.lastActivityAt, 12_000)
  h.writeEntry(P, entry('s1', { status: 'idle', statusUpdatedAt: 15_000 }))
  h.clearCalls()
  reg.pollRegistry()
  assert.ok(!('lastActivityAt' in h.upserts('s1')[0]!))
  assert.ok(!('state' in h.upserts('s1')[0]!))
})

test('poll turnStartedAt: from statusUpdatedAt when working with none; a future stamp ignored; an existing one kept', () => {
  const realNow = Date.now
  try {
    Date.now = () => 100_000
    const h = fake()
    const reg = openRegistry(h)
    h.writeRaw('a.json', JSON.stringify({ pid: P, ...entry('a', { status: 'busy', statusUpdatedAt: 90_000 }) }))
    h.writeRaw('b.json', JSON.stringify({ pid: P, ...entry('b', { status: 'busy', statusUpdatedAt: 200_000 }) }))
    h.writeRaw('c.json', JSON.stringify({ pid: P, ...entry('c', { status: 'busy', statusUpdatedAt: 0 }) }))
    h.writeRaw('d.json', JSON.stringify({ pid: P, ...entry('d', { status: 'busy', statusUpdatedAt: 95_000 }) }))
    h.writeRaw('e.json', JSON.stringify({ pid: P, ...entry('e', { status: 'idle', statusUpdatedAt: 95_000 }) }))
    h.addRec('d', { state: 'working', turnStartedAt: 80_000 })
    reg.pollRegistry()
    assert.equal(h.getSession('a')!.turnStartedAt, 90_000)
    assert.equal(h.getSession('b')!.turnStartedAt, undefined)
    assert.equal(h.getSession('c')!.turnStartedAt, undefined)
    assert.equal(h.getSession('d')!.turnStartedAt, 80_000)
    assert.equal(h.getSession('e')!.turnStartedAt, undefined)
  } finally {
    Date.now = realNow
  }
})

test('poll idle clears activity; a name titles only a New session', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { state: 'working', activity: 'Editing', title: 'New session' })
  h.addRec('s2', { state: 'working', title: 'My own title' })
  h.writeRaw('1.json', JSON.stringify({ pid: P, ...entry('s1', { status: 'idle', name: 'fix-the-bug' }) }))
  h.writeRaw('2.json', JSON.stringify({ pid: P, ...entry('s2', { status: 'idle', name: 'other-name' }) }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.activity, null)
  assert.equal(h.getSession('s1')!.title, 'fix-the-bug')
  assert.equal(h.getSession('s2')!.title, 'My own title')
})

test('poll one upsert per live session with pid set directly, noteProcess and ensureParsed', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { state: 'idle' })
  h.writeEntry(P, entry('s1', { status: 'busy', startedAt: 4321 }))
  reg.pollRegistry()
  assert.equal(h.upserts('s1').length, 1)
  assert.equal(h.upserts('s1')[0]!.pid, P)
  assert.deepEqual(h.called('noteProcess').map((c) => c.args), [['s1', 4321]])
  assert.deepEqual(h.called('ensureParsed').map((c) => c.args[0]), ['s1'])
})

// ── Foreign terminal
test('poll resends a session when whether it is open in a foreign terminal changes', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { state: 'idle', foreignOk: true })
  h.writeEntry(P, entry('s1', { status: 'idle' }))
  reg.pollRegistry()
  assert.deepEqual(h.called('resend').map((c) => c.args[0]), ['s1'])
  h.clearCalls()
  reg.pollRegistry()
  assert.equal(h.called('resend').length, 0, 'unchanged')
  h.getSession('s1')!.term = { id: 't' }
  reg.pollRegistry()
  assert.deepEqual(h.called('resend').map((c) => c.args[0]), ['s1'])
})

// ── Ends
test('poll end: an already ended record whose process is gone loses its pid directly, with no message', async () => {
  const dead = await deadPid()
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { state: 'ended', pid: dead })
  h.addRec('s2', { state: 'ended', pid: P })
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.pid, null)
  assert.equal(h.getSession('s2')!.pid, P, 'still alive: kept')
  assert.equal(h.upserts().length, 0)
  assert.equal(h.called('endSessionAgents').length, 0)
})

test('poll end: SDK records and the old process of a restart are not ended', () => {
  const h = fake({ sdk: new Set(['sdk']) })
  const reg = openRegistry(h)
  h.addRec('sdk', { state: 'working', pid: P })
  h.addRec('r', { state: 'working', pid: P })
  reg.markRestarting('r', P, 5000)
  reg.pollRegistry()
  assert.equal(h.getSession('sdk')!.state, 'working')
  assert.equal(h.getSession('r')!.state, 'working')
})

test('poll end: a restart mark that ran out no longer protects the old process', () => {
  const realNow = Date.now
  try {
    let now = 1000
    Date.now = () => now
    const h = fake()
    const reg = openRegistry(h)
    h.addRec('r', { state: 'working', pid: P })
    reg.markRestarting('r', P, 5000)
    now = 6001
    reg.pollRegistry()
    assert.equal(h.getSession('r')!.state, 'ended')
  } finally {
    Date.now = realNow
  }
})

// ── noteOpen
test('poll sends the open sessions to noteOpen and re-sends those whose mark ran out that are still held', () => {
  const h = fake({ sdk: new Set(['sdk']), noteOpenReturns: ['a', 'gone'] })
  const reg = openRegistry(h)
  h.addRec('a', { state: 'idle' })
  h.addRec('b', { state: 'needs_you' })
  h.addRec('e', { state: 'ended' })
  h.addRec('sdk', { state: 'idle' })
  h.addRec('cx', { state: 'idle', agent: 'codex' })
  reg.pollRegistry()
  assert.deepEqual(h.called('noteOpen').map((c) => c.args[0]), [['a', 'b']])
  assert.deepEqual(h.calls.filter((c) => c.fn === 'upsertSession').map((c) => c.args), [['a', {}]])
})

// ── sessionOfAgentJob
test('sessionOfAgentJob finds the bg entry for the job, skipping unreadable entries; null until it registers', () => {
  const h = fake()
  const reg = openRegistry(h)
  assert.equal(reg.sessionOfAgentJob('j1'), null)
  h.writeRaw('0.json', 'garbage')
  h.writeRaw('1.json', JSON.stringify({ pid: P, ...entry('int', { kind: 'interactive', jobId: 'j1' }) }))
  assert.equal(reg.sessionOfAgentJob('j1'), null)
  h.writeRaw('2.json', JSON.stringify({ pid: P, ...entry('s-bg', { kind: 'bg', jobId: 'j1' }) }))
  assert.equal(reg.sessionOfAgentJob('j1'), 's-bg')
  assert.equal(reg.sessionOfAgentJob('j2'), null)
})
