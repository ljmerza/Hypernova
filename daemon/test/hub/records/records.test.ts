// Records: new-record defaults, upsertSession's order, messages, quietly, resend, removeRecord, setState, the lists.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { setup, fakeClock } from './host.ts'
import { openRecords } from '../../../src/hub/records/records.ts'
import type { RecordsHost } from '../../../src/hub/records/records.ts'

const managed = (over: Record<string, unknown> = {}) => ({
  id: 'm1', cwd: '/work/app', providerId: 'bedrock', model: 'opus', permissionMode: 'acceptEdits',
  createdAt: 123, title: 'Managed one', effort: 'high', ...over,
})

test('a new record with no managed session starts from the defaults', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('t1', {})
  assert.deepEqual({ ...r }, {
    id: 't1', title: 'New session', cwd: '/home/person', projectName: 'person', origin: 'terminal', state: 'idle',
    providerId: 'anthropic', model: null, effort: null, permissionMode: 'default', bypassAvailable: false,
    createdAt: clock.now, lastActivityAt: clock.now, lastText: null, activity: null, todo: null,
    pendingApprovalIds: [], stoppedForAway: false, contextPct: null, costUsd: null, queue: [], queued: 0,
    term: null, menu: null, agentsRunning: 0, blocked: null,
    transcriptPath: '/claude/projects/-home-person/t1.jsonl', parse: null, pid: null,
  })
})

test('a new record from a managed session takes its title, provider, model, effort, mode and createdAt', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  s.managed.set('m1', managed())
  const r = recs.upsertSession('m1', { cwd: '/work/app' })
  assert.equal(r.title, 'Managed one')
  assert.equal(r.origin, 'hypernova')
  assert.equal(r.providerId, 'bedrock')
  assert.equal(r.model, 'opus')
  assert.equal(r.effort, 'high')
  assert.equal(r.permissionMode, 'acceptEdits')
  assert.equal(r.bypassAvailable, true)
  assert.equal(r.createdAt, 123)
  assert.equal(r.lastActivityAt, clock.now)
  assert.equal(r.cwd, '/work/app')
  assert.equal(r.projectName, 'app')
  assert.equal(r.transcriptPath, '/claude/projects/-work-app/m1.jsonl')
})

test('a managed session without title or effort: the /clear predecessor\'s title, effort null', () => {
  const { s, recs } = setup()
  recs.upsertSession('before', { title: 'Fix the login bug' })
  s.cleared.set('after', 'before')
  s.managed.set('after', managed({ id: 'after', title: undefined, effort: undefined }))
  const r = recs.upsertSession('after', {})
  assert.equal(r.title, 'Fix the login bug')
  assert.equal(r.effort, null)
  // A /clear predecessor not held: New session.
  s.cleared.set('other', 'gone')
  assert.equal(recs.upsertSession('other', {}).title, 'New session')
})

test('bypass is not offered when the server runs as root, nor for a term engine', () => {
  const { s, recs } = setup()
  s.managed.set('a', managed({ id: 'a' }))
  s.managed.set('b', managed({ id: 'b', engine: 'term' }))
  s.managed.set('c', managed({ id: 'c', engine: 'sdk' }))
  assert.equal(recs.upsertSession('b', {}).bypassAvailable, false)
  assert.equal(recs.upsertSession('c', {}).bypassAvailable, true)
  s.root = true
  assert.equal(recs.upsertSession('a', {}).bypassAvailable, false)
})

test('the patch is set as given; undefined removes a field from the view', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { lastText: 'hi', agent: 'codex', loginScreen: true })
  assert.equal(recs.view(r).agent, 'codex')
  assert.equal(recs.view(r).loginScreen, true)
  const same = recs.upsertSession('s1', { agent: undefined, loginScreen: undefined, lastText: undefined })
  assert.equal(same, r, 'the same record object')
  const v = recs.view(r)
  assert.ok(!('agent' in v))
  assert.ok(!('loginScreen' in v))
  assert.ok(!('lastText' in v))
  assert.ok('agent' in r && r.agent === undefined)
})

