// Change 1: one reader for every transcript, one link per result, and three exact readings.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { TranscriptReader, TranscriptState } from '../../src/normalize/contract.ts'
import { iso, newReader, T0 } from './fakes.ts'

const user = (uuid: string, at: number | null, content: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'user', uuid, parentUuid: null, ...(at === null ? {} : { timestamp: iso(at) }), isSidechain: false, message: { role: 'user', content }, ...extra })
const reply = (uuid: string, at: number, id: string, content: unknown[], tokens: unknown = 1, extra: Record<string, unknown> = {}) =>
  ({ type: 'assistant', uuid, parentUuid: null, timestamp: iso(at), message: { id, model: 'claude-test-1', content, usage: { output_tokens: tokens } }, ...extra })
const queue = (at: number, operation: string, content?: string) =>
  ({ type: 'queue-operation', operation, timestamp: iso(at), ...(content === undefined ? {} : { content }) })
const results = (uuid: string, at: number, blocks: unknown, toolUseResult?: unknown) =>
  ({ type: 'user', uuid, timestamp: iso(at), message: { content: blocks }, toolUseResult })
const note = (taskId: string, status: string) =>
  `<task-notification>\n<task-id>${taskId}</task-id>\n<tool-use-id>tu-x</tool-use-id>\n<status>${status}</status>\n<summary>done</summary>\n</task-notification>`

// Everything in a state, Maps and Sets included, as plain data.
function snapshot(r: TranscriptReader, st: TranscriptState): unknown {
  const plain = (v: unknown): unknown => {
    if (v instanceof Map) return [...v].map(([k, x]) => [k, plain(x)])
    if (v instanceof Set) return [...v].map(plain)
    if (Array.isArray(v)) return v.map(plain)
    if (typeof v === 'function') return 'fn'
    if (v && typeof v === 'object') return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, plain(x)]))
    if (typeof v === 'number' && !Number.isFinite(v)) return String(v)
    return v
  }
  return { state: plain(st), title: r.derivedTitle(st), tokens: r.tokensThisTurn(st), queue: r.queueForClients(r.visibleQueue(st)) }
}

// Transcript A: later times, a command title, a queued prompt with a dequeue, a workflow, a task notification.
const A: unknown[] = [
  user('a-u1', 5000, '<command-name>/cost</command-name><command-message>cost</command-message><command-args></command-args>'),
  queue(5010, 'enqueue', 'from a'),
  queue(5020, 'dequeue'),
  reply('a-r1', 5030, 'a-m1', [{ type: 'tool_use', id: 'wf', name: 'Workflow', input: { script: 'meta = { name: "A flow", phases: [{title: "A1"}] }' } }], 40),
  results('a-u2', 5040, [{ type: 'tool_result', tool_use_id: 'wf', content: 'ok' }], { runId: 'run-a', status: 'async_launched' }),
  user('a-u3', 5050, note('a-task', 'completed')),
  reply('a-r2', 5060, 'a-m2', [{ type: 'text', text: 'A says hi' }], 7),
  user('a-u4', 5070, 'from a', { promptSource: 'queued' }),
  reply('a-r3', 5080, 'a-m3', [{ type: 'text', text: 'A again' }], 3, { forkedFrom: { sessionId: 'x' } }),
]

// Transcript B: earlier times, a line with no timestamp, a placeholder entry, the same tool id and notification.
const B: unknown[] = [
  user('b-u1', 10, 'hello from b'),
  queue(20, 'enqueue'),
  reply('b-r1', 30, 'b-m1', [{ type: 'tool_use', id: 'wf', name: 'Workflow', input: { script: 'meta = { name: "B flow", phases: [{title: "B1"}, {title: "B2"}] }' } }], 11),
  user('b-u2', null, 'no time here'),
  results('b-u3', 40, [{ type: 'tool_result', tool_use_id: 'wf', content: 'ok' }], { runId: 'run-b', status: 'async_launched' }),
  user('b-u4', 50, note('a-task', 'completed')),
  reply('b-r2', 60, 'b-m2', [{ type: 'text', text: 'B says hi' }], 5),
  queue(70, 'enqueue', 'second b'),
  reply('b-r3', 80, 'b-m2', [{ type: 'text', text: 'B more' }], 9),
]

function readAlone(lines: unknown[]): unknown {
  const { r } = newReader()
  const st = r.openState()
  for (const l of lines) r.readLine(st, structuredClone(l))
  return snapshot(r, st)
}

