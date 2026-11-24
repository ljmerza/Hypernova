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
    ref: 't1', heading: 'New session', workFolder: '/home/person', workspaceName: 'person', startedIn: 'tty', condition: 'resting',
    backendRef: 'anthropic', llm: null, depth: null, askMode: 'default', canSkipAsking: false,
    madeTime: clock.now, recentTime: clock.now, latestWords: null, busyWith: null, todo: null,
    openPermitRefs: [], pausedAway: false, contextUsedPercent: null, dollars: null, upcoming: [], waitingCount: 0,
    tty: null, dialog: null, busyWorkerCount: 0, heldUp: null,
    transcriptPath: '/claude/projects/-home-person/t1.jsonl', parse: null, pid: null,
  })
})

test('a new record from a managed session takes its title, provider, model, effort, mode and createdAt', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  s.managed.set('m1', managed())
  const r = recs.upsertSession('m1', { workFolder: '/work/app' })
  assert.equal(r.heading, 'Managed one')
  assert.equal(r.startedIn, 'this_app')
  assert.equal(r.backendRef, 'bedrock')
  assert.equal(r.llm, 'opus')
  assert.equal(r.depth, 'high')
  assert.equal(r.askMode, 'acceptEdits')
  assert.equal(r.canSkipAsking, true)
  assert.equal(r.madeTime, 123)
  assert.equal(r.recentTime, clock.now)
  assert.equal(r.workFolder, '/work/app')
  assert.equal(r.workspaceName, 'app')
  assert.equal(r.transcriptPath, '/claude/projects/-work-app/m1.jsonl')
})

test('a managed session without title or effort: the /clear predecessor\'s title, effort null', () => {
  const { s, recs } = setup()
  recs.upsertSession('before', { heading: 'Fix the login bug' })
  s.cleared.set('after', 'before')
  s.managed.set('after', managed({ id: 'after', title: undefined, effort: undefined }))
  const r = recs.upsertSession('after', {})
  assert.equal(r.heading, 'Fix the login bug')
  assert.equal(r.depth, null)
  // A /clear predecessor not held: New session.
  s.cleared.set('other', 'gone')
  assert.equal(recs.upsertSession('other', {}).heading, 'New session')
})

test('bypass is not offered when the server runs as root, nor for a term engine', () => {
  const { s, recs } = setup()
  s.managed.set('a', managed({ id: 'a' }))
  s.managed.set('b', managed({ id: 'b', engine: 'term' }))
  s.managed.set('c', managed({ id: 'c', engine: 'sdk' }))
  assert.equal(recs.upsertSession('b', {}).canSkipAsking, false)
  assert.equal(recs.upsertSession('c', {}).canSkipAsking, true)
  s.root = true
  assert.equal(recs.upsertSession('a', {}).canSkipAsking, false)
})

test('the patch is set as given; undefined removes a field from the view', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { latestWords: 'hi', engine: 'codex', loginScreen: true })
  assert.equal(recs.view(r).engine, 'codex')
  assert.equal(recs.view(r).loginScreen, true)
  const same = recs.upsertSession('s1', { engine: undefined, loginScreen: undefined, latestWords: undefined })
  assert.equal(same, r, 'the same record object')
  const v = recs.view(r)
  assert.ok(!('engine' in v))
  assert.ok(!('loginScreen' in v))
  assert.ok(!('latestWords' in v))
  assert.ok('engine' in r && r.engine === undefined)
})

test('a new cwd makes projectName and transcriptPath again, unless the patch gives the path', () => {
  const { recs } = setup()
  const r = recs.upsertSession('s1', { workFolder: '/a/one' })
  recs.upsertSession('s1', { workFolder: '/b/two' })
  assert.equal(r.workspaceName, 'two')
  assert.equal(r.transcriptPath, '/claude/projects/-b-two/s1.jsonl')
  recs.upsertSession('s1', { workFolder: '/c/three', transcriptPath: '/elsewhere/s1.jsonl' })
  assert.equal(r.workspaceName, 'three')
  assert.equal(r.transcriptPath, '/elsewhere/s1.jsonl')
  assert.equal(recs.transcriptPathFor('/x/y', 'id9'), '/claude/projects/-x-y/id9.jsonl')
})

