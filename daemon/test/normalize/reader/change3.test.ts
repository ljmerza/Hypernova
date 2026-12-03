// Change 3: a line for a stopped turn.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J, at, user, assistant } from './ports.ts'
import type { TranscriptState } from '../../../src/normalize/contract.ts'

const { r } = makeReader()

const STOP = '[Request interrupted by user]'
const stopLine = (sec: number, extra: Record<string, unknown> = {}) => ({ id: 's1', kind: 'notice', ts: at(sec), text: 'Stopped.', tone: 'info', haltedBy: 'unclear', ...extra })

/** A session state that has read a prompt and a reply. */
function turn(st: TranscriptState = r.openState(), p = 'p1', sec = 1): TranscriptState {
  r.readLine(st, user(p, null, sec, 'fix the bug'))
  r.readLine(st, assistant(`${p}a`, p, sec + 1, `${p}m`, [{ type: 'text', text: 'on it' }]))
  return st
}

const stops = (st: TranscriptState) => st.events.filter(e => e.kind === 'notice' && 'haltedBy' in e)

test('change 3: a stopped turn gets one stop line, last, in changed', () => {
  const st = turn()
  st.changed.clear()
  r.readLine(st, { type: 'user', uuid: 's1', parentUuid: 'p1a', timestamp: '2026-03-02T10:00:05.000Z', message: { role: 'user', content: [{ type: 'text', text: STOP }] } })
  const last = st.events[st.events.length - 1]
  assert.equal(J(last), J(stopLine(5)))
  assert.deepEqual(last, stopLine(5))
  assert.ok(st.changed.has('s1'))
  assert.equal(st.byId.get('s1'), last)
})

test('change 3: other wordings, string content, leading spaces, and no uuid', () => {
  for (const content of [
    [{ type: 'text', text: '[Request interrupted by user for tool use]' }],
    '[Request interrupted by user for tool use]',
    `   \n ${STOP}`,
    [{ type: 'text', text: '  ' }, { type: 'text', text: STOP }],
  ]) {
    const st = turn()
    r.readLine(st, user('s1', 'p1a', 5, content))
    assert.deepEqual(st.events[st.events.length - 1], stopLine(5), J(content))
  }
  const st = turn()
  const line: Record<string, unknown> = user('x', 'p1a', 6, STOP)
  delete line.uuid
  r.readLine(st, line)
  assert.deepEqual(st.events[st.events.length - 1], stopLine(6, { id: `stop:${at(6)}` }))
  // Not a stop: the words elsewhere in the text.
  const st2 = turn()
  r.readLine(st2, user('s2', 'p1a', 7, `see ${STOP}`))
  assert.equal(stops(st2).length, 0)
})

test('change 3: one stop line per turn', () => {
  const st = turn()
  r.readLine(st, user('s1', 'p1a', 5, STOP))
  r.readLine(st, user('s2', 's1', 6, STOP))
  assert.deepEqual(stops(st).map(e => e.id), ['s1'])
  turn(st, 'p2', 7)
  r.readLine(st, user('s3', 'p2a', 9, STOP))
  assert.deepEqual(stops(st).map(e => e.id), ['s1', 's3'])
  // With no person's event at all, the whole list is looked at.
  const st2 = r.openState()
  r.readLine(st2, user('s4', null, 1, STOP))
  r.readLine(st2, user('s5', 's4', 2, STOP))
  assert.deepEqual(stops(st2).map(e => e.id), ['s4'])
})

test("change 3: the server's own stop notice counts only within the turn", () => {
  const st = turn()
  const mark = { id: 'h1', kind: 'notice' as const, ts: at(4), text: 'Stopped.', tone: 'info' as const, haltedBy: 'person' as const }
  st.events.push(mark)
  st.byId.set('h1', mark)
  r.readLine(st, user('s1', 'p1a', 5, STOP))
  assert.deepEqual(stops(st).map(e => e.id), ['h1'])

  const st2 = r.openState()
  const early = { ...mark }
  st2.events.push(early)
  st2.byId.set('h1', early)
  turn(st2)
  r.readLine(st2, user('s1', 'p1a', 5, STOP))
  assert.deepEqual(stops(st2).map(e => e.id), ['h1', 's1'])
})

test('change 3: the same line read twice is added once', () => {
  const st = r.openState()
  const line = user('s1', null, 5, STOP)
  r.readLine(st, line)
  turn(st, 'p2', 6) // a new turn, so only the id keeps it out
  r.readLine(st, line)
  assert.deepEqual(stops(st).map(e => e.id), ['s1'])
})

test("change 3: no stop line from an agent's file, a helper's line, a result or a meta line", () => {
  const af = r.openState(true)
  turn(af)
  r.readLine(af, user('s1', 'p1a', 5, STOP))
  assert.equal(stops(af).length, 0)

  const side = turn()
  r.readLine(side, user('s1', 'p1a', 5, STOP, { isSidechain: true }))
  assert.equal(stops(side).length, 0)

  const res = turn()
  r.readLine(res, assistant('a2', 'p1a', 3, 'm2', [{ type: 'tool_use', id: 'tu1', name: 'Bash', input: { command: 'ls' } }]))
  r.readLine(res, user('s1', 'a2', 5, [{ type: 'tool_result', tool_use_id: 'tu1', content: '[Request interrupted by user for tool use]', is_error: true }]))
  assert.equal(stops(res).length, 0)
  const tool = res.byId.get('tu1')!
  assert.equal(tool.kind, 'tool')
  assert.notEqual((tool as any).status, 'running')

  const meta = turn()
  r.readLine(meta, user('s1', 'p1a', 5, STOP, { isMeta: true }))
  assert.equal(stops(meta).length, 0)
})

test('change 3: the stop line leaves the rest of the state alone', () => {
  const st = turn()
  const before = J({ title: st.title, firstPrompt: st.firstPrompt, lastText: st.lastText, turnAt: st.turnAt, queue: st.queue, model: st.model, links: st.links })
  r.readLine(st, user('s1', 'p1a', 5, STOP))
  assert.equal(stops(st).length, 1)
  assert.equal(J({ title: st.title, firstPrompt: st.firstPrompt, lastText: st.lastText, turnAt: st.turnAt, queue: st.queue, model: st.model, links: st.links }), before)
  assert.equal(r.readUserContent(STOP), null)
  assert.equal(r.readUserContent([{ type: 'text', text: STOP }]), null)
})

test('change 3: readWhole puts the stop line in place', () => {
  const lines = [
    user('p1', null, 1, 'fix the bug'),
    assistant('a1', 'p1', 2, 'm1', [{ type: 'text', text: 'on it' }]),
    assistant('a2', 'a1', 3, 'm1', [{ type: 'tool_use', id: 'tu1', name: 'Bash', input: { command: 'ls' } }]),
    user('r1', 'a2', 4, [{ type: 'tool_result', tool_use_id: 'tu1', content: '[Request interrupted by user for tool use]', is_error: true }]),
    user('s1', 'r1', 5, '[Request interrupted by user for tool use]'),
    user('p2', 's1', 6, 'try again'),
  ]
  const st = r.readWhole(lines.map(l => JSON.stringify(l)).join('\n'))
  const kinds = st.events.map(e => `${e.kind}:${e.id}`)
  assert.deepEqual(kinds, ['user:p1', 'assistant:t:m1', 'tool:tu1', 'notice:s1', 'user:p2'])
  assert.deepEqual(st.byId.get('s1'), { id: 's1', kind: 'notice', ts: at(5), text: 'Stopped.', tone: 'info', haltedBy: 'unclear' })
})
