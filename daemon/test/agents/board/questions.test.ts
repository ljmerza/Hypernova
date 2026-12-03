import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import {
  world, A1, A2, RUN, T0, SEC, MIN, HOUR, end, agentLink, workflowLink, launch, storeJson, writeLines, metaFile, workerTranscript, said, setTime,
} from './host.ts'

test('pollAgents chooses sessions: going, recent, ended long ago but with a workflow or a command running; skips the rest', () => {
  const w = world()
  try {
    const mk = (id: string, state: string, last: number) => {
      const s = w.session(id, state)
      s.lastActivityAt = last
      storeJson(metaFile(w, id, A1), { description: `in ${id}` }, T0)
      return s
    }
    w.clock.now = T0 + 2 * HOUR
    mk('going', 'needs_you', T0)
    mk('recent', 'idle', T0 + 2 * HOUR - 10 * MIN)
    mk('wf', 'ended', T0)
    mk('cmd', 'idle', T0)
    mk('old', 'ended', T0)
    mk('oldidle', 'idle', T0)
    w.board.applyLinks('wf', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 + 2 * HOUR })])
    w.board.applyLinks('cmd', [{ kind: 'shell', ts: T0, taskId: 'b1', toolUseId: 'tb', monitor: false, command: 'sleep 1', description: null, until: 0, output: null }])
    w.host.shells.recount('cmd')
    assert.equal(w.host.shells.running('cmd'), 1)
    w.board.pollAgents()
    const seen = new Set(w.agents().map(a => a.chatRef))
    assert.deepEqual([...seen].sort(), ['cmd', 'going', 'recent', 'wf'])
  } finally { w.done() }
})

test('pollAgents: a failure in one session is logged and the others still go', () => {
  const w = world()
  try {
    const bad = w.session('bad')
    w.session('good')
    storeJson(metaFile(w, 'good', A1), { description: 'g' }, T0)
    Object.defineProperty(bad, 'transcriptPath', { get() { throw new Error('boom') } })
    w.board.pollAgents()
    assert.equal(w.lastAgent(A1)!.chatRef, 'good')
    assert.equal(w.rec.logs.length, 1)
    assert.equal(w.rec.logs[0]![0], 'agents scan failed')
    assert.equal(w.rec.logs[0]![1], 'bad')
  } finally { w.done() }
})

test('listAgents: an unknown session; an ended one listed quietly; 60 most recent plus running; superseded left out', () => {
  const w = world()
  try {
    assert.deepEqual(w.board.listAgents('nope'), { workers: [], pipelines: [], processes: [] })
    w.session('S1', 'ended')
    const links = []
    for (let i = 0; i < 70; i++) {
      const id = 'a' + i.toString(16).padStart(16, '0')
      links.push(agentLink({ agentId: id, toolUseId: `t${i}`, ts: T0 + i * SEC }))
      if (i >= 5) links.push(end({ taskId: id, status: 'completed' }, T0 + i * SEC + 1))
    }
    w.board.applyLinks('S1', links, true)
    const runDir = path.join(w.sub('S1'), 'workflows', RUN)
    writeLines(path.join(runDir, 'journal.jsonl'), [
      { type: 'started', agentId: A1, key: 'k', label: 'one' },
      { type: 'started', agentId: A2, key: 'k', label: 'two' },
    ], T0 + HOUR)
    setTime(runDir, T0)
    w.clear()
    const list = w.board.listAgents('S1')
    assert.deepEqual(w.rec.parsed, ['S1'])
    assert.equal(w.rec.sent.length, 0, 'quiet: nothing sent')
    assert.equal(w.rec.logs.length, 0)
    w.fire()
    assert.equal(w.rec.sent.length, 0)
    const ids = list.workers.map(a => a.ref)
    assert.equal(ids[0], A2, 'newest first')
    assert.ok(!ids.includes(A1), 'superseded left out')
    assert.equal(ids.length, 60 + 5, '60 most recent, then the running ones after them')
    for (let i = 0; i < 5; i++) assert.ok(ids.includes('a' + i.toString(16).padStart(16, '0')))
    assert.equal(list.pipelines.length, 1)
    assert.deepEqual(list.processes, [])
  } finally { w.done() }
})

test('listAgents reads the report once for a done plain agent', () => {
  const w = world()
  try {
    w.session('S1')
    launch(w, 'S1', A1, 'toolu_1')
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'delivered' }, T0 + MIN)], true)
    assert.equal(w.board.listAgents('S1').workers[0]!.finalWords, 'delivered')
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, tools: [{ id: 'h', name: 'SubagentHandback', input: { message: 'The real report.' } }] })])
    w.clock.now += 5 * SEC
    assert.equal(w.board.listAgents('S1').workers[0]!.finalWords, 'The real report.')
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, tools: [{ id: 'h2', name: 'SubagentHandback', input: { message: 'Changed.' } }] })])
    assert.equal(w.board.listAgents('S1').workers[0]!.finalWords, 'The real report.', 'once')
  } finally { w.done() }
})

test('backgroundRunning, agentLabel from the meta file before anything else, agentOnBoard, validAgentId', () => {
  const w = world()
  try {
    w.session('S1')
    assert.equal(w.board.backgroundRunning('S1'), false)
    assert.equal(w.board.backgroundRunning('never'), false)
    storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Approve me' }, T0)
    assert.equal(w.board.agentLabel('S1', A1), 'Approve me')
    assert.equal(w.board.agentLabel('S1', '../x'), null)
    assert.equal(w.board.agentLabel('S1', A2), null)
    assert.deepEqual(w.board.agentOnBoard('S1', A1), { workflowId: null, status: 'running', startedAt: T0 })
    assert.equal(w.board.agentOnBoard('S1', A2), null)
    assert.equal(w.board.backgroundRunning('S1'), true)
    assert.equal(w.board.validAgentId(A1), true)
    assert.equal(w.board.validAgentId('a0123456789abcde'), false)
    assert.equal(w.board.validAgentId('A0123456789ABCDEF'), false)
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed' }, T0)])
    assert.equal(w.board.backgroundRunning('S1'), false)
    w.board.applyLinks('S1', [workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    assert.equal(w.board.backgroundRunning('S1'), true)
  } finally { w.done() }
})

test('listing an ended session settles quietly: an agent ended by a guess there logs nothing and sends nothing', () => {
  const w = world()
  try {
    w.session('S1', 'ended')
    w.board.applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't1', ts: T0 })], true)
    writeLines(workerTranscript(w, 'S1', A1), [said({ ts: T0, text: 'Last words.' })], T0)
    w.clock.now = T0 + 5 * MIN
    w.clear()
    const list = w.board.listAgents('S1')
    w.fire()
    assert.equal(list.workers[0]!.progress, 'finished')
    assert.equal(list.workers[0]!.finalWords, 'Last words.')
    assert.equal(w.rec.sent.length, 0)
    assert.equal(w.rec.logs.length, 0)
    assert.equal(w.board.quiet(), false)
  } finally { w.done() }
})
