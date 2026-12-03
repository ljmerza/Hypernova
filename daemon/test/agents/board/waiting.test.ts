import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  world, A1, T0, SEC, MIN, HOUR, end, launch, storeJson, writeLines, appendLines, metaFile, workerTranscript, said, answered,
  noteLine, noteText, subagentStopLine, iso, type Scene,
} from './host.ts'

const WAITING = 'Agent "Fix" is waiting on its own background work'
const FINISHED = 'Agent "Fix" finished'

function bgCommand(id: string, task: string, ts: number): unknown[] {
  return [
    said({ ts, tools: [{ id, name: 'Bash', input: { command: `run ${task}`, description: task, run_in_background: true } }] }),
    answered({ ts: ts + 100, toolUseId: id, content: `Command running in background with ID: ${task}.`, result: { backgroundTaskId: task } }),
  ]
}

function monitor(id: string, task: string, ts: number, extra: Record<string, unknown>): unknown[] {
  return [
    said({ ts, tools: [{ id, name: 'Monitor', input: { command: `tail ${task}`, description: task } }] }),
    answered({ ts: ts + 100, toolUseId: id, result: { taskId: task, ...extra } }),
  ]
}

function agentStart(id: string, agentId: string, ts: number): unknown[] {
  return [
    said({ ts, tools: [{ id, name: 'Agent', input: { prompt: 'x', run_in_background: true } }] }),
    answered({ ts: ts + 100, toolUseId: id, result: { status: 'async_launched', agentId } }),
  ]
}

function setup(lines: unknown[], fileTime = T0 + 5 * SEC) {
  const w = world()
  w.session('S1')
  const ev = launch(w, 'S1', A1, 'toolu_1', { label: 'Fix' })
  storeJson(metaFile(w, 'S1', A1), { agentType: 'general-purpose', description: 'Fix', toolUseId: 'toolu_1' }, T0)
  const file = workerTranscript(w, 'S1', A1)
  writeLines(file, [...lines, said({ ts: T0 + 4 * SEC, text: 'Waiting for it.', stop: 'end_turn' })], fileTime)
  return { w, ev, file }
}

function stopNaming(w: Scene, ...ids: string[]) {
  w.board.hookSubagentStop('S1', A1, 'Waiting for it.', ids.map(id => ({ id, type: 'shell', status: 'running' })))
  w.fire()
}

const view = (w: Scene) => w.board.listAgents('S1').workers.find(a => a.ref === A1)!

test('a background command, then SubagentStop: still running, waiting for its background command; its call left running', () => {
  const { w, ev } = setup(bgCommand('c1', 'b1', T0))
  try {
    w.clock.now = T0 + 6 * SEC
    stopNaming(w, 'b1')
    const a = view(w)
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.busyWith, 'Waiting for its background command')
    assert.equal(ev.status, 'running')
    assert.equal(w.board.agentsRunning('S1'), 1)
  } finally { w.done() }
})

test('two commands; agents; mixed', () => {
  {
    const { w } = setup([...bgCommand('c1', 'b1', T0), ...bgCommand('c2', 'b2', T0 + 500)])
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1', 'b2')
      assert.equal(view(w).busyWith, 'Waiting for its 2 background commands')
    } finally { w.done() }
  }
  {
    const { w } = setup([...agentStart('c1', 'a9999999999999999', T0)])
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w)
      assert.equal(view(w).busyWith, 'Waiting for the agents it started', 'its agents are left alone by the list')
    } finally { w.done() }
  }
  {
    const { w } = setup([...agentStart('c1', 'a9999999999999999', T0), ...bgCommand('c2', 'b2', T0 + 500)])
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b2')
      assert.equal(view(w).busyWith, 'Waiting for its background work')
    } finally { w.done() }
  }
})

