// The turn clock: start, stops, new turns, the step, tokens, refreshTurn and refreshTodo.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setup, fakeClock, parseOf } from './host.ts'
import type { Ev } from '../../../src/hub/records/records.ts'

const tool = (id: string, ts: number, name: string, command?: unknown, status = 'running'): Ev =>
  ({ id, kind: 'tool', ts, name, status, ...(command !== undefined ? { input: { command } } : { input: {} }) })

test('a turn starts now when a session comes into one, and is null out of one', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.upsertSession('s1', { state: 'starting' })
  assert.equal(r.turnStartedAt, clock.now)
  assert.deepEqual(r.turn, { waitedMs: 0, waitingSince: null, tokens: null, step: null })
  clock.now += 1000
  recs.upsertSession('s1', { state: 'working' })
  assert.equal(r.turnStartedAt, clock.now - 1000, 'kept through the turn')
  recs.upsertSession('s1', { state: 'idle' })
  assert.equal(r.turnStartedAt, null)
  assert.ok(!('turn' in r))
  assert.ok(!('turn' in recs.view(r)))
  recs.upsertSession('s1', { state: 'error' })
  assert.equal(r.turnStartedAt, null)
})

test('the registry\'s better time is taken, in a new turn or a held one', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', { state: 'working', turnStartedAt: clock.now - 4000 })
  assert.equal(r.turnStartedAt, clock.now - 4000)
  recs.upsertSession('s1', { state: 'working', turnStartedAt: clock.now - 6000 })
  assert.equal(r.turnStartedAt, clock.now - 6000)
  recs.upsertSession('s1', { state: 'working' })
  assert.equal(r.turnStartedAt, clock.now - 6000)
  // Out of a turn, even a given time is dropped.
  recs.upsertSession('s1', { state: 'idle', turnStartedAt: 5 })
  assert.equal(r.turnStartedAt, null)
})

test('a new turn after idle counts afresh: stops and readings start from nothing', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', { state: 'working' })
  clock.now += 1000
  recs.setState('s1', 'needs_you')
  clock.now += 9000
  recs.setState('s1', 'working')
  recs.noteScreenTokens('s1', 400)
  assert.equal(r.turn!.waitedMs, 9000)
  assert.equal(r.turn!.tokens, 400)
  recs.setState('s1', 'idle')
  clock.now += 1000
  recs.setState('s1', 'working')
  assert.equal(r.turnStartedAt, clock.now)
  assert.deepEqual(r.turn, { waitedMs: 0, waitingSince: null, tokens: null, step: null })
  // A stop going on when the turn ended doesn't carry over.
  recs.setState('s1', 'needs_you')
  recs.setState('s1', 'ended')
  clock.now += 1000
  recs.setState('s1', 'working')
  assert.deepEqual(r.turn, { waitedMs: 0, waitingSince: null, tokens: null, step: null })
})

test('a new record that starts in needs_you begins its stop at once', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const r = recs.upsertSession('s1', { state: 'needs_you' })
  assert.equal(r.turn!.waitingSince, clock.now)
  assert.equal(r.turnStartedAt, clock.now)
})

test('step: the call that began last, by the event ts when no start was noted', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', {
    parse: parseOf({ events: [
      tool('a', T + 100, 'Bash', 'npm test'),
      tool('b', T + 300, 'Read'),
      tool('c', T + 200, 'Bash', 'ls'),
      tool('d', T + 400, 'Edit', undefined, 'done'),
    ] }),
  })
  recs.upsertSession('s1', { state: 'working' })
  assert.deepEqual(r.turn!.step, { tool: 'Read', command: null, startedAt: T + 300, running: 2 })
})

test('step: noted starts are preferred, and a call with no noted start is left out', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  recs.upsertSession('s1', {
    parse: parseOf({ events: [
      tool('a', T + 100, 'Bash', 'npm test'),
      tool('b', T + 300, 'Read'),
      tool('c', T + 200, 'Bash', 'ls -la'),
    ] }),
  })
  recs.noteToolStart('s1', 'a', T + 900)
  recs.noteToolStart('s1', 'c', T + 500)
  const r = recs.upsertSession('s1', { state: 'working' })
  assert.deepEqual(r.turn!.step, { tool: 'Bash', command: 'npm test', startedAt: T + 900, running: 2 })
})

