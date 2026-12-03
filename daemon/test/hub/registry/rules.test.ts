// The rules that were learned on real sessions, each proven by a test named for it.

import { test, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { openRegistry } from '../../../src/hub/registry/registry.ts'
import { makeFake, entry, deadPid, liveChild, type Double } from './helpers.ts'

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

const job = (id: string, sessionId: string, extra: Record<string, unknown> = {}) => ({ id, sessionId, cwd: '/w', state: 'working', startedAt: 3000, ...extra })

// ── Rule 1
test('rule 1: a dialog before the first prompt is read from the job state file, and with a claude attach terminal the job needs you with no question', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'approve MCP servers: github, linear' })
  // Not in the registry yet: the start of the job reads its own state file.
  assert.equal(reg.sessionOfAgentJob('j1'), null)
  assert.deepEqual(reg.agentJobState('j1'), { state: 'blocked', sessionId: 's1' })
  // A terminal shows the dialog as a menu.
  h.addRec('s1', { tty: { ref: 't1' }, condition: 'launching' })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  const r = h.getSession('s1')!
  assert.equal(r.condition, 'your_turn')
  assert.equal(r.inquiry, null)
  assert.equal(r.busyWith, null)
})

test('rule 1: a dialog before the first prompt without a terminal has the dialog words as its question', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'approve MCP servers: github' })
  h.addRec('s1', { condition: 'launching' })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  const r = h.getSession('s1')!
  assert.equal(r.condition, 'your_turn')
  assert.equal(r.inquiry, 'approve MCP servers: github')
  assert.equal(r.busyWith, 'approve MCP servers: github')
})

// ── Rule 2
test('rule 2: a job resumed with no prompt (send a prompt to start) waits for nothing and is idle', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'send a prompt to start' })
  h.addRec('s1', { condition: 'your_turn', inquiry: 'x' })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  const r = h.getSession('s1')!
  assert.equal(r.condition, 'resting')
  assert.equal(r.inquiry, null)
  assert.equal(reg.agentStopped('s1'), false)
})

test('rule 2: a job stopped on the sign-in is idle once signed in again, and needs you while still signed out', () => {
  const h = fake({ signedOut: true })
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'Login Required — run /login · then retry' })
  h.addRec('s1', { condition: 'launching' })
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  assert.equal(h.getSession('s1')!.condition, 'your_turn')
  assert.equal(h.getSession('s1')!.inquiry, 'Login Required — run /login · then retry')

  h.opts.signedOut = false
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  assert.equal(h.getSession('s1')!.condition, 'resting')
  assert.equal(h.getSession('s1')!.inquiry, null)
})

test('rule 2: "login required" counts only as a whole word', () => {
  const h = fake({ signedOut: false })
  const reg = openRegistry(h)
  h.writeJobState('j1', { state: 'blocked', sessionId: 's1', needs: 'login requiredness is a question?' })
  h.addRec('s1')
  reg.applyAgentList([job('j1', 's1', { state: 'blocked' })])
  assert.equal(h.getSession('s1')!.condition, 'your_turn')
})

// ── Rule 3
test('rule 3: a permission dialog keeps your_turn whatever the registry says (idle, busy)', () => {
  for (const status of ['idle', 'busy', 'waiting']) {
    const h = fake()
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'busy', dialog: { permission: { tool: 'Bash' } } })
    h.writeEntry(process.pid, entry('s1', { status }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.condition, 'your_turn', status)
    assert.equal(h.getSession('s1')!.inquiry, null)
  }
})