test('Claude Code\'s waiting notification ends nothing and keeps its call running, believed with no file to go on', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = launch(w, 'S1', A1, 'toolu_1', { label: 'Fix' })
    w.clock.now = T0 + MIN
    w.board.applyLinks('S1', [end({ taskId: A1, toolUseId: 'toolu_1', status: 'completed', summary: WAITING, result: 'Agent has not reported yet' }, w.clock.now)])
    w.fire()
    const a = view(w)
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.busyWith, 'Waiting for its background work')
    assert.equal(ev.status, 'running')
    assert.equal(w.rec.emitted.length, 0)
    // Its cap: 2 h with no write; then stopped, since it hasn't reported yet.
    w.clock.now = T0 + MIN + HOUR
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
    w.clock.now = T0 + 2 * HOUR + 1
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'stopped')
    assert.equal(ev.status, 'stopped')
    assert.deepEqual(w.rec.logs.at(-1), ['agent ended stopped: waited past its cap on background work:', A1, 'in', 'S1', '(last write 120 min ago)'])
  } finally { w.done() }
})

test('a waiting notification on an agent already ended done brings it back; one ended stopped stays', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: FINISHED, result: 'r' }, T0 + SEC)])
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING }, T0 + 2 * SEC)])
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
    launch(w, 'S1', 'a7777777777777777', 'toolu_7')
    w.board.applyLinks('S1', [{ kind: 'stop', ts: T0 + SEC, taskId: 'a7777777777777777' }])
    w.board.applyLinks('S1', [end({ taskId: 'a7777777777777777', status: 'completed', summary: WAITING }, T0 + 2 * SEC)])
    assert.equal(w.board.agentOnBoard('S1', 'a7777777777777777')!.status, 'stopped')
  } finally { w.done() }
})

test('wording that says neither: its file decides', () => {
  {
    // By its file it waits: a wait.
    const { w } = setup([...bgCommand('c1', 'b1', T0), subagentStopLine(T0 + 4500)])
    try {
      w.clock.now = T0 + 6 * SEC
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "Fix" completed' }, w.clock.now)])
      w.fire()
      assert.equal(view(w).progress, 'in_flight')
      assert.equal(view(w).busyWith, 'Waiting for its background command')
    } finally { w.done() }
  }
  {
    // By its file it doesn't: its end.
    const { w, ev } = setup([said({ ts: T0, text: 'All done.' })])
    try {
      w.clock.now = T0 + 6 * SEC
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "Fix" completed' }, w.clock.now)])
      assert.equal(view(w).progress, 'finished')
      assert.equal(view(w).finalWords, 'Waiting for it.')
      assert.equal(ev.status, 'completed')
    } finally { w.done() }
  }
  {
    // Quiet (history): no file is read, the words say neither: its end.
    const { w } = setup([...bgCommand('c1', 'b1', T0), subagentStopLine(T0 + 4500)])
    try {
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "Fix" completed' }, T0 + 6 * SEC)], true)
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done')
    } finally { w.done() }
  }
})

test('"finished" with a command still in its file ends it', () => {
  const { w, ev } = setup([...bgCommand('c1', 'b1', T0), subagentStopLine(T0 + 4500)])
  try {
    w.clock.now = T0 + 6 * SEC
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: FINISHED }, w.clock.now)])
    assert.equal(view(w).progress, 'finished')
    assert.equal(ev.status, 'completed')
  } finally { w.done() }
})

test('the wake-up carries on (a hook, a line after the word, a notification in its file) and a second wait holds', () => {
  // A hook.
  {
    const { w } = setup(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1')
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING }, w.clock.now)])
      w.clock.now = T0 + 10 * SEC
      w.board.hookActivity('S1', A1, 'general-purpose', 'Read', 'out.log')
      w.fire()
      assert.equal(view(w).busyWith, 'Read: out.log')
      assert.equal(view(w).progress, 'in_flight')
    } finally { w.done() }
  }
  // A notification in its file, then a line after the word; then a second wait.
  {
    const { w, file } = setup(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1')
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING }, w.clock.now)])
      appendLines(file, [noteLine(T0 + 20 * SEC, noteText({ taskId: 'b1', status: 'completed', summary: 'Background command "b1" completed (exit code 0)' }))], T0 + 20 * SEC)
      w.clock.now = T0 + 21 * SEC
      w.board.pollAgents()
      w.fire()
      let a = view(w)
      assert.equal(a.progress, 'in_flight')
      assert.equal(a.busyWith, null, 'woken: no longer waiting')
      assert.equal(w.host.shells.list('S1')[0]!.progress, 'finished')
      appendLines(file, [
        said({ ts: T0 + 22 * SEC, tools: [{ id: 'c2', name: 'Bash', input: { command: 'make again' } }] }),
        ...bgCommand('c3', 'b3', T0 + 23 * SEC),
        said({ ts: T0 + 24 * SEC, text: 'Waiting again.', stop: 'end_turn' }),
      ], T0 + 24 * SEC)
      w.clock.now = T0 + 30 * SEC
      w.board.hookSubagentStop('S1', A1, 'Waiting again.', [{ id: 'b3', type: 'shell', status: 'running' }])
      w.fire()
      a = view(w)
      assert.equal(a.progress, 'in_flight')
      assert.equal(a.busyWith, 'Waiting for its background command')
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING }, w.clock.now)])
      assert.equal(view(w).progress, 'in_flight')
    } finally { w.done() }
  }
})

