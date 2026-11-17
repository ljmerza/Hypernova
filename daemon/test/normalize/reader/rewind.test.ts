// Part 7: following Claude Code's own rewind; Part 8: whole files.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J, user, assistant } from './ports.ts'

const EXAMPLE = [
  '{"type":"user","uuid":"a1","parentUuid":null,"timestamp":"2026-03-02T10:00:00Z","message":{"role":"user","content":"list the files"}}',
  '{"type":"assistant","uuid":"a2","parentUuid":"a1","timestamp":"2026-03-02T10:00:05Z","message":{"id":"r1","model":"m","content":[{"type":"text","text":"Three files."}]}}',
  '{"type":"system","subtype":"turn_duration","uuid":"a3","parentUuid":"a2","timestamp":"2026-03-02T10:00:06Z"}',
  '{"type":"user","uuid":"a4","parentUuid":"a3","timestamp":"2026-03-02T10:01:00Z","message":{"role":"user","content":"delete the biggest"}}',
  '{"type":"assistant","uuid":"a5","parentUuid":"a4","timestamp":"2026-03-02T10:01:04Z","message":{"id":"r2","model":"m","content":[{"type":"text","text":"Deleted."}]}}',
  '{"type":"system","subtype":"turn_duration","uuid":"a6","parentUuid":"a5","timestamp":"2026-03-02T10:01:05Z"}',
  '{"type":"user","uuid":"a7","parentUuid":"a3","timestamp":"2026-03-02T10:02:00Z","message":{"role":"user","content":"just show the biggest"}}',
]

const ids = (st: { events: { id: string }[] }) => st.events.map(e => e.id)

test('the example, line by line', () => {
  const { r } = makeReader()
  const st = r.openState()
  const after: string[][] = []
  for (const l of EXAMPLE) {
    r.readLine(st, JSON.parse(l))
    after.push(ids(st))
  }
  assert.deepEqual(after, [['a1'], ['a1', 't:r1'], ['a1', 't:r1'], ['a1', 't:r1', 'a4'], ['a1', 't:r1', 'a4', 't:r2'], ['a1', 't:r1', 'a4', 't:r2'], ['a1', 't:r1', 'a7']])
  assert.deepEqual(st.dropped, ['a4', 't:r2'])
  assert.equal(st.lastText, 'Three files.')
  assert.equal(st.firstPrompt, 'list the files')
  assert.equal(st.byId.has('a4') || st.byId.has('t:r2'), false)
  assert.equal((st.byId.get('a7') as any).text, 'just show the biggest')
})

test('the example, whole', () => {
  const { r } = makeReader()
  const st = r.readWhole(EXAMPLE.join('\n') + '\n\nnot json\n')
  assert.deepEqual(ids(st), ['a1', 't:r1', 'a7'])
  assert.deepEqual(st.dropped, ['a4', 't:r2'])
  assert.equal(st.lastText, 'Three files.')
  assert.equal(st.firstPrompt, 'list the files')
  assert.equal(r.derivedTitle(st), 'list the files')
})

test("not in an agent's own file", () => {
  const { r } = makeReader()
  const st = r.readWhole(EXAMPLE.join('\n'), true)
  assert.deepEqual(ids(st), ['a1', 't:r1', 'a4', 't:r2', 'a7'])
  assert.deepEqual(st.dropped, [])
})

test("a rewind before a command's meta line; one taking tool events; changed cleaned", () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', 'p0', 1, 'start'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'ok' }]))
  r.readLine(st, user('u2', 'a1', 3, 'run it'))
  r.readLine(st, assistant('a2', 'u2', 4, 'r2', [{ type: 'text', text: 'running' }, { type: 'tool_use', id: 'tu1', name: 'Bash', input: { command: 'x' } }]))
  r.readLine(st, user('u3', 'a2', 5, [{ type: 'tool_result', tool_use_id: 'tu1', content: 'done' }]))
  assert.ok(st.changed.has('tu1'))
  r.readLine(st, assistant('a3', 'u3', 6, 'r3', [{ type: 'text', text: 'Finished' }]))
  // the hidden meta line before a command's record points back at a1
  r.readLine(st, user('m1', 'a1', 7, 'Caveat: hidden', { isMeta: true }))
  assert.deepEqual(ids(st), ['u1', 't:r1'])
  assert.deepEqual(st.dropped, ['u2', 't:r2', 'tu1', 't:r3'])
  assert.equal(st.changed.has('tu1'), false)
  assert.equal(st.lastText, 'ok')
  r.readLine(st, user('c1', 'm1', 8, '<command-name>/clear</command-name>'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'c1'])
  // nothing else changes
  assert.equal(st.firstPrompt, 'start')
})