test('a new cwd makes projectName and transcriptPath again, unless the patch gives the path', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { cwd: '/a/one' })
  recs.upsertSession('s1', { cwd: '/b/two' })
  assert.equal(r.projectName, 'two')
  assert.equal(r.transcriptPath, '/claude/projects/-b-two/s1.jsonl')
  recs.upsertSession('s1', { cwd: '/c/three', transcriptPath: '/elsewhere/s1.jsonl' })
  assert.equal(r.projectName, 'three')
  assert.equal(r.transcriptPath, '/elsewhere/s1.jsonl')
  assert.equal(recs.transcriptPathFor('/x/y', 'id9'), '/claude/projects/-x-y/id9.jsonl')
})

test('a message is sent only when the view changed; a new record always sends', () => {
  const { recs, sent } = setup()
  recs.upsertSession('s1', {})
  assert.equal(sent.length, 1)
  assert.equal(sent[0].t, 'session')
  assert.equal(sent[0].session.id, 's1')
  recs.upsertSession('s1', {})
  recs.upsertSession('s1', { title: 'New session' })
  recs.upsertSession('s1', { parse: { events: [], turnAt: 0, modelAt: 0, account: [], blocker: null } })  // private
  recs.upsertSession('s1', { transcriptPath: '/x' })
  assert.equal(sent.length, 1)
  recs.upsertSession('s1', { title: 'Named' })
  assert.equal(sent.length, 2)
  assert.equal(sent[1].session.title, 'Named')
})

test('a view changed by the host alone is sent on the next upsert', () => {
  const { s, recs, sent } = setup()
  recs.upsertSession('s1', {})
  s.blockedCounts.set('s1', 2)
  // The view before is computed now, so this no-op still matches what it was at its start.
  recs.upsertSession('s1', {})
  assert.equal(sent.length, 1)
  recs.resend('s1')
  assert.equal(sent.length, 2)
  assert.equal(sent[1].session.blockedCalls, 2)
})

test('quietly: changes records, sends and logs nothing, returns what f returns', () => {
  const { s, recs, sent } = setup()
  const out = recs.quietly(() => {
    recs.upsertSession('q1', { title: 'one' })
    recs.upsertSession('q1', { state: 'working' })
    return 42
  })
  assert.equal(out, 42)
  assert.equal(sent.length, 0)
  assert.equal(s.dbg.length, 0)
  assert.equal(recs.getSession('q1')!.state, 'working')
  assert.equal(recs.getSession('q1')!.title, 'one')
  recs.upsertSession('q1', { title: 'two' })
  assert.equal(sent.length, 1)
})

test('quietly: the quiet ends even when f throws', () => {
  const { recs, sent } = setup()
  assert.throws(() => recs.quietly(() => { recs.upsertSession('q1', {}); throw new Error('boom') }), /boom/)
  assert.equal(sent.length, 0)
  recs.upsertSession('q1', { title: 'after' })
  assert.equal(sent.length, 1)
})

test('resend always sends a held record\'s view; an unknown id sends nothing', () => {
  const { recs, sent } = setup()
  recs.upsertSession('s1', {})
  recs.resend('s1')
  recs.resend('s1')
  assert.equal(sent.length, 3)
  assert.deepEqual(sent[2], { t: 'session', session: recs.view(recs.getSession('s1')!) })
  recs.resend('nope')
  assert.equal(sent.length, 3)
})