test('rule 3: a pending approval keeps your_turn whatever the registry says', () => {
  const h = fake({ pending: new Set(['s1']) })
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy' })
  h.writeEntry(process.pid, entry('s1', { status: 'idle' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'your_turn')
})

// ── Rule 4
test('rule 4: busy after the main agent Stop while its agents run is idle; a later turn makes it working again; an earlier time changes nothing', () => {
  const realNow = Date.now
  try {
    let now = 100_000
    Date.now = () => now
    const h = fake({ background: new Set(['s1']) })
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'busy', busyWith: 'Running tests' })
    h.writeEntry(process.pid, entry('s1', { status: 'busy', statusUpdatedAt: 90_000 }))
    reg.mainStopped('s1')
    assert.equal(reg.mainIsIdle('s1'), true)
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.condition, 'resting')
    assert.equal(h.getSession('s1')!.busyWith, null)

    // An earlier time changes nothing.
    reg.mainActive('s1', 99_000)
    assert.equal(reg.mainIsIdle('s1'), true)
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.condition, 'resting')

    // The same time changes nothing either: only a time after the Stop.
    reg.mainActive('s1', 100_000)
    assert.equal(reg.mainIsIdle('s1'), true)

    now = 101_000
    reg.mainActive('s1', 100_500)
    assert.equal(reg.mainIsIdle('s1'), false)
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.condition, 'busy')
  } finally {
    Date.now = realNow
  }
})

test('rule 4: busy after the Stop with no agents running is still working', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'resting' })
  h.writeEntry(process.pid, entry('s1', { status: 'busy' }))
  reg.mainStopped('s1')
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'busy')
})

// ── Rule 5
test('rule 5: a restart old process never ends the session nor counts as its process', async () => {
  const dead = await deadPid()
  const h = fake()
  const reg = openRegistry(h)
  // The old process still in the registry: it doesn't count.
  h.alive.add(dead) // still alive for this read
  h.addRec('s1', { condition: 'busy', pid: dead })
  h.writeEntry(dead, entry('s1', { status: 'idle' }))
  reg.markRestarting('s1', dead, 10_000)
  reg.pollRegistry()
  assert.equal(h.upserts('s1').length, 0)
  assert.equal(h.getSession('s1')!.condition, 'busy')
  // It leaves the registry and dies: the session doesn't end.
  h.removeEntry(dead)
  h.alive.delete(dead)
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'busy')
  assert.equal(h.called('endSessionAgents').length, 0)
  // The new claude's entry counts.
  h.writeEntry(process.pid, entry('s1', { status: 'busy' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.pid, process.pid)
  assert.equal(h.getSession('s1')!.condition, 'busy')
})

test('rule 5: a restart with an unknown old pid passes over nothing', async () => {
  const dead = await deadPid()
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy', pid: dead })
  reg.markRestarting('s1', null, 10_000)
  assert.equal(reg.isRestarting('s1'), true)
  h.writeEntry(process.pid, entry('s1', { status: 'idle' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.pid, process.pid)
  assert.equal(h.getSession('s1')!.condition, 'resting')
  // And with no entry, its process gone, it ends.
  const h2 = fake()
  const reg2 = openRegistry(h2)
  h2.addRec('s2', { condition: 'busy', pid: dead })
  reg2.markRestarting('s2', null, 10_000)
  reg2.pollRegistry()
  assert.equal(h2.getSession('s2')!.condition, 'over')
})

// ── Rule 6
test('rule 6: a removed session stays off Home while the process it stopped is on its way out, and comes back when another process runs it', async () => {
  const other = await liveChild()
  try {
    const h = fake()
    h.alive.add(other.pid)
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'busy', pid: process.pid })
    reg.removeFromHome('s1', process.pid)
    assert.equal(h.getSession('s1')!.condition, 'over')
    h.clearCalls()
    // The stopped process is still in the registry, even working.
    h.writeEntry(process.pid, entry('s1', { status: 'busy', startedAt: Date.now() + 1 }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1')!.condition, 'over')
    assert.equal(h.getSession('s1')!.pid, null)
    assert.equal(h.called('clearRemoval').length, 0)
    // Another process runs it: back on Home.
    h.removeEntry(process.pid)
    h.writeEntry(other.pid, entry('s1', { status: 'busy', startedAt: Date.now() + 1 }))
    reg.pollRegistry()
    assert.equal(h.called('clearRemoval').length, 1)
    assert.equal(h.getSession('s1')!.condition, 'busy')
    assert.equal(h.getSession('s1')!.pid, other.pid)
  } finally {
    await other.end()
  }
})

test('rule 6: a removed open session comes back when the same process works again, not while idle', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'resting', pid: process.pid })
  reg.removeFromHome('s1', process.pid, true)
  h.writeEntry(process.pid, entry('s1', { status: 'idle' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'over')
  h.writeEntry(process.pid, entry('s1', { status: 'waiting' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'your_turn')
  assert.equal(h.removals.has('s1'), false)
})

test('rule 6: a removed (not open) session stays away even when the same process works', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'resting', pid: process.pid })
  reg.removeFromHome('s1', process.pid)
  h.writeEntry(process.pid, entry('s1', { status: 'busy' }))
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'over')
  assert.equal(h.removals.has('s1'), true)
})