test('lastText null when no assistant words remain; rewinding to the very start', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', 'root', 1, 'first'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'answer' }]))
  r.readLine(st, user('u2', 'root', 3, 'instead'))
  assert.deepEqual(ids(st), ['u2'])
  assert.deepEqual(st.dropped, ['u1', 't:r1'])
  assert.equal(st.lastText, null)
  assert.equal(st.firstPrompt, 'first')
})

test('events pushed by other code: after the mark, and just before a message', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', null, 1, 'one'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'reply one' }]))
  // pushed by other code just before the message: never a mark
  const approval = { id: 'ap1', kind: 'approval' as const, ts: 3, approvalId: 'x', summary: 's', resolution: null }
  st.events.push(approval)
  st.byId.set('ap1', approval)
  r.readLine(st, user('u2', 'a1', 4, 'two'))
  r.readLine(st, assistant('a2', 'u2', 5, 'r2', [{ type: 'text', text: 'reply two' }]))
  const other = { id: 'ap2', kind: 'approval' as const, ts: 6, approvalId: 'y', summary: 's', resolution: null }
  st.events.push(other)
  st.byId.set('ap2', other)
  st.changed.add('ap2')
  r.readLine(st, user('u3', 'a1', 7, 'two, again'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'u3'])
  assert.deepEqual(st.dropped, ['ap1', 'u2', 't:r2', 'ap2'])
  assert.equal(st.byId.has('ap2'), false)
  assert.equal(st.changed.has('ap2'), false)
})

test('rewinding twice to the same point, and to an earlier one', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', 'p0', 1, 'one'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'A1' }]))
  r.readLine(st, user('u2', 'a1', 3, 'two'))
  r.readLine(st, assistant('a2', 'u2', 4, 'r2', [{ type: 'text', text: 'A2' }]))
  r.readLine(st, user('u3', 'a2', 5, 'three'))
  r.readLine(st, assistant('a3', 'u3', 6, 'r3', [{ type: 'text', text: 'A3' }]))
  r.readLine(st, user('u4', 'a2', 7, 'three b'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'u2', 't:r2', 'u4'])
  r.readLine(st, assistant('a4', 'u4', 8, 'r4', [{ type: 'text', text: 'A4' }]))
  r.readLine(st, user('u5', 'a2', 9, 'three c'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'u2', 't:r2', 'u5'])
  assert.equal(st.lastText, 'A2')
  // to an earlier point: a1, remembered before; a2's memory is forgotten
  r.readLine(st, user('u6', 'a1', 10, 'two b'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'u6'])
  assert.deepEqual(st.dropped, ['u3', 't:r3', 'u4', 't:r4', 'u2', 't:r2', 'u5'])
  assert.equal(st.lastText, 'A1')
  // a2 was forgotten: pointing at it now isn't a rewind
  r.readLine(st, assistant('a7', 'u6', 11, 'r7', [{ type: 'text', text: 'A7' }]))
  r.readLine(st, user('u7', 'a2', 12, 'stale parent'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 'u6', 't:r7', 'u7'])
})

