import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import {
  world, A1, T0, SEC, MIN, end, launch, storeJson, writeLines, appendLines, metaFile, workerTranscript, said, answered, iso,
} from './host.ts'

function setup() {
  const w = world()
  w.session('S1')
  const ev = launch(w, 'S1', A1, 'toolu_1')
  storeJson(metaFile(w, 'S1', A1), { agentType: 'Explore', description: 'Review the parser', toolUseId: 'toolu_1' }, T0)
  return { w, ev, file: workerTranscript(w, 'S1', A1) }
}

test('activity from a tool call, but not over a newer hook', () => {
  const { w, file } = setup()
  try {
    writeLines(file, [said({ ts: T0 + SEC, tools: [{ id: 'c1', name: 'Bash', input: { command: './gradlew build' } }] })])
    w.clock.now = T0 + 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.busyWith, 'Bash: ./gradlew build')
    // A hook at T0+10s; a line older than it changes no activity.
    w.clock.now = T0 + 10 * SEC
    w.board.hookActivity('S1', A1, 'Explore', 'Read', 'parser.ts')
    appendLines(file, [said({ ts: T0 + 5 * SEC, tools: [{ id: 'c2', name: 'Grep', input: { command: 'old' } }] })])
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.busyWith, 'Read: parser.ts')
    appendLines(file, [said({ ts: T0 + 11 * SEC, tools: [{ id: 'c3', name: 'Bash', input: { command: 'make' } }] })])
    w.clock.now = T0 + 20 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.busyWith, 'Bash: make')
    assert.equal(w.lastAgent(A1)!.recentTime, T0 + 11 * SEC)
  } finally { w.done() }
})

test('the report from SubagentHandback, and from a structured output', () => {
  const { w, file } = setup()
  try {
    writeLines(file, [
      said({ ts: T0 + SEC, text: 'Looking.' }),
      said({ ts: T0 + 2 * SEC, tools: [{ id: 'h1', name: 'SubagentHandback', input: { message: 'The build passes.' } }] }),
    ])
    w.clock.now = T0 + 3 * SEC
    w.board.pollAgents()
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'The agent\'s report was delivered as a message.' }, w.clock.now)])
    assert.equal(w.lastAgent(A1)!.finalWords, 'The build passes.')

    // A structured output.
    w.board.applyLinks('S1', [{ kind: 'resume', ts: T0 + 4 * SEC, agentId: A1 }])
    appendLines(file, [{ type: 'attachment', timestamp: iso(T0 + 5 * SEC), attachment: { type: 'structured_output', data: { summary: 'Survey done', findings: [] } } }])
    w.clock.now = T0 + 6 * SEC
    w.board.pollAgents()
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', result: 'delivered' }, w.clock.now)])
    assert.equal(w.lastAgent(A1)!.finalWords, 'Survey done')
  } finally { w.done() }
})

test('a done notification reads its report from the end of its file when nothing was followed (once)', () => {
  const { w, file } = setup()
  try {
    writeLines(file, [
      said({ ts: T0 + SEC, text: 'Last words of the agent.' }),
    ])
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "x" finished', result: 'delivered' }, T0 + MIN)])
    assert.equal(w.lastAgent(A1)!.finalWords, 'Last words of the agent.')
  } finally { w.done() }
})