test('its report handed back ends it at once, whatever it left running', () => {
  const { w, file, ev } = setup(bgCommand('c1', 'b1', T0))
  try {
    w.clock.now = T0 + 6 * SEC
    stopNaming(w, 'b1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING }, w.clock.now)])
    appendLines(file, [said({ ts: T0 + 30 * SEC, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'Here is my report.' } }] })], T0 + 30 * SEC)
    w.clock.now = T0 + 31 * SEC
    w.board.pollAgents()
    const a = view(w)
    assert.equal(a.progress, 'finished')
    assert.equal(a.finalWords, 'Here is my report.')
    assert.equal(a.closeTime, T0 + 30 * SEC)
    assert.equal(ev.status, 'completed')
  } finally { w.done() }
})

test('a report handed back before a "completed" notification ends it, whatever it left running', () => {
  const { w, file } = setup(bgCommand('c1', 'b1', T0))
  try {
    appendLines(file, [said({ ts: T0 + 5 * SEC, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'Report.' } }] }), subagentStopLine(T0 + 5 * SEC)])
    w.clock.now = T0 + 6 * SEC
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "Fix" completed' }, w.clock.now)])
    assert.equal(view(w).progress, 'finished')
    assert.equal(view(w).finalWords, 'Report.')
  } finally { w.done() }
})

test('a command its list no longer names has ended; one started within 2 s still counts', () => {
  const { w } = setup([...bgCommand('c1', 'b1', T0), ...bgCommand('c2', 'b2', T0 + 4500)])
  try {
    w.clock.now = T0 + 6 * SEC
    stopNaming(w) // b1 started 6 s ago: ended; b2 1.4 s ago: still counts
    assert.equal(view(w).progress, 'in_flight')
    assert.equal(view(w).busyWith, 'Waiting for its background command')
    w.clock.now = T0 + 10 * SEC
    w.board.hookStop('S1', [])
    w.fire()
    // Nothing left outstanding and Claude Code never said it waits: no longer waiting, so the Stop ends it.
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done')
  } finally { w.done() }
})

test('the cap: done with last words, stopped after "hasn\'t reported yet"', () => {
  {
    const { w } = setup(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1')
      w.clock.now = T0 + 5 * SEC + 2 * HOUR - SEC
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = T0 + 5 * SEC + 2 * HOUR + MIN
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', 'not capped while the shells piece has its command in_flight')
      const seen = w.clock.now
      w.host.shells.ended('S1', 'b1', 'done', seen)
      w.clock.now = seen + 2 * HOUR - SEC
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = seen + 2 * HOUR + MIN
      w.board.pollAgents()
      const a = view(w)
      assert.equal(a.progress, 'finished')
      assert.equal(a.finalWords, 'Waiting for it.')
      assert.equal(a.closeTime, T0 + 5 * SEC)
    } finally { w.done() }
  }
  {
    const { w } = setup(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1')
      w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: WAITING, result: 'Agent "Fix" has not reported yet' }, w.clock.now)])
      w.clock.now = T0 + 5 * SEC + 2 * HOUR + MIN
      w.board.pollAgents()
      assert.equal(view(w).progress, 'in_flight', 'not capped while the shells piece has its command in_flight')
      const seen = w.clock.now
      w.host.shells.ended('S1', 'b1', 'done', seen)
      w.clock.now = seen + 2 * HOUR + MIN
      w.board.pollAgents()
      assert.equal(view(w).progress, 'halted')
    } finally { w.done() }
  }
})