test('a message is sent only when the view changed; a new record always sends', () => {
  const { recs, sent } = setup()
  recs.upsertSession('s1', {})
  assert.equal(sent.length, 1)
  assert.equal(sent[0].topic, 'chat.changed')
  assert.equal(sent[0].chat.ref, 's1')
  recs.upsertSession('s1', {})
  recs.upsertSession('s1', { heading: 'New session' })
  recs.upsertSession('s1', { parse: { events: [], turnAt: 0, modelAt: 0, account: [], blocker: null } })  // private
  recs.upsertSession('s1', { transcriptPath: '/x' })
  assert.equal(sent.length, 1)
  recs.upsertSession('s1', { heading: 'Named' })
  assert.equal(sent.length, 2)
  assert.equal(sent[1].chat.heading, 'Named')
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
  assert.equal(sent[1].chat.blockedCalls, 2)
})

test('quietly: changes records, sends and logs nothing, returns what f returns', () => {
  const { s, recs, sent } = setup()
  const out = recs.quietly(() => {
    recs.upsertSession('q1', { heading: 'one' })
    recs.upsertSession('q1', { condition: 'busy' })
    return 42
  })
  assert.equal(out, 42)
  assert.equal(sent.length, 0)
  assert.equal(s.dbg.length, 0)
  assert.equal(recs.getSession('q1')!.condition, 'busy')
  assert.equal(recs.getSession('q1')!.heading, 'one')
  recs.upsertSession('q1', { heading: 'two' })
  assert.equal(sent.length, 1)
})

test('quietly: the quiet ends even when f throws', () => {
  const { recs, sent } = setup()
  assert.throws(() => recs.quietly(() => { recs.upsertSession('q1', {}); throw new Error('boom') }), /boom/)
  assert.equal(sent.length, 0)
  recs.upsertSession('q1', { heading: 'after' })
  assert.equal(sent.length, 1)
})

test('resend always sends a held record\'s view; an unknown id sends nothing', () => {
  const { recs, sent } = setup()
  recs.upsertSession('s1', {})
  recs.resend('s1')
  recs.resend('s1')
  assert.equal(sent.length, 3)
  assert.deepEqual(sent[2], { topic: 'chat.changed', chat: recs.view(recs.getSession('s1')!) })
  recs.resend('nope')
  assert.equal(sent.length, 3)
})

test('removeRecord: with and without replacedBy; unknown id sends nothing', (t) => {
  const clock = fakeClock(t)
  const { s, recs, sent } = setup()
  recs.upsertSession('a', {})
  recs.upsertSession('b', {})
  recs.upsertSession('a', { condition: 'busy' })
  recs.noteToolStart('a', 'tu1', clock.now)
  sent.length = 0
  assert.equal(recs.removeRecord('a'), true)
  assert.deepEqual(sent, [{ topic: 'chat.gone', ref: 'a' }])
  assert.equal(recs.getSession('a'), undefined)
  assert.equal(recs.removeRecord('b', 'b2'), true)
  assert.deepEqual(sent[1], { topic: 'chat.gone', ref: 'b', replacedBy: 'b2' })
  assert.equal(recs.removeRecord('a'), false)
  assert.equal(recs.removeRecord('zzz', 'x'), false)
  assert.equal(sent.length, 2)
  assert.deepEqual(s.dbg.filter((d) => d.event === 'removed').map((d) => d.fields), [
    { session: 'a', replacedBy: null }, { session: 'b', replacedBy: 'b2' },
  ])
  // Its private turn state went too: a new record of the same id starts afresh.
  const r = recs.upsertSession('a', { condition: 'busy', parse: { events: [{ ref: 'tu2', category: 'call', stamp: clock.now, handle: 'Read', progress: 'in_flight' }], turnAt: 0, modelAt: 0, account: [], blocker: null } })
  assert.equal(r.round!.currentTool!.function, 'Read', 'no noted starts left, so the event\'s own ts counts')
})

