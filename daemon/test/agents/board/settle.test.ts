import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import {
  world, A1, A2, RUN, T0, SEC, MIN, HOUR, launch, storeJson, writeLines, appendLines, metaFile, workerTranscript, said, setTime,
  workflowLink,
} from './host.ts'

function setup(lines: unknown[], fileTime = T0 + 10 * SEC) {
  const w = world()
  w.session('S1')
  const ev = launch(w, 'S1', A1, 'toolu_1')
  storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Look', toolUseId: 'toolu_1' }, T0)
  const file = workerTranscript(w, 'S1', A1)
  writeLines(file, lines, fileTime)
  return { w, ev, file }
}

const status = (w: ReturnType<typeof world>, id = A1) => w.board.agentOnBoard('S1', id)!.status

test('a quiet file in a live session ends after 10 min: done by its last words', () => {
  const { w, ev } = setup([said({ ts: T0 + 10 * SEC, text: 'Here is what I found.' })])
  try {
    w.clock.now = T0 + 10 * SEC + 9 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    w.clock.now = T0 + 10 * SEC + 10 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'done')
    const a = w.lastAgent(A1)!
    assert.equal(a.closeTime, T0 + 10 * SEC)
    assert.equal(a.finalWords, 'Here is what I found.')
    assert.equal(ev.status, 'completed')
    assert.deepEqual(w.rec.logs, [['agent ended done: its file went quiet:', A1, 'in', 'S1', '(last write 10 min ago)']])
  } finally { w.done() }
})

test('a quiet file in an ended session ends after 2 min: stopped with no last words', () => {
  const { w } = setup([said({ ts: T0 + 10 * SEC, text: 'x' }), said({ ts: T0 + 10 * SEC, tools: [{ id: 'c', name: 'Bash', input: {} }] })])
  try {
    w.sessions.get('S1')!.state = 'ended'
    w.board.listAgents('S1') // read quietly once, as history
    w.clock.now = T0 + 10 * SEC + 90 * SEC
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    w.clock.now = T0 + 10 * SEC + 2 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'stopped')
  } finally { w.done() }
})

test('waiting on a tool is held up to 2 h; checked at most once a minute', () => {
  const { w, file } = setup([said({ ts: T0 + 10 * SEC, tools: [{ id: 'c1', name: 'Bash', input: { command: './gradlew build' } }] })])
  try {
    w.clock.now = T0 + 10 * SEC + 30 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    // Within a minute of that check, not looked at again, even past the 2 h... (simulated by the file's time moving back).
    w.clock.now = T0 + 10 * SEC + 2 * HOUR - SEC
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    w.clock.now = T0 + 10 * SEC + 2 * HOUR + 30 * SEC
    w.board.pollAgents()
    assert.equal(status(w), 'running', 'checked less than a minute ago')
    w.clock.now = T0 + 10 * SEC + 2 * HOUR + 61 * SEC
    w.board.pollAgents()
    assert.equal(status(w), 'stopped')
    void file
  } finally { w.done() }
})

test('an API error last ends it after 2 min, even on a tool', () => {
  const { w } = setup([
    said({ ts: T0 + 5 * SEC, tools: [{ id: 'c1', name: 'Bash', input: { command: 'x' } }] }),
    said({ ts: T0 + 10 * SEC, text: 'API Error: 429', apiError: true, model: '<synthetic>' }),
  ])
  try {
    w.clock.now = T0 + 10 * SEC + 119 * SEC
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    w.clock.now = T0 + 10 * SEC + 2 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'stopped')
    assert.equal(w.lastAgent(A1)!.llm, null, 'a synthetic model names none')
    assert.equal(w.rec.logs[0]![0], 'agent ended stopped: an API error cut it off:')
  } finally { w.done() }
})

test('a blocked session (not "model") ends it after 1 min, even on a tool; "model" doesn\'t', () => {
  const { w } = setup([said({ ts: T0 + 10 * SEC, tools: [{ id: 'c1', name: 'Bash', input: { command: 'x' } }] })])
  try {
    const s = w.sessions.get('S1')!
    s.blocked = { kind: 'model' }
    w.clock.now = T0 + 10 * SEC + 5 * MIN
    w.board.pollAgents()
    assert.equal(status(w), 'running')
    s.blocked = { kind: 'limit' }
    w.board.pollAgents()
    assert.equal(status(w), 'stopped')
    assert.equal(w.rec.logs[0]![0], 'agent ended stopped: its session is blocked:')
  } finally { w.done() }
})