test('the cap: a long Monitor extends it up to its end plus 10 minutes; a persistent one to 12 hours', () => {
  {
    const { w } = setup(monitor('m1', 'bm1', T0, { timeoutMs: 5 * HOUR, persistent: false }))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'bm1')
      const lastWrite = T0 + 5 * SEC
      const cap = T0 + 100 + 5 * HOUR + 10 * MIN
      w.clock.now = lastWrite + 3 * HOUR
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = cap - SEC
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = cap + MIN
      w.board.pollAgents()
      assert.notEqual(w.host.shells.list('S1')[0]!.progress, 'in_flight', 'the shells piece ended it past its time')
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done')
    } finally { w.done() }
  }
  {
    const { w } = setup(monitor('m1', 'bm1', T0, { persistent: true }))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'bm1')
      assert.equal(w.host.shells.list('S1')[0]!.category, 'monitor')
      w.clock.now = T0 + 5 * SEC + 11 * HOUR
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = T0 + 5 * SEC + 12 * HOUR + MIN
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', 'a persistent Monitor still in_flight keeps it running past 12 h')
      assert.equal(w.host.shells.list('S1')[0]!.progress, 'in_flight')
      const seen = w.clock.now
      w.host.shells.ended('S1', 'bm1', 'stopped', seen)
      w.clock.now = seen + 2 * HOUR - SEC
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = seen + 2 * HOUR + MIN
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done')
    } finally { w.done() }
  }
})

test('an ended session ends a waiting agent; a limit on the session does not', () => {
  {
    const { w } = setup(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      stopNaming(w, 'b1')
      const s = w.sessions.get('S1')!
      s.blocked = { kind: 'limit' }
      w.clock.now = T0 + HOUR
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', 'it needs no model while it waits')
      s.state = 'ended'
      s.blocked = null
      w.clock.now = T0 + HOUR + 3 * MIN
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done')
      assert.ok(w.rec.logs.some(l => l[0] === 'agent ended done: its session ended while it waited:'))
    } finally { w.done() }
  }
})

test('a monitor\'s event in its file (no status) ends nothing; a prompt only quoting a notification is no notification', () => {
  const { w, file } = setup(bgCommand('c1', 'b1', T0))
  try {
    w.clock.now = T0 + 6 * SEC
    stopNaming(w, 'b1')
    appendLines(file, [
      noteLine(T0 + 10 * SEC, '<task-notification>\n<task-id>b1</task-id>\n<event>line</event>\n</task-notification>'),
      { type: 'user', timestamp: iso(T0 + 11 * SEC), message: { content: 'Please read this: <task-notification><task-id>b1</task-id><status>completed</status></task-notification>' } },
    ], T0 + 11 * SEC)
    w.clock.now = T0 + 12 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(view(w).busyWith, 'Waiting for its background command')
  } finally { w.done() }
})

test('a list ending the last command forgets only the wait: "hasn\'t reported yet" stays, so the Stop ends it stopped with no result', () => {
  const { w } = setup(bgCommand('c1', 'b1', T0))
  try {
    w.clock.now = T0 + 6 * SEC
    w.board.hookSubagentStop('S1', A1, 'Waiting for the build.', [{ id: 'b1', type: 'shell', status: 'running' }])
    w.fire()
    assert.equal(view(w).progress, 'in_flight')
    w.clock.now = T0 + 7 * SEC
    w.board.applyLinks('S1', [end({
      taskId: A1, toolUseId: 'toolu_1', status: 'completed', summary: WAITING,
      result: 'This agent has not reported yet: it is waiting on its own background work and will deliver its report through SubagentHandback when that finishes.',
    }, w.clock.now)])
    assert.equal(view(w).progress, 'in_flight')
    w.clock.now = T0 + 8 * SEC
    w.board.hookStop('S1', [{ id: 'b1', type: 'shell', status: 'running' }])
    w.fire()
    assert.equal(view(w).progress, 'in_flight')
    w.clock.now = T0 + 12 * SEC
    w.board.hookStop('S1', [])
    w.fire()
    const a = view(w)
    assert.equal(a.progress, 'halted')
    assert.equal(a.finalWords, null)
  } finally { w.done() }
})