test('one reader, two transcripts interleaved line by line, each as if read alone', () => {
  const aloneA = readAlone(A)
  const aloneB = readAlone(B)
  for (const [first, second, firstWant, secondWant] of [[A, B, aloneA, aloneB], [B, A, aloneB, aloneA]] as const) {
    const { r } = newReader()
    const s1 = r.openState()
    const s2 = r.openState()
    for (let i = 0; i < Math.max(first.length, second.length); i++) {
      if (i < first.length) r.readLine(s1, structuredClone(first[i]))
      if (i < second.length) r.readLine(s2, structuredClone(second[i]))
    }
    assert.deepEqual(snapshot(r, s1), firstWant)
    assert.deepEqual(snapshot(r, s2), secondWant)
  }
  // and what reading alone gives, in the places a shared reader would have spoiled it
  const a = aloneA as any
  const b = aloneB as any
  assert.equal(a.title, 'from a') // a prompt comes before the first-command title
  assert.equal(b.title, 'hello from b')
  assert.deepEqual(a.state.queue, [])
  assert.deepEqual(b.state.queue.map((e: any) => e.id), ['q:1', 'q:2']) // q-ids start at q:1, and B has no dequeue to drain its placeholder
  assert.deepEqual(b.state.events.find((e: any) => e.id === 'b-u2').ts, T0 + 30) // latest time seen in B only
  assert.deepEqual(a.state.links.filter((l: any) => l.kind === 'workflow').map((l: any) => l.phases.map((p: any) => p.title)), [['A1']])
  assert.deepEqual(b.state.links.filter((l: any) => l.kind === 'workflow').map((l: any) => l.phases.map((p: any) => p.title)), [['B1', 'B2']])
  assert.equal(a.state.links.filter((l: any) => l.kind === 'end').length, 1)
  assert.equal(b.state.links.filter((l: any) => l.kind === 'end').length, 1)
  assert.equal(b.tokens, 9) // b-u2 (at the latest time, 30) started a turn; b-m2 counted at its larger 9
  assert.equal(a.tokens, 3) // the turn started at a-u4; only a-r3 counts
  assert.deepEqual(b.state.account.map((n: any) => n.at), [T0 + 50]) // askedAt is B's own last user line
})

test('openState gives fresh per-state values from a reader that has already read', () => {
  const { r } = newReader()
  const old = r.openState()
  for (const l of A) r.readLine(old, structuredClone(l))
  const st = r.openState()
  assert.equal(r.derivedTitle(st), null)
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, queue(10, 'enqueue', 'x'))
  assert.deepEqual(st.queue.map((e) => e.id), ['q:1'])
  r.readLine(st, user('n1', null, 'untimed'))
  assert.equal(st.events[0].ts, T0 + 10)
  assert.equal('book' in st, false)
})

test('linksFromResult: at most one link, the first step that applies', () => {
  const { r } = newReader()
  // shell (step 3) wins over agent, resume and stop
  const bash = r.makeToolEvent('b', 'Bash', { command: 'sleep 1' }, 0)
  const both = { backgroundTaskId: 'bg1', agentId: 'x', resumedAgentId: 'ag', task_id: 't1', task_type: 'local_agent' }
  assert.deepEqual(r.linksFromResult(bash, 'b', both, 5).map((l) => l.kind), ['shell'])
  // agent (step 4) wins over workflow, resume and stop
  const ag = r.makeToolEvent('g', 'Agent', {}, 0)
  assert.deepEqual(r.linksFromResult(ag, 'g', { agentId: 'a', runId: 'r', resumedAgentId: 'z', task_id: 't', task_type: 'local_agent' }, 5).map((l) => l.kind), ['agent'])
  // workflow (step 5) wins over resume and stop
  const wf = r.makeToolEvent('w', 'Workflow', { name: 'F' }, 0)
  assert.deepEqual(r.linksFromResult(wf, 'w', { runId: 'r', resumedAgentId: 'z', task_id: 't', task_type: 'local_workflow' }, 5).map((l) => l.kind), ['workflow'])
  // resume (step 6) wins over stop
  assert.deepEqual(r.linksFromResult(undefined, 'x', { resumedAgentId: 'z', task_id: 't', task_type: 'local_agent' }, 5), [{ kind: 'resume', ts: 5, agentId: 'z' }])
  // a TaskStop whose result gives step 7 doesn't add the stop rule too
  const stop = r.makeToolEvent('s', 'TaskStop', { task_id: 'other' }, 0)
  assert.deepEqual(r.linksFromResult(stop, 's', { task_id: 't9' }, 5), [{ kind: 'stop', ts: 5, taskId: 't9' }])
  // a TaskStop whose result gives a resume: just the resume
  assert.deepEqual(r.linksFromResult(stop, 's', { resumedAgentId: 'z' }, 5), [{ kind: 'resume', ts: 5, agentId: 'z' }])
  // none of 3 to 7: the stop rule
  assert.deepEqual(r.linksFromResult(stop, 's', { message: 'ok' }, 5), [{ kind: 'stop', ts: 5, taskId: 'other' }])
  // and through readLine, one result line adds one link
  const st = r.openState()
  r.readLine(st, reply('c1', 1, 'm1', [{ type: 'tool_use', id: 'b2', name: 'Bash', input: { command: 'x' } }]))
  r.readLine(st, results('u1', 2, [{ type: 'tool_result', tool_use_id: 'b2', content: 'started' }], { backgroundTaskId: 'bg2', resumedAgentId: 'z' }))
  assert.deepEqual(st.links.map((l) => l.kind), ['shell'])
})