test('tokens as the footer counts them', () => {
  const { w, file } = setup()
  try {
    const u = (i: number, cr: number, o: number) => ({ input_tokens: i, cache_creation_input_tokens: 0, cache_read_input_tokens: cr, output_tokens: o })
    writeLines(file, [
      said({ ts: T0, id: 'msg_01', text: 'a', stop: null, usage: u(12, 20000, 88) }),
      said({ ts: T0, id: 'msg_01', tools: [{ id: 't1', name: 'Read', input: {} }], usage: u(12, 20000, 140) }),
    ])
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.units, 20012 + 140, 'one reply counted once, with its larger output')
    appendLines(file, [
      said({ ts: T0, id: 'msg_02', tools: [{ id: 't2', name: 'Read', input: {} }], usage: u(5, 21000, 60) }),
      said({ ts: T0, id: 'msg_03', text: 'x', unmetered: true, usage: u(5, 0, 5000) }),
      said({ ts: T0, id: 'msg_04', text: 'zero', usage: u(0, 0, 0) }),
    ])
    w.clock.now += 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.units, 21005 + 140 + 60, 'the latest context replaces the earlier; outputs add up; unmetered not counted')
    appendLines(file, [said({ ts: T0, text: 'no id', usage: { output_tokens: 7 } }), said({ ts: T0, text: 'no id', usage: { output_tokens: 3, input_tokens: -5 } })])
    w.clock.now += 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.units, 21005 + 140 + 60 + 10, 'a missing id is a new reply; input 0 keeps the context')
    // Claude Code's own total replaces it at the end.
    w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', tokens: 171000 }, w.clock.now)])
    assert.equal(w.lastAgent(A1)!.units, 171000)
  } finally { w.done() }
})

test('a file followed from its last 256 KB (first cut line skipped, earlier output not counted), then incrementally', () => {
  const { w, file } = setup()
  try {
    const big = said({ ts: T0, id: 'early', text: 'x'.repeat(300 * 1024), usage: { input_tokens: 1, output_tokens: 999999 } })
    const pad = said({ ts: T0, id: 'pad', text: 'p'.repeat(100 * 1024), usage: { output_tokens: 1000 } })
    writeLines(file, [big, pad, said({ ts: T0 + SEC, id: 'late', tools: [{ id: 'c1', name: 'Read', input: { file_path: 'a.ts' } }], usage: { input_tokens: 50, output_tokens: 5 } })])
    assert.ok(fs.statSync(file).size > 256 * 1024)
    w.clock.now = T0 + 2 * SEC
    w.board.pollAgents()
    w.fire()
    let a = w.lastAgent(A1)!
    assert.equal(a.units, 50 + 1000 + 5, 'only the output in the last 256 KB')
    assert.equal(a.busyWith, 'Read: a.ts')
    assert.equal(a.launchTime, T0, 'not moved by lines from a cut file')
    appendLines(file, [said({ ts: T0 + 3 * SEC, id: 'later', tools: [{ id: 'c2', name: 'Bash', input: { command: 'ls' } }], usage: { input_tokens: 60, output_tokens: 6 } })])
    w.clock.now = T0 + 4 * SEC
    w.board.pollAgents()
    w.fire()
    a = w.lastAgent(A1)!
    assert.equal(a.units, 60 + 1000 + 5 + 6)
    assert.equal(a.busyWith, 'Bash: ls')
    assert.equal(a.callCount, 2)
  } finally { w.done() }
})

test('a rewritten file is read afresh; a line cut between looks is read whole', () => {
  const { w, file } = setup()
  try {
    writeLines(file, [
      said({ ts: T0 - MIN, id: 'm1', text: 'x', usage: { input_tokens: 100, output_tokens: 10 } }),
      said({ ts: T0, id: 'm2', text: 'y'.repeat(200), usage: { input_tokens: 100, output_tokens: 20 } }),
    ])
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.units, 130)
    assert.equal(w.lastAgent(A1)!.launchTime, T0 - MIN, 'followed whole: an earlier line moves startedAt')
    writeLines(file, [said({ ts: T0, id: 'n1', text: 'z', usage: { input_tokens: 7, output_tokens: 1 } })])
    w.clock.now += 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.units, 8, 'its tokens\' parts forgotten')
    // A line with multi-byte characters cut between looks.
    const line = JSON.stringify(said({ ts: T0, id: 'n2', tools: [{ id: 'c9', name: 'Bash', input: { command: 'echo é€😀' } }] }))
    const bytes = Buffer.from(line + '\n')
    const cutAt = bytes.indexOf(Buffer.from('€')) + 1
    fs.appendFileSync(file, bytes.subarray(0, cutAt))
    w.clock.now += 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.notEqual(w.lastAgent(A1)!.busyWith, 'Bash: echo é€😀')
    fs.appendFileSync(file, bytes.subarray(cutAt))
    w.clock.now += 2 * SEC
    w.board.pollAgents()
    w.fire()
    assert.equal(w.lastAgent(A1)!.busyWith, 'Bash: echo é€😀')
  } finally { w.done() }
})

