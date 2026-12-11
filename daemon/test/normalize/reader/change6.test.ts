// Change 6: a call Claude Code skipped is taken out of the chat.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J, at, user, assistant } from './ports.ts'
import type { TranscriptState } from '../../../src/normalize/contract.ts'

const { r } = makeReader()

const SKIP = '[Tool call skipped: the turn paused before this call ran. Nothing refused it and it had no effects; re-run it if still needed.]'

const ask = { type: 'tool_use', id: 'q1', name: 'AskUserQuestion', input: { questions: [{ question: 'Which?' }] } }
const bash = { type: 'tool_use', id: 'b1', name: 'Bash', input: { command: 'ls -la' } }

const answer = { type: 'tool_result', tool_use_id: 'q1', content: 'User answered: the first' }
const skipped = (id = 'b1', content: unknown = SKIP, extra: Record<string, unknown> = {}) => ({ type: 'tool_result', tool_use_id: id, content, is_error: true, ...extra })

const resultLine = (uuid: string, parent: string, sec: number, blocks: unknown[], toolUseResult: unknown) =>
  user(uuid, parent, sec, blocks, { toolUseResult })

const LINES = [
  user('p1', null, 1, 'pick one and list'),
  assistant('a1', 'p1', 2, 'r1', [{ type: 'text', text: 'Asking first.' }, ask, bash]),
  resultLine('x1', 'a1', 3, [answer], { answers: { 'Which?': 'the first' } }),
  resultLine('x2', 'x1', 4, [skipped()], SKIP),
]

function check(st: TranscriptState) {
  assert.equal(st.byId.has('b1'), false)
  assert.equal(st.events.some(e => e.id === 'b1'), false)
  assert.equal(st.changed.has('b1'), false)
  assert.deepEqual(st.dropped, ['b1'])
  const q = st.byId.get('q1')
  assert.ok(q && q.kind === 'tool')
  assert.equal(q.status, 'done')
  assert.equal(q.output, 'User answered: the first')
  assert.ok(st.events.includes(q))
  assert.equal(st.lastText, 'Asking first.')
  assert.deepEqual(st.links, [])
  assert.deepEqual(st.events.map(e => e.id), ['p1', 't:r1', 'q1'])
}

test('change 6: a question and a Bash call, results on lines of their own, a line at a time', () => {
  const st = r.openState()
  r.readLine(st, LINES[0])
  r.readLine(st, LINES[1])
  const b = st.byId.get('b1')
  assert.ok(b && b.kind === 'tool' && b.status === 'running')
  r.readLine(st, LINES[2])
  assert.equal(st.byId.get('b1'), b)
  assert.equal(b.status, 'running')
  assert.deepEqual(st.dropped, [])
  const before = { title: st.title, firstPrompt: st.firstPrompt, model: st.model, turnAt: st.turnAt, tokens: r.tokensThisTurn(st), queue: st.queue, account: J(st.account), blocker: st.blocker }
  r.readLine(st, LINES[3])
  check(st)
  assert.equal(b.status, 'running', 'the skipped call takes no result')
  assert.equal(b.output, null)
  assert.deepEqual({ title: st.title, firstPrompt: st.firstPrompt, model: st.model, turnAt: st.turnAt, tokens: r.tokensThisTurn(st), queue: st.queue, account: J(st.account), blocker: st.blocker }, before)
})

test('change 6: the same read whole', () => {
  const st = r.readWhole(LINES.map(l => JSON.stringify(l)).join('\n'))
  check(st)
})

test('change 6: both results in one line', () => {
  const st = r.openState()
  r.readLine(st, LINES[0])
  r.readLine(st, LINES[1])
  r.readLine(st, resultLine('x1', 'a1', 3, [answer, skipped()], { answers: {} }))
  check(st)
  // Skipped first, then the answer.
  const st2 = r.openState()
  r.readLine(st2, LINES[0])
  r.readLine(st2, LINES[1])
  r.readLine(st2, resultLine('x1', 'a1', 3, [skipped(), answer], { answers: {} }))
  check(st2)
})

test('change 6: array content, leading whitespace, and order of dropped with a rewind', () => {
  for (const content of [[{ type: 'text', text: SKIP }], `  \n${SKIP}`, [{ type: 'text', text: ' [Tool call skipped: anything' }]]) {
    const st = r.openState()
    r.readLine(st, LINES[0])
    r.readLine(st, LINES[1])
    r.readLine(st, LINES[2])
    r.readLine(st, resultLine('x2', 'x1', 4, [skipped('b1', content)], null))
    assert.equal(st.byId.has('b1'), false, J(content))
    assert.deepEqual(st.dropped, ['b1'])
  }
  // A rewind after the skip appends after it.
  const st = r.openState()
  for (const l of LINES) r.readLine(st, l)
  r.readLine(st, user('p2', 'x2', 5, 'next'))
  r.readLine(st, user('p3', null, 6, 'again'))
  r.readLine(st, user('p4', 'x2', 7, 'instead'))
  assert.deepEqual(st.dropped, ['b1', 'p2', 'p3'])
})