test('rule 6: a removed job stays off Home while a list read before still names it, and comes back when started again', () => {
  const realNow = Date.now
  try {
    Date.now = () => 50_000
    const h = fake()
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'resting' })
    reg.removeFromHome('s1', 77)
    h.clearCalls()
    reg.applyAgentList([job('j1', 's1', { state: 'working', startedAt: 3000, pid: 77 })])
    assert.equal(reg.agentJobOf('s1'), null)
    assert.equal(h.getSession('s1')!.condition, 'over')
    // No startedAt: passed over.
    reg.applyAgentList([job('j1', 's1', { state: 'working', startedAt: null })])
    assert.equal(reg.agentJobOf('s1'), null)
    // Started again since: resumed.
    reg.applyAgentList([job('j1', 's1', { state: 'working', startedAt: 60_000, pid: 78 })])
    assert.equal(h.called('clearRemoval').length, 1)
    assert.equal(reg.agentJobOf('s1'), 'j1')
    assert.equal(h.getSession('s1')!.condition, 'launching')
  } finally {
    Date.now = realNow
  }
})

test('rule 6: a replaced session stays away from the process the rewind stopped, and another process brings it back', async () => {
  const other = await liveChild()
  try {
    const h = fake()
    h.alive.add(other.pid)
    const reg = openRegistry(h)
    h.addRec('s1', { condition: 'busy', pid: process.pid })
    reg.replaceSession('s1', 's2', process.pid)
    assert.equal(h.getSession('s1'), undefined)
    h.writeEntry(process.pid, entry('s1', { status: 'busy', startedAt: Date.now() + 5 }))
    reg.pollRegistry()
    assert.equal(h.getSession('s1'), undefined)
    assert.equal(h.called('bringBack').length, 0)
    // Listed by Claude Code for good: passed over.
    reg.applyAgentList([job('j1', 's1')])
    assert.equal(h.getSession('s1'), undefined)
    assert.equal(reg.agentJobOf('s1'), null)
    // Another process resumed it.
    h.removeEntry(process.pid)
    h.writeEntry(other.pid, entry('s1', { status: 'busy', startedAt: Date.now() + 5 }))
    reg.pollRegistry()
    assert.deepEqual(h.called('bringBack').map((c) => c.args[0]), ['s1'])
    assert.equal(h.getSession('s1')!.condition, 'busy')
  } finally {
    await other.end()
  }
})