test('an agent\'s own background command started through the shells piece and stopped by its own TaskStop', () => {
  const { w, file } = setup()
  try {
    writeLines(file, [
      said({ ts: T0 + SEC, tools: [{ id: 'tb', name: 'Bash', input: { command: 'sleep 600', description: 'Sleeper', run_in_background: true } }] }),
      answered({ ts: T0 + 2 * SEC, toolUseId: 'tb', content: 'Command running in background with ID: b1x2y3z4.', result: { backgroundTaskId: 'b1x2y3z4' } }),
    ])
    w.clock.now = T0 + 3 * SEC
    w.board.pollAgents()
    let sh = w.host.shells.list('S1')
    assert.equal(sh.length, 1)
    assert.equal(sh[0]!.ref, 'b1x2y3z4')
    assert.equal(sh[0]!.progress, 'in_flight')
    assert.equal(sh[0]!.invocation, 'sleep 600')
    assert.equal(w.host.shells.running('S1'), 1)
    appendLines(file, [
      said({ ts: T0 + 4 * SEC, tools: [{ id: 'ts', name: 'TaskStop', input: { task_id: 'b1x2y3z4' } }] }),
      answered({ ts: T0 + 5 * SEC, toolUseId: 'ts', result: { message: 'stopped', task_id: 'b1x2y3z4', task_type: 'local_bash' } }),
      said({ ts: T0 + 6 * SEC, text: 'Done here.', stop: 'end_turn' }),
    ])
    w.clock.now = T0 + 7 * SEC
    w.board.pollAgents()
    sh = w.host.shells.list('S1')
    assert.equal(sh[0]!.progress, 'halted')
    assert.equal(w.host.shells.running('S1'), 0)
    // With nothing outstanding, its turn's end ends it.
    w.board.hookSubagentStop('S1', A1, 'Done here.', [])
    assert.equal(w.lastAgent(A1)!.progress, 'finished')
    assert.equal(w.lastAgent(A1)!.finalWords, 'Done here.')
  } finally { w.done() }
})

test('the recorded agent with two background commands: started through the shells piece and waiting after its turn', () => {
  const w = world()
  try {
    w.session('S1')
    const id = 'aeca304a2ae8c1dde'
    w.board.applyLinks('S1', [{ kind: 'agent', ts: Date.parse('2026-11-03T21:12:40.000Z'), toolUseId: 'toolu_x', agentId: id, label: 'Shells', type: 'general-purpose', model: null, background: true, report: null }])
    const text = fs.readFileSync(new URL('../../fixtures/background-shells/agent.jsonl', import.meta.url), 'utf8')
      .replaceAll('@SID@', 'S1').replaceAll('@TMP@', '/tmp/x')
    fs.mkdirSync(w.sub('S1'), { recursive: true })
    fs.writeFileSync(workerTranscript(w, 'S1', id), text)
    w.clock.now = Date.parse('2026-11-03T21:12:45.000Z')
    w.board.pollAgents()
    const shells = w.host.shells.list('S1').map(s => s.ref).sort()
    assert.deepEqual(shells, ['b2nvyag9i', 'bw6buvt9g'])
    w.board.hookSubagentStop('S1', id, 'Waiting for both.', [
      { id: 'b2nvyag9i', type: 'shell', status: 'running', description: 'Subagent shell' },
      { id: 'bw6buvt9g', type: 'shell', status: 'running', description: 'Subagent short shell' },
    ])
    w.fire()
    const a = w.lastAgent(id)!
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.busyWith, 'Waiting for its 2 background commands')
    assert.equal(a.callCount, 2)
    assert.equal(a.llm, 'claude-opus-5-5')
  } finally { w.done() }
})