test('change 6: results that are not skipped calls are shown as before', () => {
  const cases: [string, unknown, Record<string, unknown>][] = [
    ['a failed call with other words', 'Exit code 2\nno such file', {}],
    ['the skipped words, not an error', SKIP, { is_error: false }],
    ['the skipped words, error truthy but not true', SKIP, { is_error: 1 }],
    ['the skipped words, no is_error', SKIP, { is_error: undefined }],
    ['the words further in', `Error: ${SKIP}`, {}],
    ['other words in brackets', '[Tool call refused: no]', {}],
  ]
  for (const [why, content, extra] of cases) {
    const st = r.openState()
    r.readLine(st, LINES[0])
    r.readLine(st, LINES[1])
    st.changed.clear()
    r.readLine(st, resultLine('x2', 'a1', 4, [skipped('b1', content, extra)], typeof content === 'string' ? content : null))
    const b = st.byId.get('b1')
    assert.ok(b && b.kind === 'tool', why)
    assert.ok(st.events.includes(b), why)
    const isErr = 'is_error' in extra ? !!extra.is_error : true
    assert.equal(b.status, isErr ? 'error' : 'done', why)
    assert.equal(b.output, content, why)
    assert.ok(st.changed.has('b1'), why)
    assert.deepEqual(st.dropped, [], why)
  }
})

test('change 6: a skipped call whose id no event has', () => {
  const st = r.openState()
  r.readLine(st, LINES[0])
  r.readLine(st, LINES[1])
  const before = J(st.events)
  r.readLine(st, resultLine('x2', 'a1', 4, [skipped('nope')], SKIP))
  assert.equal(J(st.events), before)
  assert.deepEqual(st.dropped, [])
  assert.deepEqual(st.links, [])
  // An event with that id that isn't a tool call stays.
  r.readLine(st, resultLine('x3', 'x2', 5, [skipped('p1')], SKIP))
  assert.ok(st.byId.has('p1'))
  assert.deepEqual(st.dropped, [])
})

test('change 6: a skipped call adds no links, and the one-result rule counts it', () => {
  // A skipped Workflow alone: no link.
  const st = r.openState()
  r.readLine(st, user('p1', null, 1, 'go'))
  r.readLine(st, assistant('a1', 'p1', 2, 'r1', [ask, { type: 'tool_use', id: 'w1', name: 'Workflow', input: { script: "name: 'build'" } }]))
  r.readLine(st, resultLine('x1', 'a1', 3, [skipped('w1')], { runId: 'run1', taskId: 'w9' }))
  assert.deepEqual(st.links, [])
  assert.equal(st.byId.has('w1'), false)
  assert.deepEqual(st.dropped, ['w1'])
  // A skipped call beside a background Bash: two result blocks, so no shell link.
  const st2 = r.openState()
  r.readLine(st2, user('p1', null, 1, 'go'))
  r.readLine(st2, assistant('a1', 'p1', 2, 'r1', [bash, { type: 'tool_use', id: 'b2', name: 'Bash', input: { command: 'sleep 9', run_in_background: true } }]))
  r.readLine(st2, resultLine('x1', 'a1', 3, [{ type: 'tool_result', tool_use_id: 'b2', content: 'Command running in background with ID: s1' }, skipped('b1')], { stdout: '', stderr: '', backgroundTaskId: 's1' }))
  assert.deepEqual(st2.links, [])
  assert.deepEqual(st2.dropped, ['b1'])
  const b2 = st2.byId.get('b2')
  assert.equal(b2?.kind === 'tool' && b2.status, 'done')
  // The same Bash result alone gives its shell link.
  const st3 = r.openState()
  r.readLine(st3, user('p1', null, 1, 'go'))
  r.readLine(st3, assistant('a1', 'p1', 2, 'r1', [{ type: 'tool_use', id: 'b2', name: 'Bash', input: { command: 'sleep 9', run_in_background: true } }]))
  r.readLine(st3, resultLine('x1', 'a1', 3, [{ type: 'tool_result', tool_use_id: 'b2', content: 'Command running in background with ID: s1' }], { stdout: '', stderr: '', backgroundTaskId: 's1' }))
  assert.equal(st3.links.length, 1)
})

test('change 6: in an agent\'s own file', () => {
  const st = r.openState(true)
  r.readLine(st, user('p1', null, 1, 'task', { isSidechain: true }))
  r.readLine(st, assistant('a1', 'p1', 2, 'r1', [{ type: 'text', text: 'Asking.' }, ask, bash], { isSidechain: true }))
  r.readLine(st, { ...resultLine('x1', 'a1', 3, [answer, skipped()], null), isSidechain: true })
  assert.equal(st.byId.has('b1'), false)
  assert.deepEqual(st.dropped, ['b1'])
  const q1 = st.byId.get('q1')
  assert.equal(q1?.kind === 'tool' && q1.status, 'done')
  // A helper's report read as an assistant event isn't a tool event: nothing happens.
  const st2 = r.openState(true)
  r.readLine(st2, assistant('a1', null, 2, 'r1', [{ type: 'tool_use', id: 'h1', name: 'SubagentHandback', input: { message: 'Report' } }], { isSidechain: true }))
  r.readLine(st2, { ...resultLine('x1', 'a1', 3, [skipped('h1')], SKIP), isSidechain: true })
  assert.ok(st2.byId.has('t:h1'))
  assert.deepEqual(st2.dropped, [])
})

test('change 6: recordResult itself records a skipped result as any error', () => {
  const ev = r.makeToolEvent('b1', 'Bash', { command: 'ls' }, at(1))
  r.recordResult(ev, skipped(), SKIP, at(2))
  assert.equal(ev.status, 'error')
  assert.equal(ev.output, SKIP)
})
