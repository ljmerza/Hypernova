// view(r): every row of the table, and optional fields absent rather than null.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, SESSION_KEYS } from './host.ts'

const OPTIONAL = ['turn', 'questionText', 'loginScreen', 'shellsRunning', 'monitorsRunning', 'agent', 'switchedFrom',
  'switchedTo', 'agentJob', 'agentRunning', 'agentOutdated', 'died', 'question', 'held', 'queueEdit', 'removeLeavesOpen']

test('a plain record\'s view: every required field, no optional one', () => {
  const { recs } = setup()
  const v = recs.view(recs.upsertSession('s1', {}))
  for (const k of SESSION_KEYS) {
    if (OPTIONAL.includes(k)) assert.ok(!(k in v), `${k} should be absent`)
    else assert.ok(k in v, `${k} should be present`)
  }
  assert.equal(v.turnStartedAt, null)
  assert.equal(v.endedBy, null)
  assert.equal(v.todo, null)
  assert.equal(v.blockedCalls, 0)
  assert.deepEqual(v.pendingApprovalIds, [])
  assert.equal(v.browsable, true)
  assert.equal(v.outsideProjects, false)
})

test('stored optional fields appear as held', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {
    loginScreen: true, shellsRunning: 2, monitorsRunning: 1, agent: 'codex',
    agentOutdated: { runs: '1.0', installed: '1.1' }, question: null,
  })
  const v = recs.view(r)
  assert.equal(v.loginScreen, true)
  assert.equal(v.shellsRunning, 2)
  assert.equal(v.monitorsRunning, 1)
  assert.equal(v.agent, 'codex')
  assert.deepEqual(v.agentOutdated, { runs: '1.0', installed: '1.1' })
  assert.equal(v.question, null)
})

test('endedBy: mac_restart only when ended, not deleted, and cut by a restart', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.cutByRestart.add('s1')
  assert.equal(recs.view(r).endedBy, null, 'not ended')
  recs.upsertSession('s1', { state: 'ended' })
  assert.equal(recs.view(r).endedBy, 'mac_restart')
  s.deleted.add('s1')
  assert.equal(recs.view(r).endedBy, null)
  s.deleted.delete('s1')
  s.cutByRestart.delete('s1')
  assert.equal(recs.view(r).endedBy, null)
})

test('browsable and outsideProjects come from the host\'s folder view', () => {
  const { s, recs } = setup()
  s.folder = { browsable: false, outsideProjects: true }
  const v = recs.view(recs.upsertSession('s1', {}))
  assert.equal(v.browsable, false)
  assert.equal(v.outsideProjects, true)
})

test('switchedFrom and switchedTo, each only when there is one', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.links.set('s1', { from: 'old' })
  let v = recs.view(r)
  assert.equal(v.switchedFrom, 'old')
  assert.ok(!('switchedTo' in v))
  s.links.set('s1', { to: 'new' })
  v = recs.view(r)
  assert.equal(v.switchedTo, 'new')
  assert.ok(!('switchedFrom' in v))
})

test('agentJob and agentRunning only for a claude agents job; running while it has a pid', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.jobs.set('s1', 'job-1')
  let v = recs.view(r)
  assert.equal(v.agentJob, 'job-1')
  assert.equal(v.agentRunning, false)
  assert.equal(v.queueEdit, true)
  recs.upsertSession('s1', { pid: 9 })
  v = recs.view(r)
  assert.equal(v.agentRunning, true)
  assert.ok(!('removeLeavesOpen' in v), 'a job is not a foreign terminal')
})

test('died only when the host says the job died', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', {})
  s.died.set('s1', { reason: 'crashed' })
  assert.deepEqual(recs.view(r).died, { reason: 'crashed' })
  s.died.set('s1', { reason: null })
  assert.deepEqual(recs.view(r).died, { reason: null })
})

test('blockedCalls, held and pendingApprovalIds come from the host', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', { pendingApprovalIds: ['stale'] })
  s.blockedCounts.set('s1', 3)
  s.held.set('s1', [{ id: 'h1' }])
  s.approvals.set('s1', ['a1', 'a2'])
  const v = recs.view(r)
  assert.equal(v.blockedCalls, 3)
  assert.deepEqual(v.held, [{ id: 'h1' }])
  assert.deepEqual(v.pendingApprovalIds, ['a1', 'a2'])
})

test('queueEdit: true for a terminal that says unqueue, a job, an SDK session or Codex; absent otherwise', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('s1', { term: { id: 't', mac: 1, phone: 0 } })
  assert.ok(!('queueEdit' in recs.view(r)))
  recs.upsertSession('s1', { term: { id: 't', mac: 1, phone: 0, unqueue: true } })
  assert.equal(recs.view(r).queueEdit, true)
  recs.upsertSession('s1', { term: null })
  s.sdk.add('s1')
  assert.equal(recs.view(r).queueEdit, true)
  s.sdk.delete('s1')
  recs.upsertSession('s1', { agent: 'codex' })
  assert.equal(recs.view(r).queueEdit, true)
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
  recs.upsertSession('s1', { todo: { active: 'Write tests', done: 1, total: 3 } })
  assert.deepEqual(recs.view(r).todo, { active: 'Write tests', done: 1, total: 3 })
})

test('bypassAvailable: the record\'s, or true while permissionMode is bypassPermissions', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.equal(recs.view(r).bypassAvailable, false)
  recs.upsertSession('s1', { permissionMode: 'bypassPermissions' })
  assert.equal(recs.view(r).bypassAvailable, true)
  assert.equal(r.bypassAvailable, false)
})

test('turnStartedAt: the record\'s, null when it has none', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  assert.ok(!('turnStartedAt' in r))
  assert.equal(recs.view(r).turnStartedAt, null)
  recs.upsertSession('s1', { state: 'working', turnStartedAt: 555 })
  assert.equal(recs.view(r).turnStartedAt, 555)
})

test('blocked: the resume hooks\' view of the session so far; by default the record\'s own', () => {
  const { recs, sent } = setup()
  const r = recs.upsertSession('s1', {})
  const b = { kind: 'limit', text: 'Usage limit', resetsAt: 9, autoResumeAt: null }
  recs.setBlocked('s1', b)
  assert.deepEqual(recs.view(r).blocked, b)
  const seen: any[] = []
  recs.resumeWith({
    blocked() {}, replied() {}, noticed() {},
    view(s) { seen.push(s); return s.blocked ? { ...s.blocked, autoResumeAt: 1234, resume: { armed: true } } : null },
  })
  const v = recs.view(r)
  assert.deepEqual(v.blocked, { ...b, autoResumeAt: 1234, resume: { armed: true } })
  assert.equal(seen[0].id, 's1')
  assert.equal(seen[0].blockedCalls, 0, 'the session so far: the other fields are made')
  recs.resend('s1')
  assert.equal(sent.at(-1).session.blocked.autoResumeAt, 1234)
})

test('questionText is absent when the record has no question', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { lastText: 'Shall I?' })
  assert.ok(!('questionText' in recs.view(r)))
})