test('step: tool starts are forgotten out of a turn', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  recs.upsertSession('s1', { parse: parseOf({ events: [tool('a', T, 'Bash', 'x'), tool('b', T + 1, 'Grep')] }) })
  recs.noteToolStart('s1', 'a', T + 50)
  recs.upsertSession('s1', { state: 'idle' })
  const r = recs.upsertSession('s1', { state: 'working' })
  assert.equal(r.turn!.step!.tool, 'Grep', 'no noted starts left: the event ts')
})

test('step: a launcher that went to the background is left out; one in the foreground stays', (t) => {
  const clock = fakeClock(t)
  const { s, recs } = setup()
  const T = clock.now
  s.backgroundLaunches.add('s1/bg')
  const r = recs.upsertSession('s1', {
    parse: parseOf({ events: [tool('fg', T + 1, 'Bash', 'make'), tool('bg', T + 2, 'Agent')] }),
    state: 'working',
  })
  assert.equal(r.turn!.step!.tool, 'Bash')
  assert.equal(r.turn!.step!.running, 1)
  recs.upsertSession('s1', { parse: parseOf({ events: [tool('fg', T + 1, 'Bash', 'make'), tool('fg2', T + 2, 'Agent')] }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.step!.tool, 'Agent')
  // A non-launcher is never left out, whatever launchedInBackground says.
  s.backgroundLaunches.add('s1/fg3')
  recs.upsertSession('s1', { parse: parseOf({ events: [tool('fg3', T + 3, 'Bash', 'sleep 9 &')] }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.step!.tool, 'Bash')
})

test('step: a call an older turn left running is not this turn\'s (5 s slack)', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', {
    parse: parseOf({ events: [tool('old', T - 5001, 'Bash', 'old'), tool('edge', T - 5000, 'Grep')] }),
    state: 'working',
  })
  assert.deepEqual(r.turn!.step, { tool: 'Grep', command: null, startedAt: T - 5000, running: 0 })
})

test('step: the command is masked; blank or non-string commands are null but strings count as running', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', {
    parse: parseOf({ events: [tool('a', T, 'Bash', 'curl -H "x: sk-abc123" api'), tool('b', T - 1, 'Bash', '   '), tool('c', T - 2, 'X', 42)] }),
    state: 'working',
  })
  assert.deepEqual(r.turn!.step, { tool: 'Bash', command: 'curl -H "x: sk-***" api', startedAt: T, running: 2 })
  recs.upsertSession('s1', { parse: parseOf({ events: [tool('b', T, 'Bash', '   ')] }) })
  recs.refreshTurn(r)
  assert.deepEqual(r.turn!.step, { tool: 'Bash', command: null, startedAt: T, running: 1 })
})