test('removeRecord: with and without replacedBy; unknown id sends nothing', (t) => {
  const clock = fakeClock(t)
  const { s, recs, sent } = setup()
  recs.upsertSession('a', {})
  recs.upsertSession('b', {})
  recs.upsertSession('a', { state: 'working' })
  recs.noteToolStart('a', 'tu1', clock.now)
  sent.length = 0
  assert.equal(recs.removeRecord('a'), true)
  assert.deepEqual(sent, [{ t: 'session.removed', id: 'a' }])
  assert.equal(recs.getSession('a'), undefined)
  assert.equal(recs.removeRecord('b', 'b2'), true)
  assert.deepEqual(sent[1], { t: 'session.removed', id: 'b', replacedBy: 'b2' })
  assert.equal(recs.removeRecord('a'), false)
  assert.equal(recs.removeRecord('zzz', 'x'), false)
  assert.equal(sent.length, 2)
  assert.deepEqual(s.dbg.filter((d) => d.event === 'removed').map((d) => d.fields), [
    { session: 'a', replacedBy: null }, { session: 'b', replacedBy: 'b2' },
  ])
  // Its private turn state went too: a new record of the same id starts afresh.
  const r = recs.upsertSession('a', { state: 'working', parse: { events: [{ id: 'tu2', kind: 'tool', ts: clock.now, name: 'Read', status: 'running' }], turnAt: 0, modelAt: 0, account: [], blocker: null } })
  assert.equal(r.turn!.step!.tool, 'Read', 'no noted starts left, so the event\'s own ts counts')
})

test('debug: new once per new record (not when quiet), state on each change', () => {
  const { s, recs } = setup()
  recs.upsertSession('s1', { state: 'working' })
  recs.upsertSession('s1', { state: 'working' })
  recs.upsertSession('s1', { state: 'needs_you' })
  recs.upsertSession('s1', { title: 'x' })
  recs.quietly(() => { recs.upsertSession('q', {}); recs.upsertSession('s1', { state: 'idle' }) })
  recs.upsertSession('s1', { state: 'working' })
  assert.deepEqual(s.dbg, [
    { area: 'session', event: 'new', fields: { session: 's1', origin: 'terminal', state: 'working' } },
    { area: 'session', event: 'state', fields: { session: 's1', from: 'working', to: 'needs_you' } },
    { area: 'session', event: 'state', fields: { session: 's1', from: 'idle', to: 'working' } },
  ])
})

test('the debug log has exactly three calls, each written literally in one call', () => {
  const src = readFileSync(new URL('../../../src/hub/records/records.ts', import.meta.url), 'utf8')
  const calls = src.match(/host\.dbg\([^\n]*/g) ?? []
  assert.equal(calls.length, 3)
  const events = calls.map((c) => /^host\.dbg\('session', '(new|state|removed)', \{/.exec(c)?.[1])
  assert.deepEqual(events.sort(), ['new', 'removed', 'state'])
})

test('a state in the patch tells the restart keeper it runs again, or the approvals piece that it ended', () => {
  const { s, recs } = setup()
  recs.upsertSession('s1', { state: 'working' })
  recs.upsertSession('s1', { title: 'no state' })
  recs.upsertSession('s1', { state: 'idle' })
  recs.upsertSession('s1', { state: 'ended' })
  assert.deepEqual(s.calls.map((c) => [c.fn, c.args[0]]), [
    ['runsAgain', 's1'], ['runsAgain', 's1'], ['sessionEnded', 's1'],
  ])
})

test('setState: unknown id does nothing; lastActivityAt now; activity when given, even null', (t) => {
  const clock = fakeClock(t)
  const { recs, sent } = setup()
  recs.setState('nope', 'working')
  assert.equal(sent.length, 0)
  assert.equal(recs.getSession('nope'), undefined)
  recs.upsertSession('s1', { activity: 'before' })
  clock.now += 500
  recs.setState('s1', 'working')
  const r = recs.getSession('s1')!
  assert.equal(r.state, 'working')
  assert.equal(r.lastActivityAt, clock.now)
  assert.equal(r.activity, 'before', 'activity not given: kept')
  recs.setState('s1', 'working', 'Reading files')
  assert.equal(r.activity, 'Reading files')
  recs.setState('s1', 'needs_you', null)
  assert.equal(r.activity, null)
  recs.setState('s1', 'working', 'Again')
  recs.setState('s1', 'idle', 'ignored for idle')
  assert.equal(r.activity, null)
  recs.upsertSession('s1', { activity: 'x' })
  recs.setState('s1', 'ended')
  assert.equal(r.activity, null)
  assert.equal(r.state, 'ended')
})

test('isLiveTerminal and inForeignTerminal', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('t', { pid: 10 })
  assert.equal(recs.isLiveTerminal('t'), true)
  assert.equal(recs.inForeignTerminal(r), true)
  recs.upsertSession('t', { term: { id: 'term1', mac: 1, phone: 0 } })
  assert.equal(recs.isLiveTerminal('t'), true)
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { term: null })
  s.jobs.set('t', 'job')
  assert.equal(recs.inForeignTerminal(r), false)
  s.jobs.delete('t')
  s.sdk.add('t')
  assert.equal(recs.inForeignTerminal(r), false)
  s.sdk.delete('t')
  recs.upsertSession('t', { agent: 'codex' })
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { agent: undefined, pid: null })
  assert.equal(recs.isLiveTerminal('t'), false)
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { pid: 3, state: 'ended' })
  assert.equal(recs.isLiveTerminal('t'), false)
  assert.equal(recs.inForeignTerminal(r), false)
  s.managed.set('h', managed({ id: 'h' }))
  const h = recs.upsertSession('h', { pid: 4 })
  assert.equal(recs.isLiveTerminal('h'), false)
  assert.equal(recs.inForeignTerminal(h), false)
  assert.equal(recs.isLiveTerminal('unknown'), false)
})