test('with no last word yet, the end of its file is read for one', () => {
  const w = world()
  try {
    w.session('S1', 'ended')
    w.board.applyLinks('S1', [{ kind: 'agent', ts: T0, toolUseId: 't', agentId: A1, label: null, type: null, model: null, background: true, report: null }])
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'Done.' } }] })], T0)
    w.clock.now = T0 + 3 * MIN
    w.board.pollAgents() // ended session, last active long ago, but an agent runs: looked at, not followed
    assert.equal(status(w), 'done')
    assert.equal(w.lastAgent(A1)!.finalWords, 'Done.')
  } finally { w.done() }
})

test('a workflow still for 2 min after its session ended ends; not while live (2 h)', () => {
  const w = world()
  try {
    w.session('S1')
    const ev = w.toolEvent('S1', 'tw')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    w.clock.now = T0 + HOUR
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
    w.sessions.get('S1')!.state = 'ended'
    w.board.pollAgents()
    w.fire()
    const wf = w.lastWorkflow(RUN)!
    assert.equal(wf.progress, 'halted')
    assert.equal(wf.closeTime, T0, 'at its last sign of life')
    assert.equal(ev.status, 'stopped')
  } finally { w.done() }
  const w2 = world()
  try {
    w2.session('S1')
    w2.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    w2.clock.now = T0 + 2 * HOUR
    w2.board.pollAgents()
    assert.equal(w2.lastWorkflow(RUN)!.progress, 'halted')
  } finally { w2.done() }
})

test('a workflow with a running agent is not settled', () => {
  const w = world()
  try {
    w.session('S1', 'ended')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeLines(path.join(runDir, 'journal.jsonl'), [{ type: 'started', agentId: A2, key: 'k', label: 'x' }], T0)
    writeLines(workerTranscript(w, 'S1', A2, RUN), [said({ ts: T0, tools: [{ id: 'c', name: 'Bash', input: {} }] })], T0 + 5 * MIN)
    setTime(runDir, T0)
    w.clock.now = T0 + 6 * MIN
    w.board.pollAgents()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'in_flight')
    w.clock.now = T0 + 7 * MIN + 1
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A2)!.status, 'stopped')
    w.clock.now = T0 + 9 * MIN + 1
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastWorkflow(RUN)!.progress, 'halted')
  } finally { w.done() }
})

test('endSessionAgents: its agents end (done when its report, read to its end first), workflows stopped, the shells told, calls closed', () => {
  const w = world()
  try {
    w.session('S1')
    const ev1 = launch(w, 'S1', A1, 'toolu_1')
    const ev2 = launch(w, 'S1', A2, 'toolu_2')
    const evw = w.toolEvent('S1', 'tw')
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 }), { kind: 'shell', ts: T0, taskId: 'b1', toolUseId: 'tb', monitor: false, command: 'sleep 1', description: null, until: 0, output: null }])
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, tools: [{ id: 'c', name: 'Bash', input: {} }] })], T0)
    w.clock.now = T0 + 10 * SEC
    w.board.pollAgents()
    // Its report in its last seconds, not yet followed.
    appendLines(workerTranscript(w, 'S1', A1), [said({ ts: T0 + 11 * SEC, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'Final.' } }] })], T0 + 11 * SEC)
    w.clock.now = T0 + 12 * SEC
    w.board.endSessionAgents('S1')
    const a1 = w.lastAgent(A1)!
    assert.equal(a1.progress, 'finished')
    assert.equal(a1.finalWords, 'Final.')
    assert.equal(a1.closeTime, T0 + 11 * SEC)
    assert.equal(w.lastAgent(A2)!.progress, 'halted')
    assert.equal(w.lastWorkflow(RUN)!.progress, 'halted')
    assert.equal(w.lastWorkflow(RUN)!.closeTime, T0 + 12 * SEC)
    assert.equal(ev1.status, 'completed')
    assert.equal(ev2.status, 'stopped')
    assert.equal(evw.status, 'stopped')
    assert.equal(w.host.shells.list('S1')[0]!.progress, 'unclear')
    assert.equal(w.board.agentsRunning('S1'), 0)
    assert.ok(w.rec.logs.some(l => l[0] === 'agent ended stopped: its claude process is gone:' && l[1] === A2))
    // Unknown sessions: nothing.
    w.board.endSessionAgents('nope')
  } finally { w.done() }
})