test('step: only the newest 400 events are looked through', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const filler = (n: number): Ev[] => Array.from({ length: n }, (_, i) => ({ id: `f${i}`, kind: 'assistant', ts: T, text: 'x' }))
  const r = recs.upsertSession('s1', { parse: parseOf({ events: [tool('a', T, 'Bash', 'deep'), ...filler(400)] }), state: 'working' })
  assert.equal(r.turn!.step, null)
  recs.upsertSession('s1', { parse: parseOf({ events: [tool('a', T, 'Bash', 'deep'), ...filler(399)] }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.step!.command, 'deep')
})

test('tokens from the transcript only when its turnAt is this turn\'s (2 s slack)', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', { parse: parseOf({ turnAt: T - 2000, output: 321 }), state: 'working' })
  assert.equal(r.turn!.tokens, 321)
  recs.upsertSession('s1', { parse: parseOf({ turnAt: T - 2001, output: 321 }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.tokens, null, 'the last turn\'s count')
  recs.upsertSession('s1', { parse: parseOf({ turnAt: T, output: 0 }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.tokens, null, '0 is null')
})

test('tokens: the larger of the transcript\'s count and the screen\'s reading', (t) => {
  const clock = fakeClock(t)
  const { recs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', { parse: parseOf({ turnAt: T, output: 300 }), state: 'working' })
  recs.noteScreenTokens('s1', 1200)
  assert.equal(r.turn!.tokens, 1200)
  recs.upsertSession('s1', { parse: parseOf({ turnAt: T, output: 1500 }) })
  recs.refreshTurn(r)
  assert.equal(r.turn!.tokens, 1500)
})

test('screen tokens are ignored for an unknown record or one out of a turn', (t) => {
  fakeClock(t)
  const { recs, sent } = setup()
  recs.noteScreenTokens('nope', 10)
  const r = recs.upsertSession('s1', {})
  recs.noteScreenTokens('s1', 10)
  assert.ok(!('turn' in r))
  assert.equal(sent.length, 1)
  recs.setState('s1', 'working')
  recs.noteScreenTokens('s1', 10)
  assert.equal(r.turn!.tokens, 10, 'the rejected readings did not hold the 5 s gate')
})

test('Codex\'s count: the first report says where the turn began; the reading is total minus that', (t) => {
  fakeClock(t)
  const { recs } = setup()
  recs.noteThreadOutput('nope', 10, 1)
  const r = recs.upsertSession('s1', { agent: 'codex' })
  recs.noteThreadOutput('s1', 5000, 200)
  assert.ok(!('turn' in r), 'out of a turn: ignored')
  recs.setState('s1', 'working')
  recs.noteThreadOutput('s1', -1, 0)
  assert.equal(r.turn!.tokens, null, 'negative total ignored')
  recs.noteThreadOutput('s1', 5000, 200)
  assert.equal(r.turn!.tokens, 200)
  recs.noteThreadOutput('s1', 5600, 600)
  assert.equal(r.turn!.tokens, 800)
  // A new turn begins again; a negative last means the turn began at total.
  recs.setState('s1', 'idle')
  recs.setState('s1', 'working')
  recs.noteThreadOutput('s1', 6000, -1)
  assert.equal(r.turn!.tokens, null)
  recs.noteThreadOutput('s1', 6250, 250)
  assert.equal(r.turn!.tokens, 250)
})

test('refreshTurn sends only when the turn now differs, and only in a turn', (t) => {
  const clock = fakeClock(t)
  const { recs, sessionMsgs } = setup()
  const T = clock.now
  const r = recs.upsertSession('s1', { state: 'working' })
  const n = sessionMsgs().length
  recs.refreshTurn(r)
  assert.equal(sessionMsgs().length, n)
  r.parse = parseOf({ events: [tool('a', T, 'Bash', 'ls')] })
  recs.refreshTurn(r)
  assert.equal(sessionMsgs().length, n + 1)
  assert.equal(sessionMsgs().at(-1).session.turn.step.command, 'ls')
  recs.setState('s1', 'idle')
  const m = sessionMsgs().length
  recs.refreshTurn(r)
  assert.ok(!('turn' in r))
  assert.equal(sessionMsgs().length, m)
})

test('refreshTodo: the host\'s to-do summary, set only when it differs', () => {
  const { s, recs, sessionMsgs } = setup()
  const r = recs.upsertSession('s1', {})
  recs.refreshTodo(r)                                   // no parse: nothing
  assert.equal(r.todo, null)
  let todo: any = { active: 'Write it', done: 0, total: 2 }
  s.todoNow = () => todo
  recs.refreshTodo(r)
  assert.equal(r.todo, null, 'still no parse')
  r.parse = parseOf()
  recs.refreshTodo(r)
  assert.deepEqual(r.todo, todo)
  const n = sessionMsgs().length
  todo = { ...todo }
  recs.refreshTodo(r)
  assert.equal(sessionMsgs().length, n)
  todo = null
  recs.refreshTodo(r)
  assert.equal(r.todo, null)
  assert.equal(sessionMsgs().length, n + 1)
})