test('no user event after the mark: nothing happens', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', null, 1, 'one'))
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'A1' }]))
  r.readLine(st, user('h1', 'a1', 3, '<system-reminder>hidden</system-reminder>'))
  r.readLine(st, assistant('a2', 'h1', 4, 'r2', [{ type: 'text', text: 'A2' }]))
  r.readLine(st, user('u2', 'a1', 5, 'two'))
  assert.deepEqual(ids(st), ['u1', 't:r1', 't:r2', 'u2'])
  assert.deepEqual(st.dropped, [])
  // the mark no longer in events: nothing happens
  const st2 = r.openState()
  r.readLine(st2, user('u1', null, 1, 'one'))
  r.readLine(st2, assistant('a1', 'u1', 2, 'r1', [{ type: 'text', text: 'A1' }]))
  r.readLine(st2, user('u2', 'a1', 3, 'two'))
  st2.events.splice(1, 1) // other code took t:r1 out
  r.readLine(st2, assistant('a2', 'u2', 4, 'r2', [{ type: 'text', text: 'A2' }]))
  r.readLine(st2, user('u3', 'a1', 5, 'three'))
  assert.deepEqual(ids(st2), ['u1', 'u2', 't:r2', 'u3'])
  assert.deepEqual(st2.dropped, [])
})

test('cases that are not rewinds', () => {
  const { r } = makeReader()
  const st = r.openState()
  r.readLine(st, user('u1', null, 1, 'go'))
  // parallel tool calls: results pointing back at the first call
  r.readLine(st, assistant('a1', 'u1', 2, 'r1', [{ type: 'tool_use', id: 't1', name: 'Read', input: {} }]))
  r.readLine(st, assistant('a2', 'a1', 2, 'r1', [{ type: 'tool_use', id: 't2', name: 'Read', input: {} }]))
  r.readLine(st, user('x1', 'a1', 3, [{ type: 'tool_result', tool_use_id: 't1', content: 'a' }]))
  r.readLine(st, user('x2', 'a2', 3, [{ type: 'tool_result', tool_use_id: 't2', content: 'b' }]))
  // attachment and hook lines pointing back
  r.readLine(st, { type: 'attachment', uuid: 'at1', parentUuid: 'x2', timestamp: '2026-03-02T10:00:04Z', attachment: { type: 'hook_success' } })
  r.readLine(st, { type: 'system', subtype: 'hook', uuid: 'hk', parentUuid: 'x2', timestamp: '2026-03-02T10:00:04Z', content: 'hook ran' })
  r.readLine(st, assistant('a3', 'x2', 5, 'r3', [{ type: 'text', text: 'read both' }]))
  r.readLine(st, user('u2', 'a3', 6, 'next'))
  // a parent that is the latest line
  r.readLine(st, assistant('a4', 'u2', 7, 'r4', [{ type: 'text', text: 'A4' }]))
  r.readLine(st, user('u3', 'a4', 8, 'and next'))
  // a compaction boundary with a null parent, and its summary
  r.readLine(st, { type: 'system', subtype: 'compact_boundary', uuid: 'cb', parentUuid: null, logicalParentUuid: 'u3', timestamp: '2026-03-02T10:00:09Z' })
  r.readLine(st, user('sum', 'cb', 10, 'This session is being continued...', { isCompactSummary: true }))
  // a parent never seen
  r.readLine(st, user('u4', 'nowhere', 11, 'orphan'))
  // helpers' lines
  r.readLine(st, user('hx', 'a3', 12, 'helper prompt', { isSidechain: true }))
  assert.deepEqual(st.dropped, [])
  assert.deepEqual(ids(st), ['u1', 't1', 't2', 't:r3', 'u2', 't:r4', 'u3', 'cb', 'u4'])
})

test('two interleaved states, one rewound', () => {
  const { r } = makeReader()
  const a = r.openState()
  const b = r.openState()
  const lines = EXAMPLE.map(l => JSON.parse(l))
  for (const l of lines) {
    r.readLine(a, l)
    r.readLine(b, { ...l, uuid: 'b' + l.uuid, parentUuid: l.parentUuid && l.uuid !== 'a7' ? 'b' + l.parentUuid : l.parentUuid === null ? null : 'b-other' })
  }
  assert.deepEqual(ids(a), ['a1', 't:r1', 'a7'])
  assert.deepEqual(a.dropped, ['a4', 't:r2'])
  assert.deepEqual(b.dropped, [])
  assert.deepEqual(ids(b), ['ba1', 't:r1', 'ba4', 't:r2', 'ba7'])
})