test('output tokens: a line without a positive count changes nothing', () => {
  const { r } = newReader()
  const st = r.openState()
  r.readLine(st, user('u1', 100, 'go'))
  r.readLine(st, reply('a1', 110, 'm1', [], 5))
  // a different reply with no positive count doesn't take over as "the reply being counted"
  for (const bad of [0, -3, 'x', null, Number.NaN, '7']) r.readLine(st, reply(`z-${String(bad)}`, 115, 'm-other', [], bad))
  r.readLine(st, reply('a2', 120, 'm1', [], 8))
  assert.equal(r.tokensThisTurn(st), 8) // m1's count went up to 8; nothing was added
  r.readLine(st, reply('a3', 130, 'm2', [], 2))
  assert.equal(r.tokensThisTurn(st), 10)
  // a new turn: a non-positive line doesn't claim the total for it
  r.readLine(st, user('u2', 200, 'next'))
  assert.equal(r.tokensThisTurn(st), 0)
  r.readLine(st, reply('a4', 210, 'm3', [], 0))
  assert.equal(r.tokensThisTurn(st), 0)
  st.turnAt = T0 + 100 // back to the turn the total still belongs to: it was never reset
  assert.equal(r.tokensThisTurn(st), 10)
})

test('readTaskEnd: a <subagent_tokens> tag is the only one read when it is there', () => {
  const { r } = newReader()
  const end = (usage: string) => r.readTaskEnd(`<task-notification><task-id>a1</task-id><status>completed</status><usage>${usage}</usage></task-notification>`)!.tokens
  assert.equal(end('<subagent_tokens>12</subagent_tokens><total_tokens>99</total_tokens>'), 12)
  assert.equal(end('<subagent_tokens>abc</subagent_tokens><total_tokens>99</total_tokens>'), null)
  assert.equal(end('<subagent_tokens></subagent_tokens><total_tokens>99</total_tokens>'), null)
  assert.equal(end('<subagent_tokens> </subagent_tokens><total_tokens>99</total_tokens>'), null)
  assert.equal(end('<total_tokens>99</total_tokens>'), 99)
  assert.equal(end('<subagent_tokens>12<total_tokens>99</total_tokens>'), 99) // no closing tag: not found
  assert.equal(end('<total_tokens>x</total_tokens>'), null)
})

test('nameOfWorkflow: the last extension of a script path', () => {
  const { r } = newReader()
  const n = (scriptPath: string) => r.nameOfWorkflow({ scriptPath })
  assert.equal(n('/w/.hidden'), '')
  assert.equal(n('/w/a.b.js'), 'a.b')
  assert.equal(n('/w/name.'), 'name.')
  assert.equal(n('/w/plain'), 'plain')
  assert.equal(n('/w/..js'), '.')
  assert.equal(n('deploy.flow.ts'), 'deploy.flow')
  // the empty name is the workflow's name
  assert.equal(r.makeToolEvent('w', 'Workflow', { scriptPath: '/x/.hidden' }, 0).summary, '')
})

test('backgroundStart: the output path', () => {
  const { r } = newReader()
  const out = (text: string) => r.backgroundStart('Bash', {}, 't', { backgroundTaskId: 'b' }, text, 0)!.output
  assert.equal(out('Output is being written to: /t/b1.output'), '/t/b1.output')
  assert.equal(out('Output is being written to: /t/b1.output.output'), '/t/b1.output.output')
  assert.equal(out('Output is being written to: /t/b1.output.outputx more'), '/t/b1.output.output')
  assert.equal(out('Output is being written to: /t/b1.outputs'), '/t/b1.output')
  assert.equal(out('Output is being written to: .output'), null) // nothing before .output
  assert.equal(out('Output is being written to: x.output'), 'x.output')
  assert.equal(out('Output is being written to:  /t/b.output'), null) // not right after
  assert.equal(out('Output is being written to: .output then Output is being written to: /s/c.output'), '/s/c.output')
})
