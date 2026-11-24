// view(r): every row of the table, and optional fields absent rather than null.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, SESSION_KEYS } from './host.ts'

const OPTIONAL = ['round', 'inquiryWords', 'loginScreen', 'shellsRunning', 'monitorsRunning', 'engine', 'movedFrom',
  'movedTo', 'runsAsJob', 'engineBusy', 'engineOutdated', 'died', 'inquiry', 'parked', 'upcomingEdit', 'removeLeavesOpen', 'verb']

test('a plain record\'s view: every required field, no optional one', () => {
  const { recs } = setup()
  const v = recs.view(recs.upsertSession('s1', {}))
  for (const k of SESSION_KEYS) {
    if (OPTIONAL.includes(k)) assert.ok(!(k in v), `${k} should be absent`)
    else assert.ok(k in v, `${k} should be present`)
  }
  assert.equal(v.roundLaunchTime, null)
  assert.equal(v.closedBy, null)
  assert.equal(v.todo, null)
  assert.equal(v.blockedCalls, 0)
  assert.deepEqual(v.openPermitRefs, [])
  assert.equal(v.canOpenFolder, true)
  assert.equal(v.beyondWorkspaces, false)
})

test('stored optional fields appear as held', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {
    loginScreen: true, shellsRunning: 2, monitorsRunning: 1, engine: 'codex',
    engineOutdated: { tally: '1.0', present: '1.1' }, inquiry: null,
  })
  const v = recs.view(r)
  assert.equal(v.loginScreen, true)
  assert.equal(v.shellsRunning, 2)
  assert.equal(v.monitorsRunning, 1)
  assert.equal(v.engine, 'codex')
  assert.deepEqual(v.engineOutdated, { tally: '1.0', present: '1.1' })
  assert.equal(v.inquiry, null)
})

test('endedBy: mac_restart only when ended, not deleted, and cut by a restart', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.cutByRestart.add('s1')
  assert.equal(recs.view(r).closedBy, null, 'not ended')
  recs.upsertSession('s1', { condition: 'over' })
  assert.equal(recs.view(r).closedBy, 'computer_restart')
  s.deleted.add('s1')
  assert.equal(recs.view(r).closedBy, null)
  s.deleted.delete('s1')
  s.cutByRestart.delete('s1')
  assert.equal(recs.view(r).closedBy, null)
})

test('browsable and outsideProjects come from the host\'s folder view', () => {
  const { s, recs } = setup()
  s.folder = { browsable: false, outsideProjects: true }
  const v = recs.view(recs.upsertSession('s1', {}))
  assert.equal(v.canOpenFolder, false)
  assert.equal(v.beyondWorkspaces, true)
})

test('switchedFrom and switchedTo, each only when there is one', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.links.set('s1', { from: 'old' })
  let v = recs.view(r)
  assert.equal(v.movedFrom, 'old')
  assert.ok(!('movedTo' in v))
  s.links.set('s1', { to: 'new' })
  v = recs.view(r)
  assert.equal(v.movedTo, 'new')
  assert.ok(!('movedFrom' in v))
})

test('agentJob and agentRunning only for a claude agents job; running while it has a pid', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.jobs.set('s1', 'job-1')
  let v = recs.view(r)
  assert.equal(v.runsAsJob, 'job-1')
  assert.equal(v.engineBusy, false)
  assert.equal(v.upcomingEdit, true)
  recs.upsertSession('s1', { pid: 9 })
  v = recs.view(r)
  assert.equal(v.engineBusy, true)
  assert.ok(!('removeLeavesOpen' in v), 'a job is not a foreign terminal')
})

test('died only when the host says the job died', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.died.set('s1', { reason: 'crashed' })
  assert.deepEqual(recs.view(r).died, { cause: 'crashed' })
  s.died.set('s1', { reason: null })
  assert.deepEqual(recs.view(r).died, { cause: null })
})

test('blockedCalls, held and pendingApprovalIds come from the host', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', { openPermitRefs: ['stale'] })
  s.blockedCounts.set('s1', 3)
  s.held.set('s1', [{ id: 'h1' }])
  s.approvals.set('s1', ['a1', 'a2'])
  const v = recs.view(r)
  assert.equal(v.blockedCalls, 3)
  assert.deepEqual(v.parked, [{ id: 'h1' }], 'held items are passed on as the host gives them')
  assert.deepEqual(v.openPermitRefs, ['a1', 'a2'])
})

test('queueEdit: true for a terminal that says unqueue, a job, an SDK session or Codex; absent otherwise', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', { tty: { ref: 't', computerCols: 1, handsetCols: 0 } })
  assert.ok(!('upcomingEdit' in recs.view(r)))
  recs.upsertSession('s1', { tty: { ref: 't', computerCols: 1, handsetCols: 0, unqueue: true } })
  assert.equal(recs.view(r).upcomingEdit, true)
  recs.upsertSession('s1', { tty: null })
  s.sdk.add('s1')
  assert.equal(recs.view(r).upcomingEdit, true)
  s.sdk.delete('s1')
  recs.upsertSession('s1', { engine: 'codex' })
  assert.equal(recs.view(r).upcomingEdit, true)
})

test('removeLeavesOpen: true when open in a foreign terminal; absent otherwise', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.ok(!('removeLeavesOpen' in recs.view(r)))
  recs.upsertSession('s1', { pid: 77 })
  assert.equal(recs.view(r).removeLeavesOpen, true)
})

test('todo: the record\'s, null when it has none', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { todo: undefined })
  assert.equal(recs.view(r).todo, null)
  recs.upsertSession('s1', { todo: { ongoing: 'Write tests', finishedCount: 1, count: 3 } })
  assert.deepEqual(recs.view(r).todo, { ongoing: 'Write tests', finishedCount: 1, count: 3 })
})

test('bypassAvailable: the record\'s, or true while permissionMode is bypassPermissions', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.equal(recs.view(r).canSkipAsking, false)
  recs.upsertSession('s1', { askMode: 'bypassPermissions' })
  assert.equal(recs.view(r).canSkipAsking, true)
  assert.equal(r.canSkipAsking, false)
})

test('turnStartedAt: the record\'s, null when it has none', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.ok(!('roundLaunchTime' in r))
  assert.equal(recs.view(r).roundLaunchTime, null)
  recs.upsertSession('s1', { condition: 'busy', roundLaunchTime: 555 })
  assert.equal(recs.view(r).roundLaunchTime, 555)
})

test('blocked: the resume hooks\' view of the session so far; by default the record\'s own', () => {
  const { recs, sent } = setup()
  const r = recs.upsertSession('s1', {})
  const b = { cause: 'cap_hit', content: 'Usage limit', refillTime: 9, wakeTime: null }
  recs.setBlocked('s1', b)
  assert.deepEqual(recs.view(r).heldUp, b)
  const seen: any[] = []
  recs.resumeWith({
    blocked() {}, replied() {}, noticed() {},
    view(s) { seen.push(s); return s.heldUp ? { ...s.heldUp, wakeTime: 1234, pickUp: { armed: true } } : null },
  })
  const v = recs.view(r)
  assert.deepEqual(v.heldUp, { ...b, wakeTime: 1234, pickUp: { armed: true } })
  assert.equal(seen[0].ref, 's1')
  assert.equal(seen[0].blockedCalls, 0, 'the session so far: the other fields are made')
  recs.resend('s1')
  assert.equal(sent.at(-1).chat.heldUp.wakeTime, 1234)
})

test('questionText is absent when the record has no question', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { latestWords: 'Shall I?' })
  assert.ok(!('inquiryWords' in recs.view(r)))
})