test('lists: listSessions newest first; projectsFromSessions by cwd; getSession', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  recs.upsertSession('a', { cwd: '/p/one' })
  clock.now += 10
  recs.upsertSession('b', { cwd: '/p/two' })
  clock.now += 10
  recs.upsertSession('c', { cwd: '/p/one' })
  recs.upsertSession('a', { lastActivityAt: clock.now + 100 })
  assert.deepEqual(recs.listSessions().map((v) => v.id), ['a', 'c', 'b'])
  assert.deepEqual(recs.listSessionRecs().map((r) => r.id).sort(), ['a', 'b', 'c'])
  const p = recs.projectsFromSessions()
  assert.deepEqual(p.get('/p/one'), { count: 2, lastActivityAt: clock.now + 100 })
  assert.deepEqual(p.get('/p/two'), { count: 1, lastActivityAt: clock.now - 10 })
  assert.equal(p.size, 2)
})

test('anythingWorking: a subscription session working or with background work; another provider never counts', () => {
  const { s, recs } = setup()
  assert.equal(recs.anythingWorking(), false)
  recs.upsertSession('other', { providerId: 'bedrock', state: 'working' })
  s.background.add('other')
  assert.equal(recs.anythingWorking(), false)
  recs.upsertSession('mine', { state: 'idle' })
  assert.equal(recs.anythingWorking(), false)
  s.background.add('mine')
  assert.equal(recs.anythingWorking(), true)
  s.background.delete('mine')
  recs.upsertSession('mine', { state: 'working' })
  assert.equal(recs.anythingWorking(), true)
  recs.upsertSession('mine', { state: 'needs_you' })
  assert.equal(recs.anythingWorking(), false)
})

test('each openRecords is independent, and opening calls nothing on the host', () => {
  const touched: string[] = []
  const spy = new Proxy({}, { get: (_t, k) => { touched.push(String(k)); return () => { throw new Error('called') } } })
  openRecords(spy as RecordsHost)
  assert.deepEqual(touched, [])
  const one = setup()
  const two = setup()
  one.recs.upsertSession('x', {})
  assert.equal(two.recs.getSession('x'), undefined)
  assert.equal(two.sent.length, 0)
})