// ── Rule 7
test('rule 7: a job that died is said once, with the log line; died on the session until it works again', () => {
  const h = fake({ jobEnds: new Map([['j1', { state: 'failed', reason: 'out of memory', respawning: false }]]) })
  const reg = openRegistry(h)
  h.addRec('s1')
  reg.applyAgentList([job('j1', 's1', { state: 'failed' })])
  assert.deepEqual(h.called('broadcast').map((c) => c.args[0]), [{ topic: 'job.died', chatRef: 's1', chore: 'j1', cause: 'out of memory', moment: 4242 }])
  assert.deepEqual(h.called('log').map((c) => c.args), [['claude agents job died:', 'j1', 'out of memory']])
  assert.deepEqual(reg.jobDied('s1'), { reason: 'out of memory' })
  assert.equal(reg.agentStopped('s1'), true)
  assert.deepEqual(h.called('resend').map((c) => c.args[0]), ['s1'])
  const seen = h.called('seeJobs')[0]!.args[0]
  assert.deepEqual(seen, [{ job: 'j1', sessionId: 's1', state: 'failed', reason: 'out of memory', respawning: false }])

  // Read again: not said again, not re-sent.
  h.clearCalls()
  reg.applyAgentList([job('j1', 's1', { state: 'failed' })])
  assert.equal(h.called('broadcast').length, 0)
  assert.equal(h.called('log').length, 0)
  assert.equal(h.called('resend').length, 0)

  // It works again: no longer died.
  h.clearCalls()
  reg.applyAgentList([job('j1', 's1', { state: 'working' })])
  assert.equal(reg.jobDied('s1'), null)
  assert.deepEqual(h.called('resend').map((c) => c.args[0]), ['s1'])
  assert.equal(h.called('jobEnd').length, 0)
})

test('rule 7: a job whose end says failed is dead with no reason given in the log', () => {
  const h = fake({ jobEnds: new Map([['j1', { state: 'failed', reason: null, respawning: true }]]) })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 's1', { state: 'stopped' })])
  assert.deepEqual(h.called('log').map((c) => c.args), [['claude agents job died:', 'j1', '(no reason given)']])
  assert.deepEqual(reg.jobDied('s1'), { reason: null })
  const seen = h.called('seeJobs')[0]!.args[0] as Array<Record<string, unknown>>
  assert.equal(seen[0]!.respawning, true)
  assert.equal(seen[0]!.state, 'failed')
})

test('rule 7: a job that is done or stopped is never said to have died', () => {
  const h = fake({ jobEnds: new Map([['j2', { state: 'stopped', reason: null, respawning: false }]]) })
  const reg = openRegistry(h)
  reg.applyAgentList([job('j1', 's1', { state: 'done' }), job('j2', 's2', { state: 'stopped' })])
  assert.equal(h.called('broadcast').length, 0)
  assert.equal(h.called('log').length, 0)
  assert.equal(reg.jobDied('s1'), null)
  assert.equal(reg.jobDied('s2'), null)
  assert.equal(reg.agentStopped('s1'), true)
  assert.equal(reg.agentStopped('s2'), true)
  const seen = h.called('seeJobs')[0]!.args[0] as Array<Record<string, unknown>>
  assert.deepEqual(seen.map((s) => s.state), ['done', 'stopped'])
})

// ── Rule 8
test('rule 8: a process missing from one read ends the session but not its agents while the process is still alive', () => {
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy', pid: process.pid })
  reg.mainStopped('s1')
  reg.pollRegistry() // no entry: its file caught mid-write
  assert.deepEqual(h.upserts('s1'), [{ condition: 'over', busyWith: null, pid: null, engineOutdated: undefined }])
  assert.equal(h.called('endSessionAgents').length, 0)
  assert.equal(reg.mainIsIdle('s1'), true)
})

test('rule 8: a process really gone ends the session, its main turn and its agents', async () => {
  const dead = await deadPid()
  const h = fake()
  const reg = openRegistry(h)
  h.addRec('s1', { condition: 'busy', pid: dead })
  reg.mainStopped('s1')
  reg.pollRegistry()
  assert.equal(h.getSession('s1')!.condition, 'over')
  assert.deepEqual(h.called('endSessionAgents').map((c) => c.args[0]), ['s1'])
  assert.equal(reg.mainIsIdle('s1'), false)
})