test('debug: new once per new record (not when quiet), state on each change', () => {
  const { s, recs } = setup()
  recs.upsertSession('s1', { condition: 'busy' })
  recs.upsertSession('s1', { condition: 'busy' })
  recs.upsertSession('s1', { condition: 'your_turn' })
  recs.upsertSession('s1', { heading: 'x' })
  recs.quietly(() => { recs.upsertSession('q', {}); recs.upsertSession('s1', { condition: 'resting' }) })
  recs.upsertSession('s1', { condition: 'busy' })
  assert.deepEqual(s.dbg, [
    { area: 'session', event: 'new', fields: { session: 's1', origin: 'tty', state: 'busy' } },
    { area: 'session', event: 'state', fields: { session: 's1', from: 'busy', to: 'your_turn' } },
    { area: 'session', event: 'state', fields: { session: 's1', from: 'resting', to: 'busy' } },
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
  recs.upsertSession('s1', { condition: 'busy' })
  recs.upsertSession('s1', { heading: 'no state' })
  recs.upsertSession('s1', { condition: 'resting' })
  recs.upsertSession('s1', { condition: 'over' })
  assert.deepEqual(s.calls.map((c) => [c.fn, c.args[0]]), [
    ['runsAgain', 's1'], ['runsAgain', 's1'], ['sessionEnded', 's1'],
  ])
})

test('setState: unknown id does nothing; lastActivityAt now; activity when given, even null', (t) => {
  const clock = fakeClock(t)
  const { recs, sent } = setup()
  recs.setState('nope', 'busy')
  assert.equal(sent.length, 0)
  assert.equal(recs.getSession('nope'), undefined)
  recs.upsertSession('s1', { busyWith: 'before' })
  clock.now += 500
  recs.setState('s1', 'busy')
  const r = recs.getSession('s1')!
  assert.equal(r.condition, 'busy')
  assert.equal(r.recentTime, clock.now)
  assert.equal(r.busyWith, 'before', 'activity not given: kept')
  recs.setState('s1', 'busy', 'Reading files')
  assert.equal(r.busyWith, 'Reading files')
  recs.setState('s1', 'your_turn', null)
  assert.equal(r.busyWith, null)
  recs.setState('s1', 'busy', 'Again')
  recs.setState('s1', 'resting', 'ignored for idle')
  assert.equal(r.busyWith, null)
  recs.upsertSession('s1', { busyWith: 'x' })
  recs.setState('s1', 'over')
  assert.equal(r.busyWith, null)
  assert.equal(r.condition, 'over')
})

test('isLiveTerminal and inForeignTerminal', () => {
  const { s, recs } = setup()
  const r = recs.upsertSession('t', { pid: 10 })
  assert.equal(recs.isLiveTerminal('t'), true)
  assert.equal(recs.inForeignTerminal(r), true)
  recs.upsertSession('t', { tty: { ref: 'term1', computerCols: 1, handsetCols: 0 } })
  assert.equal(recs.isLiveTerminal('t'), true)
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { tty: null })
  s.jobs.set('t', 'job')
  assert.equal(recs.inForeignTerminal(r), false)
  s.jobs.delete('t')
  s.sdk.add('t')
  assert.equal(recs.inForeignTerminal(r), false)
  s.sdk.delete('t')
  recs.upsertSession('t', { engine: 'codex' })
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { engine: undefined, pid: null })
  assert.equal(recs.isLiveTerminal('t'), false)
  assert.equal(recs.inForeignTerminal(r), false)
  recs.upsertSession('t', { pid: 3, condition: 'over' })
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
  recs.upsertSession('a', { workFolder: '/p/one' })
  clock.now += 10
  recs.upsertSession('b', { workFolder: '/p/two' })
  clock.now += 10
  recs.upsertSession('c', { workFolder: '/p/one' })
  recs.upsertSession('a', { recentTime: clock.now + 100 })
  assert.deepEqual(recs.listSessions().map((v) => v.ref), ['a', 'c', 'b'])
  assert.deepEqual(recs.listSessionRecs().map((r) => r.ref).sort(), ['a', 'b', 'c'])
  const p = recs.projectsFromSessions()
  assert.deepEqual(p.get('/p/one'), { count: 2, lastActivityAt: clock.now + 100 })
  assert.deepEqual(p.get('/p/two'), { count: 1, lastActivityAt: clock.now - 10 })
  assert.equal(p.size, 2)
})

test('anythingWorking: a subscription session working or with background work; another provider never counts', () => {
  const { s, recs } = setup()
  assert.equal(recs.anythingWorking(), false)
  recs.upsertSession('other', { backendRef: 'bedrock', condition: 'busy' })
  s.background.add('other')
  assert.equal(recs.anythingWorking(), false)
  recs.upsertSession('mine', { condition: 'resting' })
  assert.equal(recs.anythingWorking(), false)
  s.background.add('mine')
  assert.equal(recs.anythingWorking(), true)
  s.background.delete('mine')
  recs.upsertSession('mine', { condition: 'busy' })
  assert.equal(recs.anythingWorking(), true)
  recs.upsertSession('mine', { condition: 'your_turn' })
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
